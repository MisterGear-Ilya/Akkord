package dev.akkord.data.sources

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SourceRoutingTest {

    @Test
    fun installedComXExtensionIsUsedThroughSuwayomi() {
        val extension = SuwayomiSourceInfo(
            id = "com-x-extension",
            name = "Com-X (RU)",
            lang = "ru",
            homeUrl = "https://com-x.life",
        )

        val source = Sources.all(suwayomiSources = listOf(extension))
            .first { it.id == "suwayomi:com-x-extension" }

        assertIs<ComXSource>(source)
        assertEquals("Com-X (RU)", source.name)
        assertFalse(Sources.all(suwayomiSources = listOf(extension)).any { it is SuwayomiSource })
        assertIs<ComXSource>(Sources.byId("suwayomi:com-x-extension", suwayomiSources = listOf(extension)))
        assertEquals(44, ComXParser.categoryIdForFormat(dev.akkord.core.MangaFormat.MANHWA))
    }


    @Test
    fun installedMangaFireExtensionReplacesBrokenDirectApi() {
        val extension = SuwayomiSourceInfo(
            id = "mangafire-extension",
            name = "MangaFire (EN)",
            lang = "en",
            homeUrl = "https://mangafire.to",
        )

        val sources = Sources.all(suwayomiSources = listOf(extension))
        assertFalse(sources.any { it.id == "mangafire" })
        assertIs<SuwayomiSource>(sources.first { it.id == "suwayomi:mangafire-extension" })
    }


    @Test
    fun mangafireExtensionCanBeRecognizedBySourceId() {
        val extension = SuwayomiSourceInfo(
            id = "mangafire-extension-en",
            name = "EN Manga Source",
            lang = "en",
            homeUrl = "https://example.org",
        )
        val sources = Sources.all(suwayomiSources = listOf(extension))
        assertFalse(sources.any { it.id == "mangafire" })
        assertIs<SuwayomiSource>(sources.first { it.id == "suwayomi:mangafire-extension-en" })
    }

    @Test
    fun directComXIsKeptAsFallbackWhenNoExtensionIsInstalled() {
        assertTrue(Sources.all(suwayomiSources = emptyList()).any { it.id == ComXSource.DIRECT_ID })
    }


}
