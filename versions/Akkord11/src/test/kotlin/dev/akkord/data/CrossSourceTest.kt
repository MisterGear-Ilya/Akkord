package dev.akkord.data

import dev.akkord.core.Chapter
import dev.akkord.core.ContentKind
import dev.akkord.core.HistoryItem
import dev.akkord.core.Manga
import dev.akkord.core.MangaLink
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CrossSourceTest {

    private fun manga(
        id: String,
        source: String,
        title: String,
        kind: ContentKind = ContentKind.MANGA,
        alternateTitles: List<String> = emptyList(),
        links: List<MangaLink> = emptyList(),
        addedAt: Long = 1_000L,
    ) = Manga(
        id = id,
        sourceId = source,
        url = "https://example/$id",
        title = title,
        kind = kind,
        alternateTitles = alternateTitles,
        links = links,
        addedAt = addedAt,
    )

    @Test
    fun `same title from different sources becomes one group`() {
        val a = manga("mangadex:1", "mangadex", "Solo Leveling")
        val b = manga("mangalib:2", "mangalib", "Solo Leveling")
        val c = manga("mangafire:3", "mangafire", "Solo Leveling")

        val index = groupLibrary(listOf(a, b, c))

        assertEquals(1, index.groups.size)
        assertEquals(3, index.groups.single().members.size)
        assertTrue(index.groups.single().moreThanOne)
    }

    @Test
    fun `normalization ignores case punctuation and extra spaces`() {
        val a = manga("a", "mangadex", "Второе пришествие: Том 1")
        val b = manga("b", "mangalib", "второе пришествие том 1")
        assertEquals(1, groupLibrary(listOf(a, b)).groups.size)
    }

    @Test
    fun `sequel with extra words is not merged`() {
        val original = manga("a", "mangadex", "Solo Leveling")
        val sequel = manga("b", "mangalib", "Solo Leveling: Ragnarok")
        assertEquals(2, groupLibrary(listOf(original, sequel)).groups.size)
    }

    @Test
    fun `same source records with same title stay separate without explicit link`() {
        val first = manga("local:book-a", "local", "The Same Title", addedAt = 1_000L)
        val second = manga("local:book-b", "local", "The Same Title", addedAt = 2_000L)

        val index = groupLibrary(listOf(first, second))

        assertEquals(2, index.groups.size)
    }

    @Test
    fun `work keeps stable aggregate id when active primary changes`() {
        val older = manga("mangadex:1", "mangadex", "Solo Leveling", addedAt = 1_000L)
        val active = manga("mangalib:2", "mangalib", "Solo Leveling", addedAt = 2_000L)
        val firstIndex = groupLibrary(listOf(older, active))
        val secondIndex = groupLibrary(
            listOf(older, active),
            history = listOf(HistoryItem(active.id, "chapter-1")),
        )

        assertEquals(older.id, firstIndex.works.single().id)
        assertEquals(older.id, secondIndex.works.single().id)
        assertEquals(older.id, firstIndex.works.single().primary.id)
        assertEquals(active.id, secondIndex.works.single().primary.id)
        assertEquals(setOf(older.id, active.id), secondIndex.works.single().sources.map { it.id }.toSet())
    }

    @Test
    fun `different kinds are not merged even with same title`() {
        val mangaEntry = manga("a", "mangadex", "Дюна", ContentKind.MANGA)
        val bookEntry = manga("b", "local", "Дюна", ContentKind.BOOK)
        assertEquals(2, groupLibrary(listOf(mangaEntry, bookEntry)).groups.size)
    }

    @Test
    fun `explicit links do not merge different content kinds`() {
        val mangaEntry = manga("manga", "mangadex", "Same title", ContentKind.MANGA)
        val bookEntry = manga(
            id = "book",
            source = "local",
            title = "Same title",
            kind = ContentKind.BOOK,
            links = listOf(MangaLink(mangaEntry.id, mangaEntry.sourceId, mangaEntry.title)),
        )

        assertEquals(2, groupLibrary(listOf(mangaEntry, bookEntry)).groups.size)
    }

    @Test
    fun `explicit links merge records with different titles`() {
        val a = manga("a", "mangadex", "Solo Leveling")
        val b = manga(
            id = "b",
            source = "mangalib",
            title = "Поднятие уровня",
            links = listOf(MangaLink(mangaId = a.id, sourceId = a.sourceId, title = a.title)),
        )
        assertEquals(1, groupLibrary(listOf(a, b)).groups.size)
    }

    @Test
    fun `same source duplicates are not merged through a third source`() {
        val first = manga("a1", "local", "Same Story")
        val second = manga("a2", "local", "Same Story")
        val remote = manga("b", "mangadex", "Same Story")

        val index = groupLibrary(listOf(first, second, remote))

        assertEquals(2, index.groups.size)
        assertTrue(index.groupFor("a1")!!.ids.contains("b") || index.groupFor("a2")!!.ids.contains("b"))
        assertTrue(index.groupFor("a1")!!.ids != index.groupFor("a2")!!.ids)
        assertTrue("a2" !in index.groupFor("a1")!!.ids)
        assertTrue("a1" !in index.groupFor("a2")!!.ids)
    }

    @Test
    fun `manual separation prevents automatic grouping and transitive bridges`() {
        val first = manga("a", "mangadex", "Same Story").copy(separateFrom = listOf("b"))
        val second = manga("b", "mangalib", "Same Story").copy(separateFrom = listOf("a"))
        val bridge = manga("c", "mangafire", "Same Story")

        val index = groupLibrary(listOf(first, second, bridge))

        assertEquals(2, index.groups.size)
        assertEquals(setOf("a", "c"), index.groupFor("a")!!.ids)
        assertEquals(setOf("b"), index.groupFor("b")!!.ids)
    }

    @Test
    fun `search results inherit saved manual separation metadata`() {
        val savedFirst = manga("a", "mangadex", "Same Story").copy(separateFrom = listOf("b"))
        val savedSecond = manga("b", "mangalib", "Same Story").copy(separateFrom = listOf("a"))
        val searchFirst = manga("a", "mangadex", "Same Story")
        val searchSecond = manga("b", "mangalib", "Same Story")

        val candidates = attachStoredCrossSourceMetadata(
            listOf(searchFirst, searchSecond),
            listOf(savedFirst, savedSecond),
        )

        assertEquals(2, groupLibrary(candidates).groups.size)
    }

    @Test
    fun `manual separation also blocks transitive explicit links`() {
        val first = manga("a", "mangadex", "Same Story").copy(
            separateFrom = listOf("b"),
            links = listOf(MangaLink("c", "mangafire", "Same Story")),
        )
        val second = manga("b", "mangalib", "Same Story").copy(
            separateFrom = listOf("a"),
            links = listOf(MangaLink("c", "mangafire", "Same Story")),
        )
        val bridge = manga("c", "mangafire", "Same Story")

        val index = groupLibrary(listOf(first, second, bridge))

        assertEquals(2, index.groups.size)
        assertEquals(setOf("a", "c"), index.groupFor("a")!!.ids)
        assertEquals(setOf("b"), index.groupFor("b")!!.ids)
    }

    @Test
    fun `latest reading history selects active source as primary`() {
        val first = manga("a", "mangadex", "Same Story", addedAt = 1_000L)
        val second = manga("b", "mangalib", "Same Story", addedAt = 2_000L)
        val index = groupLibrary(
            listOf(first, second),
            history = listOf(
                HistoryItem(first.id, "chapter-a", at = 100L),
                HistoryItem(second.id, "chapter-b", at = 500L),
            ),
        )

        assertEquals(second.id, index.groups.single().primary.id)
        assertEquals(second.id, index.works.single().primary.id)
    }

    @Test
    fun `title can match via alternate title`() {
        val a = manga("a", "mangadex", "Solo Leveling")
        val b = manga("b", "mangalib", "Поднятие уровня", alternateTitles = listOf("Solo Leveling"))
        assertEquals(1, groupLibrary(listOf(a, b)).groups.size)
    }

    @Test
    fun `primary prefers source with reading history`() {
        val old = manga("old", "mangadex", "Solo Leveling", addedAt = 100L)
        val used = manga("used", "mangalib", "Solo Leveling", addedAt = 200L)
        val history = listOf(HistoryItem(mangaId = used.id, chapterId = "c1", at = 300L))

        val primary = groupLibrary(listOf(old, used), history = history).groups.single().primary

        assertEquals(used.id, primary.id)
    }

    @Test
    fun `disabled grouping keeps every source record separate`() {
        val a = manga("a", "mangadex", "Solo Leveling")
        val b = manga("b", "mangalib", "Solo Leveling")
        val index = groupLibrary(listOf(a, b), enabled = false)
        assertEquals(2, index.groups.size)
        assertFalse(index.groups.any { it.moreThanOne })
    }

    @Test
    fun `primary prefers started chapters over plain added`() {
        val plain = manga("plain", "mangadex", "One Piece", addedAt = 10L)
        val started = manga("started", "mangalib", "One Piece", addedAt = 20L)
        val chapters = listOf(
            Chapter(id = "c", mangaId = started.id, url = "", name = "Глава 1", lastPageRead = 3, pageCount = 10),
        )
        val primary = groupLibrary(listOf(plain, started), chapters = chapters).groups.single().primary
        assertEquals(started.id, primary.id)
        assertTrue(primary.id in setOf(plain.id, started.id))
    }
}
