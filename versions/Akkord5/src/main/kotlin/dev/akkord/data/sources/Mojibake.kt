package dev.akkord.data.sources

import java.nio.charset.Charset

/**
 * Чинит текст, который дважды перекодировали.
 *
 * Suwayomi иногда отдаёт названия из расширений в виде
 * `ÐœÐ°Ð³Ð¸Ñ‡ÐµÑÐºÐ°Ñ Ð±Ð¸Ñ‚Ð²Ð°`: исходный UTF-8 приняли за Latin-1
 * (или Windows-1251) и снова сохранили как UTF-8. Функция пробует обратное
 * преобразование и принимает его только если текст стал заметно «читаемее»,
 * поэтому нормальные русские и английские строки остаются нетронутыми.
 */
object Mojibake {

    private val charsets = listOf(
        Charsets.ISO_8859_1,
        runCatching { Charset.forName("windows-1251") }.getOrNull(),
    ).filterNotNull()

    fun repair(value: String?): String? {
        if (value.isNullOrBlank()) return value
        var best = value
        var bestScore = score(value)
        for (charset in charsets) {
            val candidate = runCatching {
                String(value.toByteArray(charset), Charsets.UTF_8)
            }.getOrNull() ?: continue
            if (candidate == value || candidate.contains('\uFFFD')) continue
            val candidateScore = score(candidate)
            if (candidateScore > bestScore + 2) {
                best = candidate
                bestScore = candidateScore
            }
        }
        return best
    }

    /** Признаки «человеческого» текста: буквы и пробелы полезны, C1-контролы — нет. */
    private fun score(text: String): Int {
        var result = 0
        for (char in text) {
            result += when {
                char in 'А'..'я' || char == 'Ё' || char == 'ё' -> 4
                char.code in 0x80..0x9F -> -5
                char == '\uFFFD' -> -8
                char.isLetterOrDigit() -> 2
                char.isWhitespace() -> 1
                char in ".,:;!?()[]{}«»\"'`-–—…/\\|+&%#@*" -> 1
                else -> 0
            }
        }
        return result
    }
}
