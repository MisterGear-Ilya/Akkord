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
    @Test
    fun matchingUsesBpmAndGenreWithinTheSameMood() {
        val score = ChapterScore(
            chapterId = "profile-test",
            segments = listOf(Segment(0, 5, Mood.CHASE)),
        )
        val tracks = listOf(
            MusicTrack("slow-metal.mp3", "Slow Metal", mood = Mood.CHASE, genre = "Metal", bpm = 48),
            MusicTrack("fast-metal.mp3", "Fast Metal", mood = Mood.CHASE, genre = "Metal", bpm = 138),
        )

        val selected = MusicLibrary.apply(score, tracks).segments.single().audioFile
        assertEquals("fast-metal.mp3", selected)
    }

    @Test
    fun profilesExposeMoodSpecificTempoAndEnergy() {
        val chase = MusicProfiles.forMood(Mood.CHASE)
        val sorrow = MusicProfiles.forMood(Mood.SORROW)

        assertTrue(chase.targetBpm > sorrow.targetBpm)
        assertTrue(chase.energy > sorrow.energy)
        assertTrue(chase.preferredGenres.contains("drum and bass"))
    }

    @Test
    fun libraryAssignedTrackIsReplacedWhenItDisappearsFromTheLibrary() {
        val score = ChapterScore(
            chapterId = "replace-library-track",
            segments = listOf(
                Segment(0, 9, Mood.CALM, audioFile = "old-library.mp3", libraryAssigned = true),
            ),
        )
        val tracks = listOf(MusicTrack("new-library.mp3", "Calm Piano", mood = Mood.CALM, genre = "Piano"))

        val result = MusicLibrary.apply(score, tracks).segments.single()
        assertEquals("new-library.mp3", result.audioFile)
        assertTrue(result.libraryAssigned)
    }

    @Test
    fun manualAssignmentIsNotMarkedAsLibraryOwned() {
        val score = ChapterScore(
            chapterId = "manual-owner",
            segments = listOf(Segment(0, 9, Mood.CALM, audioFile = "manual.wav")),
        )
        val result = MusicLibrary.apply(
            score,
            listOf(MusicTrack("library.mp3", "Library", mood = Mood.CALM)),
        ).segments.single()

        assertEquals("manual.wav", result.audioFile)
        assertTrue(!result.libraryAssigned)
    }

    @Test
    fun aiGenreNormalisationMapsDetailedStylesToStableCategories() {
        assertEquals("Electronic", MusicGenreAnalyzer.normaliseGenre("dark synthwave"))
        assertEquals("Hip-Hop", MusicGenreAnalyzer.normaliseGenre("hip-hop / rap"))
        assertEquals("Metal", MusicGenreAnalyzer.normaliseGenre("progressive metal"))
        assertEquals("Electronic", MusicGenreAnalyzer.normaliseGenre("электронная музыка"))
        assertEquals("Other", MusicGenreAnalyzer.normaliseGenre("unknown"))
        assertEquals(null, MusicGenreAnalyzer.normaliseGenre("unrelated label"))
    }

}
