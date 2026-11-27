package dev.akkord.audio

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class MusicGenreFallbackTest {
    @Test
    fun `fallback reads genre from title`() {
        val result = MusicGenreAnalyzer.fallback(
            MusicTrack(path = "C:/music/track.mp3", title = "Lo-Fi Study Night"),
        )
        assertNotNull(result)
        assertEquals("Lo-Fi", result.genre)
    }

    @Test
    fun `fallback uses bpm when title is neutral`() {
        val result = MusicGenreAnalyzer.fallback(
            MusicTrack(path = "C:/music/track.mp3", title = "Track 01", bpm = 128),
        )
        assertNotNull(result)
        assertEquals("Electronic", result.genre)
    }

    @Test
    fun `fallback gives up without hints`() {
        assertEquals(
            null,
            MusicGenreAnalyzer.fallback(MusicTrack(path = "C:/music/track.mp3", title = "Track 01")),
        )
    }
}
