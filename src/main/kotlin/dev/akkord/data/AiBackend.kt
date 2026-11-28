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
    OPENCODE_CLI(
        "OpenCode CLI",
        "Локальный OpenCode, уже установленный на компьютере. Без API-ключа.",
    ),
    OPENCODE(
        "OpenCode HTTP",
        "OpenAI-совместимый endpoint OpenCode или другого шлюза.",
    ),
}
