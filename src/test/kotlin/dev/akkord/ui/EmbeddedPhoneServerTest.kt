package dev.akkord.ui

import dev.akkord.core.Chapter
import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import dev.akkord.data.Repository
import dev.akkord.data.Store
import java.net.HttpURLConnection
import java.net.URL
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue

class EmbeddedPhoneServerTest {
    private val dir = createTempDirectory("akkord-embedded-phone-")

    @AfterTest
    fun cleanup() {
        dir.toFile().deleteRecursively()
    }

    @Test
    fun `app starts embedded phone server with library`() {
        val vm = AppViewModel(Repository(Store(dir)), autoImportLocal = false)
        try {
            vm.repo.addManga(
                Manga(
                    id = "phone:embedded",
                    sourceId = "local",
                    url = "",
                    title = "Встроенная книга",
                    kind = ContentKind.BOOK,
                ),
                listOf(Chapter(id = "phone:embedded:1", mangaId = "phone:embedded", url = "", name = "Глава 1")),
            )
            val page = get("${base(vm)}/mobile")
            val library = get("${base(vm)}/api/library")
            val sources = get("${base(vm)}/api/sources")
            assertTrue(page.contains("Akkord"), "mobile page should load from embedded server")
            assertTrue(page.contains("Источники"), "mobile page should expose sources tab")
            assertTrue(page.contains("Офлайн"), "mobile page should expose offline shelf")
            assertTrue(library.contains("Встроенная книга"), "library should be visible on phone")
            assertTrue(sources.contains("\"items\""), "sources should be visible on phone")
        } finally {
            vm.close()
        }
    }

    private fun base(vm: AppViewModel): String {
        repeat(60) {
            val status = vm.mobileServerStatus.value
            if (status.startsWith("http")) return status.substringBefore("/mobile")
            Thread.sleep(100)
        }
        error("embedded phone server did not start: ${vm.mobileServerStatus.value}")
    }

    private fun get(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 5000
        connection.readTimeout = 5000
        return connection.inputStream.bufferedReader().use { it.readText() }
    }
}
