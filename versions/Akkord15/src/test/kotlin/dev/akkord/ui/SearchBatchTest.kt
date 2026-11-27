package dev.akkord.ui

import dev.akkord.core.Chapter
import dev.akkord.core.ChapterPayload
import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import dev.akkord.core.MangaFormat
import dev.akkord.data.sources.Source
import dev.akkord.data.sources.FormatAwareSource
import dev.akkord.data.sources.ContinueFormatSearchOnEmpty
import dev.akkord.data.sources.FormatMetadataSource
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SearchBatchTest {

    @Test
    fun catalogLoadingStateIsIndependentFromGeneralBusyState() {
        val vm = AppViewModel(autoImportLocal = false, autoConnectServices = false)
        try {
            vm.busy.value = true
            assertFalse(vm.catalogBusy.value)

            vm.catalogBusy.value = true
            assertTrue(vm.busy.value)
        } finally {
            vm.close()
        }
    }

    @Test
    fun loadsOneHundredPerBatchAndKeepsPageOverflowForNextScroll() = runBlocking {
        val vm = AppViewModel(autoImportLocal = false, autoConnectServices = false)
        val source = PagedManhwaSource(total = 140)
        val first = vm.fetchSourcePages(source, null, 0, ContentKind.MANGA, MangaFormat.MANHWA)

        assertEquals(100, first.items.size)
        assertEquals(4, first.pagesLoaded)
        assertEquals(20, first.pendingItems.size)
        assertTrue(first.hasMore)

        val second = vm.fetchSourcePages(
            source,
            null,
            first.pagesLoaded,
            ContentKind.MANGA,
            MangaFormat.MANHWA,
            first.pendingItems,
        )

        assertEquals(40, second.items.size)
        assertEquals(140, (first.items + second.items).map { it.id }.distinct().size)
        assertTrue(!second.hasMore)
    }

    @Test
    fun stopsRequestingAnExhaustedSource() = runBlocking {
        val vm = AppViewModel(autoImportLocal = false, autoConnectServices = false)
        val source = PagedManhwaSource(total = 20)
        val first = vm.fetchSourcePages(source, null, 0, ContentKind.MANGA, MangaFormat.MANHWA)

        assertEquals(20, first.items.size)
        // Одна страница с результатами и один пустой запрос, подтверждающий конец.
        assertEquals(2, first.pagesLoaded)
        assertTrue(!first.hasMore)

        val second = vm.fetchSourcePages(
            source,
            null,
            first.pagesLoaded,
            ContentKind.MANGA,
            MangaFormat.MANHWA,
            allowFetch = false,
        )
        assertTrue(second.items.isEmpty())
        assertEquals(0, second.pagesLoaded)
        assertTrue(!second.hasMore)
    }

    @Test
    fun continuesPastTenPagesToCollectOneHundredMatchingManhwa() = runBlocking {
        val vm = AppViewModel(autoImportLocal = false, autoConnectServices = false)
        val source = SparseManhwaSource(total = 900)
        val outcome = vm.fetchSourcePages(
            source, null, 0, ContentKind.MANGA, MangaFormat.MANHWA, maxPages = 20,
        )

        assertEquals(100, outcome.items.size)
        assertTrue(outcome.pagesLoaded > 10)
        assertEquals(100, outcome.items.count { it.format == MangaFormat.MANHWA })
    }


    @Test
    fun continuesAfterEmptyFilteredPagesForFormatAwareSource() = runBlocking {
        val vm = AppViewModel(autoImportLocal = false, autoConnectServices = false)
        val source = EmptyFilteredPagesSource(matchAtPage = 2)
        val outcome = vm.fetchSourcePages(
            source, null, 0, ContentKind.MANGA, MangaFormat.MANHWA, maxPages = 4,
        )
        assertEquals(1, outcome.items.size)
        assertEquals(3, outcome.pagesLoaded)
        assertTrue(outcome.hasMore)
    }

    @Test
    fun stopsAfterSeveralEmptyManhwaPagesInsteadOfAdvertisingInfiniteMore() = runBlocking {
        val vm = AppViewModel(autoImportLocal = false, autoConnectServices = false)
        val source = EmptyFilteredPagesSource(matchAtPage = -1)
        val outcome = vm.fetchSourcePages(
            source, null, 0, ContentKind.MANGA, MangaFormat.MANHWA, maxPages = 4,
        )
        assertTrue(outcome.items.isEmpty())
        assertEquals(4, outcome.pagesLoaded)
        assertTrue(!outcome.hasMore)
    }

    @Test
    fun doesNotFetchAnExtraPageWhenPendingItemsAlreadyFillTheBatch() = runBlocking {
        val vm = AppViewModel(autoImportLocal = false, autoConnectServices = false)
        val source = CountingManhwaSource()
        val first = vm.fetchSourcePages(
            source, null, 0, ContentKind.MANGA, MangaFormat.MANHWA, maxResults = 10,
        )
        assertEquals(10, first.items.size)
        assertEquals(1, first.pagesLoaded)
        assertEquals(20, first.pendingItems.size)
        val callsAfterFirst = source.calls

        val second = vm.fetchSourcePages(
            source, null, first.pagesLoaded, ContentKind.MANGA, MangaFormat.MANHWA,
            pendingItems = first.pendingItems, maxResults = 10,
        )
        assertEquals(10, second.items.size)
        assertEquals(0, second.pagesLoaded)
        assertEquals(callsAfterFirst, source.calls)
        assertTrue(second.hasMore)

        val third = vm.fetchSourcePages(
            source, null, first.pagesLoaded + second.pagesLoaded, ContentKind.MANGA, MangaFormat.MANHWA,
            pendingItems = second.pendingItems, maxResults = 10,
        )
        assertEquals(10, third.items.size)
        assertEquals(1, third.pagesLoaded)
        assertTrue(!third.hasMore, "an empty next page must finish the source even if this batch had queued results")
    }


    @Test
    fun scansSeveralPagesWhenFormatIsNotKnownUntilLaterPage() = runBlocking {
        val vm = AppViewModel(autoImportLocal = false, autoConnectServices = false)
        val source = LateFormatSource(matchAtPage = 2)
        val outcome = vm.fetchSourcePages(
            source, null, 0, ContentKind.MANGA, MangaFormat.MANHWA, maxPages = 3,
        )

        assertEquals(1, outcome.items.size)
        assertEquals(3, outcome.pagesLoaded)
        assertEquals(MangaFormat.MANHWA, outcome.items.single().format)
    }

    @Test
    fun continuesToNextRawSearchPageWhenCurrentPageHasOnlyAnotherFormat() = runBlocking {
        val vm = AppViewModel(autoImportLocal = false, autoConnectServices = false)
        val source = MixedFormatSearchSource()
        val outcome = vm.fetchSourcePages(
            source, "solo", 0, ContentKind.MANGA, MangaFormat.MANHWA, maxPages = 3,
        )

        assertEquals(1, outcome.items.size)
        assertEquals("manhwa-title", outcome.items.single().id.substringAfterLast(':'))
        assertEquals(2, outcome.pagesLoaded)
        assertEquals(listOf(0, 1), source.requestedPages)
        assertTrue(outcome.hasMore)
    }

    @Test
    fun resolvesUnknownFormatFromSourceDetailsBeforeFiltering() = runBlocking {
        val vm = AppViewModel(autoImportLocal = false, autoConnectServices = false)
        val source = DetailsFormatSearchSource()
        val outcome = vm.fetchSourcePages(
            source, "solo", 0, ContentKind.MANGA, MangaFormat.MANHWA, maxPages = 2,
        )

        assertEquals(1, outcome.items.size)
        assertEquals(MangaFormat.MANHWA, outcome.items.single().format)
        assertEquals(1, source.detailsCalls)
    }

    private class MixedFormatSearchSource : Source, FormatAwareSource, FormatMetadataSource, ContinueFormatSearchOnEmpty {
        override val id = "mixed-format-search"
        override val name = "Mixed format search"
        override val lang = "en"
        override val description = "Raw search results contain several formats"
        override val kinds = setOf(ContentKind.MANGA)
        val requestedPages = mutableListOf<Int>()

        override suspend fun popular(page: Int): List<Manga> = emptyList()
        override suspend fun search(query: String, page: Int): List<Manga> {
            requestedPages += page
            return when (page) {
                0 -> listOf(Manga("manga-title", id, "manga-title", "Japanese title", format = MangaFormat.MANGA))
                1 -> listOf(Manga("manhwa-title", id, "manhwa-title", "Korean title", format = MangaFormat.MANHWA))
                else -> emptyList()
            }
        }
        override suspend fun popularByFormat(page: Int, format: MangaFormat): List<Manga> = emptyList()
        override suspend fun searchByFormat(query: String, page: Int, format: MangaFormat): List<Manga> =
            search(query, page).filter { it.format == format }
        override suspend fun chapters(manga: Manga): List<Chapter> = emptyList()
        override suspend fun load(chapter: Chapter): ChapterPayload = ChapterPayload(ContentKind.MANGA)
    }

    private class DetailsFormatSearchSource : Source, FormatAwareSource, FormatMetadataSource, ContinueFormatSearchOnEmpty {
        override val id = "details-format-search"
        override val name = "Details format search"
        override val lang = "en"
        override val description = "Format is only available in details"
        override val kinds = setOf(ContentKind.MANGA)
        var detailsCalls = 0

        override suspend fun popular(page: Int): List<Manga> = emptyList()
        override suspend fun search(query: String, page: Int): List<Manga> =
            if (page == 0) listOf(Manga("unknown-title", id, "unknown-title", "Korean title")) else emptyList()
        override suspend fun popularByFormat(page: Int, format: MangaFormat): List<Manga> = emptyList()
        override suspend fun searchByFormat(query: String, page: Int, format: MangaFormat): List<Manga> = emptyList()
        override suspend fun details(manga: Manga): Manga {
            detailsCalls++
            return manga.copy(format = MangaFormat.MANHWA)
        }
        override suspend fun chapters(manga: Manga): List<Chapter> = emptyList()
        override suspend fun load(chapter: Chapter): ChapterPayload = ChapterPayload(ContentKind.MANGA)
    }

    private class LateFormatSource(private val matchAtPage: Int) : Source {
        override val id = "late-format-source"
        override val name = "Late format source"
        override val lang = "ru"
        override val description = "Format marker appears on a later page"
        override val kinds = setOf(ContentKind.MANGA)

        override suspend fun popular(page: Int): List<Manga> = pageItems(page)
        override suspend fun search(query: String, page: Int): List<Manga> = pageItems(page)
        override suspend fun chapters(manga: Manga): List<Chapter> = emptyList()
        override suspend fun load(chapter: Chapter): ChapterPayload = ChapterPayload(ContentKind.MANGA)

        private fun pageItems(page: Int): List<Manga> = when (page) {
            matchAtPage -> listOf(Manga("real-manhwa", id, "real-manhwa", "Real manhwa", format = MangaFormat.MANHWA))
            else -> listOf(Manga("generic-$page", id, "generic-$page", "Generic manga $page", format = MangaFormat.UNKNOWN))
        }
    }

    private class EmptyFilteredPagesSource(private val matchAtPage: Int) : Source, FormatAwareSource, ContinueFormatSearchOnEmpty {
        override val id = "empty-filtered-pages"
        override val name = "Empty filtered pages"
        override val lang = "en"
        override val description = "Test source that has empty filtered pages before a match"
        override val kinds = setOf(ContentKind.MANGA)

        override suspend fun popular(page: Int): List<Manga> = emptyList()
        override suspend fun search(query: String, page: Int): List<Manga> = emptyList()
        override suspend fun popularByFormat(page: Int, format: MangaFormat): List<Manga> =
            if (page == matchAtPage) listOf(Manga("match", id, "match", "Solo Leveling", format = MangaFormat.MANHWA)) else emptyList()
        override suspend fun searchByFormat(query: String, page: Int, format: MangaFormat): List<Manga> = popularByFormat(page, format)
        override suspend fun chapters(manga: Manga): List<Chapter> = emptyList()
        override suspend fun load(chapter: Chapter): ChapterPayload = ChapterPayload(ContentKind.MANGA)
    }

    private class CountingManhwaSource : Source {
        override val id = "counting-manhwa"
        override val name = "Counting Manhwa"
        override val lang = "en"
        override val description = "Test source"
        override val kinds = setOf(ContentKind.MANGA)
        var calls = 0
        override suspend fun popular(page: Int): List<Manga> {
            calls++
            if (page > 0) return emptyList()
            return (0 until 30).map { item ->
                Manga("count-$item", id, "count-$item", "Manhwa $item", format = MangaFormat.MANHWA)
            }
        }
        override suspend fun search(query: String, page: Int): List<Manga> = popular(page)
        override suspend fun chapters(manga: Manga): List<Chapter> = emptyList()
        override suspend fun load(chapter: Chapter): ChapterPayload = ChapterPayload(ContentKind.MANGA)
    }

    private class SparseManhwaSource(private val total: Int) : Source {
        override val id = "sparse-manhwa"
        override val name = "Sparse Manhwa"
        override val lang = "en"
        override val description = "Test source with a sparse format distribution"
        override val kinds = setOf(ContentKind.MANGA)

        override suspend fun popular(page: Int): List<Manga> = makePage(page)
        override suspend fun latest(page: Int): List<Manga> = makePage(page)
        override suspend fun search(query: String, page: Int): List<Manga> = makePage(page)
        override suspend fun chapters(manga: Manga): List<Chapter> = emptyList()
        override suspend fun load(chapter: Chapter): ChapterPayload = ChapterPayload(ContentKind.MANGA)

        private fun makePage(index: Int): List<Manga> =
            (index * 30 until minOf(total, index * 30 + 30)).map { item ->
                Manga(
                    id = "sparse-title-$item",
                    sourceId = id,
                    url = "sparse-title-$item",
                    title = "Catalog item $item",
                    kind = ContentKind.MANGA,
                    format = if (item % 5 == 0) MangaFormat.MANHWA else MangaFormat.MANGA,
                )
            }
    }

    private class PagedManhwaSource(private val total: Int) : Source {
        override val id = "fake-manhwa"
        override val name = "Fake Manhwa"
        override val lang = "en"
        override val description = "Test source"
        override val kinds = setOf(ContentKind.MANGA)

        override suspend fun popular(page: Int): List<Manga> = makePage(page)
        override suspend fun latest(page: Int): List<Manga> = makePage(page)
        override suspend fun search(query: String, page: Int): List<Manga> = makePage(page)
        override suspend fun chapters(manga: Manga): List<Chapter> = emptyList()
        override suspend fun load(chapter: Chapter): ChapterPayload = ChapterPayload(ContentKind.MANGA)

        private fun makePage(index: Int): List<Manga> =
            (index * 30 until minOf(total, index * 30 + 30)).map { item ->
                Manga(
                    id = "title-$item",
                    sourceId = id,
                    url = "title-$item",
                    title = "Manhwa $item",
                    kind = ContentKind.MANGA,
                    format = MangaFormat.MANHWA,
                )
            }
    }
}
