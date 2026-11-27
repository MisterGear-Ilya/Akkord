package dev.akkord.audio

import kotlin.test.Test
import kotlin.test.assertEquals

class LocalAiMoodAnalyzerTest {

    @Test
    fun hopelessIsSorrowNotDawn() {
        assertEquals(Mood.SORROW, LocalAiMoodAnalyzer.moodOf("hopeless"))
        assertEquals(Mood.SORROW, LocalAiMoodAnalyzer.moodOf("безнадёжно"))
        assertEquals(Mood.SORROW, LocalAiMoodAnalyzer.moodOf("отчаяние"))
    }

    @Test
    fun hopeAndReliefAreDawn() {
        assertEquals(Mood.DAWN, LocalAiMoodAnalyzer.moodOf("hopeful"))
        assertEquals(Mood.DAWN, LocalAiMoodAnalyzer.moodOf("надежда"))
        assertEquals(Mood.DAWN, LocalAiMoodAnalyzer.moodOf("облегчение"))
    }

    @Test
    fun enumAndRussianTitlesStillWork() {
        assertEquals(Mood.CHASE, LocalAiMoodAnalyzer.moodOf("CHASE"))
        assertEquals(Mood.TENSION, LocalAiMoodAnalyzer.moodOf("Напряжение"))
        assertEquals(Mood.MYSTERY, LocalAiMoodAnalyzer.moodOf("тайна"))
    }
}
