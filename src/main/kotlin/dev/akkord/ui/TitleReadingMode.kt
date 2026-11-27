package dev.akkord.ui

/** Режим анализа и озвучки, сохраняемый отдельно для каждого тайтла. */
enum class TitleReadingMode(
    val key: String,
    val title: String,
    val description: String,
    val usesAi: Boolean,
    val usesVoice: Boolean,
) {
    PLAIN(
        "plain",
        "Обычное чтение",
        "Только текст и страницы. Без ИИ, музыки по сцене и озвучки.",
        usesAi = false,
        usesVoice = false,
    ),
    AI_SILENT(
        "ai_silent",
        "С ИИ",
        "ИИ сам выбирает атмосферу и музыку по сцене. Текст не читается вслух.",
        usesAi = true,
        usesVoice = false,
    ),
    AI_WITH_VOICE(
        "ai_voice",
        "ИИ и озвучка",
        "ИИ анализирует сцену, а системный голос читает текст книги.",
        usesAi = true,
        usesVoice = true,
    ),
    VOICE_ONLY(
        "voice_only",
        "Только озвучка",
        "Системный голос читает текст. Ollama не запускается.",
        usesAi = false,
        usesVoice = true,
    );

    companion object {
        fun fromKey(value: String?): TitleReadingMode? = entries.firstOrNull { it.key == value }
    }
}

data class PendingTitleReadingRequest(
    val manga: dev.akkord.core.Manga,
    val chapter: dev.akkord.core.Chapter? = null,
    val startPage: Int? = null,
)
