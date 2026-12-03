package dev.akkord.data.sources

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StandardEbooksSourceTest {

    private val source = StandardEbooksSource()

    @Test
    fun downloadLinkAsksTheSiteForTheActualEpub() {
        assertEquals(
            "https://standardebooks.org/ebooks/a/b/downloads/b.epub?source=download",
            source.withDownloadSource("https://standardebooks.org/ebooks/a/b/downloads/b.epub"),
        )
    }

    @Test
    fun downloadLinkKeepsExistingQueryAndDoesNotDuplicateMarker() {
        assertEquals(
            "https://standardebooks.org/download?x=1&source=download",
            source.withDownloadSource("https://standardebooks.org/download?x=1"),
        )
        assertEquals(
            "https://standardebooks.org/download?source=download",
            source.withDownloadSource("https://standardebooks.org/download?source=download"),
        )
    }

    @Test
    fun epubMagicRejectsTheHtmlDownloadPage() {
        val html = "<!DOCTYPE html><html><body>Your Download Has Started!</body></html>"
            .toByteArray(Charsets.UTF_8)
        assertFalse(source.isEpubBytes(html))
        assertTrue(source.isEpubBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00)))
    }
}
