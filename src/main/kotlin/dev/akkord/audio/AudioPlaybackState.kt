package dev.akkord.audio

/**
 * Состояние общего аудиовыхода для Compose и других UI-клиентов.
 *
 * `source` — чем реально звучит сцена (локальный файл, синтез), `detail` —
 * причина перехода на резервный источник, `error` — последняя ошибка
 * аудиоустройства. Эти поля показываются в мини-плеере и настройках.
 */
data class AudioPlaybackState(
    val isPlaying: Boolean = false,
    val isPaused: Boolean = false,
    val currentTitle: String? = null,
    val source: String? = null,
    val detail: String? = null,
    val error: String? = null,
)
