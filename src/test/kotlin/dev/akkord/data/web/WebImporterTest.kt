package dev.akkord.data.web

import com.sun.net.httpserver.HttpServer
import dev.akkord.core.ContentKind
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WebImporterTest {
    private fun serve(handler: (String) -> String): Pair<HttpServer, String> {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        listOf("/work", "/chapter", "/manga", "/catalog").forEach { path ->
            server.createContext(path) { exchange ->
                val bytes = handler(path).toByteArray(Charsets.UTF_8)
                exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
        }
        server.start()
        return server to "http://127.0.0.1:${server.address.port}"
    }

    @Test
    fun `work page discovers chapters`() {
        val (server, base) = serve { path ->
            if (path == "/catalog") {
                """
                <html><head><title>Каталог</title></head><body>
                <a href="/manga/one"><img src="/c/1.jpg" alt="Первый">Первый тайтл</a>
                <a href="/manga/two"><img src="/c/2.jpg" alt="Второй">Второй тайтл</a>
                <a href="/manga/three"><img src="/c/3.jpg" alt="Третий">Третий тайтл</a>
                </body></html>
                """.trimIndent()
            } else if (path == "/work") {
                """
                <html><head><title>Тихая книга | Сайт</title>
                <meta property="og:image" content="/cover.jpg"></head>
                <body><h1>Тихая книга</h1><p>Короткое описание.</p>
                <a href="/chapter/1">Глава 1</a>
                <a href="/chapter/2">Глава 2</a>
                <a href="/chapter/3">Глава 3</a>
                </body></html>
                """.trimIndent()
            } else {
                "<html><body><article><p>${"Текст главы. ".repeat(40)}</p></article></body></html>"
            }
        }
        try {
            val preview = WebImporter.preview(base + "/work")
            assertEquals("Тихая книга", preview.title)
            assertEquals(3, preview.chapters.size)
            assertTrue(preview.summary.contains("3 глав"))
            assertEquals(base + "/cover.jpg", preview.coverUrl)
            val (manga, chapters) = WebImporter.toLibrary(preview)
            assertEquals(WebImporter.WEB_SOURCE_ID, manga.sourceId)
            assertEquals(3, chapters.size)
            assertEquals(manga.id, chapters.first().mangaId)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `catalog page discovers readable works`() {
        val (server, base) = serve {
            """
            <html><head><title>Каталог</title></head><body>
            <a href="/manga/one"><img src="/c/1.jpg" alt="Первый">Первый тайтл</a>
            <a href="/manga/two"><img src="/c/2.jpg" alt="Второй">Второй тайтл</a>
            <a href="/manga/three"><img src="/c/3.jpg" alt="Третий">Третий тайтл</a>
            </body></html>
            """.trimIndent()
        }
        try {
            val preview = WebImporter.preview(base + "/catalog")
            assertEquals(3, preview.candidates.size)
            assertEquals("Первый тайтл", preview.candidates.first().title)
            assertEquals(base + "/c/1.jpg", preview.candidates.first().coverUrl)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `text chapter loads as book blocks`() {
        val (server, base) = serve {
            """
            <html><head><title>Глава 1</title></head>
            <body><article>
            <h1>Глава 1</h1>
            <p>${"Первый абзац с достаточно длинным текстом для чтения. ".repeat(5)}</p>
            <p>${"Второй абзац с достаточно длинным текстом для чтения. ".repeat(5)}</p>
            <p>${"Третий абзац с достаточно длинным текстом для чтения. ".repeat(5)}</p>
            </article></body></html>
            """.trimIndent()
        }
        try {
            val payload = WebImporter.load(base + "/chapter/1")
            assertEquals(ContentKind.BOOK, payload.kind)
            assertTrue(payload.blocks.size >= 3)
            assertTrue(payload.blocks.any { it.text.contains("Первый абзац") })
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `image page loads as manga`() {
        val (server, base) = serve {
            """
            <html><body><div class="chapter-content">
            <img src="/pages/1.jpg"><img data-src="/pages/2.webp"><img src="/pages/3.png">
            <p>Короткая подпись.</p>
            </div></body></html>
            """.trimIndent()
        }
        try {
            val payload = WebImporter.load(base + "/manga")
            assertEquals(ContentKind.MANGA, payload.kind)
            assertEquals(3, payload.images.size)
            assertTrue(payload.images.all { it.startsWith(base) })
        } finally {
            server.stop(0)
        }
    }
}


