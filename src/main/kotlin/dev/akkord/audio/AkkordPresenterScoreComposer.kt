package dev.akkord.audio

import dev.akkord.core.ChapterPayload

/**
 * Akkord Presenter — встроенный композитор для показа.
 *
 * Это не сеть и не Ollama: партитура собирается за микросекунды по
 * кинематографичной дуге, выбранной из названия, жанров и описания. Задача —
 * чтобы на презентации глава сразу звучала цельно, пока локальная модель
 * ещё думает.
 */
object AkkordPresenterScoreComposer {
    const val ENGINE = "akkord-presenter-v1"

    private val epic = listOf(
        Mood.DAWN, Mood.TENSION, Mood.TENSION, Mood.CHASE,
        Mood.CHASE, Mood.SORROW, Mood.DAWN, Mood.CALM,
    )
    private val romance = listOf(
        Mood.CALM, Mood.DAWN, Mood.CALM, Mood.MYSTERY,
        Mood.SORROW, Mood.DAWN, Mood.CALM, Mood.DAWN,
    )
    private val mystery = listOf(
        Mood.MYSTERY, Mood.MYSTERY, Mood.TENSION, Mood.TENSION,
        Mood.CHASE, Mood.CALM, Mood.DAWN, Mood.SORROW,
    )
    private val drama = listOf(
        Mood.CALM, Mood.SORROW, Mood.TENSION, Mood.SORROW,
        Mood.DAWN, Mood.CHASE, Mood.DAWN, Mood.CALM,
    )
    private val defaultArc = listOf(
        Mood.DAWN, Mood.CALM, Mood.MYSTERY, Mood.TENSION,
        Mood.CHASE, Mood.SORROW, Mood.DAWN, Mood.CALM,
    )

    fun presentationScore(
        chapterId: String,
        payload: ChapterPayload,
        chapterName: String,
        hint: String = "",
    ): ChapterScore {
        val positions = payload.pageCount
        if (positions <= 0) return ChapterScore(chapterId, analysisEngine = ENGINE)

        val context = "$chapterName $hint".lowercase()
        val arc = chooseArc(context)
        val count = when {
            positions <= 3 -> positions
            positions <= 10 -> 4
            positions <= 24 -> 6
            else -> 8
        }.coerceIn(1, arc.size)

        val segments = (0 until count).map { index ->
            val from = index * positions / count
            val to = (((index + 1) * positions / count) - 1).coerceAtLeast(from)
            val mood = arc[index]
            val intensity = 0.35f + 0.55f * (index.toFloat() / (count - 1).coerceAtLeast(1))
            Segment(
                fromBlock = from,
                toBlock = to,
                mood = mood,
                gain = MoodAnalyzer.gainFor(mood, intensity.coerceIn(0f, 1f)),
            )
        }
        val arcTitle = segments.joinToString(" → ") { it.mood.title.lowercase() }
        return ChapterScore(
            chapterId = chapterId,
            segments = segments,
            masterGain = 0.82f,
            enabled = true,
            analyzed = true,
            analysis = "Akkord · презентационная партитура: $arcTitle. " +
                "Собрана мгновенно по названию и описанию, без Ollama.",
            analysisEngine = ENGINE,
        )
    }

    private fun chooseArc(context: String): List<Mood> = when {
        listOf("битв", "боев", "сраж", "войн", "погон", "экшен", "боевик", "battle", "fight")
            .any { it in context } -> epic
        listOf("любов", "роман", "сердц", "свидан", "нежн", "romance", "love")
            .any { it in context } -> romance
        listOf("тайн", "детектив", "загад", "тень", "мистик", "mystery", "detective")
            .any { it in context } -> mystery
        listOf("драм", "смерт", "потер", "слез", "трагед", "drama", "loss")
            .any { it in context } -> drama
        else -> defaultArc
    }
}
