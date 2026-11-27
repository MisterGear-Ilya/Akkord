package dev.akkord.ui

/** Режим анализа и озвучки, сохраняемый отдельно для каждого тайтла. */
enum class TitleReadingMode(
    val key: String,
    val title: String,
    val description: String,
    val usesAi: Boolean,
    val usesVoice: Boolean,
) {
    AI_SILENT(
        "ai_silent",
        "ИИ без озвучки",
        "Ollama анализирует главы и подбирает атмосферу. Текст не читается вслух.",
        usesAi = true,
        usesVoice = false,
    ),
    AI_WITH_VOICE(
        "ai_voice",
        "ИИ + озвучка",
        "ИИ анализирует содержание, а системный голос Windows читает текст книги.",
        usesAi = true,
        usesVoice = true,
    ),
    VOICE_ONLY(
        "voice_only",
        "Озвучка без ИИ",
        "Только системное чтение текста. Ollama не запускается.",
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
