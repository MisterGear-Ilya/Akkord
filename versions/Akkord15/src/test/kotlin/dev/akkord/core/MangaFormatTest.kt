package dev.akkord.core

import kotlin.test.Test
import kotlin.test.assertEquals

class MangaFormatTest {
    @Test
    fun detectsExplicitFormats() {
        assertEquals(MangaFormat.MANGA, detectMangaFormat("Manga"))
        assertEquals(MangaFormat.MANHWA, detectMangaFormat("Manhwa"))
        assertEquals(MangaFormat.MANHUA, detectMangaFormat("Manhua"))
        assertEquals(MangaFormat.WEBTOON, detectMangaFormat("Webtoon"))
        assertEquals(MangaFormat.LIGHT_NOVEL, detectMangaFormat("Light Novel"))
    }

    @Test
    fun recognizesCommonLanguageNames() {
        assertEquals(MangaFormat.MANHWA, detectMangaFormat(null, "Korean"))
        assertEquals(MangaFormat.MANHUA, detectMangaFormat(null, "Chinese"))
        assertEquals(MangaFormat.MANGA, detectMangaFormat(null, "Japanese"))
    }

    @Test
    fun originalLanguageOverridesGenericMangaLabel() {
        assertEquals(MangaFormat.MANHWA, detectMangaFormat("manga", "ko"))
        assertEquals(MangaFormat.MANHUA, detectMangaFormat("manga", "zh"))
        assertEquals(MangaFormat.MANGA, detectMangaFormat("manga", "ja"))
        assertEquals(MangaFormat.MANHWA, detectMangaFormat("Manhwa", "ja"))
    }

    @Test
    fun usesOriginalLanguageOnlyAsFallback() {
        assertEquals(MangaFormat.MANHWA, detectMangaFormat(null, "ko"))
        assertEquals(MangaFormat.MANHUA, detectMangaFormat(null, "zh"))
        assertEquals(MangaFormat.MANGA, detectMangaFormat(null, "ja"))
        assertEquals(MangaFormat.UNKNOWN, detectMangaFormat(null, "en"))
    }
    @Test
    fun genericMangaMetadataDoesNotClaimJapaneseOrigin() {
        assertEquals(MangaFormat.UNKNOWN, detectMangaFormatFromMetadata("Manga"))
        assertEquals(MangaFormat.UNKNOWN, detectMangaFormatFromMetadata("manga, action, fantasy", "en"))
        assertEquals(MangaFormat.MANGA, detectMangaFormatFromMetadata("Manga", "ja"))
        assertEquals(MangaFormat.MANHWA, detectMangaFormatFromMetadata("Manga", "ko"))
        assertEquals(MangaFormat.MANHUA, detectMangaFormatFromMetadata("Manga", "zh"))
        assertEquals(MangaFormat.MANHWA, detectMangaFormatFromMetadata("Korean manhwa"))
    }

}
