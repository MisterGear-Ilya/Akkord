package dev.akkord.data

import dev.akkord.core.MangaFormat
import dev.akkord.data.sources.RemangaSource
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

class RemangaFormatTest {
    @Test
    fun `manhwa catalog query has native type filter`() {
        val url = RemangaSource().buildCatalogUrl(1, 2, "-rating")
        assertContains(url, "page=2")
        assertContains(url, "count=30")
        assertContains(url, "types%5B%5D=2")
        assertEquals(MangaFormat.MANHWA, RemangaSource().parseCatalog("""{"content":[{"dir":"solo-leveling","rus_name":"Solo Leveling","type":2,"cover":{"mid":"https://img.example/cover.jpg"},"status":{"name":"Завершено"}}]}""").single().format)
    }

    @Test
    fun `manhua catalog query has native type filter`() {
        val url = RemangaSource().buildCatalogUrl(0, 3, "-rating")
        assertContains(url, "types%5B%5D=3")
    }
}
