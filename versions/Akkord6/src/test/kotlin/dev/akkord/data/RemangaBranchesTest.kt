package dev.akkord.data

import dev.akkord.data.sources.RemangaSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Remanga отдаёт `branches` то массивом, то одним объектом. Раньше второй
 * вариант приводил к исключению и список глав выглядел пустым.
 */
class RemangaBranchesTest {

    private val source = RemangaSource()

    private fun branches(json: String) =
        source.parseBranches(Json.parseToJsonElement(json).jsonObject)

    @Test
    fun apiPageSizesRespectRemangaMaximum() {
        assertEquals(30, RemangaSource.CATALOG_PAGE_SIZE)
        assertEquals(30, RemangaSource.CHAPTER_PAGE_SIZE)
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
}
