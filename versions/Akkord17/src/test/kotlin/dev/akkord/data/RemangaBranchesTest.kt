package dev.akkord.data

import dev.akkord.core.Manga
import dev.akkord.core.MangaFormat
import dev.akkord.core.MangaStatus
import dev.akkord.data.sources.RemangaSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RemangaBranchesTest {

    private val source = RemangaSource()

    private fun branches(json: String) =
        source.parseBranches(Json.parseToJsonElement(json).jsonObject)

    @Test
    fun apiPageSizesMatchSupportedRequests() {
        assertEquals(30, RemangaSource.CATALOG_PAGE_SIZE)
        assertEquals(100, RemangaSource.CHAPTER_PAGE_SIZE)
        assertEquals(100, RemangaSource.MAX_CHAPTER_PAGES)
    }

    @Test
    fun acceptsSingleBranchObject() {
        val list = branches("""{"branches":{"id":42,"count_chapters":3}}""")
        assertEquals(1, list.size)
        assertEquals(42, list.first()["id"]?.toString()?.toIntOrNull())
    }

    @Test
    fun acceptsBranchArray() {
        val list = branches("""{"branches":[{"id":1,"count_chapters":2},{"id":2,"count_chapters":9}]}""")
        assertEquals(2, list.size)
    }

    @Test
    fun toleratesMissingOrEmptyBranches() {
        assertEquals(0, branches("""{"count_chapters":0}""").size)
        assertEquals(0, branches("""{"branches":[]}""").size)
        assertEquals(0, branches("""{"branches":null}""").size)
    }

    @Test
    fun parsesCurrentRemangaImageAndCreatorFields() {
        val items = source.parseCatalog(
            """{"content":[{"dir":"solo-leveling","rus_name":"Поднятие уровня в одиночку","main_name":"Solo Leveling","type":2,"img":{"high":"/media/high.jpg","mid":"/media/mid.jpg"},"creators":{"author":[{"name":"Chugong"}],"artist":[{"name":"DUBU"}]},"status":{"id":2}}]}""",
        )
        val manga = items.single()
        assertEquals("Поднятие уровня в одиночку", manga.title)
        assertEquals("Chugong, DUBU", manga.author)
        assertEquals("https://remanga.org/media/high.jpg", manga.coverUrl)
        assertEquals(listOf("Solo Leveling"), manga.alternateTitles)
        assertEquals(MangaFormat.MANHWA, manga.format)
        assertEquals(MangaStatus.ONGOING, manga.status)
    }

    @Test
    fun catalogKeepsSynopsisAndCategories() {
        val manga = source.parseCatalog(
            """{"content":[{"dir":"test-title","rus_name":"Test","type":1,"description":"<p>Story <b>description</b></p>","genres":[{"name":"Action"}],"categories":[{"name":"Award winning"}]}]}""",
        ).single()
        assertEquals("Story description", manga.description)
        assertEquals(listOf("Action", "Award winning"), manga.genres)
    }

    @Test
    fun retainsCompatibilityWithLegacyCoverField() {
        val manga = source.parseCatalog(
            """{"content":[{"dir":"legacy-title","rus_name":"Legacy","type":"1","cover":{"mid":"https://cdn.example/cover.webp"},"status":{"name":"Завершено"}}]}""",
        ).single()
        assertEquals("https://cdn.example/cover.webp", manga.coverUrl)
        assertEquals(MangaFormat.MANGA, manga.format)
        assertEquals(MangaStatus.COMPLETED, manga.status)
    }

    @Test
    fun canonicalTitleUrlUsesCurrentTitlesRouteAndAcceptsOldStoredUrl() {
        val manga = Manga(
            id = "remanga:solo-leveling",
            sourceId = "remanga",
            url = "https://remanga.org/manga/solo-leveling/",
            title = "Solo Leveling",
        )
        assertEquals("https://remanga.org/titles/solo-leveling", source.mangaUrl(manga))
    }

    @Test
    fun recursivelyParsesAndSortsPageLinks() {
        val pages = source.parsePageLinks(
            Json.parseToJsonElement(
                """[[{"id":2,"link":"//cdn.example/2.jpg","height":1200}],[{"id":1,"link":"/media/1.jpg","height":1000},{"id":3,"link":"/media/separator.jpg","height":2}]]""",
            ),
        )
        assertEquals(
            listOf("https://remanga.org/media/1.jpg", "https://cdn.example/2.jpg"),
            pages,
        )
    }

    @Test
    fun parsesActualPageObjectsWithNestedImagesArrays() {
        val pages = source.parsePageLinks(
            Json.parseToJsonElement(
                """[{"number":1,"images":[{"id":2,"link":"//cdn.example/2.jpg","height":1200,"width":800},{"id":1,"link":"/media/1.jpg","height":1000,"width":700}]},{"number":2,"images":[{"id":3,"link":"/media/3.jpg","height":900,"width":600}]}]""",
            ),
        )
        assertEquals(
            listOf(
                "https://remanga.org/media/1.jpg",
                "https://cdn.example/2.jpg",
                "https://remanga.org/media/3.jpg",
            ),
            pages,
        )
    }

    @Test
    fun parsesFullChapterResponseEnvelope() {
        val pages = source.parsePages(
            """{"content":{"pages":[{"number":1,"images":[{"id":11,"link":"https://cdn.example/11.jpg","height":1200,"width":800}]}]}}""",
        )
        assertEquals(listOf("https://cdn.example/11.jpg"), pages)
    }

    @Test
    fun parsesImageObjectsWithUrlOrSrcAliases() {
        val pages = source.parsePageLinks(
            Json.parseToJsonElement(
                """{"pages":[{"images":[{"id":1,"url":"https://cdn.example/1.jpg"},{"id":2,"src":"https://cdn.example/2.jpg"}]}]}""",
            ),
        )
        assertEquals(
            listOf("https://cdn.example/1.jpg", "https://cdn.example/2.jpg"),
            pages,
        )
    }

    @Test
    fun acceptsV2CatalogResultsEnvelopeAndObjectType() {
        val manga = source.parseCatalog(
            """{"next":"/api/v2/search/catalog/?page=2&count=5","results":[{"id":350,"main_name":"Пик боевых искусств","secondary_name":"Martial Peak","type":{"id":3,"name":"Маньхуа"},"status":{"id":6,"name":"Лицензировано"},"cover":{"mid":"/media/titles/martial_peak/cover.webp"},"dir":"martial_peak","avg_rating":8.4,"genres":[{"name":"Экшен"}]}]}""",
        ).single()
        assertEquals("Пик боевых искусств", manga.title)
        assertEquals("https://remanga.org/media/titles/martial_peak/cover.webp", manga.coverUrl)
        assertEquals(MangaFormat.MANHUA, manga.format)
        assertEquals(MangaStatus.UNKNOWN, manga.status)
    }

    @Test
    fun v2DetailsAndChapterPayloadAreAcceptedWithoutContentWrapper() {
        val pages = source.parsePages(
            """{"id":1789747,"pages":[[{"id":1,"link":"https://cdn.example/1.webp","height":1200}]]}""",
        )
        assertEquals(listOf("https://cdn.example/1.webp"), pages)
    }

    @Test
    fun titleDirWithDatePrefixIsEncodedForApiRequests() {
        val manga = Manga(
            id = "remanga:<29.04.2026>naruto_",
            sourceId = "remanga",
            url = "https://remanga.org/titles/%3C29.04.2026%3Enaruto_/",
            title = "Наруто",
        )
        assertEquals(
            "https://remanga.org/titles/%3C29.04.2026%3Enaruto_",
            source.mangaUrl(manga),
        )
    }

    @Test
    fun paidAndHiddenChaptersAreNotOfferedByPublicAdapter() {
        val manga = Manga("remanga:test", "remanga", "test", "Test")
        val items = listOf(
            Json.parseToJsonElement("""{"id":1,"chapter":"1","index":1,"upload_date":"2025-01-01T00:00:00Z"}""").jsonObject,
            Json.parseToJsonElement("""{"id":2,"chapter":"2","index":2,"is_paid":true}""").jsonObject,
            Json.parseToJsonElement("""{"id":3,"chapter":"3","index":3,"is_hidden":true}""").jsonObject,
        )
        val chapters = source.parseChapters(items, manga)
        assertEquals(listOf("remanga:test/1"), chapters.map { it.id })
        assertEquals(1735689600000L, chapters.single().dateUpload)
    }
}
