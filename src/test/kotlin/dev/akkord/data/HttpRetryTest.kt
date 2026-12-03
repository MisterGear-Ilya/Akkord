package dev.akkord.data

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class HttpRetryTest {
    private val hits = AtomicInteger()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).also { it.start() }

    @AfterTest
    fun stop() {
        server.stop(0)
    }

    private fun url(path: String = "/"): String = "http://127.0.0.1:${server.address.port}$path"

    @Test
    fun `retries temporary server errors`() {
        hits.set(0)
        server.createContext("/retry") { exchange ->
            val attempt = hits.incrementAndGet()
            val code = if (attempt == 1) 503 else 200
            val body = if (code == 200) "ok" else "try later"
            val bytes = body.toByteArray()
            exchange.sendResponseHeaders(code, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        val body = Http.text(url("/retry"))
        assertEquals("ok", body)
        assertEquals(2, hits.get())
    }

    @Test
    fun `does not retry client errors`() {
        hits.set(0)
        server.createContext("/bad") { exchange ->
            hits.incrementAndGet()
            val bytes = "bad".toByteArray()
            exchange.sendResponseHeaders(404, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        val error = assertFailsWith<HttpStatusException> { Http.text(url("/bad")) }
        assertEquals(404, error.status)
        assertEquals(1, hits.get())
        assertTrue(error.message.orEmpty().contains("404"))
    }
}
