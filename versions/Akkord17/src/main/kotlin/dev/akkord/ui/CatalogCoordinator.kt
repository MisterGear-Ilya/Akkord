package dev.akkord.ui

import dev.akkord.core.Chapter
import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import dev.akkord.core.MangaFormat
import dev.akkord.data.Repository
import dev.akkord.data.sourceEnabled
import dev.akkord.data.sources.ContinueFormatSearchOnEmpty
import dev.akkord.data.sources.FormatAwareSource
import dev.akkord.data.sources.FormatMetadataSource
import dev.akkord.data.sources.Source
import dev.akkord.data.sources.SourceUnavailable
import dev.akkord.data.sources.Sources
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val GLOBAL_SEARCH_BATCH_SIZE = 100
private const val SEARCH_MAX_PAGES_PER_BATCH = 1
private const val SEARCH_MAX_PAGES_PER_FORMAT_BATCH = 3
private const val SEARCH_RESULTS_PER_SOURCE_BATCH = 100
private const val SOURCE_PAGE_TIMEOUT_MS = 9_500L
private const val SOURCE_SCAN_TIMEOUT_MS = 18_000L
private const val SEARCH_CONCURRENCY = 12

internal class CatalogCoordinator(
    private val repo: Repository,
    private val scope: CoroutineScope,
    private val notify: (String) -> Unit,
    private val navigate: (Screen) -> Unit,
) {
    val catalog = MutableStateFlow<List<Manga>>(emptyList())
    val catalogError = MutableStateFlow<String?>(null)
    val catalogMode = MutableStateFlow(CatalogMode.POPULAR)
    val catalogQuery = MutableStateFlow("")
    val catalogPage = MutableStateFlow(0)
    val catalogBusy = MutableStateFlow(false)

    val globalSearchResults = MutableStateFlow<List<Manga>>(emptyList())
    val globalSearchIssues = MutableStateFlow<List<SearchSourceIssue>>(emptyList())
    val globalSearchBusy = MutableStateFlow(false)
    val globalSearchQuery = MutableStateFlow("")
    val globalSearchSources = MutableStateFlow(0)
    val globalSearchStats = MutableStateFlow<List<SearchSourceStat>>(emptyList())
    val globalSearchPageNumber = MutableStateFlow(0)
    val globalBrowseMode = MutableStateFlow(false)

    private var globalSearchPage = 0
    private var globalSearchKind: ContentKind? = null
    private var globalSearchFormat: MangaFormat? = null
    private var globalBrowseKind: ContentKind? = null
    private var globalBrowseFormat: MangaFormat? = null
    private val pendingGlobalResults = mutableMapOf<String, List<Manga>>()
    private var catalogJob: Job? = null
    private var catalogRequestId = 0L
    private var searchJob: Job? = null

    fun close() {
        catalogJob?.cancel()
        searchJob?.cancel()
        catalogBusy.value = false
        globalSearchBusy.value = false
    }


    fun openCatalog(source: Source, mode: CatalogMode = CatalogMode.POPULAR) {
        if (source.online && !repo.settings.sourceEnabled(source.id)) {
            cancelCatalogLoad()
            notify("Источник выключен в настройках")
            return
        }
        navigate(Screen.SourceCatalog(source.id))
        catalog.value = emptyList()
        catalogError.value = null
        catalogPage.value = 0
        loadCatalog(source, mode, "", 0)
    }

    fun loadCatalog(source: Source, mode: CatalogMode, query: String, page: Int = 0) {
        catalogJob?.cancel()
        val requestId = ++catalogRequestId
        if (source.online && !repo.settings.sourceEnabled(source.id)) {
            catalogJob = null
            catalogBusy.value = false
            catalogError.value = "Источник выключен в настройках"
            catalog.value = emptyList()
            return
        }
        catalogMode.value = mode
        catalogQuery.value = query
        catalogPage.value = page.coerceAtLeast(0)
        catalogJob = scope.launch {
            catalogBusy.value = true
            catalogError.value = null
            try {
                catalog.value = withContext(Dispatchers.IO) {
                    val loaded = when (mode) {
                        CatalogMode.POPULAR -> source.popular(catalogPage.value)
                        CatalogMode.LATEST -> source.latest(catalogPage.value)
                        CatalogMode.SEARCH -> source.search(query, catalogPage.value)
                    }
                    loaded.map { it.normalizedForSource(source) }.distinctBy { it.id }
                }
                if (catalog.value.isEmpty() && source.online && query.isNotBlank()) {
                    catalogError.value = "Ничего не нашлось. Попробуй другой запрос."
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                catalogError.value = friendly(t)
                catalog.value = emptyList()
            } finally {
                if (requestId == catalogRequestId) catalogBusy.value = false
            }
        }
    }


    private fun cancelCatalogLoad() {
        catalogJob?.cancel()
        catalogJob = null
        catalogRequestId++
        catalogBusy.value = false
    }

    fun openGlobalSearch() {
        navigate(Screen.GlobalSearch)
    }

    fun searchEverywhere(
        query: String,
        kindFilter: ContentKind? = null,
        formatFilter: MangaFormat? = null,
        append: Boolean = false,
        onlySourceIds: Set<String>? = null,
    ) {
        val clean = query.trim()
        if (clean.length < 2) {
            notify("Введи минимум 2 символа или выбери формат для просмотра каталога")
            return
        }
        if (globalSearchBusy.value) return
        globalBrowseMode.value = false
        val sameSearchScope = globalSearchKind == kindFilter && globalSearchFormat == formatFilter
        val shouldAppend = append && clean == globalSearchQuery.value && sameSearchScope
        if (!shouldAppend) {
            globalSearchQuery.value = clean
            globalSearchKind = kindFilter
            globalSearchFormat = formatFilter
            globalSearchPage = 0
            globalSearchPageNumber.value = 0
            globalSearchResults.value = emptyList()
            globalSearchIssues.value = emptyList()
            globalSearchStats.value = emptyList()
            pendingGlobalResults.clear()
        } else {
            globalSearchPage++
            globalSearchPageNumber.value = globalSearchPage
        }
        val effectiveKind = effectiveSearchKind(kindFilter, formatFilter)
        globalSearchBusy.value = true
        searchJob = scope.launch {
            try {
                val allEnabled = Sources.all(
                    repo.settings.customSources,
                    repo.settings.suwayomiUrl,
                    repo.settings.suwayomiSources,
                    repo.settings.senkuroBearerToken,
                ).distinctBy { it.id }.filter { source ->
                    (!source.online || repo.settings.sourceEnabled(source.id)) &&
                        source.supportsSearchScope(kindFilter, formatFilter)
                }
                val enabled = allEnabled.filter { onlySourceIds == null || it.id in onlySourceIds }
                globalSearchSources.value = allEnabled.size
                if (enabled.isEmpty()) {
                    notify(if (effectiveKind == ContentKind.BOOK) "Нет включённых источников книг" else "Нет включённых источников для выбранного фильтра")
                    return@launch
                }
                val sourceTargets = allocateFormatAwareSearchTargets(enabled, GLOBAL_SEARCH_BATCH_SIZE, formatFilter)

                val oldStats = if (shouldAppend) globalSearchStats.value.associateBy { it.sourceId } else emptyMap()
                val oldPending = pendingGlobalResults.toMap()
                val loadingStats = enabled.map { source ->
                    (oldStats[source.id] ?: SearchSourceStat(source.id, source.name, 0)).copy(loading = true, error = null)
                }
                globalSearchStats.value = if (shouldAppend && onlySourceIds != null) {
                    (globalSearchStats.value.filterNot { it.sourceId in onlySourceIds } + loadingStats)
                        .sortedBy { it.sourceName.lowercase() }
                } else {
                    loadingStats.sortedBy { it.sourceName.lowercase() }
                }
                globalSearchIssues.value = globalSearchStats.value.filter { it.error != null }.map {
                    SearchSourceIssue(it.sourceName, it.error!!)
                }

                val limiter = Semaphore(SEARCH_CONCURRENCY)
                coroutineScope {
                    val channel = Channel<SearchOutcome>(enabled.size)
                    val jobs = enabled.map { source ->
                        launch(Dispatchers.IO) {
                            val previous = oldStats[source.id]
                            val outcome = try {
                                limiter.withPermit {
                                    fetchSourcePages(
                                        source = source,
                                        query = clean,
                                        firstPage = previous?.pagesLoaded ?: 0,
                                        kindFilter = kindFilter,
                                        formatFilter = formatFilter,
                                        pendingItems = oldPending[source.id].orEmpty(),
                                        allowFetch = previous?.hasMore != false,
                                        maxResults = sourceTargets[source.id] ?: 0,
                                        maxPages = when {
                                            formatFilter != null && source is FormatAwareSource -> SEARCH_MAX_PAGES_PER_FORMAT_BATCH
                                            formatFilter != null && source is ContinueFormatSearchOnEmpty -> 3
                                            formatFilter != null -> SEARCH_MAX_PAGES_PER_FORMAT_BATCH
                                            else -> SEARCH_MAX_PAGES_PER_BATCH
                                        },
                                    )
                                }
                            } catch (t: Throwable) {
                                if (t is kotlinx.coroutines.CancellationException) throw t
                                SearchOutcome(
                                    source = source,
                                    items = emptyList(),
                                    error = sourceError(t),
                                    pendingItems = oldPending[source.id].orEmpty(),
                                    hasMore = true,
                                )
                            }
                            channel.send(outcome)
                        }
                    }

                    repeat(enabled.size) {
                        val outcome = channel.receive()
                        pendingGlobalResults[outcome.source.id] = outcome.pendingItems
                        val combined = globalSearchResults.value + outcome.items
                        val exactTitle = clean.lowercase()
                        globalSearchResults.value = combined.distinctBy { it.id }.sortedWith(
                            compareBy<Manga>(
                                { if (it.title.trim().lowercase() == exactTitle) 0 else 1 },
                                { it.title.lowercase() },
                                { it.sourceId },
                            ),
                        )

                        val sourceResultCount = globalSearchResults.value.count { it.belongsToSource(outcome.source.id) }
                        val stats = globalSearchStats.value.toMutableList()
                        val index = stats.indexOfFirst { it.sourceId == outcome.source.id }
                        val previousPages = if (shouldAppend) stats.getOrNull(index)?.pagesLoaded ?: 0 else 0
                        val next = SearchSourceStat(
                            sourceId = outcome.source.id,
                            sourceName = outcome.source.name,
                            resultCount = sourceResultCount,
                            error = outcome.error,
                            pagesLoaded = previousPages + outcome.pagesLoaded,
                            hasMore = outcome.hasMore,
                            loading = false,
                        )
                        if (index >= 0) stats[index] = next else stats += next
                        globalSearchStats.value = stats.sortedBy { it.sourceName.lowercase() }
                        globalSearchIssues.value = globalSearchStats.value.filter { it.error != null }.map {
                            SearchSourceIssue(it.sourceName, it.error!!)
                        }
                    }
                    jobs.joinAll()
                    channel.close()
                }

                if (globalSearchResults.value.isEmpty() && globalSearchIssues.value.isEmpty()) {
                    notify("Включённые источники ответили, но по заданным фильтрам ничего не найдено")
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                notify("Не удалось завершить поиск. Попробуй ещё раз.")
            } finally {
                globalSearchBusy.value = false
            }
        }
    }

    /** Догружает страницы только выбранных источников, не перезапрашивая остальные каталоги. */
    fun loadMoreGlobalSources(sourceIds: Set<String>) {
        val selected = sourceIds.filter(String::isNotBlank).toSet()
        if (selected.isEmpty() || globalSearchBusy.value) return
        if (globalBrowseMode.value) {
            browseEverywhere(
                kindFilter = globalBrowseKind ?: ContentKind.MANGA,
                formatFilter = globalBrowseFormat,
                append = true,
                onlySourceIds = selected,
            )
        } else {
            val currentQuery = globalSearchQuery.value
            if (currentQuery.length >= 2) {
                searchEverywhere(
                    query = currentQuery,
                    kindFilter = globalSearchKind,
                    formatFilter = globalSearchFormat,
                    append = true,
                    onlySourceIds = selected,
                )
            }
        }
    }

    fun clearGlobalSearch() {
        if (globalSearchBusy.value) return
        globalBrowseMode.value = false
        globalSearchQuery.value = ""
        globalSearchPage = 0
        globalSearchPageNumber.value = 0
        globalSearchSources.value = 0
        globalSearchResults.value = emptyList()
        globalSearchIssues.value = emptyList()
        globalSearchStats.value = emptyList()
        pendingGlobalResults.clear()
    }

    /** Открывает агрегированный каталог без поискового запроса. Полезно, когда
     * пользователь выбирает «Манхва» и хочет сначала посмотреть доступные тайтлы. */
    fun browseEverywhere(
        kindFilter: ContentKind? = ContentKind.MANGA,
        formatFilter: MangaFormat? = null,
        append: Boolean = false,
        onlySourceIds: Set<String>? = null,
    ) {
        if (globalSearchBusy.value) return
        val effectiveKind = effectiveSearchKind(kindFilter, formatFilter) ?: ContentKind.MANGA
        val sameCatalog = globalBrowseKind == effectiveKind && globalBrowseFormat == formatFilter
        globalBrowseMode.value = true
        globalSearchQuery.value = ""
        if (!append || !sameCatalog) {
            globalBrowseKind = effectiveKind
            globalBrowseFormat = formatFilter
            globalSearchPage = 0
            globalSearchPageNumber.value = 0
            globalSearchResults.value = emptyList()
            globalSearchIssues.value = emptyList()
            globalSearchStats.value = emptyList()
            pendingGlobalResults.clear()
        } else {
            globalSearchPage++
            globalSearchPageNumber.value = globalSearchPage
        }
        globalSearchBusy.value = true
        searchJob = scope.launch {
            try {
                val allEnabled = Sources.all(
                    repo.settings.customSources,
                    repo.settings.suwayomiUrl,
                    repo.settings.suwayomiSources,
                    repo.settings.senkuroBearerToken,
                ).distinctBy { it.id }.filter { source ->
                    (!source.online || repo.settings.sourceEnabled(source.id)) && source.supportsSearchScope(effectiveKind, formatFilter)
                }
                val enabled = allEnabled.filter { onlySourceIds == null || it.id in onlySourceIds }
                globalSearchSources.value = allEnabled.size
                if (enabled.isEmpty()) {
                    notify("Нет включённых каталогов для выбранного типа")
                    return@launch
                }
                val sourceTargets = allocateFormatAwareSearchTargets(enabled, GLOBAL_SEARCH_BATCH_SIZE, formatFilter)
                val oldStats = if (append && sameCatalog) globalSearchStats.value.associateBy { it.sourceId } else emptyMap()
                val oldPending = pendingGlobalResults.toMap()
                val loadingStats = enabled.map { source ->
                    (oldStats[source.id] ?: SearchSourceStat(source.id, source.name, 0)).copy(loading = true, error = null)
                }
                globalSearchStats.value = if (append && sameCatalog && onlySourceIds != null) {
                    (globalSearchStats.value.filterNot { it.sourceId in onlySourceIds } + loadingStats)
                        .sortedBy { it.sourceName.lowercase() }
                } else {
                    loadingStats.sortedBy { it.sourceName.lowercase() }
                }

                val limiter = Semaphore(SEARCH_CONCURRENCY)
                coroutineScope {
                    val channel = Channel<SearchOutcome>(enabled.size)
                    val jobs = enabled.map { source ->
                        launch(Dispatchers.IO) {
                            val previous = oldStats[source.id]
                            val outcome = try {
                                limiter.withPermit {
                                    fetchSourcePages(
                                        source = source,
                                        query = null,
                                        firstPage = previous?.pagesLoaded ?: 0,
                                        kindFilter = effectiveKind,
                                        formatFilter = formatFilter,
                                        pendingItems = oldPending[source.id].orEmpty(),
                                        allowFetch = previous?.hasMore != false,
                                        maxResults = sourceTargets[source.id] ?: 0,
                                        maxPages = when {
                                            formatFilter != null -> SEARCH_MAX_PAGES_PER_FORMAT_BATCH
                                            else -> SEARCH_MAX_PAGES_PER_BATCH
                                        },
                                    )
                                }
                            } catch (t: Throwable) {
                                if (t is kotlinx.coroutines.CancellationException) throw t
                                SearchOutcome(
                                    source = source,
                                    items = emptyList(),
                                    error = sourceError(t),
                                    pendingItems = oldPending[source.id].orEmpty(),
                                    hasMore = true,
                                )
                            }
                            channel.send(outcome)
                        }
                    }
                    repeat(enabled.size) {
                        val outcome = channel.receive()
                        pendingGlobalResults[outcome.source.id] = outcome.pendingItems
                        globalSearchResults.value = (globalSearchResults.value + outcome.items)
                            .distinctBy { it.id }
                            .sortedBy { it.title.lowercase() }
                        val sourceResultCount = globalSearchResults.value.count { it.belongsToSource(outcome.source.id) }
                        val stats = globalSearchStats.value.toMutableList()
                        val index = stats.indexOfFirst { it.sourceId == outcome.source.id }
                        val previousPages = if (append && sameCatalog) stats.getOrNull(index)?.pagesLoaded ?: 0 else 0
                        val next = SearchSourceStat(
                            outcome.source.id,
                            outcome.source.name,
                            sourceResultCount,
                            outcome.error,
                            previousPages + outcome.pagesLoaded,
                            outcome.hasMore,
                            loading = false,
                        )
                        if (index >= 0) stats[index] = next else stats += next
                        globalSearchStats.value = stats.sortedBy { it.sourceName.lowercase() }
                        globalSearchIssues.value = globalSearchStats.value.filter { it.error != null }.map {
                            SearchSourceIssue(it.sourceName, it.error!!)
                        }
                    }
                    jobs.joinAll()
                    channel.close()
                }
                if (globalSearchResults.value.isEmpty() && globalSearchIssues.value.isEmpty()) {
                    notify("В подключённых каталогах не нашлось произведений с этим форматом")
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                notify("Не удалось загрузить каталоги. Проверь подключение источников.")
            } finally {
                globalSearchBusy.value = false
            }
        }
    }

    private suspend fun resolveUnknownFormats(source: Source, items: List<Manga>): List<Manga> = coroutineScope {
        val limiter = Semaphore(6)
        items.map { item ->
            async(Dispatchers.IO) {
                val scoped = item.normalizedForSource(source)
                if (scoped.format != MangaFormat.UNKNOWN) return@async scoped
                limiter.withPermit {
                    try {
                        source.details(scoped)?.normalizedForSource(source) ?: scoped
                    } catch (t: Throwable) {
                        if (t is CancellationException) throw t
                        scoped
                    }
                }
            }
        }.awaitAll()
    }

    internal suspend fun fetchSourcePages(
        source: Source,
        query: String?,
        firstPage: Int,
        kindFilter: ContentKind?,
        formatFilter: MangaFormat?,
        pendingItems: List<Manga> = emptyList(),
        allowFetch: Boolean = true,
        maxResults: Int = SEARCH_RESULTS_PER_SOURCE_BATCH,
        maxPages: Int = 4,
    ): SearchOutcome {
        val resultLimit = maxResults.coerceAtLeast(0)
        if (resultLimit == 0) return SearchOutcome(source, emptyList(), null, hasMore = false)
        val collected = LinkedHashMap<String, Manga>()
        val nextPending = ArrayList<Manga>()
        val seenIds = hashSetOf<String>()

        pendingItems.forEach { manga ->
            if (manga.matchesSearchScope(kindFilter, formatFilter) && seenIds.add(manga.id)) {
                if (collected.size < resultLimit) collected[manga.id] = manga
                else nextPending.add(manga)
            }
        }

        if (collected.size >= resultLimit && nextPending.isNotEmpty()) {
            return SearchOutcome(
                source = source,
                items = collected.values.toList(),
                error = null,
                pagesLoaded = 0,
                pendingItems = nextPending,
                hasMore = true,
            )
        }

        if (!allowFetch) {
            return SearchOutcome(
                source = source,
                items = collected.values.toList(),
                error = null,
                pendingItems = nextPending,
                hasMore = nextPending.isNotEmpty(),
            )
        }

        var pagesLoaded = 0
        var error: String? = null
        var hasMore = true
        val startedAt = System.nanoTime()

        for (pageOffset in 0 until maxPages.coerceAtLeast(1)) {
            // Если пакет уже собран из очереди, но она кончилась, всё равно
            // проверяем следующую страницу: иначе UI будет вечно думать,
            // что у источника есть ещё результаты.
            if (collected.size >= resultLimit && nextPending.isNotEmpty()) break
            val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L
            if (elapsedMs >= SOURCE_SCAN_TIMEOUT_MS) {
                error = "Пакет остановлен по лимиту времени; повтори загрузку этого источника"
                hasMore = true
                break
            }

            val requestedPage = firstPage + pagesLoaded
            try {
                val pageItems = withTimeoutOrNull(SOURCE_PAGE_TIMEOUT_MS) {
                    val items = when {
                        formatFilter != null && source is FormatAwareSource && query == null ->
                            source.popularByFormat(requestedPage, formatFilter)
                        formatFilter != null && source is ContinueFormatSearchOnEmpty && query != null ->
                            source.search(query, requestedPage)
                        formatFilter != null && source is FormatAwareSource ->
                            source.searchByFormat(query.orEmpty(), requestedPage, formatFilter)
                        query == null -> source.popular(requestedPage)
                        else -> source.search(query, requestedPage)
                    }
                    if (formatFilter != null && source is ContinueFormatSearchOnEmpty &&
                        source is FormatMetadataSource
                    ) {
                        resolveUnknownFormats(source, items)
                    } else {
                        items
                    }
                }

                if (pageItems == null) {
                    error = "Таймаут при загрузке страницы ${requestedPage + 1}"
                    hasMore = true
                    break
                }
                pagesLoaded++
                if (pageItems.isEmpty()) {
                    if (formatFilter != null && source is ContinueFormatSearchOnEmpty && pageOffset + 1 < maxPages) {
                        continue
                    }
                    hasMore = nextPending.isNotEmpty()
                    break
                }

                pageItems.forEach { item ->
                    val manga = item.normalizedForSource(source)
                    if (!manga.matchesSearchScope(kindFilter, formatFilter) || !seenIds.add(manga.id)) return@forEach
                    if (collected.size < resultLimit) collected[manga.id] = manga
                    else nextPending.add(manga)
                }

                if (collected.size >= resultLimit) {
                    hasMore = true
                    break
                }

                // Источник может возвращать смешанные форматы. Если текущая
                // страница не дала совпадений, проверяем следующую, а после
                // первого совпадения возвращаем результаты без лишнего ожидания.
                if (formatFilter != null && source is ContinueFormatSearchOnEmpty) {
                    hasMore = true
                    if (collected.isEmpty() && pageOffset + 1 < maxPages) continue
                    break
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                error = "Страница ${requestedPage + 1}: ${sourceError(t)}"
                hasMore = true
                break
            }
        }

        return SearchOutcome(
            source = source,
            items = collected.values.toList(),
            error = error,
            pagesLoaded = pagesLoaded,
            pendingItems = nextPending.distinctBy { it.id },
            hasMore = hasMore,
        )
    }

    private fun sourceById(id: String): Source? = Sources.byId(id, repo.settings.customSources, repo.settings.suwayomiUrl, repo.settings.suwayomiSources, repo.settings.senkuroBearerToken)

    fun sourceName(sourceId: String): String =
        sourceById(sourceId)?.name ?: sourceId.removePrefix("suwayomi:").replaceFirstChar { it.uppercase() }

    fun chapterSourceLabel(chapter: Chapter, manga: Manga): String? {
        val sourceId = chapter.sourceId ?: manga.sourceId
        if (sourceId == manga.sourceId) return null
        return sourceById(sourceId)?.name ?: sourceId.removePrefix("suwayomi:")
    }


    private fun sourceError(t: Throwable): String {
        var cause = t
        while (cause.cause != null && cause.cause !== cause && cause !is SourceUnavailable) cause = cause.cause!!
        val detail = when (cause) {
            is SourceUnavailable -> cause.message ?: "Источник недоступен"
            is dev.akkord.data.HttpStatusException -> when (cause.status) {
                403 -> "Сайт запретил доступ (HTTP 403). Проверь VPN, региональную блокировку или защиту сайта."
                404 -> "Страница или API-адрес не найден (HTTP 404)."
                429 -> "Источник ограничил частоту запросов (HTTP 429). Повтори поиск позже."
                in 500..599 -> "Сервер источника временно недоступен (HTTP ${cause.status})."
                else -> "HTTP ${cause.status}: ${cause.responseSnippet}"
            }
            is java.net.UnknownHostException -> "Не удалось найти сервер через DNS (${cause.message.orEmpty()})"
            is java.net.http.HttpTimeoutException, is java.net.SocketTimeoutException -> "Превышено время ожидания ответа"
            is java.net.ConnectException -> "Не удалось подключиться к серверу: ${cause.message.orEmpty()}"
            else -> cause.message?.takeIf { it.isNotBlank() } ?: cause::class.simpleName ?: "Неизвестная ошибка"
        }
        return detail.replace(Regex("\\s+"), " ").take(240)
    }

    private fun friendly(t: Throwable): String = when (t) {
        is SourceUnavailable -> t.message ?: "Источник недоступен"
        else -> t.message?.takeIf { it.isNotBlank() } ?: t::class.simpleName ?: "Неизвестная ошибка"
    }

}
