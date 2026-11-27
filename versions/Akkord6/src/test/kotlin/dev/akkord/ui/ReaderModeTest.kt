package dev.akkord.ui

import dev.akkord.core.MangaFormat
import dev.akkord.core.ReadingMode
import kotlin.test.Test
import kotlin.test.assertEquals

class ReaderModeTest {
    @Test
    fun verticalFormatsDefaultToContinuousReader() {
        assertEquals(ReadingMode.WEBTOON, resolveReadingMode(MangaFormat.MANHWA, null, ReadingMode.PAGED))
        assertEquals(ReadingMode.WEBTOON, resolveReadingMode(MangaFormat.MANHUA, null, ReadingMode.PAGED))
        assertEquals(ReadingMode.WEBTOON, resolveReadingMode(MangaFormat.WEBTOON, null, ReadingMode.PAGED))
    }

    @Test
    fun savedModeAlwaysOverridesAutomaticDefault() {
        assertEquals(ReadingMode.PAGED, resolveReadingMode(MangaFormat.MANHWA, ReadingMode.PAGED, ReadingMode.WEBTOON))
        assertEquals(ReadingMode.WEBTOON, resolveReadingMode(MangaFormat.MANGA, ReadingMode.WEBTOON, ReadingMode.PAGED))
    }

    @Test
    fun regularMangaUsesGlobalDefault() {
        assertEquals(ReadingMode.PAGED, resolveReadingMode(MangaFormat.MANGA, null, ReadingMode.PAGED))
        assertEquals(ReadingMode.WEBTOON, resolveReadingMode(MangaFormat.COMIC, null, ReadingMode.WEBTOON))
    }
}
