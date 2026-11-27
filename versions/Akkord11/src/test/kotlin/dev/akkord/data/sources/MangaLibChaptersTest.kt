package dev.akkord.data.sources

import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import dev.akkord.core.MangaFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MangaLibChaptersTest {
    private val source = MangaLibSource()
    private val manga = Manga(
        id = "mangalib-direct:example",
        sourceId = "mangalib-direct",
        url = "example",
        title = "Example Manhwa",
        kind = ContentKind.MANGA,
        format = MangaFormat.MANHWA,
    )

    @Test
    fun supportsDataObjectWithChaptersArray() {
        val chapters = source.parseChaptersResponse(
            """{"chapters":[{"id":10,"number":"1","name":"Start","branches":[{"branch_id":77,"teams":[{"name":"Team A"}]}]}]}""",
            manga,
        )

        assertEquals(1, chapters.size)
        assertEquals(1.0, chapters.single().number)
        assertTrue(chapters.single().url.startsWith("example|77|"))
        assertEquals("Team A", chapters.single().scanlator)
    }

    @Test
    fun supportsArrayResponseAndBranchObject() {
        val chapters = source.parseChaptersResponse(
            """[{"id":11,"chapter":"2","branch_id":88,"name":"Continue"}]""",
            manga,
        )

        assertEquals(1, chapters.size)
        assertEquals(2.0, chapters.single().number)
        assertTrue(chapters.single().id.endsWith("/11-88"))
    }
}
