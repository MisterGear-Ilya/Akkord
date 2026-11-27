package dev.akkord.ui

import dev.akkord.core.MangaFormat
import dev.akkord.core.ReadingMode
import kotlin.test.Test
import kotlin.test.assertEquals

class ReaderModeTest {
    @Test
    fun globalChoiceIsNotOverriddenByFormat() {
        // Пользователь включил «Компьютерный» — манхва тоже должна открываться
        // постранично, а не возвращаться в ленту из-за формата.
        assertEquals(ReadingMode.PAGED, resolveReadingMode(MangaFormat.MANHWA, null, ReadingMode.PAGED))
        assertEquals(ReadingMode.PAGED, resolveReadingMode(MangaFormat.MANHUA, null, ReadingMode.PAGED))
        assertEquals(ReadingMode.PAGED, resolveReadingMode(MangaFormat.WEBTOON, null, ReadingMode.PAGED))
    }

    @Test
    fun savedModeAlwaysOverridesGlobalDefault() {
        assertEquals(ReadingMode.PAGED, resolveReadingMode(MangaFormat.MANHWA, ReadingMode.PAGED, ReadingMode.WEBTOON))
        assertEquals(ReadingMode.WEBTOON, resolveReadingMode(MangaFormat.MANGA, ReadingMode.WEBTOON, ReadingMode.PAGED))
    }

    @Test
    fun fallbackIsUsedWhenTitleHasNoOwnMode() {
        assertEquals(ReadingMode.WEBTOON, resolveReadingMode(MangaFormat.MANHWA, null, ReadingMode.WEBTOON))
        assertEquals(ReadingMode.PAGED, resolveReadingMode(MangaFormat.MANGA, null, ReadingMode.PAGED))
        assertEquals(ReadingMode.WEBTOON, resolveReadingMode(MangaFormat.COMIC, null, ReadingMode.WEBTOON))
    }
}
