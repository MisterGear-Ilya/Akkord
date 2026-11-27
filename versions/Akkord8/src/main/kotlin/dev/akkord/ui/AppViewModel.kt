package dev.akkord.ui

import dev.akkord.audio.AudioEngine
import dev.akkord.audio.ChapterScore
import dev.akkord.audio.LocalAiMoodAnalyzer
import dev.akkord.audio.Mood
import dev.akkord.audio.MusicTrack
import dev.akkord.audio.ScoreComposer
import dev.akkord.audio.ScoreEngine
import dev.akkord.core.Chapter
import dev.akkord.core.ChapterPayload
import dev.akkord.core.ContentKind
import dev.akkord.core.LibraryStatus
import dev.akkord.core.Manga
import dev.akkord.core.MangaFormat
import dev.akkord.core.ReadingMode
import dev.akkord.data.CrossSourceIndex
import dev.akkord.data.Media
import dev.akkord.data.ReadingIntelligence
import dev.akkord.data.Repository
import dev.akkord.data.Settings
import dev.akkord.data.groupLibrary
import dev.akkord.data.mangasEquivalent
import dev.akkord.data.progressOf
import dev.akkord.data.resumeTarget
import dev.akkord.data.sourceEnabled
import dev.akkord.data.sources.Source
import dev.akkord.data.sources.FormatAwareSource
import dev.akkord.data.sources.CustomApiConfig
import dev.akkord.data.sources.SourceUnavailable
import dev.akkord.data.sources.Sources
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.io.File
import java.net.URI
import java.nio.file.Files
import javax.swing.JFileChooser

sealed interface Screen {
    data object Home : Screen
    data object Library : Screen
    data object Browse : Screen
    data object History : Screen
    data object Bookmarks : Screen
    data object NewChapters : Screen
    data object Settings : Screen
    data object Reader : Screen
    data class MangaDetail(val mangaId: String) : Screen
    data class SourceCatalog(val sourceId: String) : Screen
    data object GlobalSearch : Screen
}

enum class CatalogMode { POPULAR, LATEST, SEARCH }

data class SearchSourceIssue(val sourceName: String, val message: String)
data class SearchSourceStat(
    val sourceId: String,
    val sourceName: String,
    val resultCount: Int,
    val error: String? = null,
    val pagesLoaded: Int = 0,
    val hasMore: Boolean = true,
    val loading: Boolean = false,
)

enum class NetworkState { CHECKING, ONLINE, OFFLINE }

data class ReaderState(
    val manga: Manga,
    val chapter: Chapter,
    val payload: ChapterPayload,
    val score: ChapterScore,
    val chapters: List<Chapter>,
)

/** Строка раздела «Новинки»: тайтл и конкретная новая глава. */
data class NewChapterItem(val manga: Manga, val chapter: Chapter)

internal data class SearchOutcome(
    val source: Source,
    val items: List<Manga>,
    val error: String?,
    val pagesLoaded: Int = 0,
    val pendingItems: List<Manga> = emptyList(),
    val hasMore: Boolean = true,
)

/**
 * Состояние интерфейса и все действия. Никакой магии: экраны читают Flow,
 * действия дергают репозиторий и источники в фоне.
 */
