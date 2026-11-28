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
            val library = get("http://127.0.0.1:8799/api/library")
            assertTrue(library.contains("Телефонная книга"), "library title should be visible")
            assertTrue(localServer.status.value.contains("8787") || localServer.status.value.contains("8799"))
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
}
