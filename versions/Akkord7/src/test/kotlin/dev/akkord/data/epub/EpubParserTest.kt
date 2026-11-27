package dev.akkord.data.epub

import dev.akkord.core.BlockType
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class EpubParserTest {

    private val temp: Path = createTempDirectory("akkord-epub-")

    @AfterTest
    fun cleanup() {
        temp.toFile().deleteRecursively()
    }

    private fun put(zip: ZipOutputStream, name: String, text: String) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(text.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    private fun buildEpub(): Path {
        val path = temp.resolve("книга.epub")
        ZipOutputStream(Files.newOutputStream(path)).use { zip ->
            put(zip, "mimetype", "application/epub+zip")
            put(
                zip,
                "META-INF/container.xml",
                """<?xml version="1.0"?>
                <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                  <rootfiles>
                    <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
                  </rootfiles>
                </container>""",
            )
            put(
                zip,
                "OEBPS/content.opf",
                """<?xml version="1.0" encoding="utf-8"?>
                <package xmlns="http://www.idpf.org/2007/opf" version="2.0">
                  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:title>Тестовая книга</dc:title>
                    <dc:creator>Иван Автор</dc:creator>
                    <dc:description>&lt;p&gt;Краткое описание.&lt;/p&gt;</dc:description>
                  </metadata>
                  <manifest>
                    <item id="c1" href="ch1.xhtml" media-type="application/xhtml+xml"/>
                    <item id="c2" href="ch2.xhtml" media-type="application/xhtml+xml"/>
                    <item id="cover" href="img/cover.jpg" media-type="image/jpeg" properties="cover-image"/>
                  </manifest>
                  <spine>
                    <itemref idref="c1"/>
                    <itemref idref="c2"/>
                  </spine>
                </package>""",
            )
            put(
                zip,
                "OEBPS/ch1.xhtml",
                """<?xml version="1.0" encoding="utf-8"?>
                <html xmlns="http://www.w3.org/1999/xhtml"><body>
                  <h1>Глава 1</h1>
                  <p>Первый абзац с <b>выделением</b> внутри.</p>
                  <p><img src="img/pic.jpg" alt="картинка"/></p>
                  <blockquote>Цитата из главы.</blockquote>
                  <ul><li>Пункт списка</li></ul>
                </body></html>""",
            )
            put(
                zip,
                "OEBPS/ch2.xhtml",
                """<?xml version="1.0" encoding="utf-8"?>
                <html xmlns="http://www.w3.org/1999/xhtml"><body>
                  <h2>Глава 2</h2>
                  <p>Абзац один.</p>
                  <p>Абзац два.</p>
                </body></html>""",
            )
            put(zip, "OEBPS/img/cover.jpg", "not-a-real-jpeg")
            put(zip, "OEBPS/img/pic.jpg", "not-a-real-jpeg")
        }
        return path
    }

    @Test
    fun readsMetadataSpineAndBlocks() {
        val path = buildEpub()
        val epub = EpubParser.parse(path)

        assertEquals("Тестовая книга", epub.title)
        assertTrue(epub.author?.contains("Автор") == true, "автор: ${epub.author}")
        assertEquals("Краткое описание.", epub.description)
        assertNotNull(epub.coverRef)
        assertTrue(epub.coverRef!!.startsWith("zip:"), epub.coverRef)

        assertEquals(2, epub.parts.size, "в spine две части: ${epub.parts.map { it.title }}")
        val first = epub.parts[0]
        assertEquals("Глава 1", first.title)
        assertEquals(BlockType.HEADING, first.blocks.first().type)
        assertTrue(first.blocks.any { it.text.contains("Первый абзац") })

        val image = first.blocks.firstOrNull { it.type == BlockType.IMAGE }
        assertNotNull(image, "картинка не попала в разбор")
        assertTrue(image.imageRef!!.endsWith("!OEBPS/img/pic.jpg"), image.imageRef)

        assertTrue(first.blocks.any { it.type == BlockType.QUOTE }, "цитата потерялась")
        assertTrue(first.blocks.any { it.text.startsWith("•") }, "пункт списка потерялся")

        val second = epub.parts[1]
        assertEquals("Глава 2", second.title)
        assertEquals(2, second.blocks.count { it.type == BlockType.PARAGRAPH })
    }

    @Test
    fun rejectsDoctypeAndExternalEntities() {
        val path = temp.resolve("unsafe.epub")
        ZipOutputStream(Files.newOutputStream(path)).use { zip ->
            put(zip, "mimetype", "application/epub+zip")
            put(
                zip,
                "META-INF/container.xml",
                """<?xml version="1.0"?>
                <!DOCTYPE container [<!ENTITY xxe SYSTEM "file:///etc/passwd">]>
                <container><rootfiles><rootfile full-path="OEBPS/content.opf"/></rootfiles>&xxe;</container>""",
            )
        }

        kotlin.test.assertFails { EpubParser.parse(path) }
    }

    @Test
    fun cacheReturnsSameInstance() {
        val path = buildEpub()
        val a = EpubParser.parse(path)
        val b = EpubParser.parse(path)
        assertTrue(a === b, "повторный разбор должен браться из кэша")
    }
}
