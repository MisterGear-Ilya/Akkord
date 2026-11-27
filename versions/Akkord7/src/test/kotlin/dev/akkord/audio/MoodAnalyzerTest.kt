package dev.akkord.audio

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MoodAnalyzerTest {

    @Test
    fun arcStartsAtBaseAndEndsAtPaletteTail() {
        val calm = (0 until 5).map { MoodAnalyzer.arc(Mood.CALM, it, 5) }
        assertEquals(Mood.CALM, calm.first())
        assertEquals(Mood.SORROW, calm.last())

        val dawn = (0 until 5).map { MoodAnalyzer.arc(Mood.DAWN, it, 5) }
        assertEquals(Mood.DAWN, dawn.first())
        assertEquals(Mood.DAWN, dawn.last())
    }

    @Test
    fun arcDoesNotReturnSingleElementForTwoParts() {
        val arc = (0 until 2).map { MoodAnalyzer.arc(Mood.MYSTERY, it, 2) }
        assertEquals(Mood.MYSTERY, arc.first())
        assertEquals(Mood.SORROW, arc.last())
    }

    @Test
    fun analysisOfShortEmptyTextIsStable() {
        val result = MoodAnalyzer.analyze("   ")
        assertEquals(Mood.CALM, result.mood)
        assertTrue(result.summary.isNotBlank())
    }

    @Test
    fun chaseTextGetsChaseOrTension() {
        val result = MoodAnalyzer.analyze(
            "Он побежал быстрее. Погоня не отставала, шаги за спиной становились всё ближе!",
        )
        assertTrue(
            result.mood == Mood.CHASE || result.mood == Mood.TENSION,
            "ожидалась погоня или напряжение, получено ${result.mood}",
        )
    }
}
