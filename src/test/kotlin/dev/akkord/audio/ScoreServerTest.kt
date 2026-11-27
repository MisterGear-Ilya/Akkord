package dev.akkord.audio

import dev.akkord.core.Chapter
import dev.akkord.core.ChapterPayload
import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import dev.akkord.core.TextBlock
import dev.akkord.core.BlockType
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScoreServerTest {
    private val chapter = Chapter(
        id = "chapter-1",
        mangaId = "manga-1",
        url = "",
        name = "Глава 1",
    )

    private val manga = Manga(
        id = "manga-1",
        sourceId = "local",
        url = "",
        title = "Тестовая книга",
        kind = ContentKind.BOOK,
        description = "Тихая история",
    )

    private val payload = ChapterPayload(
        kind = ContentKind.BOOK,
        blocks = listOf(
            TextBlock(BlockType.PARAGRAPH, "Первый абзац"),
            TextBlock(BlockType.PARAGRAPH, "Второй абзац"),
            TextBlock(BlockType.PARAGRAPH, "Третий абзац"),
        ),
    )

    @Test
    fun `request contains chapter and text blocks`() {
        val request = ScoreServerClient.buildRequest(chapter, manga, payload)
        assertEquals("chapter-1", request.chapterId)
        assertEquals("BOOK", request.kind)
        assertEquals(3, request.totalBlocks)
        assertEquals(3, request.blocks.size)
        assertEquals(0, request.blocks.first().index)
        assertTrue(!request.truncated)
    }

    @Test
    fun `response maps server moods and fills gaps`() {
        val score = ScoreServerClient.toChapterScore(
            chapter.id,
            payload,
            ScoreServerClient.ScoreResponse(
                engine = "test-server",
                analysis = "Сервер увидел сцену",
                segments = listOf(
                    ScoreServerClient.ScoreSegment(fromBlock = 1, toBlock = 1, mood = "TENSION", gain = 0.8f),
                ),
            ),
        )
        assertEquals("server:test-server", score.analysisEngine)
        assertTrue(score.analyzed)
        assertEquals("Сервер увидел сцену", score.analysis)
        assertEquals(0, score.segments.first().fromBlock)
        assertEquals(2, score.segments.last().toBlock)
        assertEquals(Mood.TENSION, score.segmentAt(1)?.mood)
    }

    @Test
    fun `adjacent equal moods are merged`() {
        val score = ScoreServerClient.toChapterScore(
            chapter.id,
            payload,
            ScoreServerClient.ScoreResponse(
                segments = listOf(
                    ScoreServerClient.ScoreSegment(fromBlock = 0, toBlock = 0, mood = "CALM"),
                    ScoreServerClient.ScoreSegment(fromBlock = 1, toBlock = 1, mood = "CALM"),
                    ScoreServerClient.ScoreSegment(fromBlock = 2, toBlock = 2, mood = "CHASE"),
                ),
            ),
        )
        assertEquals(2, score.segments.size)
        assertEquals(0, score.segments.first().fromBlock)
        assertEquals(1, score.segments.first().toBlock)
    }

    @Test
    fun `russian mood titles are accepted`() {
        assertEquals(Mood.CHASE, ScoreServerClient.parseMood("погоня"))
        assertEquals(Mood.SORROW, ScoreServerClient.parseMood("Печаль"))
        assertNull(ScoreServerClient.parseMood("неизвестно"))
    }

    @Test
    fun `audio file is not invented by the server score`() {
        val score = ScoreServerClient.toChapterScore(
            chapter.id,
            payload,
            ScoreServerClient.ScoreResponse(
                segments = listOf(ScoreServerClient.ScoreSegment(fromBlock = 0, toBlock = 2, mood = "DAWN")),
            ),
        )
        assertNotNull(score.segmentAt(0))
        assertNull(score.segmentAt(0)?.audioFile)
    }

    @Test
    fun `http request sends token and parses server score`() = runBlocking {
        var authorization: String? = null
        var requestBody: String? = null
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/score") { exchange ->
            authorization = exchange.requestHeaders.getFirst("Authorization")
            requestBody = exchange.requestBody.readBytes().decodeToString()
            val bytes = """
                {
                  "engine": "mock-server",
                  "masterGain": 0.7,
                  "analysis": "Сервер разметил главу",
                  "segments": [
                    {"fromBlock": 0, "toBlock": 1, "mood": "MYSTERY", "gain": 0.6},
                    {"fromBlock": 2, "toBlock": 2, "mood": "CHASE", "intensity": 0.5}
                  ]
                }
            """.trimIndent().toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val score = ScoreServerClient.request(
                serverUrl = "http://127.0.0.1:${server.address.port}",
                token = "test-token",
                chapter = chapter,
                manga = manga,
                payload = payload,
            )
            assertEquals("Bearer test-token", authorization)
            assertTrue(requestBody.orEmpty().contains("Тестовая книга"))
            assertEquals("server:mock-server", score.analysisEngine)
            assertEquals(Mood.MYSTERY, score.segmentAt(0)?.mood)
            assertEquals(Mood.CHASE, score.segmentAt(2)?.mood)
        } finally {
            server.stop(0)
        }
    }
}

