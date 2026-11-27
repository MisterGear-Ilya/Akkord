package dev.akkord.data

import dev.akkord.audio.ChapterScore
import dev.akkord.auth.Account
import dev.akkord.core.Category
import dev.akkord.core.Chapter
import dev.akkord.core.HistoryItem
import dev.akkord.core.LibraryStatus
import dev.akkord.core.Manga
import dev.akkord.core.ReadingMode
import dev.akkord.data.sources.Sources
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/** Единственная точка изменения состояния: всё пишется в Store сразу. */
class Repository(val store: Store = Store()) {

    private val initialState = store.load()
    private val _state = MutableStateFlow(initialState)
    val state: StateFlow<AppState> = _state.asStateFlow()
    private val _storageWarning = MutableStateFlow(store.loadWarning)
    val storageWarning: StateFlow<String?> = _storageWarning.asStateFlow()
    private var startupWarningPending = store.loadWarning != null

    fun acknowledgeStorageWarning() {
        startupWarningPending = false
        _storageWarning.value = null
    }

    init {
        configureLocalRoot(_state.value.settings)
    }

    val current: AppState get() = _state.value
    val settings: Settings get() = _state.value.settings

    fun applySettings(value: Settings) {
        if (_state.value.settings != value) mutate { it.copy(settings = value) }
        configureLocalRoot(value)
    }

    /** Сохраняет или сбрасывает локальную копию профиля Akkord ID. */
    fun setAccount(value: Account?) {
        if (_state.value.account != value) mutate { it.copy(account = value) }
    }

    private fun configureLocalRoot(value: Settings) {
        runCatching {
            if (value.libraryRoot.isNotBlank()) Sources.local.root = Paths.get(value.libraryRoot)
        }
        runCatching { Sources.local.ensureRoot() }
    }

    // ------------------------------------------------------------- библиотека

    fun mangas(): List<Manga> = _state.value.mangas
    fun manga(id: String): Manga? = _state.value.mangas.firstOrNull { it.id == id }
    fun inLibrary(id: String): Boolean = _state.value.mangas.any { it.id == id }

    fun chaptersOf(mangaId: String): List<Chapter> = _state.value.chapters
        .filter { it.mangaId == mangaId }
        .sortedWith(compareBy({ it.volume }, { it.number }, { it.name }))

    fun addManga(manga: Manga, chapters: List<Chapter>) = mutate { st ->
        val existing = st.mangas.firstOrNull { it.id == manga.id }
        val oldIds = st.chapters.filter { it.mangaId == manga.id }.mapTo(HashSet()) { it.id }
        val now = System.currentTimeMillis()
        val preserved = preserve(chapters, st.chapters).map { chapter ->
            when {
                chapter.discoveredAt > 0 -> chapter
                existing == null -> chapter.copy(discoveredAt = 0L)
                chapter.id in oldIds -> chapter.copy(discoveredAt = 0L)
                else -> chapter.copy(discoveredAt = now)
            }
        }
        val freshIds = preserved.filter { it.id !in oldIds }.map { it.id }
        val merged = if (existing == null) manga else manga.copy(
            addedAt = existing.addedAt,
            categoryIds = existing.categoryIds,
            libraryStatus = existing.libraryStatus,
            readingMode = manga.readingMode ?: existing.readingMode,
            links = (existing.links + manga.links).distinctBy { it.mangaId },
            separateFrom = (existing.separateFrom + manga.separateFrom).distinct()
                .filterNot { id -> (existing.links + manga.links).any { it.mangaId == id } },
            tracked = existing.tracked,
            lastCheckedAt = maxOf(existing.lastCheckedAt, manga.lastCheckedAt),
            newChapterIds = (existing.newChapterIds + freshIds).distinct(),
        )
        st.copy(
            mangas = if (existing == null) st.mangas + merged
            else st.mangas.map { if (it.id == manga.id) merged else it },
            chapters = st.chapters.filter { it.mangaId != manga.id } + preserved,
        )
    }

