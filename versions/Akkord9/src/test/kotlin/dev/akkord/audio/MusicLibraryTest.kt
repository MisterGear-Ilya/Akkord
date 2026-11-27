package dev.akkord.audio

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MusicLibraryTest {

    @Test
    fun moodClassifierUsesTrackMetadataAndGenre() {
        assertEquals(Mood.MYSTERY, MusicLibrary.moodOf("album Dark Ambient OST"))
        assertEquals(Mood.CHASE, MusicLibrary.moodOf("soundtrack Battle Action"))
        assertEquals(Mood.SORROW, MusicLibrary.moodOf("Sad piano melancholy"))
        assertTrue(MusicLibrary.moodConfidence("ambient mystery night") > 0f)
    }

    @Test
    fun matchingTracksAreUsedAndNotRepeatedForAdjacentSegments() {
        val score = ChapterScore(
            chapterId = "music-test",
            segments = listOf(
                Segment(0, 4, Mood.CHASE),
                Segment(5, 9, Mood.CHASE),
            ),
        )
        val tracks = listOf(
            MusicTrack("fast-a.mp3", "Fast A", mood = Mood.CHASE, bpm = 132, moodConfidence = 0.9f),
            MusicTrack("fast-b.mp3", "Fast B", mood = Mood.CHASE, bpm = 128, moodConfidence = 0.8f),
            MusicTrack("calm.mp3", "Calm", mood = Mood.CALM, bpm = 60, moodConfidence = 0.9f),
        )

        val applied = MusicLibrary.apply(score, tracks)
        val selected = applied.segments.mapNotNull { it.audioFile }

        assertEquals(2, selected.distinct().size)
        assertTrue(selected.all { it.startsWith("fast-") })
    }

    @Test
    fun manualTrackSelectionIsPreserved() {
        val manual = Segment(0, 9, Mood.CALM, audioFile = "manual.wav")
        val score = ChapterScore("manual", listOf(manual))
        val tracks = listOf(MusicTrack("library.mp3", "Library", mood = Mood.CALM))

        assertEquals("manual.wav", MusicLibrary.apply(score, tracks).segments.single().audioFile)
    }
}
