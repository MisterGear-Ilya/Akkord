package dev.akkord.data

import dev.akkord.core.BlockType
import dev.akkord.core.ContentKind
import dev.akkord.data.sources.LocalSource
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createDirectories
import kotlin.io.path.createTempDirectory
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LocalSourceTest {

    private val temp: Path = createTempDirectory("akkord-local-")
    private val source = LocalSource()
    private val oldRoot = source.root
    private val oldGalleryRoot = dev.akkord.data.sources.Sources.local.root

    @AfterTest
    fun restoreRoot() {
        // Источник глобальный: возвращаем прежнюю папку, чтобы не ломать другие тесты.
        source.root = oldRoot
        dev.akkord.data.sources.Sources.local.root = oldGalleryRoot
        temp.toFile().deleteRecursively()
    }

    private fun makeArchive(path: Path, entries: List<String>) {
        Files.createDirectories(path.parent)
        ZipOutputStream(Files.newOutputStream(path)).use { zip ->
            entries.forEach { name ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte()))
                zip.closeEntry()
            }
        }
    }

    private fun prepare() {
        val bookDir = temp.resolve("Книга").createDirectories()
        bookDir.resolve("роман.txt").writeText(
            buildString {
                for (n in 1..3) {
                    appendLine("Глава $n. Тест")
                    appendLine()
                    appendLine("Абзац главы $n — текст, достаточно длинный для проверки.")
                    appendLine()
                    appendLine("Второй абзац главы $n.")
                    appendLine()
                }
            },
            Charsets.UTF_8,
        )

        val mangaDir = temp.resolve("Манга").createDirectories()
        makeArchive(mangaDir.resolve("Глава 10.cbz"), listOf("стр 1.png", "стр 2.png", "стр 10.png"))
        makeArchive(mangaDir.resolve("Глава 1.cbz"), listOf("01.png", "02.png"))

        dev.akkord.data.sources.Sources.local.root = temp
        source.root = temp
    }

    @Test
    fun scansLibraryLikeMihonLocal() = runBlocking {
        prepare()

        val all = source.popular(0)
        assertEquals(2, all.size, "ожидались книга и манга, получено: ${all.map { it.title }}")

        val book = all.first { it.kind == ContentKind.BOOK }
        val manga = all.first { it.kind == ContentKind.MANGA }
        assertEquals("Книга", book.title)
        assertEquals(ContentKind.MANGA, manga.kind)

        val bookChapters = source.chapters(book)
        assertEquals(3, bookChapters.size)
        assertEquals(listOf(1.0, 2.0, 3.0), bookChapters.map { it.number })

        val payload = source.load(bookChapters.first())
        assertEquals(ContentKind.BOOK, payload.kind)
        assertEquals(BlockType.HEADING, payload.blocks.first().type)
        assertTrue(payload.blocks.size >= 3, "в главе мало блоков: ${payload.blocks.size}")
    }

    @Test
    fun sortsChaptersNaturallyAndListsPages() = runBlocking {
        prepare()
        val manga = source.popular(0).first { it.kind == ContentKind.MANGA }

        val chapters = source.chapters(manga)
        assertEquals(2, chapters.size)
        assertEquals(listOf(1.0, 10.0), chapters.map { it.number }, "главы должны идти числом, а не строкой")

        val payload = source.load(chapters.first { it.number == 10.0 })
        assertEquals(ContentKind.MANGA, payload.kind)
        assertEquals(3, payload.images.size)
        assertTrue(payload.images.first().contains("стр 1.png"), payload.images.first())
        assertTrue(payload.images.last().contains("стр 10.png"), payload.images.last())
    }
}
