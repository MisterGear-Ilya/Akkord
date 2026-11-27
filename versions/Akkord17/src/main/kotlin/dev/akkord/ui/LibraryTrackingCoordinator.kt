package dev.akkord.ui

import dev.akkord.core.Chapter
import dev.akkord.core.LibraryStatus
import dev.akkord.core.Manga
import dev.akkord.data.CrossSourceIndex
import dev.akkord.data.Repository
import dev.akkord.data.sourceEnabled
import dev.akkord.data.groupLibrary
import dev.akkord.data.mangasEquivalent
import dev.akkord.data.sources.Source
import dev.akkord.data.sources.SourceUnavailable
import dev.akkord.data.sources.Sources
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import java.nio.file.Files

/** Сценарии библиотеки, межисточниковых связей и отслеживания глав. */
internal class LibraryTrackingCoordinator(
    private val repo: Repository,
    private val scope: CoroutineScope,
    private val detail: MutableStateFlow<Manga?>,
    private val reader: MutableStateFlow<ReaderState?>,
    private val chapters: MutableStateFlow<List<Chapter>>,
    private val chaptersError: MutableStateFlow<String?>,
    private val screen: MutableStateFlow<Screen>,
    val trackingBusy: MutableStateFlow<Boolean>,
    val trackingStatus: MutableStateFlow<String?>,
    private val sourceById: (String) -> Source?,
    private val fetchChaptersWithFallback: suspend (Manga, Source?) -> Pair<List<Chapter>, String?>,
    private val sourceName: (String) -> String,
    private val notify: (String) -> Unit,
) {
    val busy = MutableStateFlow(false)
    private var activeBusyOperations = 0
    private var trackingJob: Job? = null

    @Synchronized
    private fun beginBusy() {
        activeBusyOperations += 1
        busy.value = activeBusyOperations > 0
    }

    @Synchronized
    private fun endBusy() {
        activeBusyOperations = (activeBusyOperations - 1).coerceAtLeast(0)
        busy.value = activeBusyOperations > 0
    }

    fun addToLibrary(manga: Manga) {
        scope.launch {
            beginBusy()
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
                notify(
                    if (fetched.isEmpty()) "«${enriched.title}» добавлено, но главы пока недоступны"
                    else "«${enriched.title}» в библиотеке · глав: ${fetched.size}",
                )
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                notify("Не удалось добавить произведение: ${t.message ?: t::class.simpleName}")
            } finally {
                endBusy()
            }
        }
    }

    fun removeFromLibrary(manga: Manga) {
        val ids = if (repo.settings.crossSourceLibrary) {
            libraryIndex().workFor(manga.id)?.sources?.mapTo(LinkedHashSet()) { it.id } ?: setOf(manga.id)
        } else {
            setOf(manga.id)
        }
        repo.removeMangas(ids)
        detail.value = detail.value?.takeIf { it.id == manga.id }?.copy(
            libraryStatus = LibraryStatus.NONE,
            categoryIds = emptyList(),
            links = emptyList(),
            separateFrom = emptyList(),
            tracked = false,
            lastCheckedAt = 0L,
            newChapterIds = emptyList(),
        )
        notify(
            if (ids.size > 1) "«${manga.title}» и связанные источники убраны из библиотеки"
            else "«${manga.title}» убрана из библиотеки",
        )
    }

    /** Удаляет только выбранную source-запись, не затрагивая остальные варианты Work. */
    fun removeSourceFromLibrary(mangaId: String) {
        val manga = repo.manga(mangaId) ?: return
        repo.removeManga(mangaId)
        detail.value = detail.value?.takeIf { it.id == mangaId }?.copy(
            libraryStatus = LibraryStatus.NONE,
            categoryIds = emptyList(),
            links = emptyList(),
            separateFrom = emptyList(),
            tracked = false,
            lastCheckedAt = 0L,
            newChapterIds = emptyList(),
        )
        notify("Источник «${sourceName(manga.sourceId)}» убран из библиотеки")
    }

    fun setLibraryStatus(mangaId: String, status: LibraryStatus) {
        if (!repo.inLibrary(mangaId)) {
            detail.value?.takeIf { it.id == mangaId }?.let { addToLibrary(it.copy(libraryStatus = status)) }
            return
        }
        val ids = if (repo.settings.crossSourceLibrary) {
            libraryIndex().workFor(mangaId)?.sources?.mapTo(LinkedHashSet()) { it.id } ?: setOf(mangaId)
        } else {
            setOf(mangaId)
        }
        repo.setLibraryStatusFor(ids, status)
        detail.value = detail.value?.let { current -> repo.manga(current.id) ?: current }
        reader.value = reader.value?.let { state ->
            if (state.manga.id in ids) {
                val updatedManga = repo.manga(state.manga.id) ?: state.manga
                state.copy(manga = updatedManga)
            } else state
        }
        notify("Статус «${status.label}» сохранён")
    }

    fun importLocal() {
        scope.launch {
            beginBusy()
            var scanCompleted = false
            try {
                val source = Sources.local
                if (!Files.isDirectory(source.root) || !Files.isReadable(source.root)) {
                    throw SourceUnavailable("Локальная папка недоступна: ${source.root}")
                }
                val found = withContext(Dispatchers.IO) { source.popular(0) }
                var added = 0
                for (manga in found) {
                    if (!repo.inLibrary(manga.id)) {
                        val loaded = withContext(Dispatchers.IO) { runCatching { source.chapters(manga) }.getOrNull().orEmpty() }
                        repo.addManga(manga, loaded)
                        added += 1
                    }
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
                if (t is CancellationException) throw t
                notify("Не удалось прочитать папку: ${t.message ?: t::class.simpleName}")
            } finally {
                endBusy()
                if (scanCompleted && !repo.settings.autoScanDone) {
                    repo.applySettings(repo.settings.copy(autoScanDone = true))
                }
            }
        }
    }

    fun libraryIndex(): CrossSourceIndex = groupLibrary(
        mangas = repo.mangas(),
        chapters = repo.current.chapters,
        history = repo.current.history,
        enabled = repo.settings.crossSourceLibrary,
    )

    fun libraryMatchFor(candidate: Manga): Manga? {
        val items = repo.mangas()
        return items.firstOrNull { it.id == candidate.id }
            ?: items.firstOrNull { existing -> existing.links.any { it.mangaId == candidate.id } }
            ?: items.firstOrNull { existing ->
                existing.sourceId != candidate.sourceId && mangasEquivalent(existing, candidate)
            }
    }

    fun linkSource(candidate: Manga) {
        scope.launch {
            beginBusy()
            try {
                val match = libraryMatchFor(candidate)
                if (match == null) {
                    notify("Сначала добавь «${candidate.title}» в библиотеку")
                    return@launch
                }
                if (match.id == candidate.id) {
                    notify("«${candidate.title}» уже есть в библиотеке")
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
                if (t is CancellationException) throw t
                notify("Не удалось связать источник: ${t.message ?: t::class.simpleName}")
            } finally {
                endBusy()
            }
        }
    }

    fun unlinkSource(manga: Manga, linkedId: String) {
        repo.unlinkManga(manga.id, linkedId)
        detail.value = repo.manga(detail.value?.id ?: manga.id) ?: detail.value
        notify("Связь источника удалена")
    }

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

    fun newChapterItems(): List<NewChapterItem> {
        val chapterById = repo.current.chapters.associateBy { it.id }
        return repo.mangas()
            .flatMap { manga ->
                manga.newChapterIds.mapNotNull { id ->
                    chapterById[id]?.takeIf { it.mangaId == manga.id }?.let { NewChapterItem(manga, it) }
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
                    val fresh = try {
                        refreshOneTracked(manga)
                    } catch (t: Throwable) {
                        if (t is CancellationException) throw t
                        0
                    }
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

    fun close() {
        trackingJob?.cancel()
        trackingJob = null
        trackingBusy.value = false
    }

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
}
