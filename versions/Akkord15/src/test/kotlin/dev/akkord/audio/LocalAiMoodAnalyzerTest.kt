package dev.akkord.audio

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LocalAiMoodAnalyzerTest {
    @Test
    fun recognisesQwen35AsVisionCapable() {
        assertTrue(LocalAiMoodAnalyzer.supportsVision("qwen3.5:4b"))
        assertTrue(LocalAiMoodAnalyzer.supportsVision("qwen3.5:9b"))
    }

    @Test
    fun recognisesExplicitVisionModelFamilies() {
        assertTrue(LocalAiMoodAnalyzer.supportsVision("qwen2.5vl:3b"))
        assertTrue(LocalAiMoodAnalyzer.supportsVision("llava:7b"))
        assertFalse(LocalAiMoodAnalyzer.supportsVision("qwen2.5:3b"))
    }
}
