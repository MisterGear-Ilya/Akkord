package dev.akkord.data

import dev.akkord.core.BlockType
import dev.akkord.core.TextBlock

/**
 * Нарезка plain text на части и абзацы.
 *
 * Часть книги — единица оглавления и «трека»: ей соответствует запись в
 * списке глав. Внутри части абзацы нумеруются, и музыка может переключаться
 * на любом из них.
 */
object TextSplitter {

    data class Part(val title: String, val blocks: List<TextBlock>)

    private val headingLine = Regex(
        """^\s*(?:глава|часть|книга|том|пролог|эпилог|chapter|part|book|prologue|epilogue)\b[^\n]{0,90}$""",
        RegexOption.IGNORE_CASE,
    )
    private val romanHeading = Regex("""^\s*[IVXLCDM]{1,7}\.?\s*$""")
    private val numberHeading = Regex("""^\s*\d{1,3}\.\s+\S.{0,80}$""")

    fun split(raw: String): List<Part> {
        val text = normalize(raw)
        if (text.isBlank()) return listOf(Part("Текст", listOf(TextBlock(BlockType.PARAGRAPH, "Пусто"))))

        val lines = text.split('\n')
        val marks = ArrayList<Int>()
        for ((i, line) in lines.withIndex()) {
            val t = line.trim()
            if (t.length < 2 || t.length > 90) continue
            if (headingLine.matches(t) || romanHeading.matches(t) || numberHeading.matches(t)) {
                marks += i
            }
        }

        // Слишком часто — это, скорее всего, не заголовки, а перечисление.
        val useMarks = marks.size in 2..400 && marks.first() < lines.size * 0.6
        if (!useMarks) return chunk(text)

        val parts = ArrayList<Part>()
        if (marks.first() > 0) {
            val intro = lines.subList(0, marks.first()).joinToString("\n").trim()
            if (intro.length > 200) parts += Part("Начало", blocks(intro))
        }
        for ((k, start) in marks.withIndex()) {
            val end = if (k + 1 < marks.size) marks[k + 1] else lines.size
            val title = lines[start].trim()
            val body = lines.subList(start + 1, end).joinToString("\n").trim()
            if (body.isBlank()) continue
            parts += Part(title, blocks(body, firstHeading = title))
        }
        return parts.ifEmpty { chunk(text) }
    }

    fun blocks(raw: String, firstHeading: String? = null): List<TextBlock> {
        val out = mutableListOf<TextBlock>()
        val paragraphs = raw.replace("\r\n", "\n").replace('\r', '\n')
            .split(Regex("\n\\s*\n+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        if (firstHeading != null) {
            out += TextBlock(BlockType.HEADING, firstHeading.trim())
        }
        for (p in paragraphs) {
            val flat = p.replace(Regex("[ \\t]+"), " ").replace('\u00A0', ' ')
            out += TextBlock(BlockType.PARAGRAPH, flat)
        }
        if (out.isEmpty() && firstHeading != null) {
            out += TextBlock(BlockType.HEADING, firstHeading)
        }
        return out
    }

    private fun chunk(text: String): List<Part> {
        val limit = 7000
        val out = ArrayList<Part>()
        var rest = text
        var n = 1
        while (rest.length > limit) {
            var cut = rest.lastIndexOf("\n\n", limit)
            if (cut < limit / 2) cut = rest.lastIndexOf('\n', limit)
            if (cut < limit / 2) cut = limit
            out += Part("Часть $n", blocks(rest.substring(0, cut)))
            rest = rest.substring(cut).trimStart()
            n += 1
        }
        if (rest.isNotBlank()) out += Part("Часть $n", blocks(rest))
        return out
    }

    private fun normalize(raw: String): String = raw
        .removePrefix("\uFEFF")
        .replace("\r\n", "\n")
        .replace('\r', '\n')
        .replace('\u00A0', ' ')
        .trim()
}
