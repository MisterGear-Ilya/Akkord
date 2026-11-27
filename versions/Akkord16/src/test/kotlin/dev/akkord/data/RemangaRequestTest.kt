package dev.akkord.data

import dev.akkord.data.sources.RemangaSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RemangaRequestTest {
    @Test
    fun requestHasBrowserOriginHeadersAndNoRestrictedConnectionHeader() {
        val request = RemangaSource().buildRequest("https://api.remanga.org/api/search/?count=30")
        assertTrue(request.headers().firstValue("Connection").isEmpty())
        assertEquals("application/json", request.headers().firstValue("Accept").orElse(""))
        assertEquals("https://remanga.org", request.headers().firstValue("Origin").orElse(""))
        assertEquals("https://remanga.org/", request.headers().firstValue("Referer").orElse(""))
        assertEquals("identity", request.headers().firstValue("Accept-Encoding").orElse(""))
        assertEquals("cors", request.headers().firstValue("Sec-Fetch-Mode").orElse(""))
        assertEquals("same-site", request.headers().firstValue("Sec-Fetch-Site").orElse(""))
    }
}
