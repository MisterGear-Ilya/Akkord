package dev.akkord.data

import dev.akkord.audio.ChapterScore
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
        applySettings(_state.value.settings)
    }

    val current: AppState get() = _state.value
    val settings: Settings get() = _state.value.settings

    fun applySettings(value: Settings) {
        mutate { it.copy(settings = value) }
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
        val merged = if (existing == null) manga else manga.copy(
            addedAt = existing.addedAt,
            categoryIds = existing.categoryIds,
            libraryStatus = existing.libraryStatus,
            readingMode = manga.readingMode ?: existing.readingMode,
        )
        st.copy(
            mangas = if (existing == null) st.mangas + merged
            else st.mangas.map { if (it.id == manga.id) merged else it },
            chapters = st.chapters.filter { it.mangaId != manga.id } + preserve(chapters, st.chapters),
        )
    }

    fun updateManga(manga: Manga) = mutate { st ->
        st.copy(mangas = st.mangas.map { if (it.id == manga.id) manga else it })
    }

    fun removeManga(id: String) = mutate { st ->
        st.copy(
            mangas = st.mangas.filterNot { it.id == id },
            chapters = st.chapters.filterNot { it.mangaId == id },
            history = st.history.filterNot { it.mangaId == id },
            scores = st.scores.filterKeys { key -> st.chapters.none { it.mangaId == id && it.id == key } },
            offlineChapters = st.offlineChapters.filterKeys { key -> st.chapters.none { it.mangaId == id && it.id == key } },
        )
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
                )
            } ?: c
        }
    }

    // ------------------------------------------------------------------ главы

    fun markRead(chapterId: String, read: Boolean = true) = mutate { st ->
        st.copy(chapters = st.chapters.map { if (it.id == chapterId) it.copy(read = read) else it })
    }

    fun setBookmark(chapterId: String, bookmarked: Boolean, page: Int = 0) = mutate { st ->
        st.copy(chapters = st.chapters.map {
            if (it.id == chapterId) it.copy(
                bookmark = bookmarked,
                bookmarkPage = if (bookmarked) page.coerceAtLeast(0) else null,
            ) else it
        })
    }

    fun markPage(chapterId: String, page: Int, pages: Int) = mutate { st ->
        st.copy(
            chapters = st.chapters.map {
                if (it.id != chapterId) it
                else it.copy(
                    lastPageRead = page.coerceAtLeast(0),
                    pageCount = if (pages > 0) pages else it.pageCount,
                    read = it.read || (pages > 0 && page >= pages - 1),
                )
            },
        )
    }

    fun recordHistory(mangaId: String, chapterId: String, page: Int) = mutate { st ->
        val item = HistoryItem(mangaId, chapterId, System.currentTimeMillis(), page)
        st.copy(history = (listOf(item) + st.history.filterNot { it.chapterId == chapterId }).take(120))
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

    fun setLibraryStatus(mangaId: String, status: LibraryStatus) = mutate { st ->
        st.copy(mangas = st.mangas.map { if (it.id == mangaId) it.copy(libraryStatus = status) else it })
    }

    fun setReadingMode(mangaId: String, mode: ReadingMode) = mutate { st ->
        st.copy(mangas = st.mangas.map { if (it.id == mangaId) it.copy(readingMode = mode) else it })
    }

    // ------------------------------------------------------------- партитуры

    fun scoreFor(chapterId: String): ChapterScore? = _state.value.scores[chapterId]

    fun setScore(score: ChapterScore) = mutate { st ->
        st.copy(scores = st.scores + (score.chapterId to score))
    }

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

    private fun mutate(block: (AppState) -> AppState) {
        val next = block(_state.value)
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
