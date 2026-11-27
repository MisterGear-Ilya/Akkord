package dev.akkord.data

import dev.akkord.core.BlockType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TextSplitterTest {

    private val book = buildString {
        appendLine("Предисловие без заголовка, но с текстом.")
        appendLine()
        appendLine("Оно тоже должно попасть в книгу.")
        appendLine()
        for (n in 1..4) {
            appendLine("Глава $n. Проверка разбиения")
            appendLine()
            appendLine("Первый абзац главы номер $n. Здесь достаточно текста, чтобы нарезка работала.")
            appendLine()
            appendLine("Второй абзац главы номер $n. Он тоже должен стать отдельным блоком.")
            appendLine()
        }
    }

    @Test
    fun splitsByChapterHeadings() {
        val parts = TextSplitter.split(book)
        assertEquals(4, parts.size, "должно быть 4 главы: ${parts.map { it.title }}")
        assertTrue(parts.all { it.title.startsWith("Глава") })
        parts.forEach { part ->
            assertEquals(BlockType.HEADING, part.blocks.first().type, "глава должна начинаться с заголовка")
            assertTrue(part.blocks.count { it.type == BlockType.PARAGRAPH } >= 2)
        }
    }

    @Test
    fun chunkingWithoutHeadings() {
        val long = (1..600).joinToString("\n\n") { "Абзац номер $it. " + "Слово ".repeat(8) }
        val parts = TextSplitter.split(long)
        assertTrue(parts.size >= 2, "длинный текст должен резаться на части")
        assertTrue(parts.all { it.blocks.isNotEmpty() })
        val blocks = parts.sumOf { it.blocks.size }
        assertTrue(blocks >= 600, "при нарезке потерялись абзацы: $blocks")
    }

    @Test
    fun emptyTextDoesNotCrash() {
        val parts = TextSplitter.split("   \n\n  ")
        assertEquals(1, parts.size)
        assertTrue(parts.first().blocks.isNotEmpty())
    }
}
