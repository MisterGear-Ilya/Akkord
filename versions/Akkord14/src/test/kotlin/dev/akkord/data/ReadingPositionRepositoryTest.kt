package dev.akkord.data

import dev.akkord.core.Chapter
import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ReadingPositionRepositoryTest {

    @TempDir
    lateinit var directory: Path

    @Test
    fun `reading position and history are updated together`() {
        val repository = Repository(Store(directory))
        val manga = Manga(
            id = "manga-1",
            sourceId = "local",
            url = "local://manga-1",
            title = "Тестовая манга",
            kind = ContentKind.MANGA,
        )
        val chapter = Chapter(
            id = "chapter-1",
            mangaId = manga.id,
            url = "local://chapter-1",
            name = "Глава 1",
            pageCount = 10,
        )
        repository.addManga(manga, listOf(chapter))

        repository.saveReadingPosition(manga.id, chapter.id, 4, 10, addHistoryEntry = true)

        assertEquals(4, repository.chapter(chapter.id)?.lastPageRead)
        assertFalse(repository.chapter(chapter.id)?.read ?: true)
        assertEquals(4, repository.history().first().page)

        repository.saveReadingPosition(manga.id, chapter.id, 9, 10)

        assertTrue(repository.chapter(chapter.id)?.read == true)
        assertEquals(9, repository.history().first().page)
    }

    @Test
    fun `position is clamped and existing history remains limited to the chapter`() {
        val repository = Repository(Store(directory))
        val manga = Manga("manga-2", "local", "local://manga-2", "Книга", kind = ContentKind.BOOK)
        val chapter = Chapter("chapter-2", manga.id, "local://chapter-2", "Часть 1", pageCount = 5)
        repository.addManga(manga, listOf(chapter))

        repository.saveReadingPosition(manga.id, chapter.id, -3, 5, addHistoryEntry = true)
        repository.saveReadingPosition(manga.id, chapter.id, 99, 5)

        assertEquals(4, repository.chapter(chapter.id)?.lastPageRead)
        assertEquals(4, repository.history().first().page)
        assertEquals(1, repository.history().size)
    }

    @Test
    fun `concurrent repository mutations do not overwrite each other`() {
        val repository = Repository(Store(directory))
        val initialCategories = repository.current.categories.size
        val workers = 4
        val operationsPerWorker = 25
        val ready = CountDownLatch(workers)
        val start = CountDownLatch(1)
        val finished = CountDownLatch(workers)

        repeat(workers) {
            Thread {
                ready.countDown()
                start.await()
                repeat(operationsPerWorker) { repository.addCategory("Category") }
                finished.countDown()
            }.start()
        }

        assertTrue(ready.await(5, TimeUnit.SECONDS))
        start.countDown()
        assertTrue(finished.await(20, TimeUnit.SECONDS))
        val expected = initialCategories + workers * operationsPerWorker
        assertEquals(expected, repository.current.categories.size)
        assertEquals(
            expected,
            repository.current.categories.map { it.id }.distinct().size,
        )
    }
}