    /** Обновляет метаданные источника, не затирая пользовательские поля библиотеки. */
    fun updateManga(manga: Manga) = mutate { st ->
        val existing = st.mangas.firstOrNull { it.id == manga.id } ?: return@mutate st
        val merged = manga.copy(
            addedAt = existing.addedAt,
            categoryIds = existing.categoryIds,
            libraryStatus = existing.libraryStatus,
            readingMode = manga.readingMode ?: existing.readingMode,
            links = (existing.links + manga.links).distinctBy { it.mangaId },
            separateFrom = (existing.separateFrom + manga.separateFrom).distinct()
                .filterNot { id -> (existing.links + manga.links).any { it.mangaId == id } },
            tracked = existing.tracked,
            lastCheckedAt = maxOf(existing.lastCheckedAt, manga.lastCheckedAt),
            newChapterIds = (existing.newChapterIds + manga.newChapterIds).distinct(),
        )
        st.copy(mangas = st.mangas.map { if (it.id == manga.id) merged else it })
    }

    fun removeManga(id: String) = removeMangas(setOf(id))

    /** Удаляет несколько source-записей одного Work одной транзакцией Store. */
    fun removeMangas(ids: Set<String>) {
        if (ids.isEmpty()) return
        val removedChapterIds = _state.value.chapters
            .filter { it.mangaId in ids }
            .mapTo(HashSet()) { it.id }
        val offlineIds = removedChapterIds.filter { it in _state.value.offlineChapters }
        mutate { st ->
            st.copy(
                mangas = st.mangas.filterNot { it.id in ids }.map { manga ->
                    manga.copy(
                        links = manga.links.filterNot { it.mangaId in ids },
                        separateFrom = manga.separateFrom.filterNot { it in ids },
                    )
                },
                chapters = st.chapters.filterNot { it.mangaId in ids },
                history = st.history.filterNot { it.mangaId in ids },
                scores = st.scores.filterKeys { it !in removedChapterIds },
                offlineChapters = st.offlineChapters.filterKeys { it !in removedChapterIds },
                storyAnalyses = st.storyAnalyses.filterValues { it.mangaId !in ids },
            )
        }
        if (ids.none { id -> _state.value.mangas.any { it.id == id } }) {
            offlineIds.forEach(Media::removeOfflineChapter)
        }
    }

    private fun preserve(fresh: List<Chapter>, old: List<Chapter>): List<Chapter> {
        val byId = old.associateBy { it.id }
        return fresh.map { c ->
            byId[c.id]?.let { prev ->
                c.copy(
                    read = prev.read,
                    bookmark = prev.bookmark,
                    bookmarkPage = prev.bookmarkPage,
                    lastPageRead = prev.lastPageRead,
                    pageCount = if (c.pageCount > 0) c.pageCount else prev.pageCount,
                    sourceId = c.sourceId ?: prev.sourceId,
                    discoveredAt = prev.discoveredAt,
                    bookmarkNote = prev.bookmarkNote ?: c.bookmarkNote,
                    summary = prev.summary ?: c.summary,
                )
            } ?: c
        }
    }

    // ------------------------------------------------------------------ главы

    fun markRead(chapterId: String, read: Boolean = true) = mutate { st ->
        val chapter = st.chapters.firstOrNull { it.id == chapterId }
        st.copy(
            chapters = st.chapters.map { if (it.id == chapterId) it.copy(read = read) else it },
            // Прочитанная глава больше не «новая»: бейдж в «Новинках» должен уменьшаться.
            mangas = if (chapter == null) st.mangas else st.mangas.map {
                if (it.id == chapter.mangaId) it.copy(newChapterIds = it.newChapterIds - chapterId) else it
            },
        )
    }

    fun setBookmark(chapterId: String, bookmarked: Boolean, page: Int = 0, note: String? = null) = mutate { st ->
        st.copy(chapters = st.chapters.map {
            if (it.id == chapterId) it.copy(
                bookmark = bookmarked,
                bookmarkPage = if (bookmarked) page.coerceAtLeast(0) else null,
                bookmarkNote = if (bookmarked) note?.takeIf { n -> n.isNotBlank() } ?: it.bookmarkNote else null,
            ) else it
        })
    }

    fun setBookmarkNote(chapterId: String, note: String?) = mutate { st ->
        st.copy(chapters = st.chapters.map {
            if (it.id == chapterId) it.copy(bookmarkNote = note?.takeIf { n -> n.isNotBlank() }) else it
        })
    }

    /** Краткое содержание главы для напоминания о предыдущих событиях. */
    fun setChapterSummary(chapterId: String, summary: String?) = mutate { st ->
        st.copy(chapters = st.chapters.map {
            if (it.id == chapterId) it.copy(summary = summary?.takeIf { s -> s.isNotBlank() }) else it
        })
    }

