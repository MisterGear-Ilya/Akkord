package dev.akkord.data

import dev.akkord.core.MangaFormat
import dev.akkord.data.sources.MangaLibSource
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

class MangaLibFormatTest {
    @Test
    fun `manhwa uses native MangaLib type filter`() {
        val source = MangaLibSource()
        val url = source.buildCatalogUrl(0, null, MangaFormat.MANHWA)
        assertContains(url, "types%5B%5D=5")
        assertContains(url, "site_id%5B%5D=1")
        assertEquals(5, source.formatTypeId(MangaFormat.MANHWA))
    }

    @Test
    fun `manhwa query keeps both query and type filter`() {
        val source = MangaLibSource()
        val url = source.buildCatalogUrl(2, "Solo Leveling", MangaFormat.MANHWA)
        assertContains(url, "q=Solo+Leveling")
        assertContains(url, "types%5B%5D=5")
        assertContains(url, "page=3")
    }
}
