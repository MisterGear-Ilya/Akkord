package dev.akkord.core

/**
 * Разбор номера главы из названия — упрощённый аналог ChapterRecognition из
 * Mihon. Понимает «Глава 12», «Ch. 12.5», «Vol. 3 Ch. 7», «Том 2», а если
 * разметки нет — берёт первое отдельно стоящее число.
 */
object ChapterNumbers {

    data class Parsed(val chapter: Double, val volume: Double)

    private val volumeRe = Regex(
        """(?i)(?:том|vol(?:ume)?|book)\s*[.:№-]?\s*(\d{1,4}(?:[.,]\d{1,2})?)"""
    )
    private val chapterRe = Regex(
        """(?i)(?:chapter|chap|ch|глава|глав|гл)\s*[.:№-]?\s*(\d{1,4}(?:[.,]\d{1,2})?)"""
    )
    private val plainRe = Regex("""(?<![\d.,])(\d{1,4}(?:[.,]\d{1,2})?)(?![\d])""")

    fun parse(name: String): Parsed {
        val volume = volumeRe.find(name)?.groupValues?.get(1)?.let(::num) ?: -1.0
        val chapter = chapterRe.find(name)?.groupValues?.get(1)?.let(::num)
            ?: plainRe.find(name)?.groupValues?.get(1)?.let(::num)
            ?: -1.0
        return Parsed(chapter, volume)
    }

    fun num(raw: String): Double = raw.replace(',', '.').toDoubleOrNull() ?: -1.0

    /** Человеческое имя главы, если источник не дал своего. */
    fun title(number: Double, volume: Double): String = when {
        number >= 0.0 && volume >= 0.0 -> "Том ${plain(volume)}, глава ${plain(number)}"
        number >= 0.0 -> "Глава ${plain(number)}"
        volume >= 0.0 -> "Том ${plain(volume)}"
        else -> "Без названия"
    }

    /** 1.0 → «1», 12.5 → «12.5»: источник не должен давать «Глава 1.0». */
    private fun plain(value: Double): String {
        val long = value.toLong()
        return if (value == long.toDouble()) long.toString() else value.toString()
    }
}
