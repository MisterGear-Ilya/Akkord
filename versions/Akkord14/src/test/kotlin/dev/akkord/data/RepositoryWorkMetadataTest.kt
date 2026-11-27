package dev.akkord.data

import dev.akkord.core.LibraryStatus
import dev.akkord.core.Manga
import dev.akkord.core.MangaLink
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

class RepositoryWorkMetadataTest {
    @TempDir
    lateinit var directory: Path

    private fun manga(id: String, sourceId: String, title: String) = Manga(
        id = id,
        sourceId = sourceId,
        url = "https://example.test/$id",
        title = title,
    )

    @Test
    fun `source metadata refresh preserves user library settings and links`() {
        val repository = Repository(Store(directory))
        val primary = manga("md:1", "mangadex", "Original title")
        val linked = manga("ml:2", "mangalib", "Original title")
        repository.addManga(primary, emptyList())
        repository.addManga(linked, emptyList())
        repository.linkManga(primary.id, linked)
        repository.setLibraryStatus(primary.id, LibraryStatus.READING)
        repository.toggleCategory(primary.id, 1L)
        repository.setTracked(primary.id, true)
        repository.recordNewChapters(primary.id, listOf("new-chapter"))

        repository.updateManga(primary.copy(title = "Updated metadata", description = "Fresh description"))

        val updated = repository.manga(primary.id)!!
        assertEquals("Updated metadata", updated.title)
        assertEquals("Fresh description", updated.description)
        assertEquals(LibraryStatus.READING, updated.libraryStatus)
        assertTrue(1L in updated.categoryIds)
        assertTrue(updated.tracked)
        assertEquals(listOf("new-chapter"), updated.newChapterIds)
        assertTrue(updated.links.any { it.mangaId == linked.id })

        val reloaded = Repository(Store(directory)).manga(primary.id)!!
        assertEquals(updated, reloaded)
    }

    @Test
    fun `old database without separateFrom remains readable`() {
        Files.createDirectories(directory)
        Files.writeString(
            directory.resolve("db.json"),
            """{"version":1,"mangas":[{"id":"old:1","sourceId":"local","url":"file:///book.epub","title":"Old book"}],"chapters":[]}""",
        )

        val loaded = Repository(Store(directory)).manga("old:1")!!

        assertTrue(loaded.separateFrom.isEmpty())
    }

    @Test
    fun `unlink remains separate after refresh and can be linked again`() {
        val repository = Repository(Store(directory))
        val first = manga("md:1", "mangadex", "Same title")
        val second = manga("ml:2", "mangalib", "Same title")
        repository.addManga(first, emptyList())
        repository.addManga(second, emptyList())
        repository.linkManga(first.id, second)

        repository.unlinkManga(first.id, second.id)
        repository.updateManga(first.copy(description = "Updated"))
        repository.addManga(second.copy(description = "Refreshed"), emptyList())

        assertTrue(first.id in repository.manga(second.id)!!.separateFrom)
        assertTrue(second.id in repository.manga(first.id)!!.separateFrom)
        assertEquals(2, groupLibrary(repository.mangas()).groups.size)

        val reloaded = Repository(Store(directory))
        assertTrue(first.id in reloaded.manga(second.id)!!.separateFrom)
        assertTrue(second.id in reloaded.manga(first.id)!!.separateFrom)
        assertEquals(2, groupLibrary(reloaded.mangas()).groups.size)

        repository.linkManga(first.id, repository.manga(second.id)!!)

        assertTrue(repository.manga(first.id)!!.separateFrom.none { it == second.id })
        assertTrue(repository.manga(second.id)!!.separateFrom.none { it == first.id })
        assertEquals(1, groupLibrary(repository.mangas()).groups.size)
    }

    @Test
    fun `work status updates every linked source in one repository operation`() {
        val repository = Repository(Store(directory))
        val first = manga("md:1", "mangadex", "Same title")
        val second = manga("ml:2", "mangalib", "Same title")
        repository.addManga(first, emptyList())
        repository.addManga(second, emptyList())
        repository.linkManga(first.id, second)

        repository.setLibraryStatusFor(setOf(first.id, second.id), LibraryStatus.READING)

        assertEquals(LibraryStatus.READING, repository.manga(first.id)!!.libraryStatus)
        assertEquals(LibraryStatus.READING, repository.manga(second.id)!!.libraryStatus)
    }

    @Test
    fun `removing a work removes its source records and chapter metadata`() {
        val repository = Repository(Store(directory))
        val first = manga("md:1", "mangadex", "Same title")
        val second = manga("ml:2", "mangalib", "Same title")
        repository.addManga(first, emptyList())
        repository.addManga(second, emptyList())
        repository.linkManga(first.id, second)

        repository.removeMangas(setOf(first.id, second.id))

        assertTrue(repository.mangas().isEmpty())
        assertTrue(repository.current.chapters.isEmpty())
    }

    @Test
    fun `removing a source record cleans reverse links`() {
        val repository = Repository(Store(directory))
        val primary = manga("md:1", "mangadex", "Same title")
        val linked = manga("ml:2", "mangalib", "Same title")
        repository.addManga(primary, emptyList())
        repository.linkManga(primary.id, linked)

        assertTrue(repository.manga(primary.id)!!.links.any { it.mangaId == linked.id })
        assertTrue(repository.manga(linked.id)!!.links.any { it.mangaId == primary.id })

        repository.removeManga(linked.id)

        assertFalse(repository.mangas().any { it.id == linked.id })
        assertTrue(repository.manga(primary.id)!!.links.none { it.mangaId == linked.id })
    }
}
