package dev.akkord.ui

import dev.akkord.audio.ChapterScore
import dev.akkord.audio.Mood
import dev.akkord.audio.Segment
import dev.akkord.core.ContentKind
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReaderAiRetryPolicyTest {
    @Test
    fun retriesMangaAfterVisionModelWasUnavailable() {
        val previousFallback = ChapterScore(
            chapterId = "manga-chapter",
            segments = listOf(Segment(0, 5, Mood.CALM)),
            analyzed = true,
            analysisEngine = "rules-v1:vision-unavailable",
        )
        assertTrue(shouldAnalyzeChapterWithAi(true, ContentKind.MANGA, previousFallback))
    }

    @Test
    fun retriesPreviousVisionAnalysisAfterValidationUpgrade() {
        val previousVision = ChapterScore(
            chapterId = "manga-chapter",
            segments = listOf(Segment(0, 5, Mood.CALM)),
            analyzed = true,
            analysisEngine = "ollama-v3:qwen2.5vl:3b:vision",
        )
        assertTrue(shouldAnalyzeChapterWithAi(true, ContentKind.MANGA, previousVision))
    }

    @Test
    fun retriesOldVisionResultsAfterImageValidationUpdate() {
        val previousVision = ChapterScore(
            chapterId = "manga-chapter",
            segments = listOf(Segment(0, 5, Mood.CALM)),
            analyzed = true,
            analysisEngine = "ollama-v2:qwen2.5vl:3b:vision",
        )
        assertTrue(shouldAnalyzeChapterWithAi(true, ContentKind.MANGA, previousVision))
    }

    @Test
    fun doesNotRepeatNewVisionAnalysis() {
        val successfulVision = ChapterScore(
            chapterId = "manga-chapter",
            segments = listOf(Segment(0, 5, Mood.CALM)),
            analyzed = true,
            analysisEngine = "ollama-v4:qwen2.5vl:3b:vision",
        )
        assertFalse(shouldAnalyzeChapterWithAi(true, ContentKind.MANGA, successfulVision))
    }

    @Test
    fun respectsGlobalAiSwitch() {
        assertFalse(shouldAnalyzeChapterWithAi(false, ContentKind.MANGA, null))
    }
    @Test
    fun doesNotRepeatNewSequentialVisionAnalysis() {
        val successfulVision = ChapterScore(
            chapterId = "manga-chapter",
            segments = listOf(Segment(0, 5, Mood.CALM)),
            analyzed = true,
            analysisEngine = "ollama-v5:qwen2.5vl:3b:vision",
        )
        assertFalse(shouldAnalyzeChapterWithAi(true, ContentKind.MANGA, successfulVision))
    }

}
