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
    @Test
    fun `strict spoiler protection includes only completed previous chapters and current`() {
        val first = chapter(1).copy(read = true)
        val skipped = chapter(2).copy(read = false)
        val current = chapter(3).copy(read = false)
        val future = chapter(4).copy(read = false)

        val visible = ReadingIntelligence.visibleReadChapters(
            listOf(first, skipped, current, future),
            current,
            spoilerProtection = true,
        )

        assertEquals(listOf(first.id, current.id), visible.map { it.id })
    }

    @Test
    fun `strict spoiler protection limits book payload to current paragraph`() {
        val payload = ChapterPayload(
            kind = ContentKind.BOOK,
            blocks = listOf(
                TextBlock(BlockType.PARAGRAPH, "Первый абзац."),
                TextBlock(BlockType.PARAGRAPH, "Второй абзац."),
                TextBlock(BlockType.PARAGRAPH, "Развязка в конце главы."),
            ),
        )

        val visible = ReadingIntelligence.visiblePayload(payload, position = 1, spoilerProtection = true)

        assertEquals(2, visible.blocks.size)
        assertFalse(visible.blocks.any { it.text.contains("Развязка") })
    }

    @Test
    fun `strict spoiler protection limits manga images to current page`() {
        val payload = ChapterPayload(kind = ContentKind.MANGA, images = listOf("p1", "p2", "p3", "p4"))

        val visible = ReadingIntelligence.visiblePayload(payload, position = 0, spoilerProtection = true)

        assertEquals(listOf("p1"), visible.images)
    }

    @Test
    fun `spoiler mode rejects cached analyses created without protection or beyond cutoff`() {
        val allowed = setOf("chapter-1", "chapter-2")
        val unsafe = StoryAnalysisCache(
            cacheKey = "unsafe",
            mangaId = "manga",
            chapterId = "chapter-1",
            contentHash = "hash",
            model = "local",
            promptVersion = 1,
            spoilerProtected = false,
            visibleChapterIds = listOf("chapter-1", "chapter-2", "chapter-3"),
        )
        val safe = unsafe.copy(
            cacheKey = "safe",
            spoilerProtected = true,
            visibleChapterIds = listOf("chapter-1"),
        )

        assertFalse(StoryAnalysisEngine.isSafeForSpoilerContext(unsafe, allowed))
        assertTrue(StoryAnalysisEngine.isSafeForSpoilerContext(safe, allowed))
    }


    @Test
    fun `spoiler mode rejects cached analysis that saw pages after current position`() {
        val analysis = StoryAnalysisCache(
            cacheKey = "later-pages",
            mangaId = "manga",
            chapterId = "chapter-2",
            contentHash = "hash",
            model = "local",
            promptVersion = StoryAnalysisEngine.PROMPT_VERSION,
            spoilerProtected = true,
            visibleChapterIds = listOf("chapter-1", "chapter-2"),
            visibleCurrentUnits = 18,
        )

        assertFalse(
            StoryAnalysisEngine.isSafeForSpoilerContext(
                analysis,
                allowedChapterIds = setOf("chapter-1", "chapter-2"),
                currentChapterId = "chapter-2",
                maxCurrentUnits = 1,
            ),
        )
        assertTrue(
            StoryAnalysisEngine.isSafeForSpoilerContext(
                analysis,
                allowedChapterIds = setOf("chapter-1", "chapter-2"),
                currentChapterId = "chapter-2",
                maxCurrentUnits = 20,
            ),
        )
    }


}
