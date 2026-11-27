package dev.akkord.audio

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

class LocalAiMoodAnalyzerVisionTest {
    @Test
    fun recognizesInstalledQwenVisionModel() {
        assertTrue(LocalAiMoodAnalyzer.supportsVision("qwen2.5vl:3b"))
        assertTrue(LocalAiMoodAnalyzer.supportsVision("qwen2.5-vl:7b"))
        assertFalse(LocalAiMoodAnalyzer.supportsVision("qwen2.5:3b"))
    }

    @Test
    fun parsesStructuredVisualMoodAndEvidence() {
        val response = """{"message":{"content":"{\"mood\":\"CHASE\",\"intensity\":0.82,\"confidence\":0.91,\"reason\":\"Персонаж бежит от преследователя.\"}"}}"""

        val result = LocalAiMoodAnalyzer.parseVisualResult(response)

        assertNotNull(result)
        assertEquals(Mood.CHASE, result.mood)
        assertEquals(0.82f, result.intensity)
        assertEquals(0.91f, result.confidence)
        assertTrue(result.reason.contains("бежит"))
    }

    @Test
    fun parsesPlainTextFallbackFromVisionModel() {
        val response = """{"message":{"content":"MOOD=TENSION; INTENSITY=0.7; CONFIDENCE=0.8; REASON=На странице видна драка"}}"""

        val result = LocalAiMoodAnalyzer.parseVisualResult(response)

        assertNotNull(result)
        assertEquals(Mood.TENSION, result.mood)
        assertEquals(0.7f, result.intensity)
        assertEquals(0.8f, result.confidence)
    }


    @Test
    fun sendsNormalizedImagePayloadInOllamaChatRequest() {
        val body = LocalAiMoodAnalyzer.chatBody(
            model = "qwen2.5vl:3b",
            prompt = "Определи настроение по изображению",
            images = listOf("normalized-jpeg-base64"),
            schema = null,
        )
        val request = Json.parseToJsonElement(body).jsonObject
        val messages = request["messages"]!!.jsonArray
        val imageValues = messages[1].jsonObject["images"]!!.jsonArray

        assertEquals("normalized-jpeg-base64", imageValues.single().jsonPrimitive.contentOrNull)
        assertEquals(8, request["options"]!!.jsonObject["num_predict"]!!.jsonPrimitive.content.toInt())
        assertEquals(0.15, request["options"]!!.jsonObject["temperature"]!!.jsonPrimitive.content.toDouble())
        assertEquals(1.3, request["options"]!!.jsonObject["repeat_penalty"]!!.jsonPrimitive.content.toDouble())
    }



    @Test
    fun parsesSingleWordVisionCategoryAfterCompactRetry() {
        val response = """{"message":{"content":"TENSION"}}"""
        val result = LocalAiMoodAnalyzer.parseVisualResult(response)
        assertNotNull(result)
        assertEquals(Mood.TENSION, result.mood)
        assertEquals(0.28f, result.confidence)
    }

    @Test
    fun rejectsMoodWithoutVisibleEvidence() {
        val response = """{"message":{"content":"{\"mood\":\"CHASE\",\"intensity\":0.8,\"confidence\":0.9,\"reason\":\"\"}"}}"""

        assertNull(LocalAiMoodAnalyzer.parseVisualResult(response))
    }

    @Test
    fun rejectsResponseWithoutVisualMood() {
        val response = """{"message":{"content":"Не могу определить, что изображено."}}"""

        assertNull(LocalAiMoodAnalyzer.parseVisualResult(response))
    }
    @Test
    fun reducesTallMangaPageWhenVisionContextIsTooLarge() {
        val source = BufferedImage(690, 5842, BufferedImage.TYPE_INT_RGB)
        val output = ByteArrayOutputStream()
        assertTrue(ImageIO.write(source, "jpg", output))
        source.flush()

        val resized = LocalAiMoodAnalyzer.downscaleJpegForContext(
            jpegBytes = output.toByteArray(),
            pageNumber = 12,
            maxEdge = 3072,
        )

        assertTrue(resized.height <= 3072)
        assertTrue(resized.width < 690)
        assertTrue(resized.bytes.isNotEmpty())
        val decoded = ImageIO.read(resized.bytes.inputStream())
        assertEquals(resized.width, decoded.width)
        assertEquals(resized.height, decoded.height)
        decoded.flush()
    }

    @Test
    fun keepsPageSizeWhenItAlreadyFitsContextLimit() {
        val source = BufferedImage(600, 1200, BufferedImage.TYPE_INT_RGB)
        val output = ByteArrayOutputStream()
        assertTrue(ImageIO.write(source, "jpg", output))
        source.flush()

        val resized = LocalAiMoodAnalyzer.downscaleJpegForContext(
            jpegBytes = output.toByteArray(),
            pageNumber = 4,
            maxEdge = 3072,
        )

        assertEquals(600, resized.width)
        assertEquals(1200, resized.height)
    }

    @Test
    fun detectsOllamaRepeatLimitAbortForCompactRetry() {
        assertTrue(LocalAiMoodAnalyzer.isTokenRepeatLimitFailure(
            "Ollama HTTP 500: {\"error\":\"prediction aborted, token repeat limit reached\"}",
        ))
        assertFalse(LocalAiMoodAnalyzer.isTokenRepeatLimitFailure("Ollama HTTP 500: model not loaded"))
    }

    @Test
    fun combinesPerPageVisionResultsByConfidenceWeightedMajority() {
        val result = LocalAiMoodAnalyzer.combineVisualResults(
            listOf(
                LocalAiMoodAnalyzer.Result(Mood.CALM, 0.2f, "спокойный разговор", 0.8f),
                LocalAiMoodAnalyzer.Result(Mood.CHASE, 0.9f, "видна погоня", 0.95f),
                LocalAiMoodAnalyzer.Result(Mood.CHASE, 0.7f, "персонаж убегает", 0.85f),
            ),
        )

        assertEquals(Mood.CHASE, result.mood)
        assertTrue(result.intensity > 0.7f)
        assertTrue(result.reason.contains("видна погоня"))
        assertTrue(result.confidence > 0.5f)
        assertTrue(result.confidence <= 1f)
    }

}
