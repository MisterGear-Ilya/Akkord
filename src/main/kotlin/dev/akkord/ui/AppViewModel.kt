package dev.akkord.ui

import dev.akkord.audio.AiRuntime
import dev.akkord.audio.ChapterScore
import dev.akkord.audio.CodeNarrator
import dev.akkord.audio.LocalAiMoodAnalyzer
import dev.akkord.audio.Mood
import dev.akkord.audio.MusicTrack
import dev.akkord.audio.ScoreEngine
import dev.akkord.audio.ScoreServerClient
import dev.akkord.auth.Account
import dev.akkord.auth.AccountClient
import dev.akkord.auth.Privilege
import dev.akkord.core.Chapter
import dev.akkord.core.ChapterPayload
import dev.akkord.core.ContentKind
import dev.akkord.core.LibraryStatus
import dev.akkord.core.Manga
import dev.akkord.core.MangaFormat
import dev.akkord.core.ReadingMode
import dev.akkord.data.AiBackend
import dev.akkord.data.CrossSourceIndex
import dev.akkord.data.Media
import dev.akkord.data.MobileServer
import dev.akkord.data.Repository
import dev.akkord.data.Settings
import dev.akkord.data.sourceEnabled
import dev.akkord.data.sources.Source
import dev.akkord.data.web.LinkPreview
import dev.akkord.data.web.WebImporter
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
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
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
    data object AdminAiLab : Screen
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
    private var chapterLoadJob: Job? = null
    private var chapterLoadGeneration = 0L

    val screen = MutableStateFlow<Screen>(Screen.Home)
    val detail = MutableStateFlow<Manga?>(null)
    val chapters = MutableStateFlow<List<Chapter>>(emptyList())
    val chaptersError = MutableStateFlow<String?>(null)
    val busy = MutableStateFlow(false)
    val message = MutableStateFlow<String?>(null)
    val mobileServerStatus = MutableStateFlow("Сервер для телефона выключен")
    private var mobileServer: MobileServer? = null
    private var mobileServerPort = -1
    private var mobileServerStatusJob: Job? = null
    val pendingTitleReading = MutableStateFlow<PendingTitleReadingRequest?>(null)
    val accountDialogOpen = MutableStateFlow(false)
    val accountBusy = MutableStateFlow(false)
    val accountError = MutableStateFlow<String?>(null)
    val scoreServerStatus = MutableStateFlow<String?>(null)
    val opencodeStatus = MutableStateFlow<String?>(null)
    val opencodeCliStatus = MutableStateFlow<String?>(null)
    val linkPreview = MutableStateFlow<LinkPreview?>(null)
    val linkImportBusy = MutableStateFlow(false)
    val linkImportError = MutableStateFlow<String?>(null)
    val mangaTextBusy = MutableStateFlow(false)
    val mangaTextProgress = MutableStateFlow(0 to 0)
    val mangaTextError = MutableStateFlow<String?>(null)
    val mangaTextPreview = MutableStateFlow<MangaTextExport?>(null)
    private var narrationJob: Job? = null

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
    private val sourceHealthCoordinator = SourceHealthCoordinator(repo, scope)
    val suwayomiStatus = sourceManagementCoordinator.suwayomiStatus
    val suwayomiExtensions = sourceManagementCoordinator.suwayomiExtensions
    val customApiTestStatus = sourceManagementCoordinator.customApiTestStatus
    val sourceHealth = sourceHealthCoordinator.health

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
    val remangaStatus = serviceDiagnostics.remangaStatus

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
    val audioPlaybackState = musicCoordinator.audioPlaybackState

    private val readingAssistantCoordinator = ReadingAssistantCoordinator(repo, scope, reader, readerPosition)
    val assistant = readingAssistantCoordinator.assistant
    val assistantBusy = readingAssistantCoordinator.busy
    val assistantStatus = readingAssistantCoordinator.status
    val assistantAnswer = readingAssistantCoordinator.answer
    val assistantQuestionBusy = readingAssistantCoordinator.questionBusy
    /** Состояние проверки новых глав отслеживаемых произведений. */
    val trackingBusy = MutableStateFlow(false)
    val trackingStatus = MutableStateFlow<String?>(null)

    /** Отдельный админ-инструмент: проверка ИИ на превращении манхвы в книгу. */
    internal val adminAi = AdminAiCoordinator(repo, scope, ::notify)

    private var lastSavedPage = -1

    private val readerCoordinator = ReaderCoordinator(
        repo = repo,
        scope = scope,
        screen = screen,
        detail = detail,
        chapters = chapters,
        chaptersError = chaptersError,
        legacyBusy = busy,
        reader = reader,
        readerPosition = readerPosition,
        musicLabel = musicLabel,
        scoreEngine = scoreEngine,
        sourceById = ::sourceById,
        fetchChaptersWithFallback = ::fetchChaptersWithFallback,
        aiStatus = aiStatus,
        withLocalMusic = musicCoordinator::withLocalMusic,
        assistantReset = readingAssistantCoordinator::reset,
        notify = ::notify,
        friendly = ::friendly,
        lastSavedPage = { lastSavedPage },
        updateLastSavedPage = { lastSavedPage = it },
    )

    val readerBusy = readerCoordinator.busy

    private val libraryTrackingCoordinator = LibraryTrackingCoordinator(
        repo = repo,
        scope = scope,
        detail = detail,
        reader = reader,
        chapters = chapters,
        chaptersError = chaptersError,
        screen = screen,
        trackingBusy = trackingBusy,
        trackingStatus = trackingStatus,
        sourceById = ::sourceById,
        fetchChaptersWithFallback = ::fetchChaptersWithFallback,
        sourceName = ::sourceName,
        notify = ::notify,
    )
    val libraryBusy = libraryTrackingCoordinator.busy

    // ------------------------------------------------------------- навигация

    fun go(target: Screen) {
        if (target !is Screen.MangaDetail) cancelChapterLoad()
        if (target != Screen.Reader) {
            stopReaderNarration()
            readerCoordinator.leave()
        }
        screen.value = target
        if (target is Screen.Library) detail.value = null
    }

    fun notify(text: String) {
        message.value = text
    }

    fun openAccountDialog() {
        accountError.value = null
        accountDialogOpen.value = true
    }

    fun closeAccountDialog() {
        accountDialogOpen.value = false
        accountBusy.value = false
        accountError.value = null
    }

    /** Вход в Akkord ID: сервер из настроек или локальный демо-режим. */
    fun loginAccount(email: String, password: String) {
        if (accountBusy.value) return
        accountBusy.value = true
        accountError.value = null
        scope.launch {
            runCatching {
                AccountClient.login(repo.settings.accountServerUrl, email, password)
            }.onSuccess { account ->
                repo.setAccount(account)
                notify("Вход выполнен: ${account.title} · ${account.activeTier.label}")
            }.onFailure { error ->
                accountError.value = error.message ?: "Не удалось войти"
            }
            accountBusy.value = false
        }
    }

    fun logoutAccount() {
        repo.setAccount(null)
        accountError.value = null
        notify("Вы вышли из аккаунта")
    }

    /** Есть ли у текущего профиля серверные партитуры. */
    fun hasRemoteScores(): Boolean =
        repo.current.account?.has(Privilege.REMOTE_SCORE) == true

    /** Проверяет доступность сервера партитур по /health. */
    fun checkScoreServer() {
        val url = repo.settings.scoreServerUrl
        if (url.isBlank()) {
            scoreServerStatus.value = "Сначала укажи адрес сервера партитур"
            return
        }
        scoreServerStatus.value = "Проверяю сервер…"
        scope.launch {
            runCatching { ScoreServerClient.health(url) }
                .onSuccess { ok ->
                    scoreServerStatus.value = if (ok) {
                        "Сервер отвечает и готов принимать главы"
                    } else {
                        "Сервер ответил, но не подтвердил /health"
                    }
                }
                .onFailure { error ->
                    scoreServerStatus.value = "Сервер недоступен: ${error.message ?: "ошибка"}"
                }
        }
    }

    fun clearMessage() {
        message.value = null
    }

    /** Разбирает ссылку и показывает, что из неё можно добавить в библиотеку. */
    fun previewLink(rawUrl: String) {
        if (linkImportBusy.value) return
        linkImportBusy.value = true
        linkImportError.value = null
        linkPreview.value = null
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) { WebImporter.preview(rawUrl) }
            }.onSuccess { preview ->
                linkPreview.value = preview
            }.onFailure { error ->
                linkImportError.value = error.message ?: "Не удалось разобрать ссылку"
            }
            linkImportBusy.value = false
        }
    }

    fun confirmLinkImport() {
        val preview = linkPreview.value ?: return
        val (manga, chapters) = WebImporter.toLibrary(preview)
        repo.addManga(manga, chapters)
        repo.setLibraryStatus(manga.id, LibraryStatus.PLANNED)
        linkPreview.value = null
        linkImportError.value = null
        notify(
            "Добавлено: ${manga.title}" +
                if (chapters.size > 1) " · ${chapters.size} глав" else "",
        )
        go(Screen.Library)
    }

    fun clearLinkPreview() {
        linkPreview.value = null
        linkImportError.value = null
        linkImportBusy.value = false
    }

    /** OCR текущей главы манги: страницы -> читаемый текст. */
    fun extractMangaText() {
        val current = reader.value ?: run {
            notify("Открой главу манги")
            return
        }
        if (current.payload.kind != ContentKind.MANGA) {
            notify("Это не манга: текст уже есть в файле")
            return
        }
        if (current.payload.images.isEmpty()) {
            notify("В главе нет страниц для распознавания")
            return
        }
        if (mangaTextBusy.value) return
        mangaTextBusy.value = true
        mangaTextError.value = null
        mangaTextPreview.value = null
        mangaTextProgress.value = 0 to current.payload.images.size
        scope.launch {
            val settings = repo.settings
            val pages = withContext(Dispatchers.IO) {
                LocalAiMoodAnalyzer.transcribeImages(
                    refs = current.payload.images,
                    endpoint = settings.aiEndpoint,
                    model = settings.aiModel,
                    context = "${current.manga.title} · ${current.chapter.name}",
                    onProgress = { done, total ->
                        mangaTextProgress.value = done to total
                    },
                )
            }
            if (pages == null) {
                mangaTextError.value = LocalAiMoodAnalyzer.lastError
                    ?: "Не удалось распознать текст. Проверь Ollama и vision-модель."
                mangaTextBusy.value = false
                return@launch
            }
            val text = pages.mapNotNull { page ->
                page.text.takeIf { it.isNotBlank() }?.let { "## Страница ${page.pageNumber}\n\n$it" }
            }.joinToString("\n\n")
            if (text.isBlank()) {
                mangaTextError.value = "Модель не нашла текст на страницах"
            } else {
                mangaTextPreview.value = MangaTextExport(
                    title = "${current.manga.title} · ${current.chapter.name}",
                    text = text,
                    pages = pages.count { it.text.isNotBlank() },
                )
            }
            mangaTextBusy.value = false
        }
    }

    /** OCR всех скачанных глав текущей манги — получается текстовая книга. */
    fun extractMangaBook() {
        val current = reader.value ?: run {
            notify("Открой главу манги")
            return
        }
        val chapters = repo.chaptersOf(current.manga.id)
        val payloads = chapters.mapNotNull { chapter ->
            repo.offlinePayload(chapter.id)
                ?.takeIf { it.kind == ContentKind.MANGA && it.images.isNotEmpty() }
                ?.let { chapter to it }
        }
        if (payloads.isEmpty()) {
            notify("Скачай главы офлайн, чтобы собрать книгу")
            return
        }
        if (mangaTextBusy.value) return
        val totalPages = payloads.sumOf { it.second.images.size }
        mangaTextBusy.value = true
        mangaTextError.value = null
        mangaTextPreview.value = null
        mangaTextProgress.value = 0 to totalPages
        scope.launch {
            val settings = repo.settings
            val book = StringBuilder()
            var done = 0
            var recognizedPages = 0
            var failedChapters = 0
            for ((chapter, payload) in payloads) {
                val pages = withContext(Dispatchers.IO) {
                    LocalAiMoodAnalyzer.transcribeImages(
                        refs = payload.images,
                        endpoint = settings.aiEndpoint,
                        model = settings.aiModel,
                        context = "${current.manga.title} · ${chapter.name}",
                        onProgress = { chapterDone, _ ->
                            mangaTextProgress.value = (done + chapterDone) to totalPages
                        },
                    )
                }
                done += payload.images.size
                mangaTextProgress.value = done to totalPages
                if (pages == null) {
                    failedChapters++
                    continue
                }
                val text = pages.mapNotNull { page ->
                    page.text.takeIf { it.isNotBlank() }?.let { "### Страница ${page.pageNumber}\n\n$it" }
                }.joinToString("\n\n")
                if (text.isNotBlank()) {
                    book.append("# ").append(chapter.name).append("\n\n").append(text).append("\n\n")
                    recognizedPages += pages.count { it.text.isNotBlank() }
                }
            }
            if (book.isBlank()) {
                mangaTextError.value = LocalAiMoodAnalyzer.lastError
                    ?: "Не удалось распознать текст ни в одной главе"
            } else {
                mangaTextPreview.value = MangaTextExport(
                    title = "${current.manga.title} · книга",
                    text = book.toString(),
                    pages = recognizedPages,
                )
                if (failedChapters > 0) {
                    mangaTextError.value = "Не удалось обработать глав: $failedChapters"
                }
            }
            mangaTextBusy.value = false
        }
    }

    fun saveMangaText() {        val preview = mangaTextPreview.value ?: return
        val safeName = preview.title
            .replace(Regex("[\\\\/:*?\"<>|]+"), "_")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(80)
            .ifBlank { "akkord-text" }
        val dir = Media.root.resolve("exports")
        runCatching {
            Files.createDirectories(dir)
            val file = dir.resolve("$safeName.txt")
            Files.write(file, preview.text.toByteArray(Charsets.UTF_8))
            mangaTextPreview.value = preview.copy(savedPath = file.toString())
            notify("Текст сохранён: $file")
            runCatching { Desktop.getDesktop().open(dir.toFile()) }
        }.onFailure { error ->
            mangaTextError.value = "Не удалось сохранить файл: ${error.message}"
        }
    }

    fun clearMangaText() {
        mangaTextPreview.value = null
        mangaTextError.value = null
        mangaTextBusy.value = false
        mangaTextProgress.value = 0 to 0
    }

    fun close() {
        mobileServer?.stop()
        cancelChapterLoad()
        stopReaderNarration()
        readerCoordinator.close()
        readingAssistantCoordinator.close()
        libraryTrackingCoordinator.close()
        catalogCoordinator.close()
        serviceDiagnostics.close()
        adminAi.close()
        scope.cancel()
    }

    // ------------------------------------------------------------- библиотека

    fun openManga(manga: Manga) {
        stopReaderNarration()
        readerCoordinator.rememberOrigin()
        if (reader.value != null) readerCoordinator.leave()
        detail.value = manga
        chapters.value = emptyList()
        chaptersError.value = null
        screen.value = Screen.MangaDetail(manga.id)
        loadChapters(manga)
    }

    fun loadChapters(manga: Manga) {
        cancelChapterLoad()
        val generation = chapterLoadGeneration
        busy.value = true
        chaptersError.value = null
        chapterLoadJob = scope.launch {
            try {
                val source = sourceById(manga.sourceId)
                val primary = source?.takeIf { !it.online || repo.settings.sourceEnabled(it.id) }
                val cached = repo.chaptersOf(manga.id)
                val enriched = withContext(Dispatchers.IO) {
                    runCatching { primary?.details(manga) }.getOrNull() ?: manga
                }.copy(id = manga.id, sourceId = manga.sourceId)
                if (generation != chapterLoadGeneration || detail.value?.id != manga.id) return@launch
                if (repo.inLibrary(enriched.id)) repo.updateManga(enriched)
                val result = withContext(Dispatchers.IO) { fetchChaptersWithFallback(enriched, primary) }
                if (generation != chapterLoadGeneration || detail.value?.id != manga.id) return@launch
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
                if (generation == chapterLoadGeneration && detail.value?.id == manga.id) {
                    chapters.value = repo.chaptersOf(manga.id)
                    chaptersError.value = friendly(t)
                    if (chapters.value.isEmpty()) notify("Главы не загрузились: ${friendly(t)}")
                }
            } finally {
                if (generation == chapterLoadGeneration) {
                    busy.value = false
                    chapterLoadJob = null
                }
            }
        }
    }

    private fun cancelChapterLoad() {
        chapterLoadGeneration += 1
        chapterLoadJob?.cancel()
        chapterLoadJob = null
        busy.value = false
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

    fun addToLibrary(manga: Manga) = libraryTrackingCoordinator.addToLibrary(manga)

    fun removeFromLibrary(manga: Manga) = libraryTrackingCoordinator.removeFromLibrary(manga)

    fun removeSourceFromLibrary(mangaId: String) =
        libraryTrackingCoordinator.removeSourceFromLibrary(mangaId)

    fun setLibraryStatus(mangaId: String, status: LibraryStatus) =
        libraryTrackingCoordinator.setLibraryStatus(mangaId, status)

    fun setReadingMode(mode: ReadingMode, manga: Manga? = null) =
        readerCoordinator.setReadingMode(mode, manga)

    fun importLocal() = libraryTrackingCoordinator.importLocal()

    fun resume(manga: Manga) = startReading(manga)

    /**
     * Полный путь чтения из поиска: при необходимости догружает карточку и главы,
     * сохраняет произведение в библиотеку и открывает последнюю/первую главу.
     * Поэтому кнопка «Читать» не зависит от того, успел ли экран деталей получить главы.
     */
    fun startReading(manga: Manga) {
        if (!requestTitleModeIfNeeded(PendingTitleReadingRequest(manga))) {
            stopReaderNarration()
            readerCoordinator.startReading(manga)
        }
    }

    fun openChapter(manga: Manga, chapter: Chapter, startPage: Int? = null) {
        val request = PendingTitleReadingRequest(manga, chapter, startPage)
        if (!requestTitleModeIfNeeded(request)) {
            stopReaderNarration()
            readerCoordinator.openChapter(manga, chapter, startPage)
        }
    }

    private fun requestTitleModeIfNeeded(request: PendingTitleReadingRequest): Boolean {
        val selected = TitleReadingMode.fromKey(repo.settings.titleNarrationModes[request.manga.id])
        if (selected != null) return false
        pendingTitleReading.value = request
        return true
    }

    fun confirmTitleReadingMode(mode: TitleReadingMode) {
        val request = pendingTitleReading.value ?: return
        val settings = repo.settings
        repo.applySettings(
            settings.copy(titleNarrationModes = settings.titleNarrationModes + (request.manga.id to mode.key)),
        )
        pendingTitleReading.value = null
        if (request.chapter == null) readerCoordinator.startReading(request.manga)
        else readerCoordinator.openChapter(request.manga, request.chapter, request.startPage)
    }

    fun dismissTitleReadingMode() {
        pendingTitleReading.value = null
    }

    /** Меняет способ чтения уже сохранённого произведения без открытия читалки. */
    fun setTitleReadingMode(mangaId: String, mode: TitleReadingMode) {
        val settings = repo.settings
        repo.applySettings(
            settings.copy(titleNarrationModes = settings.titleNarrationModes + (mangaId to mode.key)),
        )
    }

    /**
     * Меняет способ чтения на лету — прямо из читалки. Если произведение уже
     * открыто, сразу запускает или выключает ИИ, не заставляя закрывать главу.
     */
    fun changeTitleReadingMode(mangaId: String, mode: TitleReadingMode) {
        setTitleReadingMode(mangaId, mode)
        val current = reader.value
        if (current?.manga?.id != mangaId) return
        if (mode.usesAi) {
            reanalyzeScore()
            notify("ИИ включён для этого произведения")
        } else {
            stopReaderNarration()
            aiStatus.value = "Обычное чтение: ИИ и озвучка выключены для этого произведения"
            notify("ИИ выключен для этого произведения")
        }
    }

    fun titleReadingMode(mangaId: String): TitleReadingMode? =
        TitleReadingMode.fromKey(repo.settings.titleNarrationModes[mangaId])

    /** Сохраняет пересказ помощника в закладку текущей главы — «память» остаётся. */
    fun saveAssistantRecapAsBookmark() {
        val current = reader.value ?: return
        val text = assistant.value?.recap?.takeIf { it.isNotBlank() }
            ?: assistant.value?.summary?.takeIf { it.isNotBlank() }
            ?: return notify("Пока нечего сохранять")
        repo.setBookmark(
            chapterId = current.chapter.id,
            bookmarked = true,
            page = readerPosition.value,
            note = text,
        )
        notify("Пересказ сохранён в закладки")
    }

    fun speakReaderText(mangaId: String, text: String) {
        val mode = TitleReadingMode.fromKey(repo.settings.titleNarrationModes[mangaId])
        if (mode?.usesVoice != true || text.isBlank()) {
            stopReaderNarration()
            return
        }
        narrationJob?.cancel()
        CodeNarrator.stop()
        narrationJob = scope.launch(Dispatchers.IO) {
            try {
                CodeNarrator.speak(text)
            } catch (error: Throwable) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                withContext(Dispatchers.Swing) {
                    notify(error.message ?: "Не удалось запустить системную озвучку")
                }
            }
        }
    }

    fun stopReaderNarration() {
        narrationJob?.cancel()
        narrationJob = null
        CodeNarrator.stop()
    }

    // --------------------------------------------------------------- чтение

    fun downloadChapterOffline(manga: Manga, chapter: Chapter) =
        readerCoordinator.downloadChapterOffline(manga, chapter)


    fun reanalyzeScore() = readerCoordinator.reanalyzeScore()

    /** Режим показа Akkord: партитура без ожидания Ollama. */
    fun applyPresentationScore() = readerCoordinator.applyPresentationScore()

    fun openBookmark(manga: Manga, chapter: Chapter) = readerCoordinator.openBookmark(manga, chapter)

    fun toggleCurrentBookmark() = readerCoordinator.toggleCurrentBookmark()

    // ------------------------------------------------------- единая библиотека

    /** Текущая группировка библиотеки по произведениям, а не по источникам. */
    fun libraryIndex(): CrossSourceIndex = libraryTrackingCoordinator.libraryIndex()

    fun libraryMatchFor(candidate: Manga): Manga? = libraryTrackingCoordinator.libraryMatchFor(candidate)

    fun linkSource(candidate: Manga) = libraryTrackingCoordinator.linkSource(candidate)

    fun unlinkSource(manga: Manga, linkedId: String) = libraryTrackingCoordinator.unlinkSource(manga, linkedId)

    // ------------------------------------------------------ помощник читателя

    fun openAssistant() = readingAssistantCoordinator.openAssistant()
    fun closeAssistant() = readingAssistantCoordinator.closeAssistant()
    fun analyzeReading() = readingAssistantCoordinator.analyzeReading()
    fun askAssistant(question: String) = readingAssistantCoordinator.askQuestion(question)

    // --------------------------------------------------------------- музыка

    fun setMusicEnabled(enabled: Boolean) = musicCoordinator.setMusicEnabled(enabled)
    fun toggleAudioPause() = musicCoordinator.toggleAudioPause()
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
    fun setTrackGenre(track: MusicTrack, genre: String, subgenre: String) =
        musicCoordinator.setTrackGenre(track, genre, subgenre)
    fun generateMusicForCurrentScene() = musicCoordinator.generateMusicForCurrentScene()

    // ------------------------------------------------------ новые главы

    fun setTracked(manga: Manga, tracked: Boolean) = libraryTrackingCoordinator.setTracked(manga, tracked)

    fun toggleTracked(manga: Manga) = libraryTrackingCoordinator.toggleTracked(manga)

    fun openNewChapters() = libraryTrackingCoordinator.openNewChapters()

    fun newChapterItems(): List<NewChapterItem> = libraryTrackingCoordinator.newChapterItems()

    fun newChaptersCount(): Int = libraryTrackingCoordinator.newChaptersCount()

    fun markNewChaptersSeen(mangaId: String) = libraryTrackingCoordinator.markNewChaptersSeen(mangaId)

    fun markAllNewChaptersSeen() = libraryTrackingCoordinator.markAllNewChaptersSeen()

    fun refreshTracked(force: Boolean = true) = libraryTrackingCoordinator.refreshTracked(force)

    fun toggleCurrentRead() = readerCoordinator.toggleCurrentRead()

    fun toggleChapterRead(chapter: Chapter) = readerCoordinator.toggleChapterRead(chapter)

    fun adjustReaderFontSize(delta: Float) = readerCoordinator.adjustFontSize(delta)

    fun onPosition(index: Int) = readerCoordinator.onPosition(index)

    fun closeReader() {
        stopReaderNarration()
        readerCoordinator.closeReader()
    }

    fun stepChapter(delta: Int) = readerCoordinator.stepChapter(delta)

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

    fun loadMoreGlobalSources(sourceIds: Set<String>) = catalogCoordinator.loadMoreGlobalSources(sourceIds)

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

    fun checkRemanga() = serviceDiagnostics.checkRemanga()

    fun checkSourceHealth(source: Source, deep: Boolean = true) = sourceHealthCoordinator.check(source, deep)

    fun checkAllSourceHealth(sources: List<Source>) = sourceHealthCoordinator.checkAll(sources)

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
    fun installVisionModel() = serviceDiagnostics.installVisionModel()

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
        val previous = repo.settings
        val next = if (value.aiBackend != previous.aiBackend && !value.aiBackendAutoPicked) {
            value.copy(aiBackendAutoPicked = true)
        } else {
            value
        }
        repo.applySettings(next)
        syncAiRuntime(next)
        syncMobileServer()
        val aiConfigurationChanged = previous.aiEndpoint != value.aiEndpoint || previous.aiModel != value.aiModel
        if (value.aiEnabled && (!previous.aiEnabled || aiConfigurationChanged) && value.musicLibraryRoot.isNotBlank()) {
            rescanMusicLibrary(silent = true)
        }
    }

    private fun syncAiRuntime(settings: Settings) {
        AiRuntime.backend = settings.aiBackend
        AiRuntime.openCodeEndpoint = settings.opencodeEndpoint
        AiRuntime.openCodeModel = settings.opencodeModel
        AiRuntime.openCodeApiKey = settings.opencodeApiKey
        AiRuntime.openCodeCliPath = settings.opencodeCliPath
    }

    private fun syncMobileServer() {
        val settings = repo.settings
        if (!settings.mobileServerEnabled) {
            mobileServer?.stop()
            mobileServer = null
            mobileServerPort = -1
            mobileServerStatus.value = "Сервер для телефона выключен"
            return
        }
        if (mobileServer != null && mobileServerPort == settings.mobileServerPort) return
        mobileServer?.stop()
        mobileServerStatusJob?.cancel()
        mobileServerPort = settings.mobileServerPort
        val server = MobileServer(repo, settings.mobileServerPort)
        mobileServer = server
        server.start()
        mobileServerStatusJob = scope.launch {
            server.status.collect { mobileServerStatus.value = it }
        }
    }

    fun restartMobileServer() {
        mobileServer?.stop()
        mobileServer = null
        mobileServerPort = -1
        syncMobileServer()
        notify("Сервер для телефона: ${mobileServerStatus.value}")
    }

    fun checkOpenCode() {
        val settings = repo.settings
        opencodeStatus.value = "Проверяю OpenCode…"
        scope.launch {
            val ok = runCatching {
                dev.akkord.audio.OpenCodeAiClient.test(
                    settings.opencodeEndpoint,
                    settings.opencodeModel,
                    settings.opencodeApiKey,
                )
            }.getOrDefault(false)
            opencodeStatus.value = if (ok) {
                "OpenCode отвечает и готов к работе"
            } else {
                "OpenCode не ответил: " + (dev.akkord.audio.OpenCodeAiClient.lastError ?: "проверь endpoint и модель")
            }
        }
    }

    fun checkOpenCodeCli() {
        val settings = repo.settings
        opencodeCliStatus.value = "Ищу OpenCode CLI…"
        scope.launch {
            val path = withContext(Dispatchers.IO) {
                dev.akkord.audio.OpenCodeCliClient.detect(settings.opencodeCliPath)
            }
            opencodeCliStatus.value = if (path != null) {
                "Найден: $path"
            } else {
                "OpenCode CLI не найден. Установи OpenCode для Windows."
            }
        }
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

    /**
     * При первом запуске выбирает реально доступный ИИ. Локальная Ollama в
     * приоритете: её можно запустить самим, и она не требует API-ключа.
     */
    private suspend fun pickStartupAiBackend(settings: Settings): AiBackend? {
        val models = runCatching {
            LocalAiMoodAnalyzer.installedModels(settings.aiEndpoint)
        }.getOrNull()
        if (!models.isNullOrEmpty()) return AiBackend.OLLAMA
        val cli = withContext(Dispatchers.IO) {
            runCatching { dev.akkord.audio.OpenCodeCliClient.isAvailable(settings.opencodeCliPath) }
                .getOrDefault(false)
        }
        return if (cli) AiBackend.OPENCODE_CLI else null
    }

    init {
        val startSettings = repo.settings
        syncAiRuntime(startSettings)
        syncMobileServer()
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
            if (!startSettings.aiBackendAutoPicked) {
                scope.launch {
                    val picked = runCatching { pickStartupAiBackend(startSettings) }.getOrNull()
                    if (picked != null && picked != repo.settings.aiBackend) {
                        val updated = repo.settings.copy(aiBackend = picked)
                        repo.applySettings(updated)
                        syncAiRuntime(updated)
                    }
                    checkAi(retryOnFailure = true)
                }
            } else {
                checkAi(retryOnFailure = true)
            }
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

