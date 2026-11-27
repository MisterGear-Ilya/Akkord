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
            prompt = "Опиши видимую сцену",
            images = listOf("normalized-jpeg-base64"),
            schema = null,
        )
        val request = Json.parseToJsonElement(body).jsonObject
        val messages = request["messages"]!!.jsonArray
        val imageValues = messages[1].jsonObject["images"]!!.jsonArray

        assertEquals("normalized-jpeg-base64", imageValues.single().jsonPrimitive.contentOrNull)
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
}