    fun markPage(chapterId: String, page: Int, pages: Int) = mutate { st ->
        val chapter = st.chapters.firstOrNull { it.id == chapterId }
        st.copy(
            chapters = st.chapters.map {
                if (it.id != chapterId) it
                else it.copy(
                    lastPageRead = page.coerceAtLeast(0),
                    pageCount = if (pages > 0) pages else it.pageCount,
                    read = it.read || (pages > 0 && page >= pages - 1),
                )
            },
            mangas = if (chapter == null || (!chapter.read && (pages <= 0 || page < pages - 1))) st.mangas
            else st.mangas.map {
                if (it.id == chapter.mangaId) it.copy(newChapterIds = it.newChapterIds - chapterId) else it
            },
        )
    }

    fun recordHistory(mangaId: String, chapterId: String, page: Int) = mutate { st ->
        val item = HistoryItem(mangaId, chapterId, System.currentTimeMillis(), page)
        st.copy(history = (listOf(item) + st.history.filterNot { it.chapterId == chapterId }).take(120))
    }

    /** Обновляет прогресс главы и историю одной записью в Store. */
    fun saveReadingPosition(
        mangaId: String,
        chapterId: String,
        page: Int,
        pages: Int,
        addHistoryEntry: Boolean = false,
    ) = mutate { st ->
        val position = if (pages > 0) page.coerceIn(0, pages - 1) else page.coerceAtLeast(0)
        val chapter = st.chapters.firstOrNull { it.id == chapterId }
        val chapterFinished = pages > 0 && position >= pages - 1
        val updatedChapters = st.chapters.map {
            if (it.id != chapterId) it
            else it.copy(
                lastPageRead = position,
                pageCount = if (pages > 0) pages else it.pageCount,
                read = it.read || chapterFinished,
            )
        }
        val updatedMangas = if (chapter == null || (!chapter.read && !chapterFinished)) st.mangas
        else st.mangas.map {
            if (it.id == mangaId) it.copy(newChapterIds = it.newChapterIds - chapterId) else it
        }
        val updatedHistory = if (addHistoryEntry) {
            val item = HistoryItem(mangaId, chapterId, System.currentTimeMillis(), position)
            (listOf(item) + st.history.filterNot { it.chapterId == chapterId }).take(120)
        } else {
            st.history.map {
                if (it.mangaId == mangaId && it.chapterId == chapterId) it.copy(page = position) else it
            }
        }
        st.copy(chapters = updatedChapters, mangas = updatedMangas, history = updatedHistory)
    }

    fun updateHistoryPosition(mangaId: String, chapterId: String, page: Int) = mutate { st ->
        st.copy(
            history = st.history.map {
                if (it.mangaId == mangaId && it.chapterId == chapterId) it.copy(page = page.coerceAtLeast(0)) else it
            },
        )
    }

    fun history(): List<HistoryItem> = _state.value.history

    fun offlinePayload(chapterId: String) = _state.value.offlineChapters[chapterId]

    fun saveOfflinePayload(chapterId: String, payload: dev.akkord.core.ChapterPayload) = mutate { st ->
        st.copy(offlineChapters = st.offlineChapters + (chapterId to payload))
    }

    fun removeOfflinePayload(chapterId: String) {
        mutate { st -> st.copy(offlineChapters = st.offlineChapters - chapterId) }
        if (chapterId !in _state.value.offlineChapters) Media.removeOfflineChapter(chapterId)
    }

    fun isOffline(chapterId: String): Boolean = chapterId in _state.value.offlineChapters

    fun chapter(id: String): Chapter? = _state.value.chapters.firstOrNull { it.id == id }

    // ------------------------------------------------------------ категории

    fun addCategory(name: String) = mutate { st ->
        val id = (st.categories.maxOfOrNull { it.id } ?: 0L) + 1
        st.copy(categories = st.categories + Category(id, name.trim(), st.categories.size))
    }

    fun toggleCategory(mangaId: String, categoryId: Long) = mutate { st ->
        st.copy(
            mangas = st.mangas.map { m ->
                if (m.id != mangaId) m
                else m.copy(
                    categoryIds = if (categoryId in m.categoryIds) m.categoryIds - categoryId
                    else m.categoryIds + categoryId,
                )
            },
        )
    }

    // -------------------------------------------------- личный статус чтения

    fun setLibraryStatus(mangaId: String, status: LibraryStatus) =
        setLibraryStatusFor(setOf(mangaId), status)

