package dev.akkord.audio

import kotlinx.serialization.Serializable

/** Настроение фрагмента. Из него синтезируется мелодия. */
@Serializable
enum class Mood(
    val title: String,
    val hint: String,
    val baseHz: Double,
    val minor: Boolean,
    val tempo: Int,
    val density: Double,
    val pad: Boolean,
) {
    CALM("Спокойствие", "ровно и тепло", 220.00, false, 60, 0.34, true),
    DAWN("Рассвет", "светлое начало", 261.63, false, 72, 0.50, true),
    MYSTERY("Тайна", "полутона, вопрос", 196.00, true, 54, 0.28, true),
    TENSION("Напряжение", "пульс и ожидание", 174.61, true, 88, 0.58, false),
    CHASE("Погоня", "быстро и резко", 146.83, true, 132, 0.84, false),
    SORROW("Печаль", "медленно и низко", 164.81, true, 48, 0.22, true),
}
