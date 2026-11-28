package dev.akkord.audio

import com.sun.net.httpserver.HttpServer
import dev.akkord.core.BlockType
import dev.akkord.core.ChapterPayload
import dev.akkord.core.ContentKind
import dev.akkord.core.TextBlock
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class OpenCodeAiClientTest {
    @Test
    fun `openai compatible endpoint returns text and score`() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/chat/completions") { exchange ->
            val request = exchange.requestBody.readBytes().decodeToString()
            val content = if (request.contains("segments")) {
                """{"engine":"test","masterGain":0.8,"segments":[{"fromBlock":0,"toBlock":3,"mood":"CALM","gain":0.6}]}"""
            } else {
                "OK"
            }
            val escaped = content.replace("\\", "\\\\").replace("\"", "\\\"")
            val body = """{"choices":[{"message":{"content":"$escaped"}}]}""".toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        val base = "http://127.0.0.1:${server.address.port}/v1"
        try {
            val text = OpenCodeAiClient.completeTextDetailed(
                prompt = "ping",
                endpoint = base,
                model = "test",
                maxChars = 100,
            )
            assertNotNull(text)
            assertEquals("OK", text.text)

            val payload = ChapterPayload(
                kind = ContentKind.BOOK,
                blocks = List(4) { TextBlock(BlockType.PARAGRAPH, "Абзац $it") },
            )
            val score = OpenCodeAiClient.analyzeScore(
                chapterId = "chapter",
                payload = payload,
                chapterName = "Глава",
                hint = "тест",
                endpoint = base,
                model = "test",
            )
            assertNotNull(score)
            assertEquals("opencode-ai:test", score.analysisEngine)
            assertEquals(4, score.segments.sumOf { it.toBlock - it.fromBlock + 1 })
        } finally {
            server.stop(0)
        }
    }
}
