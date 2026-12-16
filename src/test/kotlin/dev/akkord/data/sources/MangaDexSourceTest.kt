package dev.akkord.data.sources

import dev.akkord.core.MangaFormat
import dev.akkord.core.MangaStatus
import dev.akkord.core.Manga
import dev.akkord.core.ContentKind
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class MangaDexSourceTest {

    private val source = MangaDexSource()

    @Test
    fun requestsMaximumSupportedMangaPageSize() {
        val first = source.buildListUrl(0, null, "followedCount")
        val second = source.buildListUrl(1, null, "followedCount")

        assertContains(first, "limit=100")
        assertContains(first, "offset=0")
        assertContains(second, "limit=100")
        assertContains(second, "offset=100")
        assertContains(first, "contentRating%5B%5D=safe")
    }

    @Test
    fun searchUrlEncodesQueryAndUsesRelevantOrder() {
        val url = source.buildListUrl(2, "Solo Leveling", "relevance")

        assertContains(url, "offset=200")
        assertContains(url, "title=Solo+Leveling")
        assertContains(url, "order%5Brelevance%5D=desc")
    }

    @Test
    fun addsOriginalLanguageFilterForManhwaAndManhuaCatalogs() {
        val manhwa = source.buildListUrl(0, "tower", "relevance", MangaFormat.MANHWA)
        val manhua = source.buildListUrl(0, null, "followedCount", MangaFormat.MANHUA)

        assertContains(manhwa, "originalLanguage%5B%5D=ko")
        assertContains(manhua, "originalLanguage%5B%5D=zh")
        assertContains(manhua, "originalLanguage%5B%5D=zh-hk")
        assertContains(manhua, "originalLanguage%5B%5D=zh-tw")
    }

    @Test
    fun mapsCoverAuthorFormatAndStatusFromApiResponse() {
        val json = """
            {
              "data": [
                {
                  "id": "12345678-1234-1234-1234-123456789abc",
                  "attributes": {
                    "title": {"en": "Example Manhwa", "ko": "예시"},
                    "description": {"en": "Description"},
                    "originalLanguage": "ko",
                    "status": "ongoing",
                    "tags": [
                      {"attributes": {"name": {"en": "Action"}}},
                      {"attributes": {"name": {"en": "Webtoon"}}}
                    ],
                    "links": {"engtl": "https://example.com/official"}
                  },
                  "relationships": [
                    {"id": "cover-1", "type": "cover_art", "attributes": {"fileName": "cover.jpg"}},
                    {"id": "author-1", "type": "author", "attributes": {"name": "Example Author"}}
                  ]
                }
              ]
            }
        """.trimIndent()

        val manga = source.parseCatalogResponse(json).single()

        assertEquals("Example Manhwa", manga.title)
        assertEquals("Example Author", manga.author)
        assertEquals("https://uploads.mangadex.org/covers/12345678-1234-1234-1234-123456789abc/cover.jpg", manga.coverUrl)
        assertEquals(MangaFormat.MANHWA, manga.format)
        assertEquals(MangaStatus.ONGOING, manga.status)
        assertNotNull(manga.officialUrl)
    }

    @Test
    fun genericMangaTagDoesNotOverrideUnknownOriginalLanguage() {
        val json = """
            {
              "data": [
                {
                  "id": "12345678-1234-1234-1234-123456789abc",
                  "attributes": {
                    "title": {"en": "Unknown origin"},
                    "originalLanguage": "en",
                    "tags": [{"attributes": {"name": {"en": "Manga"}}}]
                  },
                  "relationships": []
                }
              ]
            }
        """.trimIndent()

        assertEquals(MangaFormat.UNKNOWN, source.parseCatalogResponse(json).single().format)
    }
    @Test
    fun chapterMetadataIsKeptWhenPageCountIsMissingOrZero() {
        val manga = Manga(
            id = "mangadex:123",
            sourceId = "mangadex",
            url = "123",
            title = "Example Manhwa",
            kind = ContentKind.MANGA,
            format = MangaFormat.MANHWA,
        )
        val element = Json.parseToJsonElement(
            """{"id":"chapter-1","attributes":{"chapter":"1","title":"First chapter","pages":0,"translatedLanguage":"en"},"relationships":[]}""",
        )

        val chapter = source.mapChapter(element, manga, emptyMap())

        assertNotNull(chapter)
        assertEquals("chapter-1", chapter.url)
        assertEquals(0, chapter.pageCount)
        assertEquals("Глава 1 — First chapter", chapter.name)
    }

    @Test
    fun externalOfficialChaptersAreSkipped() {
        val manga = Manga(
            id = "mangadex:123",
            sourceId = "mangadex",
            url = "123",
            title = "Licensed Manhwa",
            kind = ContentKind.MANGA,
            format = MangaFormat.MANHWA,
        )
        val external = Json.parseToJsonElement(
            """{"id":"external-1","attributes":{"chapter":"1","pages":0,"externalUrl":"https://example.com/official"}}""",
        )
        val internal = Json.parseToJsonElement(
            """{"id":"internal-1","attributes":{"chapter":"2","pages":12}}""",
        )

        assertNull(source.mapChapter(external, manga, emptyMap()))
        val chapter = source.mapChapter(internal, manga, emptyMap())
        assertNotNull(chapter)
        assertEquals(12, chapter.pageCount)
    }

}
