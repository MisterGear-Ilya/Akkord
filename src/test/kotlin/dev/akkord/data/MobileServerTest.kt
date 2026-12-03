package dev.akkord.data

import dev.akkord.core.Chapter
import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import java.net.HttpURLConnection
import java.net.URL
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue

class MobileServerTest {
    private val dir = createTempDirectory("akkord-mobile-server-")
    private val server = MobileServer(Repository(Store(dir)), port = 8799)

    @AfterTest
    fun cleanup() {
        server.stop()
        dir.toFile().deleteRecursively()
    }

    @Test
    fun `serves mobile page and library over http`() {
        val repo = Repository(Store(dir))
        repo.addManga(
            Manga(
                id = "mobile:1",
                sourceId = "local",
                url = "",
                title = "Телефонная книга",
                kind = ContentKind.BOOK,
            ),
            listOf(Chapter(id = "mobile:1:1", mangaId = "mobile:1", url = "", name = "Глава 1")),
        )
        val localServer = MobileServer(repo, port = 8799)
        localServer.start()
        try {
            val page = get("http://127.0.0.1:8799/mobile")
            assertTrue(page.contains("Akkord"), "mobile page should be served")
            assertTrue(page.contains("Источники"), "mobile page should have sources tab")
            assertTrue(page.contains("Офлайн"), "mobile page should have offline tab")
            val library = get("http://127.0.0.1:8799/api/library")
            assertTrue(library.contains("Телефонная книга"), "library title should be visible")
            val sources = get("http://127.0.0.1:8799/api/sources")
            assertTrue(sources.contains("Локальная библиотека"), "sources list should be visible")
            val browse = get("http://127.0.0.1:8799/api/browse?source=local")
            assertTrue(browse.contains("items"), "source catalog should answer")
            assertTrue(localServer.status.value.contains("8787") || localServer.status.value.contains("8799"))
        } finally {
            localServer.stop()
        }
    }

    @Test
    fun `serves ai status for phone assistant`() {
        val repo = Repository(Store(dir))
        val localServer = MobileServer(repo, port = 8799)
        localServer.start()
        try {
            val status = get("http://127.0.0.1:8799/api/ai/status")
            assertTrue(status.contains("\"ok\":true"), "AI status should answer")
            assertTrue(status.contains("\"backend\""), "AI status should describe backend")
            if (status.contains("\"ready\":true")) {
                val reply = postJson(
                    "http://127.0.0.1:8799/api/ai/chat",
                    """{"q":"Ответь одним словом: OK","context":""}""",
                )
                if (reply.contains("\"ok\":true")) {
                    assertTrue(reply.contains("\"text\":\"OK\""), "AI chat should return OK: $reply")
                    val music = postJson(
                        "http://127.0.0.1:8799/api/ai/music",
                        """{"context":"Тихая ночь, в доме тайна и напряжение"}""",
                    )
                    assertTrue(music.contains("\"ok\":true"), "AI music should answer: $music")
                    assertTrue(music.contains("\"mood\""), "AI music should return mood: $music")
                }
            }
        } finally {
            localServer.stop()
        }
    }

    private fun get(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 5000
        connection.readTimeout = 5000
        return connection.inputStream.bufferedReader().use { it.readText() }
    }

    private fun postJson(url: String, json: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 5000
        connection.readTimeout = 240_000
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        connection.outputStream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
        return connection.inputStream.bufferedReader().use { it.readText() }
    }
}
