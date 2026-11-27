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
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StoryAnalysisEngineTest {
    private val manga = Manga(
        id = "work-1",
        sourceId = "local",
        url = "local://work-1",
        title = "Хроники Севера",
        description = "Не должна добавляться в защищённый контекст.",
    )

    private fun chapter(number: Int, summary: String? = null) = Chapter(
        id = "chapter-$number",
        mangaId = manga.id,
        url = "chapter-$number",
        name = "Глава $number",
        number = number.toDouble(),
        summary = summary,
    )

    @Test
    fun `prompt contains only supplied visible chapters and omits work description`() {
        val previous = chapter(1, "Герой нашёл старый ключ.")
        val current = chapter(2)
        val future = chapter(3, "Будущий персонаж уничтожит королевство.")
        val prompt = StoryAnalysisEngine.buildPrompt(
            manga = manga,
            visible = listOf(previous, current),
            current = current,
            payload = ChapterPayload(
                kind = ContentKind.BOOK,
                blocks = listOf(TextBlock(BlockType.PARAGRAPH, "Герой открыл дверь.")),
            ),
            spoilerProtection = true,
        )

        assertTrue(prompt.contains("Глава 1"))
        assertTrue(prompt.contains("Глава 2"))
        assertFalse(prompt.contains(future.name))
        assertFalse(prompt.contains("Будущий персонаж"))
        assertFalse(prompt.contains(manga.description!!))
    }


    @Test
    fun `manga prompt keeps text and tells vision model to inspect attached pages`() {
        val current = chapter(2)
        val prompt = StoryAnalysisEngine.buildPrompt(
            manga = manga,
            visible = listOf(current),
            current = current,
            payload = ChapterPayload(
                kind = ContentKind.MANGA,
                images = listOf("page-1", "page-2"),
                blocks = listOf(TextBlock(BlockType.PARAGRAPH, "Герой входит в старый храм.")),
            ),
            spoilerProtection = true,
            imageSampleDescription = "Выбраны страницы 1 и 2.",
        )

        assertTrue(prompt.contains("Герой входит в старый храм."))
        assertTrue(prompt.contains("ВИЗУАЛЬНЫЙ МАТЕРИАЛ"))
        assertTrue(prompt.contains("Изображения страниц прикреплены к запросу"))
    }

    @Test
    fun `cache key changes when model protection or chapter content changes`() {
        val chapters = listOf(chapter(1), chapter(2))
        val current = chapters.last()
        val payload = ChapterPayload(
            kind = ContentKind.BOOK,
            blocks = listOf(TextBlock(BlockType.PARAGRAPH, "Кай вошёл в башню.")),
        )
        val base = StoryAnalysisEngine.cacheKey(manga, chapters, current, payload, "qwen2.5:3b", true)

        assertNotEquals(base, StoryAnalysisEngine.cacheKey(manga, chapters, current, payload, "llama3.2:3b", true))
        assertNotEquals(base, StoryAnalysisEngine.cacheKey(manga, chapters, current, payload, "qwen2.5:3b", false))
        val changed = payload.copy(blocks = listOf(TextBlock(BlockType.PARAGRAPH, "Кай покинул башню.")))
        assertNotEquals(base, StoryAnalysisEngine.cacheKey(manga, chapters, current, changed, "qwen2.5:3b", true))
    }

    @Test
    fun `parser accepts fenced json and bounds generated collections`() {
        val events = (1..12).joinToString(",") {
            """{"title":"Событие $it","description":"Описание $it","importance":9}"""
        }
        val response = """
            ```json
            {
              "summary":"Герой нашёл союзника.",
              "events":[$events],
              "characters":[{"name":"Лан","role":"Герой","description":"Путешественник","traits":["смелый"]}],
              "lore":[{"term":"Северная башня","description":"Древняя крепость","category":"Локация"}],
              "relationships":[{"first":"Лан","second":"Кай","description":"Союзники"}],
              "themes":["дружба","выбор"],
              "confidence":1.7
            }
            ```
        """.trimIndent()

        val result = StoryAnalysisEngine.parse(response)

        assertNotNull(result)
        assertEquals(8, result.events.size)
        assertEquals(5, result.events.first().importance)
        assertEquals(1f, result.confidence)
        assertEquals("Лан", result.characters.single().name)
        assertEquals("Северная башня", result.lore.single().term)
    }

    @Test
    fun `parser rejects invalid response`() {
        assertNull(StoryAnalysisEngine.parse("Модель не вернула JSON"))
    }
}
