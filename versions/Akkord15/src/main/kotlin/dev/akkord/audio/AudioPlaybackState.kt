package dev.akkord.audio

/** Состояние общего аудиовыхода для Compose и других UI-клиентов. */
data class AudioPlaybackState(
    val isPlaying: Boolean = false,
    val isPaused: Boolean = false,
    val currentTitle: String? = null,
)
