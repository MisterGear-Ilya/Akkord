package dev.akkord.audio

import dev.akkord.core.BlockType
import dev.akkord.core.ChapterPayload
import dev.akkord.core.ContentKind
import dev.akkord.core.TextBlock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AkkordPresenterScoreComposerTest {
    private fun book(count: Int) = ChapterPayload(
        kind = ContentKind.BOOK,
        blocks = List(count) { TextBlock(BlockType.PARAGRAPH, "Абзац $it") },
    )

    @Test
    fun `presentation score covers every block instantly`() {
        val payload = book(30)
        val score = AkkordPresenterScoreComposer.presentationScore(
            chapterId = "chapter",
            payload = payload,
            chapterName = "Битва за рассвет",
            hint = "боевое фэнтези",
        )
        assertEquals(AkkordPresenterScoreComposer.ENGINE, score.analysisEngine)
        assertTrue(score.analyzed)
        assertTrue(score.segments.isNotEmpty())
        assertEquals(0, score.segments.first().fromBlock)
        assertEquals(29, score.segments.last().toBlock)
        assertTrue(score.analysis.orEmpty().contains("Akkord"))
        assertTrue(score.segments.any { it.mood == Mood.CHASE })
        // Без дыр и пересечений.
        score.segments.zipWithNext().forEach { (first, second) ->
            assertEquals(first.toBlock + 1, second.fromBlock)
        }
    }

    @Test
    fun `manga uses page count for the arc`() {
        val payload = ChapterPayload(kind = ContentKind.MANGA, images = List(40) { "page-$it" })
        val score = AkkordPresenterScoreComposer.presentationScore("m", payload, "Тайна старой школы")
        assertEquals(0, score.segments.first().fromBlock)
        assertEquals(39, score.segments.last().toBlock)
        assertTrue(score.segments.any { it.mood == Mood.MYSTERY })
    }

    @Test
    fun `small chapter does not invent extra segments`() {
        val score = AkkordPresenterScoreComposer.presentationScore("small", book(3), "Спокойное утро")
        assertEquals(3, score.segments.size)
    }

    @Test
    fun `provider has a fast demo option`() {
        assertTrue(ScoreProvider.PRESENTER.description.contains("мгновен", ignoreCase = true))
        assertEquals("Akkord", ScoreProvider.PRESENTER.label)
    }
}

