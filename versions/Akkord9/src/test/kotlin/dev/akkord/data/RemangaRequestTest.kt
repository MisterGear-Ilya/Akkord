package dev.akkord.data

import dev.akkord.data.sources.RemangaSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RemangaRequestTest {
    @Test
    fun requestDoesNotSetRestrictedConnectionHeader() {
        val request = RemangaSource().buildRequest("https://api.remanga.org/api/search/?count=30")
        assertTrue(request.headers().firstValue("Connection").isEmpty())
        assertEquals("application/json", request.headers().firstValue("Accept").orElse(""))
    }
}
