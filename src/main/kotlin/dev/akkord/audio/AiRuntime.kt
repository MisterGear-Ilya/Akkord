package dev.akkord.audio

import dev.akkord.data.AiBackend

/**
 * Текущий AI-бэкенд. Обновляется из настроек при каждом изменении, чтобы
 * существующие вызовы помощника и OCR автоматически шли в OpenCode.
 */
object AiRuntime {
    @Volatile
    var backend: AiBackend = AiBackend.OLLAMA

    @Volatile
    var openCodeEndpoint: String = "http://127.0.0.1:4096/v1"

    @Volatile
    var openCodeModel: String = ""

    @Volatile
    var openCodeApiKey: String = ""
}
