package dev.akkord.ui

import dev.akkord.audio.AudioEngine
import dev.akkord.audio.ChapterScore
import dev.akkord.audio.LocalAiMoodAnalyzer
import dev.akkord.audio.MelodySynth
import dev.akkord.audio.Mood
import dev.akkord.audio.MusicLibrary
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
import dev.akkord.data.ReadingAssistant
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
import dev.akkord.data.sources.ContinueFormatSearchOnEmpty
import dev.akkord.data.sources.CustomApiConfig
import dev.akkord.data.sources.CustomApiSource
import dev.akkord.data.sources.ComXSource
import dev.akkord.data.sources.SourceUnavailable
import dev.akkord.data.sources.Sources
import dev.akkord.data.sources.SuwayomiClient
import dev.akkord.data.sources.SuwayomiSource
import dev.akkord.data.sources.SuwayomiExtensionInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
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

private const val GLOBAL_SEARCH_BATCH_SIZE = 100
private const val SEARCH_MAX_PAGES_PER_BATCH = 1
private const val SEARCH_MAX_PAGES_PER_FORMAT_BATCH = 1
private const val SEARCH_RESULTS_PER_SOURCE_BATCH = 100
private const val SOURCE_PAGE_TIMEOUT_MS = 9_500L
private const val SOURCE_SCAN_TIMEOUT_MS = 12_000L
private const val SEARCH_CONCURRENCY = 12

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

    val catalog = MutableStateFlow<List<Manga>>(emptyList())
    val catalogError = MutableStateFlow<String?>(null)
    val catalogMode = MutableStateFlow(CatalogMode.POPULAR)
    val catalogQuery = MutableStateFlow("")
    val catalogPage = MutableStateFlow(0)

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

    val reader = MutableStateFlow<ReaderState?>(null)
    val musicLabel = MutableStateFlow<String?>(null)
    val readerPosition = MutableStateFlow(0)
    val network = MutableStateFlow<NetworkState?>(null)
    val aiStatus = MutableStateFlow("ИИ не проверен")
    /** Установленные модели Ollama — быстрый выбор в настройках. */
    val aiModels = MutableStateFlow<List<String>>(emptyList())
    val customApiTestStatus = MutableStateFlow<String?>(null)
    val suwayomiStatus = MutableStateFlow("Suwayomi не проверен")
    val suwayomiExtensions = MutableStateFlow<List<SuwayomiExtensionInfo>>(emptyList())
    val comXStatus = MutableStateFlow("Com-X: встроенный адаптер готов")
    val musicTracks = MutableStateFlow<List<MusicTrack>>(emptyList())
    val musicLibraryStatus = MutableStateFlow("Локальная музыка не подключена")

    /** Результат локального помощника для открытой главы. */
    val assistant = MutableStateFlow<ReadingAssistant?>(null)
    val assistantBusy = MutableStateFlow(false)
    val assistantStatus = MutableStateFlow<String?>(null)
    /** Идёт проверка новых глав отслеживаемых тайтлов. */
    val trackingBusy = MutableStateFlow(false)
    val trackingStatus = MutableStateFlow<String?>(null)

    val scoreEngine = ScoreEngine { label -> musicLabel.value = label }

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
    private var assistantJob: Job? = null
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
        assistantJob?.cancel()
        assistant.value = null
        assistantBusy.value = false
        assistantStatus.value = null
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
        assistantJob?.cancel()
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
        val score = withLocalMusic(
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
                val enriched = withLocalMusic(analyzed)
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
                val score = withLocalMusic(analyzeScore(state.chapter, state.manga, state.payload))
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

    /** Открывает «Помощника» и сразу считает локальный разбор. */
    fun openAssistant() {
        assistant.value = null
        assistantStatus.value = null
        analyzeReading()
    }

    fun closeAssistant() {
        assistantJob?.cancel()
        assistantBusy.value = false
        assistant.value = null
        assistantStatus.value = null
    }

    /**
     * Читает только разрешённые главы. При [Settings.spoilerProtection] это
     * главы до текущей включительно — будущее не попадает ни в эвристику, ни
     * в запрос к локальной модели.
     */
    fun analyzeReading() {
        val state = reader.value ?: return
        assistantJob?.cancel()
        assistantBusy.value = true
        assistantStatus.value = null
        assistantJob = scope.launch {
            try {
                val allChapters = repo.chaptersOf(state.manga.id).ifEmpty { state.chapters }
                val local = withContext(Dispatchers.Default) {
                    ReadingIntelligence.analyze(
                        manga = state.manga,
                        chapters = allChapters,
                        current = state.chapter,
                        payload = state.payload,
                        spoilerProtection = repo.settings.spoilerProtection,
                    )
                }
                assistant.value = local
                // Краткое содержание сохраняем только если был реальный текст:
                // для манги без OCR это была бы просто подпись главы.
                if (state.payload.blocks.any { it.text.isNotBlank() }) {
                    repo.setChapterSummary(state.chapter.id, local.summary)
                }
                if (repo.settings.aiEnabled) {
                    val enhanced = runCatching { requestAiSummary(state, allChapters, local) }.getOrNull()
                    if (enhanced != null && enhanced.isNotBlank()) {
                        assistant.value = local.copy(summary = enhanced)
                        assistantStatus.value = "Краткое содержание уточнено локальной моделью"
                        if (state.payload.blocks.any { it.text.isNotBlank() }) {
                            repo.setChapterSummary(state.chapter.id, enhanced)
                        }
                    } else {
                        assistantStatus.value = LocalAiMoodAnalyzer.lastError
                            ?: "Использован локальный анализ без модели"
                    }
                } else {
                    assistantStatus.value = "Локальный анализ без ИИ"
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                assistantStatus.value = friendly(t)
            } finally {
                assistantBusy.value = false
            }
        }
    }

    private suspend fun requestAiSummary(
        state: ReaderState,
        allChapters: List<Chapter>,
        local: ReadingAssistant,
    ): String? {
        val visible = ReadingIntelligence.visibleChapters(
            allChapters,
            state.chapter,
            repo.settings.spoilerProtection,
        )
        // В запрос попадают только разрешённые главы. Никаких названий будущих
        // глав: даже они могут быть спойлером.
        val context = buildString {
            appendLine("Произведение: ${state.manga.title}")
            state.manga.description?.takeIf { it.isNotBlank() }?.let {
                appendLine("Описание: ${it.take(600)}")
            }
            appendLine("Текущая глава: ${local.chapterLabel}")
            appendLine("Доступные главы (только до текущей):")
            visible.forEach { chapter ->
                val summary = chapter.summary?.takeIf { it.isNotBlank() }
                append("- ${chapter.name}")
                if (chapter.id == state.chapter.id) append(" (текущая)")
                if (summary != null) append(": ${summary.take(400)}")
                appendLine()
            }
            val text = state.payload.blocks
                .filter { it.text.isNotBlank() }
                .joinToString("\n") { it.text }
            if (text.isNotBlank()) {
                appendLine("Текст текущей главы:")
                appendLine(text.take(6000))
            }
        }
        val prompt = """
            Составь краткое содержание текущей главы на русском языке, 3–6 предложений.
            Опирайся только на текст и краткие содержания из блока «Доступные главы».
            Не упоминай события, которых там нет. Не добавляй заголовок «Краткое содержание».
            Если текста главы нет (это манга), честно скажи, что доступно только название
            и ранее известные события, и кратко перескажи их.

            $context
        """.trimIndent()
        return LocalAiMoodAnalyzer.completeText(
            prompt = prompt,
            endpoint = repo.settings.aiEndpoint,
            model = repo.settings.aiModel,
        )
    }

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

    // --------------------------------------------------------------- музыка

    fun setMusicEnabled(enabled: Boolean) {
        repo.applySettings(repo.settings.copy(musicEnabled = enabled))
        scoreEngine.setEnabled(enabled)
        if (enabled) scoreEngine.onPosition(lastSavedPage.coerceAtLeast(0))
    }

    fun setVolume(volume: Float) {
        repo.applySettings(repo.settings.copy(volume = volume))
        scoreEngine.setVolume(volume)
    }

    /** Мгновенная громкость во время перетаскивания ползунка — без записи в базу. */
    fun previewVolume(volume: Float) {
        scoreEngine.setVolume(volume)
    }

    fun setMusicCrossfadeMs(value: Int) {
        val clean = value.coerceIn(0, 8_000)
        repo.applySettings(repo.settings.copy(musicCrossfadeMs = clean))
        scoreEngine.setCrossfadeMs(clean)
        notify(if (clean == 0) "Плавный переход отключён" else "Плавный переход: ${clean / 1000f} с")
    }

    fun saveScore(score: ChapterScore) {
        repo.setScore(score)
        val state = reader.value ?: return
        reader.value = state.copy(score = score)
        if (repo.settings.musicEnabled) {
            scoreEngine.configure(score, true, repo.settings.volume)
            scoreEngine.onPosition(lastSavedPage.coerceAtLeast(0))
        }
    }

    fun previewMood(mood: Mood) {
        scope.launch(Dispatchers.Default) {
            runCatching {
                val pcm = MelodySynth.render(mood, 4242)
                AudioEngine.play(pcm, repo.settings.volume, mood.title, repo.settings.musicCrossfadeMs)
            }
        }
    }

    fun stopPreview() {
        AudioEngine.stop()
    }

    // ------------------------------------------------------ локальная музыка

    /**
     * Папка с личными треками. Akkord не копирует файлы и не отправляет их
     * в сеть: он только запоминает путь и проигрывает их локально.
     */
    fun pickMusicLibraryFolder() {
        val chooser = JFileChooser(File(repo.settings.musicLibraryRoot.ifBlank { Media.root.toString() }))
        chooser.fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
        chooser.dialogTitle = "Папка с музыкой для чтения"
        if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
            val dir = chooser.selectedFile.absolutePath
            repo.applySettings(repo.settings.copy(musicLibraryRoot = dir))
            notify("Музыкальная библиотека: $dir")
            rescanMusicLibrary()
        }
    }

    fun rescanMusicLibrary(silent: Boolean = false) {
        val root = repo.settings.musicLibraryRoot.trim()
        if (root.isBlank()) {
            musicTracks.value = emptyList()
            musicLibraryStatus.value = "Папка с музыкой не выбрана"
            if (!silent) notify("Сначала выбери папку с музыкой")
            return
        }
        scope.launch {
            musicLibraryStatus.value = "Сканирую музыку…"
            val previousPaths = musicTracks.value.mapTo(hashSetOf()) { it.path }
            val tracks = withContext(Dispatchers.IO) { MusicLibrary.scan(root) }
            clearLibraryAssignments(previousPaths)
            musicTracks.value = tracks
            musicLibraryStatus.value = when {
                tracks.isEmpty() ->
                    "В папке не найдено аудиофайлов (mp3, wav, ogg, aiff, au)"
                else ->
                    "Треков: ${tracks.size} · классифицировано: ${tracks.count { it.mood != null }} · с BPM: ${tracks.count { it.bpm != null }}"
            }
            if (!silent) notify(musicLibraryStatus.value)
            if (repo.settings.useLocalMusic) applyLibraryToCurrentScore()
        }
    }

    fun clearMusicLibrary() {
        val previousPaths = musicTracks.value.mapTo(hashSetOf()) { it.path }
        repo.applySettings(repo.settings.copy(musicLibraryRoot = ""))
        musicTracks.value = emptyList()
        clearLibraryAssignments(previousPaths)
        musicLibraryStatus.value = "Папка с музыкой не выбрана"
        notify("Локальная музыкальная библиотека очищена")
    }

    fun setUseLocalMusic(enabled: Boolean) {
        val previousPaths = musicTracks.value.mapTo(hashSetOf()) { it.path }
        repo.applySettings(repo.settings.copy(useLocalMusic = enabled))
        if (!enabled) {
            clearLibraryAssignments(previousPaths)
            return
        }
        if (repo.settings.musicLibraryRoot.isNotBlank() && musicTracks.value.isEmpty()) {
            rescanMusicLibrary(silent = true)
        } else {
            applyLibraryToCurrentScore()
        }
    }

    fun previewTrack(track: MusicTrack) {
        scope.launch(Dispatchers.Default) {
            runCatching { AudioEngine.load(File(track.path)) }
                .onSuccess { pcm -> AudioEngine.play(pcm, repo.settings.volume, track.title, repo.settings.musicCrossfadeMs) }
                .onFailure { notify("Не удалось проиграть «${track.title}»: ${it.message}") }
        }
    }

    private fun withLocalMusic(score: ChapterScore): ChapterScore {
        if (!repo.settings.useLocalMusic) return score
        val tracks = musicTracks.value
        return if (tracks.isEmpty()) score else MusicLibrary.apply(score, tracks)
    }

    /** Убирает только файлы, назначенные библиотекой; ручной выбор остаётся нетронутым. */
    private fun clearLibraryAssignments(paths: Set<String>) {
        if (paths.isEmpty()) return
        val state = reader.value ?: return
        val cleaned = state.score.copy(
            segments = state.score.segments.map { segment ->
                if (segment.audioFile != null && segment.audioFile in paths) segment.copy(audioFile = null) else segment
            },
        )
        if (cleaned == state.score) return
        repo.setScore(cleaned)
        reader.value = state.copy(score = cleaned)
        scoreEngine.configure(cleaned, repo.settings.musicEnabled, repo.settings.volume)
        if (repo.settings.musicEnabled) scoreEngine.onPosition(readerPosition.value.coerceAtLeast(0))
    }

    /** Треки могли догрузиться после открытия главы — обновляем текущую партитуру. */
    private fun applyLibraryToCurrentScore() {
        val state = reader.value ?: return
        val tracks = musicTracks.value
        if (!repo.settings.useLocalMusic || tracks.isEmpty()) return
        val enriched = MusicLibrary.apply(state.score, tracks)
        if (enriched == state.score) return
        repo.setScore(enriched)
        reader.value = state.copy(score = enriched)
        scoreEngine.configure(enriched, repo.settings.musicEnabled, repo.settings.volume)
        if (repo.settings.musicEnabled) scoreEngine.onPosition(readerPosition.value.coerceAtLeast(0))
    }

    // -------------------------------------------------------------- каталог

    fun openCatalog(source: Source, mode: CatalogMode = CatalogMode.POPULAR) {
        if (source.online && !repo.settings.sourceEnabled(source.id)) {
            notify("Источник выключен в настройках")
            return
        }
        go(Screen.SourceCatalog(source.id))
        catalog.value = emptyList()
        catalogError.value = null
        catalogPage.value = 0
        loadCatalog(source, mode, "", 0)
    }

    fun loadCatalog(source: Source, mode: CatalogMode, query: String, page: Int = 0) {
        if (source.online && !repo.settings.sourceEnabled(source.id)) {
            catalogError.value = "Источник выключен в настройках"
            catalog.value = emptyList()
            return
        }
        catalogMode.value = mode
        catalogQuery.value = query
        catalogPage.value = page.coerceAtLeast(0)
        scope.launch {
            busy.value = true
            catalogError.value = null
            try {
                catalog.value = withContext(Dispatchers.IO) {
                    when (mode) {
                        CatalogMode.POPULAR -> source.popular(catalogPage.value)
                        CatalogMode.LATEST -> source.latest(catalogPage.value)
                        CatalogMode.SEARCH -> source.search(query, catalogPage.value)
                    }
                }
                if (catalog.value.isEmpty() && source.online && query.isNotBlank()) {
                    catalogError.value = "Ничего не нашлось. Попробуй другой запрос."
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                catalogError.value = friendly(t)
                catalog.value = emptyList()
            } finally {
                busy.value = false
            }
        }
    }


    fun openGlobalSearch() {
        go(Screen.GlobalSearch)
    }

    fun searchEverywhere(
        query: String,
        kindFilter: ContentKind? = null,
        formatFilter: MangaFormat? = null,
        append: Boolean = false,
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
        scope.launch {
            try {
                val enabled = Sources.all(
                    repo.settings.customSources,
                    repo.settings.suwayomiUrl,
                    repo.settings.suwayomiSources,
                    repo.settings.senkuroBearerToken,
                ).distinctBy { it.id }.filter { source ->
                    (!source.online || repo.settings.sourceEnabled(source.id)) &&
                        source.supportsSearchScope(kindFilter, formatFilter)
                }
                globalSearchSources.value = enabled.size
                if (enabled.isEmpty()) {
                    notify(if (effectiveKind == ContentKind.BOOK) "Нет включённых источников книг" else "Нет включённых источников для выбранного фильтра")
                    return@launch
                }
                val sourceTargets = allocateFormatAwareSearchTargets(enabled, GLOBAL_SEARCH_BATCH_SIZE, formatFilter)

                val oldStats = if (shouldAppend) globalSearchStats.value.associateBy { it.sourceId } else emptyMap()
                val oldPending = pendingGlobalResults.toMap()
                globalSearchStats.value = enabled.map { source ->
                    (oldStats[source.id] ?: SearchSourceStat(source.id, source.name, 0)).copy(loading = true, error = null)
                }.sortedBy { it.sourceName.lowercase() }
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
                                            clean.isNotBlank() && formatFilter != null && source is ContinueFormatSearchOnEmpty -> 2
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

                        val counts = globalSearchResults.value.groupingBy { it.sourceId }.eachCount()
                        val stats = globalSearchStats.value.toMutableList()
                        val index = stats.indexOfFirst { it.sourceId == outcome.source.id }
                        val previousPages = if (shouldAppend) stats.getOrNull(index)?.pagesLoaded ?: 0 else 0
                        val next = SearchSourceStat(
                            sourceId = outcome.source.id,
                            sourceName = outcome.source.name,
                            resultCount = counts[outcome.source.id] ?: 0,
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
        scope.launch {
            try {
                val enabled = Sources.all(
                    repo.settings.customSources,
                    repo.settings.suwayomiUrl,
                    repo.settings.suwayomiSources,
                    repo.settings.senkuroBearerToken,
                ).distinctBy { it.id }.filter { source ->
                    (!source.online || repo.settings.sourceEnabled(source.id)) && source.supportsSearchScope(effectiveKind, formatFilter)
                }
                globalSearchSources.value = enabled.size
                if (enabled.isEmpty()) {
                    notify("Нет включённых каталогов для выбранного типа")
                    return@launch
                }
                val sourceTargets = allocateFormatAwareSearchTargets(enabled, GLOBAL_SEARCH_BATCH_SIZE, formatFilter)
                val oldStats = if (append && sameCatalog) globalSearchStats.value.associateBy { it.sourceId } else emptyMap()
                val oldPending = pendingGlobalResults.toMap()
                globalSearchStats.value = enabled.map { source ->
                    (oldStats[source.id] ?: SearchSourceStat(source.id, source.name, 0)).copy(loading = true, error = null)
                }.sortedBy { it.sourceName.lowercase() }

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
                        val counts = globalSearchResults.value.groupingBy { it.sourceId }.eachCount()
                        val stats = globalSearchStats.value.toMutableList()
                        val index = stats.indexOfFirst { it.sourceId == outcome.source.id }
                        val previousPages = if (append && sameCatalog) stats.getOrNull(index)?.pagesLoaded ?: 0 else 0
                        val next = SearchSourceStat(
                            outcome.source.id,
                            outcome.source.name,
                            counts[outcome.source.id] ?: 0,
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

    internal data class SearchOutcome(
        val source: Source,
        val items: List<Manga>,
        val error: String?,
        val pagesLoaded: Int = 0,
        val pendingItems: List<Manga> = emptyList(),
        val hasMore: Boolean = true,
    )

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
                    when {
                        formatFilter != null && source is FormatAwareSource && query == null ->
                            source.popularByFormat(requestedPage, formatFilter)
                        formatFilter != null && source is FormatAwareSource ->
                            source.searchByFormat(query!!, requestedPage, formatFilter)
                        query == null -> source.popular(requestedPage)
                        else -> source.search(query, requestedPage)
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
                    val stableId = if (item.id.startsWith("${source.id}:")) item.id else "${source.id}:${item.id}"
                    val manga = item.copy(id = stableId, sourceId = source.id)
                    if (!manga.matchesSearchScope(kindFilter, formatFilter) || !seenIds.add(manga.id)) return@forEach
                    if (collected.size < resultLimit) collected[manga.id] = manga
                    else nextPending.add(manga)
                }

                if (collected.size >= resultLimit) {
                    hasMore = true
                    break
                }

                // Сервер уже отфильтровал страницу: пустые страницы пропускаем,
                // но после первой непустой возвращаем пакет, не дожидаясь
                // заполнения всего лимита. Так поиск отвечает быстрее.
                if (formatFilter != null && source is ContinueFormatSearchOnEmpty) {
                    hasMore = true
                    break
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                error = "Страница ${requestedPage + 1}: ${sourceError(t)}"
                hasMore = true
                break
            }
        }

        if (error == null && formatFilter != null && source is ContinueFormatSearchOnEmpty &&
            collected.isEmpty() && nextPending.isEmpty()
        ) {
            hasMore = false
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

    fun saveCustomSource(config: CustomApiConfig) {
        val clean = config.copy(
            id = config.id.trim().ifBlank { java.util.UUID.randomUUID().toString() },
            name = config.name.trim(),
            endpointTemplate = config.endpointTemplate.trim(),
            headersText = config.headersText.trim(),
        )
        if (clean.name.isBlank() || clean.endpointTemplate.isBlank()) {
            notify("Укажи название источника и API endpoint")
            return
        }
        val updated = repo.settings.customSources.filterNot { it.id == clean.id } + clean
        repo.applySettings(repo.settings.copy(customSources = updated))
        notify("Источник «${clean.name}» сохранён в локальной базе")
    }

    fun deleteCustomSource(id: String) {
        val updated = repo.settings.customSources.filterNot { it.id == id }
        repo.applySettings(repo.settings.copy(customSources = updated))
        notify("Пользовательский источник удалён")
    }

    fun setCustomSourceEnabled(id: String, enabled: Boolean) {
        val updated = repo.settings.customSources.map { if (it.id == id) it.copy(enabled = enabled) else it }
        repo.applySettings(repo.settings.copy(customSources = updated))
    }

    fun testCustomApi(config: CustomApiConfig) {
        scope.launch {
            customApiTestStatus.value = "Проверяю API…"
            val result = withContext(Dispatchers.IO) {
                runCatching { CustomApiSource(config).search("Akkord", 0) }
            }
            customApiTestStatus.value = result.fold(
                { "API отвечает. Получено записей: ${it.size}" },
                { "Ошибка API: ${it.message ?: it::class.simpleName ?: "неизвестная ошибка"}" },
            )
        }
    }

    // -------------------------------------------------------- Mihon extensions

    fun checkSuwayomi(retryOnFailure: Boolean = false) {
        scope.launch {
            suwayomiStatus.value = "Подключаюсь к Suwayomi…"
            var connectedSources: List<dev.akkord.data.sources.SuwayomiSourceInfo>? = null
            var connectedExtensions: List<SuwayomiExtensionInfo> = emptyList()
            var lastError: Throwable? = null
            val attempts = if (retryOnFailure) 3 else 1

            for (attempt in 0 until attempts) {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val client = SuwayomiClient(repo.settings.suwayomiUrl)
                        client.testConnection()

                        // Автопроверка только читает состояние сервера. Установка
                        // репозиториев и обновление расширений остаются ручными действиями.
                        val sourcesResult = runCatching { client.sources() }
                        val extensionsResult = runCatching { client.extensions() }
                        val sources = sourcesResult.getOrDefault(repo.settings.suwayomiSources)
                        val extensions = extensionsResult.getOrDefault(emptyList())
                        val catalogError = sourcesResult.exceptionOrNull() ?: extensionsResult.exceptionOrNull()
                        Triple(mergeSuwayomiSources(sources), extensions, catalogError)
                    }
                }

                result.onSuccess { (sources, extensions, catalogError) ->
                    connectedSources = sources
                    connectedExtensions = extensions
                    lastError = catalogError
                }.onFailure {
                    lastError = it
                }

                if (connectedSources != null) break
                if (attempt + 1 < attempts) delay(900L * (attempt + 1))
            }

            val sources = connectedSources
            if (sources == null) {
                suwayomiStatus.value = "Нет подключения: ${friendly(lastError ?: IllegalStateException("сервер не отвечает"))}"
                return@launch
            }

            repo.applySettings(repo.settings.copy(suwayomiSources = sources))
            suwayomiExtensions.value = connectedExtensions
            val comX = sources.firstOrNull(ComXSource::matches)
            suwayomiStatus.value = buildString {
                append("Подключено. Источников: ${sources.size}; расширений: ${connectedExtensions.size}")
                if (comX != null) append(" · Com-X пойдёт через встроенный адаптер")
                if (lastError != null) append(" · часть каталога не загрузилась: ${friendly(lastError!!)}")
            }
        }
    }

    /** Проверяет Com-X тем же способом, которым он будет загружаться в поиске. */
    fun checkComX(retryOnFailure: Boolean = false) {
        scope.launch {
            comXStatus.value = "Проверяю com-x.life…"
            var items: List<Manga>? = null
            var lastError: Throwable? = null
            val configuredExtension = withContext(Dispatchers.IO) {
                repo.settings.suwayomiSources.firstOrNull(ComXSource::matches)
                    ?: if (repo.settings.suwayomiEnabled) {
                        runCatching {
                            val client = SuwayomiClient(repo.settings.suwayomiUrl)
                            client.testConnection()
                            client.sources().firstOrNull(ComXSource::matches)
                        }.getOrNull()
                    } else null
            }
            val attempts = if (retryOnFailure) 2 else 1
            for (attempt in 0 until attempts) {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        if (configuredExtension != null) {
                            SuwayomiSource(configuredExtension, repo.settings.suwayomiUrl).popular(0)
                        } else {
                            ComXSource().popular(0)
                        }
                    }
                }
                result.onSuccess { items = it }.onFailure { lastError = it }
                if (items != null) break
                if (attempt + 1 < attempts) delay(1200L)
            }
            val found = items
            val route = if (configuredExtension != null) "встроенный адаптер" else "прямое подключение"
            comXStatus.value = when {
                found == null -> "Com-X ($route) недоступен: ${friendly(lastError ?: IllegalStateException("нет ответа"))}"
                found.isEmpty() -> "Com-X ($route) отвечает, но каталог пуст. Проверь расширение и его доступ к сайту."
                else -> "Com-X ($route) работает: ${found.size} тайтлов в каталоге"
            }
        }
    }

    fun addKeiyoushiRepository() {
        scope.launch {
            suwayomiStatus.value = "Добавляю каталог Keiyoushi…"
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val client = SuwayomiClient(repo.settings.suwayomiUrl)
                    client.testConnection()
                    client.addKeiyoushiStore()
                    client.refreshExtensions()
                    Triple(mergeSuwayomiSources(client.sources()), client.extensions(), Unit)
                }
            }
            result.onSuccess { (sources, extensions, _) ->
                repo.applySettings(repo.settings.copy(suwayomiSources = sources))
                suwayomiExtensions.value = extensions
                suwayomiStatus.value = "Keiyoushi подключён. Каталог: ${extensions.size}; установлено: ${extensions.count { it.isInstalled }}"
                notify("Каталог Keiyoushi подключён. Устанавливай расширения прямо здесь.")
            }.onFailure {
                suwayomiStatus.value = "Ошибка: ${friendly(it)}"
                notify("Не удалось подключить Keiyoushi: ${friendly(it)}")
            }
        }
    }

    fun refreshSuwayomiSources() {
        scope.launch {
            suwayomiStatus.value = "Обновляю каталог расширений…"
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val client = SuwayomiClient(repo.settings.suwayomiUrl)
                    client.testConnection()
                    client.refreshExtensions()
                    Triple(mergeSuwayomiSources(client.sources()), client.extensions(), Unit)
                }
            }
            result.onSuccess { (sources, extensions, _) ->
                repo.applySettings(repo.settings.copy(suwayomiSources = sources))
                suwayomiExtensions.value = extensions
                suwayomiStatus.value = "Каталог обновлён: ${extensions.size} расширений; установлено источников: ${sources.size}"
                notify("Каталог Mihon обновлён: ${extensions.size} расширений")
            }.onFailure {
                suwayomiStatus.value = "Ошибка обновления: ${friendly(it)}"
            }
        }
    }

    fun setSuwayomiExtension(pkgName: String, action: String) {
        scope.launch {
            suwayomiStatus.value = when (action) {
                "install" -> "Устанавливаю расширение…"
                "uninstall" -> "Удаляю расширение…"
                else -> "Обновляю расширение…"
            }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val client = SuwayomiClient(repo.settings.suwayomiUrl)
                    client.updateExtension(pkgName, action)
                    client.refreshExtensions()
                    Triple(client.extensions(), mergeSuwayomiSources(client.sources()), Unit)
                }
            }
            result.onSuccess { (extensions, sources, _) ->
                suwayomiExtensions.value = extensions
                repo.applySettings(repo.settings.copy(suwayomiSources = sources))
                val extension = extensions.firstOrNull { it.pkgName == pkgName }
                suwayomiStatus.value = when {
                    extension?.isInstalled == true -> "Установлено: ${extension.name}"
                    action == "uninstall" -> "Удалено: ${extension?.name ?: pkgName}"
                    else -> "Операция выполнена"
                }
                notify(suwayomiStatus.value)
            }.onFailure {
                suwayomiStatus.value = "Ошибка расширения: ${friendly(it)}"
                notify(suwayomiStatus.value)
            }
        }
    }

    private fun mergeSuwayomiSources(found: List<dev.akkord.data.sources.SuwayomiSourceInfo>) =
        found.map { source ->
            source.copy(enabled = repo.settings.suwayomiSources.firstOrNull { it.id == source.id }?.enabled ?: true)
        }

    fun setSuwayomiSourceEnabled(id: String, enabled: Boolean) {
        val updated = repo.settings.suwayomiSources.map { source ->
            if (source.id == id) source.copy(enabled = enabled) else source
        }
        repo.applySettings(repo.settings.copy(suwayomiSources = updated))
    }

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
    fun checkAllServices() {
        checkAi(retryOnFailure = true)
        val settings = repo.settings
        if (!settings.onlineEnabled) {
            suwayomiStatus.value = "Интернет-источники отключены"
            comXStatus.value = "Com-X отключён настройками"
            return
        }
        if (settings.suwayomiEnabled) checkSuwayomi(retryOnFailure = true)
        else suwayomiStatus.value = "Suwayomi отключён настройками"
        if (settings.useComX) checkComX(retryOnFailure = true)
        else comXStatus.value = "Com-X отключён настройками"
    }

    /** Быстрая проверка: есть ли вообще TCP-доступ к API источников. */
    fun checkNetwork() {
        scope.launch {
            network.value = NetworkState.CHECKING
            val online = withContext(Dispatchers.IO) {
                val builtIn = listOf(
                    "api.remanga.org" to 443,
                    "mangapill.com" to 443,
                    "mangafire.cc" to 443,
                    "api.mangadex.org" to 443,
                    "senkuro.com" to 443,
                    "gutendex.com" to 443,
                    "standardebooks.org" to 443,
                    "ru.wikisource.org" to 443,
                    "en.wikisource.org" to 443,
                    "archive.org" to 443,
                )
                val suwayomi = runCatching {
                    val endpoint = URI(repo.settings.suwayomiUrl)
                    val port = endpoint.port.takeIf { it > 0 } ?: if (endpoint.scheme == "http") 80 else 443
                    endpoint.host?.let { listOf(it to port) }.orEmpty()
                }.getOrDefault(emptyList())
                val custom = repo.settings.customSources.mapNotNull { config ->
                    runCatching {
                        val endpoint = URI(config.endpointTemplate.substringBefore('?').substringBefore('{'))
                        val port = endpoint.port.takeIf { it > 0 } ?: if (endpoint.scheme == "http") 80 else 443
                        endpoint.host?.let { it to port }
                    }.getOrNull()
                }
                (builtIn + custom + suwayomi).distinct().any { (host, port) ->
                    runCatching {
                        Socket().use { socket -> socket.connect(InetSocketAddress(host, port), 3500) }
                    }.isSuccess
                }
            }
            network.value = if (online) NetworkState.ONLINE else NetworkState.OFFLINE
        }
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

    fun checkAi(retryOnFailure: Boolean = false) {
        scope.launch {
            val settings = repo.settings
            aiStatus.value = "Проверяю Ollama…"
            var models: List<String>? = null
            val attempts = if (retryOnFailure) 3 else 1

            for (attempt in 0 until attempts) {
                models = LocalAiMoodAnalyzer.installedModels(settings.aiEndpoint)
                if (models != null) break
                if (attempt + 1 < attempts) delay(900L * (attempt + 1))
            }

            aiModels.value = models.orEmpty()
            val chosen = models?.let {
                LocalAiMoodAnalyzer.resolveModel(settings.aiEndpoint, settings.aiModel, needVision = false)
            }
            if (chosen != null) {
                val current = repo.settings
                val known = models.orEmpty().any { it.equals(current.aiModel, ignoreCase = true) }
                if (current.aiModel.isBlank() || !known) {
                    repo.applySettings(current.copy(aiModel = chosen))
                }
            }
            val autoNote = if (chosen != null && !chosen.equals(settings.aiModel, ignoreCase = true)) {
                " · выбрана автоматически"
            } else {
                ""
            }
            aiStatus.value = when {
                models == null ->
                    "Ollama не отвечает по адресу ${settings.aiEndpoint}. Запусти ollama serve"
                models.isEmpty() ->
                    "Ollama работает, но моделей нет. Выполни: ollama pull qwen2.5:3b"
                chosen == null ->
                    "Модель «${settings.aiModel.ifBlank { "авто" }}» не найдена. " +
                        "Установлены: ${models.joinToString(", ").take(180)}"
                LocalAiMoodAnalyzer.supportsVision(chosen) ->
                    "Готово: $chosen — анализирует текст и страницы манги$autoNote"
                else ->
                    "Готово: $chosen — анализирует текст книг$autoNote. " +
                        "Для манги установи мультимодальную модель (qwen2.5vl, llava, minicpm-v)."
            }
        }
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
