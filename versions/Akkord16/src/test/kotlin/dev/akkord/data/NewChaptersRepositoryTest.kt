package dev.akkord.data

import dev.akkord.core.Chapter
import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

class NewChaptersRepositoryTest {

    @TempDir
    lateinit var directory: Path

    private fun manga(id: String = "mangadex:1") = Manga(
        id = id,
        sourceId = "mangadex",
        url = "",
        title = "Новинки",
        kind = ContentKind.MANGA,
    )

    private fun chapter(number: Int, mangaId: String = "mangadex:1") = Chapter(
        id = "$mangaId:$number",
        mangaId = mangaId,
        url = "https://example/$number",
        name = "Глава $number",
        number = number.toDouble(),
    )

    @Test
    fun `first add does not mark existing chapters as new`() {
        val repo = Repository(Store(directory))
        val title = manga()
        repo.addManga(title, listOf(chapter(1), chapter(2)))

        assertTrue(repo.manga(title.id)?.newChapterIds.orEmpty().isEmpty())
        assertTrue(repo.chaptersOf(title.id).all { it.discoveredAt == 0L })
    }

    @Test
    fun `repeated add records only genuinely new chapters`() {
        val repo = Repository(Store(directory))
        val title = manga()
        repo.addManga(title, listOf(chapter(1), chapter(2)))
        repo.addManga(title, listOf(chapter(1), chapter(2), chapter(3)))

        assertEquals(listOf("${title.id}:3"), repo.manga(title.id)?.newChapterIds)
        val discovered = repo.chapter("${title.id}:3")?.discoveredAt ?: 0L
        assertTrue(discovered > 0L)
    }

    @Test
    fun `opening a new chapter as read clears its badge`() {
        val repo = Repository(Store(directory))
        val title = manga()
        repo.addManga(title, listOf(chapter(1)))
        repo.addManga(title, listOf(chapter(1), chapter(2)))
        assertEquals(1, repo.manga(title.id)?.newChapterIds?.size)

        repo.markRead("${title.id}:2", true)
        assertTrue(repo.manga(title.id)?.newChapterIds.orEmpty().isEmpty())
    }

    @Test
    fun `tracking flag survives chapter refresh`() {
        val repo = Repository(Store(directory))
        val title = manga()
        repo.addManga(title, listOf(chapter(1)))
        repo.setTracked(title.id, true)

        repo.addManga(title, listOf(chapter(1), chapter(2)))

        assertTrue(repo.manga(title.id)?.tracked == true)
        assertFalse(repo.manga(title.id)?.newChapterIds.orEmpty().isEmpty())
    }

    @Test
    fun `markChecked stores timestamp`() {
        val repo = Repository(Store(directory))
        val title = manga()
        repo.addManga(title, listOf(chapter(1)))
        repo.markChecked(title.id, 123_456L)
        assertEquals(123_456L, repo.manga(title.id)?.lastCheckedAt)
    }

    @Test
    fun `linking sources is mutual and persists`() {
        val repo = Repository(Store(directory))
        val first = manga("mangadex:1")
        val second = Manga(
            id = "mangalib:2",
            sourceId = "mangalib",
            url = "",
            title = "Новинки",
            kind = ContentKind.MANGA,
        )
        repo.addManga(first, listOf(chapter(1)))
        repo.linkManga(first.id, second)

        assertTrue(repo.manga(second.id) != null)
        assertTrue(repo.manga(first.id)?.links.orEmpty().any { it.mangaId == second.id })
        assertTrue(repo.manga(second.id)?.links.orEmpty().any { it.mangaId == first.id })

        val reloaded = Repository(Store(directory))
        assertTrue(reloaded.manga(first.id)?.links.orEmpty().any { it.mangaId == second.id })
    }

    @Test
    fun `bookmark note and summary survive chapter refresh`() {
        val repo = Repository(Store(directory))
        val title = manga()
        repo.addManga(title, listOf(chapter(1)))
        repo.setBookmark("${title.id}:1", true, 3, "Важный момент")
        repo.setChapterSummary("${title.id}:1", "Краткое содержание")

        repo.addManga(title, listOf(chapter(1).copy(name = "Глава 1 (обновлено)")))

        assertEquals("Важный момент", repo.chapter("${title.id}:1")?.bookmarkNote)
        assertEquals("Краткое содержание", repo.chapter("${title.id}:1")?.summary)
    }

    @Test
    fun `clearing new chapters hides them from the feed`() {
        val repo = Repository(Store(directory))
        val title = manga()
        repo.addManga(title, listOf(chapter(1)))
        repo.addManga(title, listOf(chapter(1), chapter(2)))
        repo.clearNewChapters(title.id)
        assertTrue(repo.manga(title.id)?.newChapterIds.orEmpty().isEmpty())
    }
}
