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

        assertIs<SuwayomiSource>(source)
        assertEquals("Com-X (RU)", source.name)
        assertFalse(Sources.all(suwayomiSources = listOf(extension)).any { it.id == ComXSource.DIRECT_ID })
        assertIs<ComXSource>(Sources.byId(ComXSource.DIRECT_ID, suwayomiSources = listOf(extension)))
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
