package dev.akkord.audio

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MusicProfileAdaptiveTest {
    @Test
    fun `scene intensity adapts target tempo and remains in bounds`() {
        val calm = MusicProfiles.forScene(Mood.CALM, 0.05f)
        val intense = MusicProfiles.forScene(Mood.CALM, 0.95f)
        assertTrue(intense.targetBpm > calm.targetBpm)
        assertTrue(intense.targetBpm in 35..190)
        assertTrue(calm.energy in 0f..1f)
        assertTrue(intense.energy in 0f..1f)
    }

    @Test
    fun `same scene profile is deterministic`() {
        assertEquals(MusicProfiles.forScene(Mood.TENSION, 0.7f), MusicProfiles.forScene(Mood.TENSION, 0.7f))
    }
}