class AppViewModel(
    val repo: Repository = Repository(),
    private val autoImportLocal: Boolean = true,
    private val autoConnectServices: Boolean = autoImportLocal,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Swing)

    val screen = MutableStateFlow<Screen>(Screen.Home)
    val detail = MutableStateFlow<Manga?>(null)
    val chapters = MutableStateFlow<List<Chapter>>(emptyList())
    val chaptersError = MutableStateFlow<String?>(null)
    val busy = MutableStateFlow(false)
    val message = MutableStateFlow<String?>(null)

    private val catalogCoordinator = CatalogCoordinator(repo, scope, ::notify, ::go)
    val catalogBusy = catalogCoordinator.catalogBusy
    val catalog = catalogCoordinator.catalog
    val catalogError = catalogCoordinator.catalogError
    val catalogMode = catalogCoordinator.catalogMode
    val catalogQuery = catalogCoordinator.catalogQuery
    val catalogPage = catalogCoordinator.catalogPage
    val globalSearchResults = catalogCoordinator.globalSearchResults
    val globalSearchIssues = catalogCoordinator.globalSearchIssues
    val globalSearchBusy = catalogCoordinator.globalSearchBusy
    val globalSearchQuery = catalogCoordinator.globalSearchQuery
    val globalSearchSources = catalogCoordinator.globalSearchSources
    val globalSearchStats = catalogCoordinator.globalSearchStats
    val globalSearchPageNumber = catalogCoordinator.globalSearchPageNumber
    val globalBrowseMode = catalogCoordinator.globalBrowseMode

    private val sourceManagementCoordinator = SourceManagementCoordinator(repo, scope, ::notify)
    val suwayomiStatus = sourceManagementCoordinator.suwayomiStatus
    val suwayomiExtensions = sourceManagementCoordinator.suwayomiExtensions
    val customApiTestStatus = sourceManagementCoordinator.customApiTestStatus

    private val serviceDiagnostics = ServiceDiagnosticsCoordinator(
        repo = repo,
        scope = scope,
        suwayomiStatus = suwayomiStatus,
        suwayomiExtensions = suwayomiExtensions,
        mergeSources = sourceManagementCoordinator::mergeSuwayomiSources,
    )
    val network = serviceDiagnostics.network
    val aiStatus = serviceDiagnostics.aiStatus
    val aiModels = serviceDiagnostics.aiModels
    val comXStatus = serviceDiagnostics.comXStatus

    val reader = MutableStateFlow<ReaderState?>(null)
    val musicLabel = MutableStateFlow<String?>(null)
    val readerPosition = MutableStateFlow(0)

    val scoreEngine = ScoreEngine { label -> musicLabel.value = label }

    private val musicCoordinator = MusicCoordinator(
        repo = repo,
        scope = scope,
        scoreEngine = scoreEngine,
        reader = reader,
        readerPosition = readerPosition,
        lastSavedPage = { lastSavedPage },
        notify = ::notify,
    )
    val musicTracks = musicCoordinator.musicTracks
    val musicLibraryStatus = musicCoordinator.musicLibraryStatus

    private val readingAssistantCoordinator = ReadingAssistantCoordinator(repo, scope, reader)
    val assistant = readingAssistantCoordinator.assistant
    val assistantBusy = readingAssistantCoordinator.busy
    val assistantStatus = readingAssistantCoordinator.status
    /** Идёт проверка новых глав отслеживаемых тайтлов. */
    val trackingBusy = MutableStateFlow(false)
    val trackingStatus = MutableStateFlow<String?>(null)


    private var lastSavedPage = -1

    /**
     * Экран, с которого пользователь открыл карточку/чтение. Нужен, чтобы
     * «выйти из читалки» возвращало в поиск или каталог, а не всегда в детали
     * тайтла (и уж точно не в библиотеку).
     */
    private var readerReturnScreen: Screen? = null

    /**
     * Отдельные задачи: переключение главы и фоновый ИИ-анализ. Раньше оба
     * использовали общий [busy] и мешали друг другу — нельзя было перелистнуть
     * главу, пока модель думала над партитурой.
     */
    private var chapterSwitchJob: Job? = null
    private var chapterPrefetchJob: Job? = null
    private var prefetchedChapterId: String? = null
    private var prefetchedPayload: ChapterPayload? = null
    private var aiJob: Job? = null
    private var trackingJob: Job? = null
    private val activeOfflineDownloads = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    // ------------------------------------------------------------- навигация

    fun go(target: Screen) {
        if (target != Screen.Reader) leaveReaderState()
        screen.value = target
        if (target is Screen.Library) detail.value = null
    }

    /** Запоминает экран, на который нужно вернуться после закрытия читалки. */
    private fun rememberReaderOrigin() {
        val current = screen.value
        if (current != Screen.Reader && current !is Screen.MangaDetail) {
            readerReturnScreen = current
        }
    }

    /**
     * Сохраняет прогресс и гарантированно выключает звук, не меняя навигацию.
     * Используется и кнопкой «Назад», и боковым меню: уйти из читалки нельзя
     * так, чтобы музыка продолжала играть.
     */
    private fun leaveReaderState() {
        val state = reader.value
        if (state != null) {
            val page = readerPosition.value.coerceAtLeast(0)
            repo.saveReadingPosition(state.manga.id, state.chapter.id, page, state.payload.pageCount)
        }
        aiJob?.cancel()
        readingAssistantCoordinator.reset()
        chapterPrefetchJob?.cancel()
        prefetchedChapterId = null
        prefetchedPayload = null
        scoreEngine.stop()
        // stop() делает плавное затухание, а при выходе из читалки нужна
        // тишина сразу: иначе хвост трека слышен ещё несколько секунд.
        AudioEngine.hardStop()
        musicLabel.value = null
        reader.value = null
    }

    fun notify(text: String) {
        message.value = text
    }

    fun clearMessage() {
        message.value = null
    }

    fun close() {
        reader.value?.let { state ->
            val page = readerPosition.value.coerceAtLeast(0)
            repo.saveReadingPosition(state.manga.id, state.chapter.id, page, state.payload.pageCount)
        }
        aiJob?.cancel()
        readingAssistantCoordinator.close()
        catalogCoordinator.close()
        serviceDiagnostics.close()
        trackingJob?.cancel()
        chapterSwitchJob?.cancel()
        chapterPrefetchJob?.cancel()
        prefetchedChapterId = null
        prefetchedPayload = null
        scoreEngine.stop()
        AudioEngine.hardStop()
        scope.cancel()
    }

    // ------------------------------------------------------------- библиотека

    fun openManga(manga: Manga) {
        rememberReaderOrigin()
        if (reader.value != null) leaveReaderState()
        detail.value = manga
        chapters.value = emptyList()
        chaptersError.value = null
        screen.value = Screen.MangaDetail(manga.id)
        loadChapters(manga)
    }

    fun loadChapters(manga: Manga) {
        scope.launch {
            busy.value = true
            chaptersError.value = null
            try {
                val source = sourceById(manga.sourceId)
                val primary = source?.takeIf { !it.online || repo.settings.sourceEnabled(it.id) }
                val cached = repo.chaptersOf(manga.id)
                val enriched = withContext(Dispatchers.IO) {
                    runCatching { primary?.details(manga) }.getOrNull() ?: manga
                }.copy(id = manga.id, sourceId = manga.sourceId)
                if (repo.inLibrary(enriched.id)) repo.updateManga(enriched)
                val result = withContext(Dispatchers.IO) { fetchChaptersWithFallback(enriched, primary) }
                val fetched = result.first
                val list = if (repo.inLibrary(enriched.id) && fetched.isNotEmpty()) {
                    repo.addManga(enriched, fetched)
                    repo.chaptersOf(enriched.id)
                } else if (fetched.isNotEmpty()) fetched else cached
                chapters.value = list
                detail.value = repo.manga(enriched.id) ?: enriched
                if (list.isEmpty()) {
                    chaptersError.value = result.second ?: "Источники не вернули список глав. Возможно, у этого тайтла нет доступного перевода."
                } else if (result.second != null) {
                    chaptersError.value = result.second
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                chapters.value = repo.chaptersOf(manga.id)
                chaptersError.value = friendly(t)
                if (chapters.value.isEmpty()) notify("Главы не загрузились: ${friendly(t)}")
            } finally {
                busy.value = false
            }
        }
    }

    private suspend fun fetchChaptersWithFallback(
        manga: Manga,
        primary: Source?,
    ): Pair<List<Chapter>, String?> {
        val errors = ArrayList<String>()
        if (primary == null) {
            errors += "Основной источник «${manga.sourceId}» не подключён"
        } else {
            try {
                val primaryChapters = withTimeoutOrNull(12_000L) {
                    primary.chapters(manga).filter { it.id.isNotBlank() && it.url.isNotBlank() }
                }
                if (!primaryChapters.isNullOrEmpty()) {
                    return primaryChapters.map { it.copy(mangaId = manga.id, sourceId = it.sourceId ?: primary.id) } to null
                }
                errors += if (primaryChapters == null) "${primary.name}: превышено время ожидания" else "${primary.name}: список глав пуст"
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                errors += "${primary.name}: ${friendly(t)}"
            }
        }

        if (manga.kind != ContentKind.MANGA || manga.sourceId == "local") {
            return emptyList<Chapter>() to errors.joinToString("; ").takeIf { it.isNotBlank() }
        }

        val alternatives = Sources.all(
            repo.settings.customSources,
            repo.settings.suwayomiUrl,
            repo.settings.suwayomiSources,
            repo.settings.senkuroBearerToken,
        ).asSequence()
            .filter { it.online && it.id != primary?.id && repo.settings.sourceEnabled(it.id) }
            .filter { ContentKind.MANGA in it.kinds && (manga.format == MangaFormat.UNKNOWN || manga.format !in it.unsupportedFormats) }
            .sortedBy { fallbackSourcePriority(it) }
            .take(6)
            .toList()

        val searchTitles = (listOf(manga.title) + manga.alternateTitles)
            .map(String::trim)
            .filter(String::isNotBlank)
            .distinctBy { normalizeTitle(it) }
            .take(3)

        for (candidate in alternatives) {
            val found = try {
                withTimeoutOrNull(5_500L) {
                    val matches = LinkedHashMap<String, Manga>()
                    for (title in searchTitles) {
                        val page = if (manga.format != MangaFormat.UNKNOWN && candidate is FormatAwareSource) {
                            candidate.searchByFormat(title, 0, manga.format)
                        } else candidate.search(title, 0)
                        page.filter { equivalentTitle(manga, it) &&
                            (manga.format == MangaFormat.UNKNOWN || it.format == MangaFormat.UNKNOWN || it.format == manga.format) }
                            .forEach { matches.putIfAbsent(it.id, it) }
                        if (matches.isNotEmpty() && matches.size >= 3) break
                    }
                    if (matches.isEmpty()) return@withTimeoutOrNull emptyList<Chapter>()

                    for (match in matches.values.take(4)) {
                        val full = runCatching { candidate.details(match) }.getOrNull() ?: match
                        val chapterList = candidate.chapters(full)
                            .filter { it.id.isNotBlank() && it.url.isNotBlank() }
                        if (chapterList.isNotEmpty()) {
                            return@withTimeoutOrNull chapterList.map { chapter ->
                                chapter.copy(mangaId = manga.id, sourceId = candidate.id)
                            }
                        }
                    }
                    emptyList()
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                errors += "${candidate.name}: ${friendly(t)}"
                null
            }
            if (!found.isNullOrEmpty()) {
                return found.distinctBy { it.id } to "Главы получены из альтернативного источника «${candidate.name}», потому что ${primary?.name ?: "основной источник"} не отдал список."
            }
            if (found == null) errors += "${candidate.name}: превышено время ожидания"
            else errors += "${candidate.name}: совпадение найдено, но источник не вернул доступные главы"
        }

        return emptyList<Chapter>() to buildString {
            append("Главы не удалось получить ни из основного, ни из резервных источников.")
            if (errors.isNotEmpty()) append(" ").append(errors.distinct().joinToString("; "))
            append(" Проверь расширения Suwayomi или повтори загрузку глав.")
        }
    }

    private fun fallbackSourcePriority(source: Source): Int = when {
        source.id.startsWith("suwayomi:") && (source.name + " " + source.siteUrl).lowercase().replace(Regex("[^a-z0-9]"), "").contains("mangafire") -> 0
        source.id == "mangadex" -> 1
        source.id == "mangalib-direct" -> 2
        source.id == "remanga" -> 3
        source.id == "senkuro-direct" -> 4
        source.id.startsWith("suwayomi:") -> 5
        else -> 6
    }

    private fun equivalentTitle(first: Manga, second: Manga): Boolean {
        val firstNames = (listOf(first.title) + first.alternateTitles).filter { it.isNotBlank() }
        val secondNames = (listOf(second.title) + second.alternateTitles).filter { it.isNotBlank() }
        return firstNames.any { left -> secondNames.any { right -> equivalentTitleText(left, right) } }
    }

    private fun normalizeTitle(value: String): String = value.lowercase()
        .replace(Regex("[^\\p{L}\\p{N}]+"), "")
        .trim()

    private fun equivalentTitleText(first: String, second: String): Boolean {
        val a = normalizeTitle(first)
        val b = normalizeTitle(second)
        if (a.isBlank() || b.isBlank()) return false
        if (a == b) return true
        if (minOf(a.length, b.length) >= 8 && (a.startsWith(b) || b.startsWith(a))) return true
        val firstTokens = first.lowercase().split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length > 1 }.toSet()
        val secondTokens = second.lowercase().split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length > 1 }.toSet()
        if (firstTokens.isEmpty() || secondTokens.isEmpty()) return false
        val overlap = firstTokens.intersect(secondTokens).size.toDouble()
        return overlap / minOf(firstTokens.size, secondTokens.size) >= 0.8 &&
            minOf(firstTokens.size, secondTokens.size) >= 2
    }

    fun addToLibrary(manga: Manga) {
        scope.launch {
            busy.value = true
            try {
                val source = sourceById(manga.sourceId)
                val primary = source?.takeIf { !it.online || repo.settings.sourceEnabled(it.id) }
                val enriched = withContext(Dispatchers.IO) {
                    runCatching { primary?.details(manga) }.getOrNull() ?: manga
                }.copy(id = manga.id, sourceId = manga.sourceId)
                val result = withContext(Dispatchers.IO) { fetchChaptersWithFallback(enriched, primary) }
                val fetched = result.first
                chaptersError.value = result.second
                repo.addManga(enriched, fetched)
                detail.value = repo.manga(enriched.id) ?: enriched
                chapters.value = repo.chaptersOf(enriched.id)
                notify(if (fetched.isEmpty()) "«${enriched.title}» добавлено, но главы пока недоступны" else "«${enriched.title}» в библиотеке · глав: ${fetched.size}")
            } finally {
                busy.value = false
            }
        }
    }

    fun removeFromLibrary(manga: Manga) {
        repo.removeManga(manga.id)
        chapters.value = emptyList()
        notify("«${manga.title}» убрана из библиотеки")
    }

    /** Личный статус, как в Senkuro: «Читаю», «В планах», «Прочитано» и т. д. */
    fun setLibraryStatus(mangaId: String, status: LibraryStatus) {
        if (!repo.inLibrary(mangaId)) {
            detail.value?.takeIf { it.id == mangaId }?.let { addToLibrary(it.copy(libraryStatus = status)) }
            return
        }
        repo.setLibraryStatus(mangaId, status)
        val updated = repo.manga(mangaId)
        detail.value = updated ?: detail.value
        updated?.let { manga ->
            reader.value?.let { state ->
                if (state.manga.id == manga.id) reader.value = state.copy(manga = manga)
            }
        }
        notify("Статус «${status.label}» сохранён")
    }

    /** Меняет режим чтения текущего тайтла или значение по умолчанию. */
    fun setReadingMode(mode: ReadingMode, manga: Manga? = null) {
        val state = reader.value
        if (state != null) {
            val updated = state.manga.copy(readingMode = mode)
            reader.value = state.copy(manga = updated)
            detail.value = updated
            if (repo.inLibrary(updated.id)) repo.setReadingMode(updated.id, mode)
            else repo.applySettings(repo.settings.copy(readingMode = mode))
            return
        }
        val target = manga ?: detail.value
        if (target == null) {
            repo.applySettings(repo.settings.copy(readingMode = mode))
            return
        }
        val updated = target.copy(readingMode = mode)
        detail.value = updated
        if (repo.inLibrary(target.id)) repo.setReadingMode(target.id, mode)
    }

    /**
     * Добавляет всё, что лежит в локальной папке. Это же вызывается при первом
     * запуске, чтобы библиотека не была пустой, если папка уже заполнена.
     */
    fun importLocal() {
        scope.launch {
            busy.value = true
            var scanCompleted = false
            try {
                val source = Sources.local
                if (!Files.isDirectory(source.root) || !Files.isReadable(source.root)) {
                    throw SourceUnavailable("Локальная папка недоступна: ${source.root}")
                }
                val found = source.popular(0)
                var added = 0
                for (manga in found) {
                    if (repo.inLibrary(manga.id)) continue
                    val chapters = runCatching { source.chapters(manga) }.getOrNull().orEmpty()
                    repo.addManga(manga, chapters)
                    added += 1
                }
                scanCompleted = true
                notify(
                    when {
                        found.isEmpty() -> "Локальная папка пуста"
                        added == 0 -> "В локальной папке нет новых тайтлов"
                        else -> "Добавлено из папки: $added"
                    },
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                notify("Не удалось прочитать папку: ${t.message ?: t::class.simpleName}")
            } finally {
                busy.value = false
                if (scanCompleted && !repo.settings.autoScanDone) {
                    repo.applySettings(repo.settings.copy(autoScanDone = true))
                }
            }
        }
    }

    fun resume(manga: Manga) = startReading(manga)

    /**
     * Полный путь чтения из поиска: при необходимости догружает карточку и главы,
     * сохраняет произведение в библиотеку и открывает последнюю/первую главу.
     * Поэтому кнопка «Читать» не зависит от того, успел ли экран деталей получить главы.
     */
    fun startReading(manga: Manga) {
        rememberReaderOrigin()
        if (chapterSwitchJob?.isActive == true) {
            notify("Подожди, пока открывается предыдущая глава")
            return
        }
        chapterSwitchJob = scope.launch {
            // Пользователь мог нажать «Читать», пока список глав ещё догружается.
            // Дожидаемся текущей загрузки вместо тихого отказа.
            if (busy.value) withTimeoutOrNull(6000) { busy.first { !it } }
            if (busy.value) {
                notify("Подожди, пока завершится текущая загрузка")
                return@launch
            }
            busy.value = true
            try {
                val source = sourceById(manga.sourceId)
                val primary = source?.takeIf { !it.online || repo.settings.sourceEnabled(it.id) }
                var selectedManga = repo.manga(manga.id) ?: manga
                var available = repo.chaptersOf(manga.id).ifEmpty {
                    chapters.value.filter { it.mangaId == manga.id }
                }

                if (available.isEmpty()) {
                    selectedManga = withContext(Dispatchers.IO) {
                        runCatching { primary?.details(manga) }.getOrNull() ?: manga
                    }.copy(id = manga.id, sourceId = manga.sourceId)
                    val result = withContext(Dispatchers.IO) { fetchChaptersWithFallback(selectedManga, primary) }
                    available = result.first
                    chaptersError.value = result.second
                }

                if (available.isEmpty()) {
                    throw SourceUnavailable(chaptersError.value ?: "Источники не нашли доступные главы для этого произведения.")
                }

                available = available.map { chapter ->
                    chapter.copy(mangaId = selectedManga.id, sourceId = chapter.sourceId ?: primary?.id)
                }
                repo.addManga(selectedManga, available)
                selectedManga = repo.manga(selectedManga.id) ?: selectedManga
                val stored = repo.chaptersOf(selectedManga.id).ifEmpty { available }
                chapters.value = stored
                detail.value = selectedManga

                val saved = progressOf(repo.current, selectedManga.id).chapterId
                    ?.let { id -> stored.firstOrNull { it.id == id } }
                // Дочитанную главу «Продолжить» пропускает: иначе после
                // последней страницы пользователь снова попадал в неё же.
                val target = resumeTarget(stored, saved)
                    ?: throw SourceUnavailable("Не удалось выбрать главу для чтения")

                openChapterNow(selectedManga, target)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                notify("Не удалось открыть произведение: ${friendly(t)}")
            } finally {
                busy.value = false
            }
        }
    }

    // --------------------------------------------------------------- чтение

    fun downloadChapterOffline(manga: Manga, chapter: Chapter) {
        if (manga.sourceId == "local" || repo.isOffline(chapter.id)) {
            notify("Глава уже доступна офлайн")
            return
        }
        val chapterSourceId = chapter.sourceId ?: manga.sourceId
        val configuredSource = sourceById(chapterSourceId)
        if (configuredSource?.online == true && !repo.settings.sourceEnabled(configuredSource.id)) {
            notify("Источник выключен. Включи его в настройках для скачивания главы.")
            return
        }
        if (!activeOfflineDownloads.add(chapter.id)) {
            notify("Эта глава уже загружается")
            return
        }
        scope.launch {
            busy.value = true
            try {
                val source = sourceById(chapter.sourceId ?: manga.sourceId)
                    ?: throw SourceUnavailable("Источник главы не подключён")
                val downloaded = withContext(Dispatchers.IO) { source.load(chapter) }
                val localPayload = if (downloaded.kind == ContentKind.MANGA) {
                    val localImages = withContext(Dispatchers.IO) {
                        require(downloaded.images.isNotEmpty()) { "В главе нет страниц для сохранения" }
                        require(downloaded.images.size <= 10_000) { "В главе слишком много страниц для офлайн-загрузки" }
                        val context = currentCoroutineContext()
                        downloaded.images.mapIndexed { index, ref ->
                            context.ensureActive()
                            Media.persistOfflinePage(chapter.id, index, ref).toUri().toString()
                        }
                    }
                    downloaded.copy(images = localImages)
                } else downloaded
                repo.saveOfflinePayload(chapter.id, localPayload)
                if (!repo.isOffline(chapter.id)) error("Не удалось сохранить сведения об офлайн-главе")
                if (!repo.inLibrary(manga.id)) {
                    val known = chapters.value.filter { it.mangaId == manga.id }.ifEmpty { listOf(chapter) }
                    repo.addManga(manga, known)
                }
                notify("Глава «${chapter.name}» сохранена офлайн")
            } catch (t: Throwable) {
                Media.removeOfflineChapter(chapter.id)
                if (t is kotlinx.coroutines.CancellationException) throw t
                notify("Не удалось сохранить главу: ${friendly(t)}")
            } finally {
                activeOfflineDownloads.remove(chapter.id)
                busy.value = false
            }
        }
    }

    fun openChapter(manga: Manga, chapter: Chapter, startPage: Int? = null) {
        rememberReaderOrigin()
        chapterPrefetchJob?.cancel()
        if (chapterSwitchJob?.isActive == true) {
            notify("Подожди, пока открывается предыдущая глава")
            return
        }
        chapterSwitchJob = scope.launch {
            busy.value = true
            try {
                openChapterNow(manga, chapter, startPage)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                notify("Глава не открылась: ${friendly(t)}")
            } finally {
                busy.value = false
            }
        }
    }

    private suspend fun openChapterNow(manga: Manga, chapter: Chapter, requestedStartPage: Int? = null) {
        val readyPayload = if (prefetchedChapterId == chapter.id) prefetchedPayload else null
        if (readyPayload != null) {
            prefetchedChapterId = null
            prefetchedPayload = null
        }
        val storedOffline = if (readyPayload == null) repo.offlinePayload(chapter.id) else null
        val migratedOffline = storedOffline?.let { saved ->
            withContext(Dispatchers.IO) { Media.migrateLegacyOfflinePayload(chapter.id, saved) }
        }
        if (storedOffline != null && migratedOffline == null) {
            repo.removeOfflinePayload(chapter.id)
            notify("Старая офлайн-копия главы повреждена или удалена. Попробую загрузить её из источника.")
        } else if (storedOffline != null && migratedOffline != storedOffline) {
            repo.saveOfflinePayload(chapter.id, migratedOffline!!)
        }
        val payload = readyPayload ?: migratedOffline ?: run {
            val source = sourceById(chapter.sourceId ?: manga.sourceId)
                ?: throw SourceUnavailable("Источник главы «${chapter.sourceId ?: manga.sourceId}» не подключён и глава не скачана")
            if (source.online && !repo.settings.sourceEnabled(source.id)) {
                throw SourceUnavailable("Глава не сохранена офлайн. Включи источник и скачай её при подключении к интернету.")
            }
            withContext(Dispatchers.IO) { source.load(chapter) }
        }
        if (payload.isEmpty) throw SourceUnavailable("Источник вернул пустую главу: нет страниц или текста")

        if (!repo.inLibrary(manga.id)) {
            val known = chapters.value.filter { it.mangaId == manga.id }.ifEmpty { listOf(chapter) }
            repo.addManga(manga, known)
        }
        // Открыл главу — значит читаю. Пользователь может поменять статус в карточке.
        repo.manga(manga.id)?.let { stored ->
            if (stored.libraryStatus == LibraryStatus.NONE) {
                repo.setLibraryStatus(manga.id, LibraryStatus.READING)
            }
        }
        val existing = repo.scoreFor(chapter.id)
        val wantsAi = repo.settings.aiEnabled && when {
            existing == null || existing.segments.isEmpty() || !existing.analyzed -> true
            payload.kind == ContentKind.BOOK -> !existing.analysisEngine.startsWith("ollama-v2:") &&
                !existing.analysisEngine.startsWith("heuristic:ollama-unavailable")
            // Для манги повторяем только если модели ещё не было; после явной
            // ошибки «нет мультимодальной модели» не дёргаем Ollama при каждом
            // открытии — пользователь может запустить анализ вручную.
            else -> !existing.analysisEngine.startsWith("ollama-v2:") &&
                !existing.analysisEngine.startsWith("heuristic:vision-")
        }
        // Читалка открывается сразу с резервной партитурой. Локальная модель
        // может думать десятки секунд, и текст не должен её ждать.
        val score = musicCoordinator.withLocalMusic(
            existing?.takeIf { it.segments.isNotEmpty() }
                ?: ScoreComposer.analyzeChapter(chapter.id, payload, chapter.name, scoreHint(manga)),
        )
        repo.setScore(score)
        val startPosition = (requestedStartPage ?: chapter.lastPageRead)
            .coerceIn(0, (payload.pageCount - 1).coerceAtLeast(0))
        repo.saveReadingPosition(manga.id, chapter.id, startPosition, payload.pageCount, addHistoryEntry = true)

        val list = repo.chaptersOf(manga.id).ifEmpty { chapters.value.filter { it.mangaId == manga.id } }
        val actualChapter = repo.chapter(chapter.id) ?: chapter
        lastSavedPage = startPosition
        readerPosition.value = startPosition
        reader.value = ReaderState(manga, actualChapter, payload, score, list.ifEmpty { listOf(actualChapter) })
        screen.value = Screen.Reader
        scoreEngine.configure(score, repo.settings.musicEnabled, repo.settings.volume)
        if (repo.settings.musicEnabled) scoreEngine.onPosition(startPosition)
        prefetchNextChapter(manga, chapter, list.ifEmpty { listOf(chapter) })

        aiJob?.cancel()
        if (wantsAi) {
            aiJob = scope.launch {
                val analyzed = runCatching { analyzeScore(chapter, manga, payload) }.getOrNull() ?: return@launch
                val enriched = musicCoordinator.withLocalMusic(analyzed)
                repo.setScore(enriched)
                val current = reader.value
                if (current != null && current.chapter.id == chapter.id) {
                    reader.value = current.copy(score = enriched)
                    if (repo.settings.musicEnabled) {
                        scoreEngine.configure(enriched, true, repo.settings.volume)
                        scoreEngine.onPosition(readerPosition.value.coerceAtLeast(0))
                    }
                }
            }
        }
    }

    private fun scoreHint(manga: Manga): String = buildString {
        append(manga.title)
        if (manga.description?.isNotBlank() == true) append(". ").append(manga.description)
        if (manga.genres.isNotEmpty()) append(". Жанры: ").append(manga.genres.joinToString(", "))
    }

    private suspend fun analyzeScore(chapter: Chapter, manga: Manga, payload: ChapterPayload): ChapterScore {
        val hint = scoreHint(manga)
        if (!repo.settings.aiEnabled) {
            aiStatus.value = "ИИ выключен — используется резервный анализ"
            return ScoreComposer.analyzeChapter(chapter.id, payload, chapter.name, hint)
        }
        aiStatus.value = if (payload.kind == ContentKind.MANGA) {
            "Локальный ИИ анализирует изображения страниц…"
        } else {
            "Локальный ИИ анализирует текст главы…"
        }
        val score = ScoreComposer.analyzeChapterWithLocalAi(
            chapter.id,
            payload,
            chapter.name,
            hint,
            repo.settings.aiEndpoint,
            repo.settings.aiModel,
        )
        aiStatus.value = when {
            score.analysisEngine.startsWith("ollama-v2:") ->
                "Глава проанализирована: " +
                    (LocalAiMoodAnalyzer.lastUsedModel ?: repo.settings.aiModel.ifBlank { "локальная модель" })
            payload.kind == ContentKind.MANGA ->
                "Резервный анализ: " +
                    (LocalAiMoodAnalyzer.lastError ?: "не удалось проанализировать изображения страниц")
            else -> "Ollama недоступна — использован резервный анализ текста" +
                (LocalAiMoodAnalyzer.lastError?.let { ". Причина: $it" } ?: "")
        }
        return score
    }

    /** Повторный анализ текста текущей главы через локальную модель. */
    fun reanalyzeScore() {
        val state = reader.value ?: return
        aiJob?.cancel()
        aiJob = scope.launch {
            try {
                val score = musicCoordinator.withLocalMusic(analyzeScore(state.chapter, state.manga, state.payload))
                repo.setScore(score)
                val current = reader.value
                if (current != null && current.chapter.id == state.chapter.id) {
                    reader.value = current.copy(score = score)
                    if (repo.settings.musicEnabled) {
                        scoreEngine.configure(score, true, repo.settings.volume)
                        scoreEngine.onPosition(readerPosition.value.coerceAtLeast(0))
                    }
                }
                notify(if (score.analysisEngine.startsWith("ollama-v2:")) "Партитура обновлена локальным ИИ" else "Партитура обновлена резервным анализатором")
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                notify("Не удалось проанализировать главу: ${friendly(t)}")
            }
        }
    }

    private fun prefetchNextChapter(manga: Manga, current: Chapter, chapterList: List<Chapter>) {
        chapterPrefetchJob?.cancel()
        prefetchedChapterId = null
        prefetchedPayload = null
        val index = chapterList.indexOfFirst { it.id == current.id }
        val next = chapterList.getOrNull(index + 1) ?: return
        if (repo.offlinePayload(next.id) != null) return
        val source = sourceById(next.sourceId ?: manga.sourceId) ?: return
        if (source.online && !repo.settings.sourceEnabled(source.id)) return

        chapterPrefetchJob = scope.launch {
            delay(350)
            val loaded = runCatching {
                withContext(Dispatchers.IO) { source.load(next) }
            }.getOrNull() ?: return@launch
            if (loaded.isEmpty) return@launch
            if (reader.value?.chapter?.id == current.id) {
                prefetchedChapterId = next.id
                prefetchedPayload = loaded
            }
        }
    }

    fun openBookmark(manga: Manga, chapter: Chapter) {
        openChapter(manga, chapter, chapter.bookmarkPage ?: chapter.lastPageRead)
    }

    fun toggleCurrentBookmark() {
        val state = reader.value ?: return
        val bookmarked = !state.chapter.bookmark
        val bookmarkPage = readerPosition.value.coerceAtLeast(0)
        // Smart Bookmark: описание строится локально по текущему фрагменту,
        // поэтому закладку можно узнать в списке, не открывая главу.
        val note = if (bookmarked) {
            ReadingIntelligence.bookmarkNote(state.chapter, bookmarkPage, state.payload)
        } else null
        repo.setBookmark(state.chapter.id, bookmarked, bookmarkPage, note)
        val updatedChapter = state.chapter.copy(
            bookmark = bookmarked,
            bookmarkPage = if (bookmarked) bookmarkPage else null,
            bookmarkNote = if (bookmarked) note else null,
        )
        val updatedChapters = state.chapters.map { if (it.id == updatedChapter.id) updatedChapter else it }
        reader.value = state.copy(chapter = updatedChapter, chapters = updatedChapters)
        chapters.value = repo.chaptersOf(state.manga.id).ifEmpty { updatedChapters }
        notify(if (bookmarked) "Глава добавлена в закладки" else "Закладка удалена")
    }

    // ------------------------------------------------------- единая библиотека

    /** Текущая группировка библиотеки по произведениям, а не по источникам. */
    fun libraryIndex(): CrossSourceIndex = groupLibrary(
        mangas = repo.mangas(),
        chapters = repo.current.chapters,
        history = repo.current.history,
        enabled = repo.settings.crossSourceLibrary,
    )

    /** Находит запись в библиотеке, которая обозначает то же произведение. */
    fun libraryMatchFor(candidate: Manga): Manga? = repo.mangas().firstOrNull { existing ->
        existing.id == candidate.id ||
            existing.links.any { it.mangaId == candidate.id } ||
            mangasEquivalent(existing, candidate)
    }

    /**
     * Привязывает результат поиска к уже существующей карточке. Если записи
     * ещё нет в библиотеке, сначала добавляет её с главами, чтобы связанный
     * источник был полноценным, а не пустой ссылкой.
     */
    fun linkSource(candidate: Manga) {
        scope.launch {
            busy.value = true
            try {
                val match = libraryMatchFor(candidate)
                if (match == null) {
                    notify("Сначала добавь «${candidate.title}» в библиотеку")
                    return@launch
                }
                if (!repo.inLibrary(candidate.id) || repo.chaptersOf(candidate.id).isEmpty()) {
                    val source = sourceById(candidate.sourceId)
                    val primary = source?.takeIf { !it.online || repo.settings.sourceEnabled(it.id) }
                    val enriched = withContext(Dispatchers.IO) {
                        runCatching { primary?.details(candidate) }.getOrNull() ?: candidate
                    }.copy(id = candidate.id, sourceId = candidate.sourceId)
                    val result = withContext(Dispatchers.IO) { fetchChaptersWithFallback(enriched, primary) }
                    repo.addManga(enriched, result.first)
                }
                repo.linkManga(match.id, candidate)
                val refreshed = repo.manga(match.id) ?: match
                detail.value = repo.manga(detail.value?.id ?: match.id) ?: detail.value
                if (detail.value?.id == match.id) chapters.value = repo.chaptersOf(match.id)
                notify("Источник «${sourceName(candidate.sourceId)}» связан с «${refreshed.title}»")
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                notify("Не удалось связать источник: ${friendly(t)}")
            } finally {
                busy.value = false
            }
        }
    }

    fun unlinkSource(manga: Manga, linkedId: String) {
        repo.unlinkManga(manga.id, linkedId)
        detail.value = repo.manga(detail.value?.id ?: manga.id) ?: detail.value
        notify("Связь источника удалена")
    }

    // ------------------------------------------------------ помощник читателя

    fun openAssistant() = readingAssistantCoordinator.openAssistant()
    fun closeAssistant() = readingAssistantCoordinator.closeAssistant()
    fun analyzeReading() = readingAssistantCoordinator.analyzeReading()

    // --------------------------------------------------------------- музыка

    fun setMusicEnabled(enabled: Boolean) = musicCoordinator.setMusicEnabled(enabled)
    fun setVolume(volume: Float) = musicCoordinator.setVolume(volume)
    fun previewVolume(volume: Float) = musicCoordinator.previewVolume(volume)
    fun setMusicCrossfadeMs(value: Int) = musicCoordinator.setMusicCrossfadeMs(value)
    fun saveScore(score: ChapterScore) = musicCoordinator.saveScore(score)
    fun previewMood(mood: Mood) = musicCoordinator.previewMood(mood)
    fun stopPreview() = musicCoordinator.stopPreview()
    fun pickMusicLibraryFolder() = musicCoordinator.pickMusicLibraryFolder()
    fun rescanMusicLibrary(silent: Boolean = false) = musicCoordinator.rescanMusicLibrary(silent)
    fun clearMusicLibrary() = musicCoordinator.clearMusicLibrary()
    fun setUseLocalMusic(enabled: Boolean) = musicCoordinator.setUseLocalMusic(enabled)
    fun previewTrack(track: MusicTrack) = musicCoordinator.previewTrack(track)

    // ------------------------------------------------------ новые главы

    /** Включает или выключает слежение за новыми главами. */
    fun setTracked(manga: Manga, tracked: Boolean) {
        if (!repo.inLibrary(manga.id)) {
            notify("Сначала добавь тайтл в библиотеку")
            return
        }
        repo.setTracked(manga.id, tracked)
        detail.value = repo.manga(manga.id) ?: detail.value
        notify(if (tracked) "Слежу за новыми главами «${manga.title}»" else "Слежение за «${manga.title}» выключено")
    }

    fun toggleTracked(manga: Manga) = setTracked(manga, !manga.tracked)

    fun openNewChapters() {
        detail.value = null
        screen.value = Screen.NewChapters
    }

    /** Главы, появившиеся после предыдущей проверки. */
    fun newChapterItems(): List<NewChapterItem> {
        val chapters = repo.current.chapters.associateBy { it.id }
        return repo.mangas()
            .flatMap { manga ->
                manga.newChapterIds.mapNotNull { id ->
                    chapters[id]?.takeIf { it.mangaId == manga.id }?.let { NewChapterItem(manga, it) }
                }
            }
            .sortedByDescending { it.chapter.discoveredAt }
    }

    fun newChaptersCount(): Int = repo.mangas().sumOf { it.newChapterIds.size }

    fun markNewChaptersSeen(mangaId: String) {
        repo.clearNewChapters(mangaId)
        detail.value = detail.value?.let { if (it.id == mangaId) repo.manga(mangaId) ?: it else it }
    }

    fun markAllNewChaptersSeen() {
        repo.mangas().filter { it.newChapterIds.isNotEmpty() }.forEach { repo.clearNewChapters(it.id) }
        notify("Новинки отмечены просмотренными")
    }

    /**
     * Проверяет отслеживаемые тайтлы последовательно, с паузой между
     * источниками: сайты не должны получать залп запросов.
     *
     * [force] = false используется фоновым циклом и уважает
     * [Settings.trackingIntervalHours]; кнопка «Проверить сейчас» передаёт true.
     */
    fun refreshTracked(force: Boolean = true) {
        if (trackingJob?.isActive == true) return
        if (!repo.settings.trackingEnabled) {
            notify("Отслеживание выключено в настройках")
            return
        }
        trackingJob = scope.launch {
            trackingBusy.value = true
            trackingStatus.value = "Проверяю новые главы…"
            var checked = 0
            var found = 0
            try {
                val intervalMs = repo.settings.trackingIntervalHours.coerceAtLeast(1) * 3_600_000L
                val now = System.currentTimeMillis()
                val targets = repo.mangas().filter { it.tracked }
                for ((index, manga) in targets.withIndex()) {
                    if (!force && manga.lastCheckedAt > 0 && now - manga.lastCheckedAt < intervalMs) continue
                    val fresh = runCatching { refreshOneTracked(manga) }.getOrElse { 0 }
                    checked += 1
                    found += fresh
                    if (index < targets.lastIndex) delay(1200)
                }
                trackingStatus.value = when {
                    checked == 0 -> "Нет тайтлов, которые пора проверить"
                    found == 0 -> "Проверено: $checked, новых глав нет"
                    else -> "Проверено: $checked, новых глав: $found"
                }
                if (found > 0) {
                    notify("Новые главы: $found")
                    if (repo.settings.trackingNotify) {
                        Notifier.show("Akkord: новые главы", "Найдено новых глав: $found")
                    }
                } else if (force) {
                    notify(trackingStatus.value ?: "Проверка завершена")
                }
            } finally {
                trackingBusy.value = false
            }
        }
    }

    /** Проверка одного тайтла. Возвращает число новых глав. */
    private suspend fun refreshOneTracked(manga: Manga): Int {
        val source = sourceById(manga.sourceId)
        if (source == null || (source.online && !repo.settings.sourceEnabled(source.id))) {
            repo.markChecked(manga.id)
            return 0
        }
        val result = withContext(Dispatchers.IO) { fetchChaptersWithFallback(manga, source) }
        val fetched = result.first
        if (fetched.isEmpty()) {
            repo.markChecked(manga.id)
            return 0
        }
        val oldIds = repo.chaptersOf(manga.id).mapTo(HashSet()) { it.id }
        val fresh = fetched.count { it.id !in oldIds }
        repo.addManga(manga, fetched)
        repo.markChecked(manga.id)
        if (detail.value?.id == manga.id) {
            detail.value = repo.manga(manga.id) ?: detail.value
            if (screen.value is Screen.MangaDetail) chapters.value = repo.chaptersOf(manga.id)
        }
        return fresh
    }

    /** Переключает отметку «прочитано» у текущей главы в читалке. */
    fun toggleCurrentRead() {
        val state = reader.value ?: return
        setChapterRead(state.chapter, !state.chapter.read)
    }

    /** Переключает отметку «прочитано» у главы из списка на карточке тайтла. */
    fun toggleChapterRead(chapter: Chapter) {
        setChapterRead(chapter, !chapter.read)
    }

    private fun setChapterRead(chapter: Chapter, read: Boolean) {
        repo.markRead(chapter.id, read)
        val updatedChapter = chapter.copy(read = read)
        val updatedChapters = repo.chaptersOf(chapter.mangaId)
            .ifEmpty { chapters.value.map { if (it.id == updatedChapter.id) updatedChapter else it } }
        chapters.value = updatedChapters
        reader.value = reader.value?.let { state ->
            if (state.chapter.id != updatedChapter.id) state
            else state.copy(
                chapter = updatedChapter,
                chapters = state.chapters.map { if (it.id == updatedChapter.id) updatedChapter else it },
            )
        }
        notify(if (read) "Глава отмечена прочитанной" else "Отметка «прочитано» снята")
    }

    fun adjustReaderFontSize(delta: Float) {
        val size = (repo.settings.readerFontSize + delta).coerceIn(12f, 34f)
        repo.applySettings(repo.settings.copy(readerFontSize = size))
    }

    fun onPosition(index: Int) {
        val state = reader.value ?: return
        readerPosition.value = index.coerceAtLeast(0)
        scoreEngine.onPosition(index)
        if (index - lastSavedPage >= 5 || index < lastSavedPage) {
            lastSavedPage = index
            repo.saveReadingPosition(state.manga.id, state.chapter.id, index, state.payload.pageCount)
        }
    }

    fun closeReader() {
        val state = reader.value
        leaveReaderState()
        if (state == null) return
        detail.value = repo.manga(state.manga.id) ?: state.manga
        chapters.value = repo.chaptersOf(state.manga.id).ifEmpty { state.chapters }
        val target = readerReturnScreen
        screen.value = if (target != null && target != Screen.Reader && target !is Screen.MangaDetail) {
            target
        } else {
            Screen.MangaDetail(state.manga.id)
        }
    }

    fun stepChapter(delta: Int) {
        val state = reader.value ?: return
        if (delta == 0) return
        // Если предыдущая глава ещё открывается, не теряем нажатие: ждём
        // завершения и переходим дальше. Раньше пользователь видел «Подожди…»,
        // а на быстром компьютере это была просто гонка.
        val active = chapterSwitchJob
        if (active?.isActive == true) {
            scope.launch {
                active.join()
                stepChapter(delta)
            }
            return
        }
        // Берём актуальный порядок из репозитория: список в reader мог устареть
        // после обновления глав или смены режима сортировки.
        val list = repo.chaptersOf(state.manga.id).ifEmpty { state.chapters }
        val index = list.indexOfFirst { it.id == state.chapter.id }
        if (index < 0) {
            notify("Не удалось определить текущую главу в списке")
            return
        }
        val next = list.getOrNull(index + delta) ?: run {
            notify(if (delta > 0) "Это последняя глава" else "Это первая глава")
            return
        }
        repo.saveReadingPosition(
            state.manga.id,
            state.chapter.id,
            readerPosition.value.coerceAtLeast(0),
            state.payload.pageCount,
        )
        // Переход вперёд означает, что текущая глава прочитана: даже если
        // пользователь полистал её не до конца, он уже ушёл дальше. Раньше
        // глава оставалась «непрочитанной» и путала счётчики и «Продолжить».
        if (delta > 0 && !state.chapter.read) {
            repo.markRead(state.chapter.id, true)
            val marked = state.chapter.copy(read = true)
            reader.value = state.copy(
                chapter = marked,
                chapters = state.chapters.map { if (it.id == marked.id) marked else it },
            )
        }
        openChapter(state.manga, next)
    }

    // -------------------------------------------------------------- каталог

    fun openCatalog(source: Source, mode: CatalogMode = CatalogMode.POPULAR) =
        catalogCoordinator.openCatalog(source, mode)

    fun loadCatalog(source: Source, mode: CatalogMode, query: String, page: Int = 0) =
        catalogCoordinator.loadCatalog(source, mode, query, page)

    fun openGlobalSearch() = catalogCoordinator.openGlobalSearch()

    fun searchEverywhere(
        query: String,
        kindFilter: ContentKind? = null,
        formatFilter: MangaFormat? = null,
        append: Boolean = false,
    ) = catalogCoordinator.searchEverywhere(query, kindFilter, formatFilter, append)

    fun clearGlobalSearch() = catalogCoordinator.clearGlobalSearch()

    fun browseEverywhere(
        kindFilter: ContentKind? = null,
        formatFilter: MangaFormat? = null,
        append: Boolean = false,
    ) = catalogCoordinator.browseEverywhere(kindFilter, formatFilter, append)

    internal suspend fun fetchSourcePages(
        source: Source,
        query: String?,
        firstPage: Int,
        kindFilter: ContentKind?,
        formatFilter: MangaFormat?,
        pendingItems: List<Manga> = emptyList(),
        allowFetch: Boolean = true,
        maxResults: Int = 100,
        maxPages: Int = 4,
    ): SearchOutcome = catalogCoordinator.fetchSourcePages(
        source, query, firstPage, kindFilter, formatFilter, pendingItems, allowFetch, maxResults, maxPages,
    )

    fun sourceName(sourceId: String): String = catalogCoordinator.sourceName(sourceId)

    fun chapterSourceLabel(chapter: Chapter, manga: Manga): String? =
        catalogCoordinator.chapterSourceLabel(chapter, manga)

    fun saveCustomSource(config: CustomApiConfig) = sourceManagementCoordinator.saveCustomSource(config)

    fun deleteCustomSource(id: String) = sourceManagementCoordinator.deleteCustomSource(id)

    fun setCustomSourceEnabled(id: String, enabled: Boolean) =
        sourceManagementCoordinator.setCustomSourceEnabled(id, enabled)

    fun testCustomApi(config: CustomApiConfig) = sourceManagementCoordinator.testCustomApi(config)

    // -------------------------------------------------------- Mihon extensions

    fun checkSuwayomi(retryOnFailure: Boolean = false) =
        serviceDiagnostics.checkSuwayomi(retryOnFailure)

    fun checkComX(retryOnFailure: Boolean = false) =
        serviceDiagnostics.checkComX(retryOnFailure)

    fun addKeiyoushiRepository() = sourceManagementCoordinator.addKeiyoushiRepository()

    fun refreshSuwayomiSources() = sourceManagementCoordinator.refreshSuwayomiSources()

    fun setSuwayomiExtension(pkgName: String, action: String) =
        sourceManagementCoordinator.setSuwayomiExtension(pkgName, action)

    fun setSuwayomiSourceEnabled(id: String, enabled: Boolean) =
        sourceManagementCoordinator.setSuwayomiSourceEnabled(id, enabled)

    fun openSuwayomiManager() {
        openSite(repo.settings.suwayomiUrl, "Менеджер расширений Suwayomi")
    }

    // --------------------------------------------------------------- Spotify

    fun openSpotifySearch(moodTitle: String? = musicLabel.value) {
        val moodQuery = when (moodTitle?.lowercase()) {
            "спокойствие", "calm" -> "peaceful ambient piano instrumental"
            "рассвет", "dawn" -> "hopeful cinematic orchestral instrumental"
            "тайна", "mystery" -> "mysterious dark ambient soundtrack instrumental"
            "напряжение", "tension" -> "suspense tension cinematic instrumental"
            "погоня", "chase" -> "fast action orchestral soundtrack instrumental"
            "печаль", "sorrow" -> "sad emotional piano soundtrack instrumental"
            else -> "fantasy reading soundtrack instrumental"
        }
        val title = reader.value?.manga?.title.orEmpty()
        val query = if (title.isBlank()) moodQuery else "$moodQuery $title"
        val encoded = java.net.URLEncoder.encode(query, Charsets.UTF_8)
        openSite("https://open.spotify.com/search/$encoded", "Поиск музыки в Spotify")
    }

    // ------------------------------------------------------------- интернет

    /** Открывает сайт источника/тайтла в системном браузере. */
    fun openSite(url: String?, title: String = "Сайт источника") {
        if (url.isNullOrBlank()) {
            notify("У этого источника нет сайта")
            return
        }
        runCatching {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI(url))
            } else {
                error("системный браузер недоступен")
            }
        }.onSuccess {
            notify("Открыл $title в браузере")
        }.onFailure {
            notify("Не удалось открыть сайт: ${it.message}")
        }
    }

    fun openSourceSite(source: Source) = openSite(source.siteUrl, source.name)

    fun openMangaSite(manga: Manga) {
        val source = sourceById(manga.sourceId)
        openSite(source?.mangaUrl(manga) ?: source?.siteUrl, manga.title)
    }

    /** Повторно проверяет все локальные службы, которые включены в настройках. */
    fun checkAllServices() = serviceDiagnostics.checkAllServices()

    fun checkNetwork() = serviceDiagnostics.checkNetwork()

    fun checkAi(retryOnFailure: Boolean = false) = serviceDiagnostics.checkAi(retryOnFailure)

    private fun sourceById(id: String): Source? = Sources.byId(
        id,
        repo.settings.customSources,
        repo.settings.suwayomiUrl,
        repo.settings.suwayomiSources,
        repo.settings.senkuroBearerToken,
    )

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

    // ------------------------------------------------------------- настройки

    fun setSettings(value: Settings) {
        repo.applySettings(value)
    }

    fun pickLibraryFolder() {
        val chooser = JFileChooser(File(repo.settings.libraryRoot.ifBlank { Media.root.toString() }))
        chooser.fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
        chooser.dialogTitle = "Папка локальной библиотеки"
        if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
            val dir = chooser.selectedFile.absolutePath
            repo.applySettings(repo.settings.copy(libraryRoot = dir))
            notify("Локальная библиотека: $dir")
            loadCatalog(Sources.local, CatalogMode.POPULAR, "")
        }
    }

    fun openLibraryFolder() {
        runCatching {
            val dir = Sources.local.ensureRoot()
            Desktop.getDesktop().open(dir.toFile())
        }.onFailure { notify("Не удалось открыть папку: ${it.message}") }
    }

    fun exportBackup() {
        val chooser = JFileChooser()
        chooser.selectedFile = File("akkord-backup.json")
        chooser.dialogTitle = "Сохранить бэкап"
        if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) {
            runCatching { repo.exportBackupTo(chooser.selectedFile.toPath()) }
                .onSuccess { notify("Бэкап сохранён: ${chooser.selectedFile.name}") }
                .onFailure { notify("Не сохранилось: ${it.message}") }
        }
    }

    fun importBackup() {
        val chooser = JFileChooser()
        chooser.dialogTitle = "Открыть бэкап (Akkord или Mihon JSON)"
        if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
            runCatching { repo.importBackupFile(chooser.selectedFile.toPath()) }
                .onSuccess { notify(it) }
                .onFailure { notify("Импорт не удался: ${it.message}") }
        }
    }

    init {
        scoreEngine.setCrossfadeMs(repo.settings.musicCrossfadeMs)
        scope.launch {
            repo.storageWarning.collect { warning ->
                if (!warning.isNullOrBlank()) {
                    notify(warning)
                    repo.acknowledgeStorageWarning()
                }
            }
        }

        // Первый запуск: подхватываем уже готовую локальную папку (один раз).
        if (autoImportLocal && repo.mangas().isEmpty() && !repo.settings.autoScanDone) {
            importLocal()
        }
        if (autoConnectServices) {
            // По умолчанию создаём папку .akkord/music: туда можно положить mp3/wav/ogg/aiff.
            // Уже выбранную пользователем папку никогда не заменяем.
            if (repo.settings.musicLibraryRoot.isBlank()) {
                val defaultMusicRoot = Media.root.resolve("music")
                runCatching { Files.createDirectories(defaultMusicRoot) }
                repo.applySettings(repo.settings.copy(musicLibraryRoot = defaultMusicRoot.toString()))
            }

            // Сервисы иногда стартуют одновременно с Akkord. Повторная проверка
            // закрывает короткую гонку запуска, не блокируя окно приложения.
            // Проверяем Ollama даже при выключенном использовании ИИ: статус и
            // список моделей будут готовы сразу после включения настройки.
            checkAi(retryOnFailure = true)
            if (repo.settings.onlineEnabled && repo.settings.suwayomiEnabled) {
                checkSuwayomi(retryOnFailure = true)
            }
            if (repo.settings.onlineEnabled && repo.settings.useComX) {
                checkComX(retryOnFailure = true)
            }
            rescanMusicLibrary(silent = true)

            // Фоновая проверка новых глав. Не запускается в тестах
            // (autoImportLocal=false), чтобы не ходить в сеть.
            if (repo.settings.trackingEnabled) {
                scope.launch {
                    delay(25_000)
                    while (true) {
                        if (repo.mangas().any { it.tracked }) refreshTracked(force = false)
                        val hours = repo.settings.trackingIntervalHours.coerceAtLeast(1)
                        delay(hours * 3_600_000L)
                    }
                }
            }
        }
    }
}
