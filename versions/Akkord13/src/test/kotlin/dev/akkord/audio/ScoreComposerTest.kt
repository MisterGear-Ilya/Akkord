package dev.akkord.audio

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ScoreComposerTest {

    private fun assertCoverage(score: ChapterScore, blocks: Int) {
        assertTrue(score.segments.isNotEmpty(), "партитура пустая")
        assertEquals(0, score.segments.first().fromBlock, "первый фрагмент должен начинаться с нуля")
        assertEquals(blocks - 1, score.segments.last().toBlock, "последний фрагмент должен закрывать главу")
        score.segments.zipWithNext().forEach { (a, b) ->
            assertEquals(a.toBlock + 1, b.fromBlock, "дыра или нахлёст между ${a.fromBlock}..${a.toBlock} и ${b.fromBlock}..${b.toBlock}")
        }
        score.segments.forEach { assertTrue(it.fromBlock <= it.toBlock, "пустой фрагмент") }
    }

    @Test
    fun autoCoversEveryBlock() {
        for (blocks in listOf(1, 2, 7, 40, 137, 1300)) {
            assertCoverage(ScoreComposer.auto("chapter-$blocks", blocks), blocks)
        }
    }

    @Test
    fun splitKeepsCoverage() {
        var score = ScoreComposer.auto("split", 50)
        repeat(6) { score = ScoreComposer.split(score, 0, 50) }
        assertCoverage(score, 50)
    }

    @Test
    fun removeKeepsCoverage() {
        var score = ScoreComposer.auto("remove", 80)
        while (score.segments.size > 1) {
            score = ScoreComposer.remove(score, score.segments.size / 2, 80)
            assertEquals(score.segments.size, score.segments.map { it.fromBlock }.distinct().size)
        }
        assertCoverage(score, 80)
    }

    @Test
    fun updateChangesMoodAndGain() {
        val score = ScoreComposer.auto("update", 30)
        val changed = ScoreComposer.update(score, 0, 0, Mood.CHASE, 0.33f, 30)
        assertEquals(Mood.CHASE, changed.segments.first().mood)
        assertEquals(0.33f, changed.segments.first().gain, 0.001f)
        assertCoverage(changed, 30)
    }

    @Test
    fun longTextAnalysisCoversEveryBlock() {
        val texts = (1..500).map { index ->
            "Абзац $index. " + "Спокойный текст без резких событий. ".repeat(4)
        }
        val score = ScoreComposer.autoFromTexts("long-chapter", texts)
        assertCoverage(score, texts.size)
    }

    @Test
    fun analysisEngineIdentifiesRulesAndRandomModes() {
        val textScore = ScoreComposer.autoFromTexts("rules-text", listOf("Он спокойно вошёл в комнату и сел."))
        val mangaScore = ScoreComposer.autoForManga("rules-manga", 12, "Ночная тайна")
        val randomScore = ScoreComposer.auto("random", 12)

        assertEquals("rules-v1:text", textScore.analysisEngine)
        assertEquals("rules-v1:metadata", mangaScore.analysisEngine)
        assertEquals("random-v1", randomScore.analysisEngine)
    }

    @Test
    fun segmentLookupMatchesPosition() {
        val score = ScoreComposer.auto("lookup", 60)
        for (i in 0 until 60) {
            assertTrue(score.segmentAt(i) != null, "нет фрагмента для позиции $i")
        }
        assertTrue(score.segmentAt(999) == null)
    }
}