    /** Меняет пользовательский статус у всех source-записей одного Work атомарно. */
    fun setLibraryStatusFor(mangaIds: Set<String>, status: LibraryStatus) = mutate { st ->
        if (mangaIds.isEmpty()) st
        else st.copy(mangas = st.mangas.map {
            if (it.id in mangaIds) it.copy(libraryStatus = status) else it
        })
    }

    fun setReadingMode(mangaId: String, mode: ReadingMode) = mutate { st ->
        st.copy(mangas = st.mangas.map { if (it.id == mangaId) it.copy(readingMode = mode) else it })
    }

    // ------------------------------------------------- отслеживание и ссылки

    /** Включает или выключает слежение за новыми главами. */
    fun setTracked(mangaId: String, tracked: Boolean) = mutate { st ->
        st.copy(mangas = st.mangas.map {
            if (it.id != mangaId) it
            else it.copy(
                tracked = tracked,
                newChapterIds = if (tracked) it.newChapterIds else emptyList(),
            )
        })
    }

    /** Отмечает время последней проверки новых глав. */
    fun markChecked(mangaId: String, at: Long = System.currentTimeMillis()) = mutate { st ->
        st.copy(mangas = st.mangas.map { if (it.id == mangaId) it.copy(lastCheckedAt = at) else it })
    }

    /**
     * Связывает запись из другого источника с существующей. Ссылка хранится с
     * обеих сторон, чтобы группировка работала независимо от того, с какой
     * карточки пользователь начал.
     */
    fun linkManga(primaryId: String, linked: Manga) = mutate { st ->
        val primary = st.mangas.firstOrNull { it.id == primaryId } ?: return@mutate st
        val existingLinked = st.mangas.firstOrNull { it.id == linked.id }
        if (primary.kind != (existingLinked ?: linked).kind) return@mutate st
        val primaryLink = dev.akkord.core.MangaLink(
            mangaId = linked.id,
            sourceId = linked.sourceId,
            title = linked.title,
            url = linked.url,
        )
        val backLink = dev.akkord.core.MangaLink(
            mangaId = primary.id,
            sourceId = primary.sourceId,
            title = primary.title,
            url = primary.url,
        )
        val base = if (st.mangas.any { it.id == linked.id }) st.mangas
        else st.mangas + linked.copy(links = listOf(backLink))
        st.copy(
            mangas = base.map { manga ->
                when (manga.id) {
                    primaryId -> manga.copy(
                        links = (manga.links.filterNot { it.mangaId == linked.id } + primaryLink).distinctBy { it.mangaId },
                        separateFrom = manga.separateFrom - linked.id,
                    )
                    linked.id -> manga.copy(
                        links = (manga.links.filterNot { it.mangaId == primary.id } + backLink).distinctBy { it.mangaId },
                        separateFrom = manga.separateFrom - primary.id,
                    )
                    else -> manga
                }
            },
        )
    }

    /** Убирает связь между двумя записями (в обе стороны). */
    fun unlinkManga(firstId: String, secondId: String) = mutate { st ->
        st.copy(mangas = st.mangas.map { manga ->
            when (manga.id) {
                firstId -> manga.copy(
                    links = manga.links.filterNot { it.mangaId == secondId },
                    separateFrom = (manga.separateFrom + secondId).distinct(),
                )
                secondId -> manga.copy(
                    links = manga.links.filterNot { it.mangaId == firstId },
                    separateFrom = (manga.separateFrom + firstId).distinct(),
                )
                else -> manga
            }
        })
    }

    /** Записывает, что главы найдены; новые попадают в список «новинок». */
    fun recordNewChapters(mangaId: String, newIds: List<String>) = mutate { st ->
        st.copy(mangas = st.mangas.map {
            if (it.id == mangaId) it.copy(newChapterIds = (it.newChapterIds + newIds).distinct())
            else it
        })
    }

    fun clearNewChapters(mangaId: String) = mutate { st ->
        st.copy(mangas = st.mangas.map { if (it.id == mangaId) it.copy(newChapterIds = emptyList()) else it })
    }

    // ------------------------------------------------------------- партитуры

    fun scoreFor(chapterId: String): ChapterScore? = _state.value.scores[chapterId]

    fun setScore(score: ChapterScore) = mutate { st ->
        st.copy(scores = st.scores + (score.chapterId to score))
    }

    // --------------------------------------------------------- Story Intelligence

