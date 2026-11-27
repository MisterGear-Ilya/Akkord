package dev.akkord.data.sources

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

class SenkuroQueryCompatibilityTest {

    @Test
    fun allMangaQueriesSelectLocalizedOriginalNameFields() {
        val queries = listOf(
            SenkuroSource.SEARCH_QUERY,
            SenkuroSource.MANGAS_QUERY,
            SenkuroSource.MANGA_QUERY,
        )

        queries.forEach { query ->
            assertContains(query, "originalName { lang content }")
        }
    }

    @Test
    fun publicMangaLinksUseCurrentSenkuroHost() {
        assertEquals("https://senkuro.me", SenkuroSource().siteUrl)
    }
}
