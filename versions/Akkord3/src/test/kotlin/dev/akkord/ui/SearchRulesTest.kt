package dev.akkord.ui

import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import dev.akkord.core.MangaFormat
import dev.akkord.data.sources.Sources
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SearchRulesTest {
    @Test
    fun `manhwa filter searches manga sources only`() {
        assertTrue(Sources.mangaDex.supportsSearchScope(null, MangaFormat.MANHWA))
        assertTrue(Sources.mangaLib.supportsSearchScope(ContentKind.MANGA, MangaFormat.MANHWA))
        assertFalse(Sources.gutenberg.supportsSearchScope(null, MangaFormat.MANHWA))
    }

    @Test
    fun `book formats select book catalog`() {
        assertTrue(Sources.gutenberg.supportsSearchScope(null, MangaFormat.BOOK))
        assertFalse(Sources.mangaDex.supportsSearchScope(null, MangaFormat.BOOK))
    }

    @Test
    fun `all content leaves source kinds unrestricted`() {
        assertNull(effectiveSearchKind(null, null))
        assertTrue(Sources.gutenberg.supportsSearchScope(null, null))
        assertTrue(Sources.mangaDex.supportsSearchScope(null, null))
    }

    @Test
    fun `manhwa filter matches only manhwa records`() {
        val manhwa = Manga("1", "mangadex", "1", "Title", format = MangaFormat.MANHWA)
        val manga = Manga("2", "mangadex", "2", "Title", format = MangaFormat.MANGA)
        assertTrue(manhwa.matchesSearchScope(null, MangaFormat.MANHWA))
        assertFalse(manga.matchesSearchScope(null, MangaFormat.MANHWA))
    }
}
