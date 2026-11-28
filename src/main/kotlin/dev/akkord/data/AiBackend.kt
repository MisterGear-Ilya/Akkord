package dev.akkord.data

import kotlinx.serialization.Serializable

/** Какой AI-бэкенд использовать для помощника, OCR и анализа. */
@Serializable
enum class AiBackend(
    val label: String,
    val description: String,
) {
    OLLAMA(
        "Ollama",
        "Локальная Ollama на этом компьютере.",
    ),
    OPENCODE(
        "OpenCode",
        "OpenAI-совместимый endpoint OpenCode или другого шлюза.",
    ),
}
