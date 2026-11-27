package dev.akkord.ui

import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import dev.akkord.core.MangaFormat
import dev.akkord.data.sources.ComXSource
import dev.akkord.data.sources.Sources
import dev.akkord.data.sources.SuwayomiSourceInfo
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SearchRulesTest {
    @Test
    fun `manhwa filter searches manga sources only`() {
        assertTrue(Sources.mangaDex.supportsSearchScope(null, MangaFormat.MANHWA))
        assertTrue(Sources.mangaLib.supportsSearchScope(ContentKind.MANGA, MangaFormat.MANHWA))
        assertTrue(Sources.mangaFire.supportsSearchScope(ContentKind.MANGA, MangaFormat.MANHWA))
        assertTrue(Sources.remanga.supportsSearchScope(ContentKind.MANGA, MangaFormat.MANHWA))
        assertFalse(Sources.mangaPill.supportsSearchScope(null, MangaFormat.MANHWA))
        assertTrue(Sources.mangaPill.supportsSearchScope(null, MangaFormat.MANGA), "MangaPill remains available for regular manga")
        assertFalse(Sources.gutenberg.supportsSearchScope(null, MangaFormat.MANHWA))
        assertFalse(Sources.internetArchive.supportsSearchScope(null, MangaFormat.MANHWA))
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
    fun `multi-select search accepts several formats and kinds`() {
        val manhwa = Manga(
            id = "test:manhwa",
            sourceId = "test",
            url = "",
            title = "Манхва",
            kind = ContentKind.MANGA,
            format = MangaFormat.MANHWA,
        )
        val book = Manga(
            id = "test:book",
            sourceId = "test",
            url = "",
            title = "Книга",
            kind = ContentKind.BOOK,
            format = MangaFormat.BOOK,
        )
        val kinds = setOf(ContentKind.MANGA, ContentKind.BOOK)
        val formats = setOf(MangaFormat.MANHWA, MangaFormat.MANGA, MangaFormat.BOOK)
        assertTrue(manhwa.matchesSearchScope(kinds, formats))
        assertTrue(book.matchesSearchScope(kinds, formats))
        assertFalse(manhwa.matchesSearchScope(setOf(ContentKind.BOOK), formats))
        assertFalse(book.matchesSearchScope(kinds, setOf(MangaFormat.MANHWA)))
    }

    @Test
    fun `one hundred results are split across enabled sources`() {
        val targets = allocateSearchBatchTargets(listOf("a", "b", "c"))
        assertEquals(100, targets.values.sum())
        assertEquals(listOf(34, 33, 33), targets.values.toList())
    }

    @Test
    fun `auto loading waits for the reader to scroll into the next batch`() {
        assertTrue(shouldAutoLoadMore(95, 99, -1, true, false, true))
        assertFalse(shouldAutoLoadMore(95, 199, 95, false, false, true))
        assertTrue(shouldAutoLoadMore(120, 199, 95, true, false, true))
        assertFalse(shouldAutoLoadMore(199, 199, 120, false, true, true))
        assertFalse(shouldAutoLoadMore(199, 199, 120, true, false, false))
        assertFalse(shouldAutoLoadMore(199, 199, 120, true, false, true, alreadyTriggeredDuringScroll = true))
        assertTrue(shouldRearmAutoLoad(40, 37, true))
        assertFalse(shouldRearmAutoLoad(95, 95, true), "a newly appended page must not rearm the loader")
        assertFalse(shouldRearmAutoLoad(95, 99, true))
        assertFalse(shouldRearmAutoLoad(-1, 99, true))
        assertFalse(shouldRearmAutoLoad(50, 40, false))
    }


    @Test
    fun `direct MangaLib and Senkuro adapters are not duplicated by Suwayomi`() {
        val extensions = listOf(
            SuwayomiSourceInfo("mangalib.pkg", "MangaLib (RU)", "ru", homeUrl = "https://mangalib.me"),
            SuwayomiSourceInfo("senkuro.pkg", "Senkuro (RU)", "ru", homeUrl = "https://senkuro.me"),
        )
        val all = Sources.all(suwayomiSources = extensions)
        assertEquals(1, all.count { it.name.contains("MangaLib", true) })
        assertEquals(1, all.count { it.name.contains("Senkuro", true) })
        assertTrue(Sources.byId("suwayomi:mangalib.pkg", suwayomiSources = extensions) != null)
    }


    @Test
    fun `unknown format metadata does not silently remove source results`() {
        val unknown = Manga("unknown-1", "com-x-direct", "1", "Unclassified title")
        val knownManhwa = Manga("manhwa-1", "mangadex", "2", "Manhwa title", format = MangaFormat.MANHWA)
        val knownManga = Manga("manga-1", "mangadex", "3", "Manga title", format = MangaFormat.MANGA)

        assertTrue(unknown.matchesSearchScope(ContentKind.MANGA, null))
        assertFalse(unknown.matchesSearchScope(ContentKind.MANGA, MangaFormat.MANHWA))
        assertTrue(knownManhwa.matchesSearchScope(ContentKind.MANGA, MangaFormat.MANHWA))
        assertFalse(knownManga.matchesSearchScope(ContentKind.MANGA, MangaFormat.MANHWA))
        assertTrue(ComXSource().supportsSearchScope(ContentKind.MANGA, MangaFormat.MANHWA))
    }

    @Test
    fun `source matching accepts canonical source ids and prefixed ids`() {
        val bySource = Manga("a", "suwayomi:comx", "1", "A")
        val byIdPrefix = Manga("suwayomi:comx:2", "legacy", "2", "B")

        assertTrue(bySource.belongsToSource("suwayomi:comx"))
        assertTrue(byIdPrefix.belongsToSource("suwayomi:comx"))
        assertFalse(bySource.belongsToSource("mangadex"))
    }

    @Test
    fun `source result normalization pins records to the queried source`() {
        val source = Sources.mangaDex
        val raw = Manga("remote-123", "legacy-source", "remote-123", "Title")
        val normalized = raw.normalizedForSource(source)

        assertEquals(source.id, normalized.sourceId)
        assertTrue(normalized.id.startsWith("${source.id}:"))
        assertEquals(normalized, normalized.normalizedForSource(source))
    }

    @Test
    fun `manhwa filter matches only manhwa records`() {
        val manhwa = Manga("1", "mangadex", "1", "Title", format = MangaFormat.MANHWA)
        val manga = Manga("2", "mangadex", "2", "Title", format = MangaFormat.MANGA)
        assertTrue(manhwa.matchesSearchScope(null, MangaFormat.MANHWA))
        assertFalse(manga.matchesSearchScope(null, MangaFormat.MANHWA))
    }
}


class FormatAwareQuotaTest {
    @Test
    fun `native format sources receive more of the global batch`() {
        val senkuro = dev.akkord.data.sources.SenkuroSource()
        val sources = listOf(Sources.mangaDex, Sources.mangaFire, Sources.mangaLib, Sources.remanga, senkuro)
        val targets = allocateFormatAwareSearchTargets(sources, 100, MangaFormat.MANHWA)
        assertEquals(100, targets.values.sum())
        // Источники с одинаковым весом должны получать почти одинаковую долю:
        // остаток от деления уходит одному из них, поэтому допускаем разницу в 1.
        assertTrue(
            kotlin.math.abs(
                targets.getValue(Sources.mangaDex.id) - targets.getValue(Sources.remanga.id),
            ) <= 1,
        )
        assertTrue(targets.getValue(Sources.mangaDex.id) > targets.getValue(senkuro.id))
    }
}
