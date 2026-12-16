package dev.akkord.audio

import java.io.File
import kotlinx.coroutines.flow.StateFlow

/** Единая точка управления аудиовыходом Akkord. */
object AudioController {
    val state: StateFlow<AudioPlaybackState> = AudioEngine.playbackState

    fun play(
        pcm: Pcm,
        gain: Float,
        title: String? = null,
        crossfadeMs: Int = 1_500,
        detail: String? = null,
    ) = AudioEngine.play(pcm, gain, title, crossfadeMs, detail)

    fun playFile(
        file: File,
        gain: Float,
        title: String? = file.name,
        crossfadeMs: Int = 1_500,
        loop: Boolean = true,
        detail: String? = null,
    ) = AudioEngine.playFile(file, gain, title, crossfadeMs, loop, detail)

    fun setGain(gain: Float) = AudioEngine.setGain(gain)
    fun stop(fadeMs: Int = 320) = AudioEngine.stop(fadeMs)
    fun pause() = AudioEngine.pause()
    fun resume() = AudioEngine.resume()
    fun togglePause() = AudioEngine.togglePause()
    fun hardStop() = AudioEngine.hardStop()
    fun reportError(message: String) = AudioEngine.reportError(message)
}
