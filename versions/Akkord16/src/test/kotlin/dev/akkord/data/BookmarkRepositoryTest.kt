package dev.akkord.data

import dev.akkord.core.Chapter
import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

class BookmarkRepositoryTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun `chapter bookmark is persisted and can be removed`() {
        val repository = Repository(Store(directory))
        val manga = Manga(
            id = "local:bookmark-test",
            sourceId = "local",
            url = "",
            title = "Закладки",
            kind = ContentKind.MANGA,
        )
        val chapter = Chapter(
            id = "local:bookmark-test:1",
            mangaId = manga.id,
            url = "",
            name = "Глава 1",
        )
        repository.addManga(manga, listOf(chapter))

        repository.setBookmark(chapter.id, true, 7)
        assertTrue(repository.chapter(chapter.id)?.bookmark == true)
        assertTrue(repository.chapter(chapter.id)?.bookmarkPage == 7)

        repository.addManga(manga, listOf(chapter.copy(name = "Обновлённая глава")))
        assertTrue(repository.chapter(chapter.id)?.bookmark == true)
        assertTrue(repository.chapter(chapter.id)?.bookmarkPage == 7)

        val reloaded = Repository(Store(directory))
        assertTrue(reloaded.chapter(chapter.id)?.bookmark == true)
        assertTrue(reloaded.chapter(chapter.id)?.bookmarkPage == 7)

        reloaded.setBookmark(chapter.id, false)
        assertFalse(reloaded.chapter(chapter.id)?.bookmark == true)
        assertTrue(reloaded.chapter(chapter.id)?.bookmarkPage == null)
    }
}
