package dev.akkord.data

import dev.akkord.core.MangaFormat
import dev.akkord.core.MangaStatus
import dev.akkord.data.sources.MangaFireSource
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MangaFireApiTest {
    @Test
    fun `manhwa catalog request uses JSON API and type filter`() {
        val url = MangaFireSource().buildCatalogUrl(2, null, "manhwa", "views_7d")
        assertContains(url, "/api/titles?")
        assertContains(url, "limit=100")
        assertContains(url, "page=3")
        assertContains(url, "type%5B%5D=manhwa")
    }

    @Test
    fun `query request uses title keyword and all supported types`() {
        val url = MangaFireSource().buildCatalogUrl(0, "Solo Leveling", null, "relevance")
        assertContains(url, "keyword=Solo+Leveling")
        assertContains(url, "type%5B%5D=manga")
        assertContains(url, "type%5B%5D=manhwa")
        assertContains(url, "type%5B%5D=manhua")
        assertTrue(!url.contains("order%5Brelevance%5D"))
    }

    @Test
    fun `API catalog maps stable ids covers and forced format`() {
        val json = """
            {
              "items": [
                {
                  "title": "Solo Leveling",
                  "status": "completed",
                  "poster": { "medium": "/images/solo.jpg" },
                  "url": "/title/123-solo-leveling"
                }
              ],
              "meta": { "hasNext": true }
            }
        """.trimIndent()
        val result = MangaFireSource().parseCatalogResponse(json, MangaFormat.MANHWA)
        assertEquals(1, result.size)
        assertEquals("Solo Leveling", result.single().title)
        assertEquals("/title/123-solo-leveling", result.single().url)
        assertEquals("mangafire:/title/123-solo-leveling", result.single().id)
        assertEquals(MangaFormat.MANHWA, result.single().format)
        assertEquals(MangaStatus.COMPLETED, result.single().status)
        assertEquals("https://mangafire.to/images/solo.jpg", result.single().coverUrl)
    }
    @Test
    fun `VRF signature is deterministic and follows MangaFire API format`() {
        val source = MangaFireSource()
        val signed = source.signedApiUrl("https://mangafire.to/api/titles?limit=100&page=1")
        assertContains(signed, "vrf=8sK3xtqdFZdD1d-yEmkjXCWp1Etq3z88")
        assertTrue(signed.contains("/api/titles?limit=100&page=1&vrf="))
    }

    @Test
    fun `MangaFire title API supports opaque hid without numeric url`() {
        val json = """
            { "items": [{ "hid": "ab12cd", "title": "A title" }], "meta": { "hasNext": true } }
        """.trimIndent()
        val result = MangaFireSource().parseCatalogResponse(json, MangaFormat.MANHWA)
        assertEquals("/title/ab12cd", result.single().url)
        assertEquals("mangafire:ab12cd", result.single().id)
        assertEquals(MangaFormat.MANHWA, result.single().format)
    }

}