    fun storyAnalysis(cacheKey: String): StoryAnalysisCache? = _state.value.storyAnalyses[cacheKey]

    fun storyAnalysesFor(mangaId: String, chapterIds: Set<String>): List<StoryAnalysisCache> =
        _state.value.storyAnalyses.values
            .filter { it.mangaId == mangaId && it.chapterId in chapterIds }
            .sortedBy { it.analyzedAt }

    /** Храним ограниченное число результатов, чтобы AI-кэш не разрастался бесконечно. */
    fun saveStoryAnalysis(analysis: StoryAnalysisCache) = mutate { st ->
        val replaced = st.storyAnalyses.filterValues { old ->
            old.mangaId != analysis.mangaId || old.chapterId != analysis.chapterId ||
                old.model != analysis.model || old.promptVersion != analysis.promptVersion ||
                old.spoilerProtected != analysis.spoilerProtected
        }
        val updated = replaced + (analysis.cacheKey to analysis)
        val bounded = if (updated.size <= 300) updated else updated.values
            .sortedByDescending { it.analyzedAt }
            .take(300)
            .associateBy { it.cacheKey }
        st.copy(storyAnalyses = bounded)
    }

    fun clearStoryAnalyses(mangaId: String? = null) = mutate { st ->
        val remaining = if (mangaId == null) emptyMap() else st.storyAnalyses.filterValues { it.mangaId != mangaId }
        st.copy(storyAnalyses = remaining)
    }

    // ---------------------------------------------------------- AI-жанры музыки

    fun musicGenre(path: String, fingerprint: String): MusicGenreRecord? =
        _state.value.musicGenres[path]?.takeIf { it.fingerprint == fingerprint }

    fun saveMusicGenre(path: String, record: MusicGenreRecord) = mutate { st ->
        val updated = st.musicGenres + (path to record)
        val bounded = if (updated.size <= 5_000) updated else updated.entries
            .sortedByDescending { it.value.analyzedAt }
            .take(5_000)
            .associate { it.toPair() }
        st.copy(musicGenres = bounded)
    }

    fun clearMusicGenres() = mutate { st -> st.copy(musicGenres = emptyMap()) }

    // ---------------------------------------------------------------- бэкапы

    fun exportBackup(): String = Backup.exportOwn(_state.value)

    fun exportBackupTo(path: Path) {
        Files.writeString(path, exportBackup(), Charsets.UTF_8)
    }

    fun importBackupFile(path: Path): String {
        val text = Files.readString(path, Charsets.UTF_8)

        Backup.importOwn(text)?.let { incoming ->
            mutate { st ->
                st.copy(
                    mangas = union(st.mangas + incoming.mangas) { it.id },
                    chapters = union(st.chapters + incoming.chapters) { it.id },
                    scores = st.scores + incoming.scores,
                    offlineChapters = st.offlineChapters + incoming.offlineChapters,
                    storyAnalyses = (st.storyAnalyses + incoming.storyAnalyses).entries
                        .sortedByDescending { it.value.analyzedAt }.take(300).associate { it.toPair() },
                    musicGenres = (st.musicGenres + incoming.musicGenres).entries
                        .sortedByDescending { it.value.analyzedAt }.take(5_000).associate { it.toPair() },
                    history = (incoming.history + st.history).distinctBy { it.chapterId }.take(120),
                    categories = union(st.categories + incoming.categories) { it.id },
                )
            }
            return "Импортировано тайтлов: ${incoming.mangas.size}"
        }

        val mihon = Backup.importMihon(text) ?: return "Формат бэкапа не распознан"
        mutate { st ->
            st.copy(
                mangas = union(st.mangas + mihon.mangas) { it.id },
                chapters = union(st.chapters + mihon.chapters) { it.id },
            )
        }
        return "Импортировано из Mihon: ${mihon.mangas.size} тайтлов"
    }

    private fun <T> union(items: List<T>, key: (T) -> Any): List<T> =
        items.reversed().distinctBy(key).reversed()

    // ------------------------------------------------------------- служебное

    @Synchronized
    private fun mutate(block: (AppState) -> AppState) {
        val current = _state.value
        val next = block(current)
        if (next == current) return
        try {
            store.save(next)
            _state.value = next
            if (!startupWarningPending) _storageWarning.value = null
        } catch (t: Exception) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            _storageWarning.value = t.message?.takeIf { it.isNotBlank() }
                ?: "Не удалось сохранить изменения в локальную базу Akkord"
        }
    }
}
