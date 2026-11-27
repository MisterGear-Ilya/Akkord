package dev.akkord.data.sources

import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import dev.akkord.core.MangaFormat
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SuwayomiChapterParsingTest {
    @Test
    fun parsesChapterNodesAndKeepsChapterEvenWithoutKnownPageCount() {
        val client = SuwayomiClient("http://127.0.0.1:4567")
        val manga = Manga(
            id = "suwayomi:extension:123",
            sourceId = "suwayomi:extension",
            url = "/title/example",
            title = "Example Manhwa",
            kind = ContentKind.MANGA,
            format = MangaFormat.MANHWA,
        )
        val raw = Json.parseToJsonElement(
            """[{"id":501,"mangaId":123,"name":"","chapterNumber":1.0,"url":"/chapter/501","realUrl":"","uploadDate":"1700000000","scanlator":"Team","pageCount":0}]""",
        )

        val chapters = client.parseChapterList(raw, manga, "https://example.org")

        assertEquals(1, chapters.size)
        assertEquals("${manga.id}/501", chapters.single().id)
        assertEquals("Глава 1", chapters.single().name)
        assertEquals(0, chapters.single().pageCount)
        assertTrue(chapters.single().url.startsWith("https://example.org/"))
    }
}
