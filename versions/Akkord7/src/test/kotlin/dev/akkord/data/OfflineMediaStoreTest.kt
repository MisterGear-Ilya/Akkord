package dev.akkord.data

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

class OfflineMediaStoreTest {

    @TempDir
    lateinit var directory: Path

    private fun pngLike(): ByteArray = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        0x00, 0x00, 0x00, 0x00,
    )

    @Test
    fun `saved pages remain in persistent chapter storage and can be removed`() {
        val store = OfflineMediaStore(directory.resolve("offline").resolve("chapters"))
        val page = store.savePage("chapter-42", 0, pngLike())

        assertTrue(Files.exists(page))
        assertEquals(pngLike().size.toLong(), store.chapterSize("chapter-42"))
        assertEquals(pngLike().toList(), Files.readAllBytes(page).toList())

        store.removeChapter("chapter-42")

        assertFalse(Files.exists(page))
        assertEquals(0L, store.chapterSize("chapter-42"))
    }

    @Test
    fun `same page index is replaced atomically`() {
        val store = OfflineMediaStore(directory.resolve("offline"))
        val first = pngLike()
        val second = pngLike().also { it[it.lastIndex] = 1 }

        val path1 = store.savePage("chapter", 3, first)
        val path2 = store.savePage("chapter", 3, second)

        assertEquals(path1, path2)
        assertEquals(second.toList(), Files.readAllBytes(path2).toList())
        assertEquals(1L, Files.list(path2.parent).use { it.count() })
    }

    @Test
    fun `invalid image data is rejected`() {
        val store = OfflineMediaStore(directory.resolve("offline"))

        kotlin.test.assertFailsWith<IllegalArgumentException> {
            store.savePage("chapter", 0, ByteArray(128) { 1 })
        }
    }
}
