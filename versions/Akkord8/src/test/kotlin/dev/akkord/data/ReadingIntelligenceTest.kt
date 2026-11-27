package dev.akkord.data

import dev.akkord.core.BlockType
import dev.akkord.core.Chapter
import dev.akkord.core.ChapterPayload
import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import dev.akkord.core.TextBlock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReadingIntelligenceTest {

    private fun chapter(number: Int, summary: String? = null) = Chapter(
        id = "chapter-$number",
        mangaId = "manga",
        url = "",
        name = "Глава $number",
        number = number.toDouble(),
        summary = summary,
    )

    private val manga = Manga(
        id = "manga",
        sourceId = "mangadex",
        url = "",
        title = "Хроники Севера",
        description = "История о Лане и Кае.",
        kind = ContentKind.MANGA,
    )

    @Test
    fun `spoiler protection keeps only chapters up to current`() {
        val chapters = (1..5).map { chapter(it) }
        val visible = ReadingIntelligence.visibleChapters(chapters, chapters[2], spoilerProtection = true)
        assertEquals(listOf("chapter-1", "chapter-2", "chapter-3"), visible.map { it.id })
    }

    @Test
    fun `disabled protection sees all chapters`() {
        val chapters = (1..5).map { chapter(it) }
        assertEquals(5, ReadingIntelligence.visibleChapters(chapters, chapters[2], spoilerProtection = false).size)
    }

    @Test
    fun `analysis does not use future chapter summaries`() {
        val chapters = listOf(
            chapter(1, summary = "Лан находит меч."),
            chapter(2, summary = "Кай предаёт Лана."),
            chapter(3, summary = "Появляется будущий злодей Зориан."),
            chapter(4, summary = "Зориан уничтожает город."),
        )
        val result = ReadingIntelligence.analyze(
            manga = manga,
            chapters = chapters,
            current = chapters[1],
            spoilerProtection = true,
        )

        assertTrue(result.characters.none { it.name == "Зориан" })
        assertFalse(result.recap.contains("Зориан"))
        assertTrue(result.hasSpoilerWarning)
        assertEquals(2, result.visibleChapters)
        assertEquals(4, result.totalChapters)
    }

    @Test
    fun `summary uses current chapter text`() {
        val payload = ChapterPayload(
            kind = ContentKind.BOOK,
            blocks = listOf(
                TextBlock(BlockType.PARAGRAPH, "Лан вышел к реке и увидел лодку."),
                TextBlock(BlockType.PARAGRAPH, "На берегу его ждал Кай с картой."),
            ),
        )
        val summary = ReadingIntelligence.summarize(chapter(1), payload)
        assertTrue(summary.contains("Лан"))
        assertTrue(summary.contains("Кай"))
    }

    @Test
    fun `recap lists previous visible chapters`() {
        val chapters = listOf(
            chapter(1, summary = "Герой покидает дом."),
            chapter(2, summary = "Герой встречает спутника."),
            chapter(3, summary = "Битва у моста."),
        )
        val result = ReadingIntelligence.analyze(
            manga = manga,
            chapters = chapters,
            current = chapters[2],
            spoilerProtection = true,
        )
        assertTrue(result.recap.contains("Герой покидает дом"))
        assertTrue(result.recap.contains("Герой встречает спутника"))
        assertFalse(result.recap.contains("Битва у моста"))
    }

    @Test
    fun `characters are found by repeated capitalized names`() {
        val payload = ChapterPayload(
            kind = ContentKind.BOOK,
            blocks = listOf(
                TextBlock(BlockType.PARAGRAPH, "Лан посмотрел на Кая. Кай кивнул Лану."),
                TextBlock(BlockType.PARAGRAPH, "Лан и Кай пошли дальше."),
            ),
        )
        val chapters = listOf(chapter(1))
        val result = ReadingIntelligence.analyze(manga, chapters, chapters.first(), payload)
        val names = result.characters.map { it.name }
        assertTrue("Лан" in names)
        assertTrue("Кай" in names)
    }

    @Test
    fun `bookmark note contains chapter and snippet`() {
        val payload = ChapterPayload(
            kind = ContentKind.BOOK,
            blocks = listOf(TextBlock(BlockType.PARAGRAPH, "Важная мысль, к которой хочется вернуться.")),
        )
        val note = ReadingIntelligence.bookmarkNote(chapter(7), page = 0, payload = payload)
        assertTrue(note.contains("Глава 7"))
        assertTrue(note.contains("Важная мысль"))
    }

    @Test
    fun `manga bookmark note uses page number`() {
        val payload = ChapterPayload(kind = ContentKind.MANGA, images = listOf("a", "b"))
        val note = ReadingIntelligence.bookmarkNote(chapter(3), page = 1, payload = payload)
        assertTrue(note.contains("стр. 2"))
    }
}
