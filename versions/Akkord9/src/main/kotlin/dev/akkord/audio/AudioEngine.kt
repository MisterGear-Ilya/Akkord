package dev.akkord.audio

import java.io.File
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine

/** Локальный PCM-плеер с одновременным затуханием старого и появлением нового трека. */
object AudioEngine {

    private class Player(
        val pcm: Pcm,
        val line: SourceDataLine,
        val title: String?,
    ) {
        @Volatile var stopped = false
        @Volatile var currentGain = 0f
        @Volatile private var fadeFrom = 0f
        @Volatile private var fadeTo = 0f
        @Volatile private var fadeStarted = System.nanoTime()
        @Volatile private var fadeDurationNanos = 1L
        @Volatile var stopAfterFade = false

        fun fadeTo(gain: Float, durationMs: Int, stop: Boolean) {
            fadeFrom = currentGain
            fadeTo = gain.coerceIn(0f, 1f)
            fadeStarted = System.nanoTime()
            fadeDurationNanos = durationMs.coerceAtLeast(0) * 1_000_000L
            stopAfterFade = stop
            if (fadeDurationNanos == 0L) currentGain = fadeTo
        }

        fun gainAt(time: Long): Float {
            val duration = fadeDurationNanos
            if (duration <= 0L) return fadeTo
            val progress = ((time - fadeStarted).toDouble() / duration).coerceIn(0.0, 1.0).toFloat()
            val gain = fadeFrom + (fadeTo - fadeFrom) * progress
            currentGain = gain
            return gain
        }

        fun finished(time: Long): Boolean {
            if (!stopAfterFade || fadeTo > 0f) return false
            return time - fadeStarted >= fadeDurationNanos
        }
    }

    private val lock = Any()
    private val players = linkedSetOf<Player>()
    private var activePlayer: Player? = null

    @Volatile
    var isPlaying: Boolean = false
        private set

    @Volatile
    var currentTitle: String? = null
        private set

    /** Новый трек плавно входит, предыдущий параллельно затухает. */
    fun play(pcm: Pcm, gain: Float, title: String? = null, crossfadeMs: Int = 1_500) {
        if (pcm.data.isEmpty()) return
        val fade = crossfadeMs.coerceIn(0, 8_000)
        val nextLine = try {
            openLine(pcm)
        } catch (firstError: Throwable) {
            // Некоторые аудиодрайверы разрешают только одну линию. В таком
            // случае оставляем воспроизведение рабочим, но без перекрытия треков.
            hardStop()
            runCatching { openLine(pcm) }.getOrElse { throw firstError }
        }
        val next = Player(pcm, nextLine, title)
        next.fadeTo(gain, fade, false)

        synchronized(lock) {
            val previous = activePlayer
            players.toList().filter { it !== previous }.forEach { old ->
                old.stopped = true
                runCatching { old.line.stop() }
                runCatching { old.line.close() }
                players.remove(old)
            }
            previous?.fadeTo(0f, fade, true)
            players += next
            activePlayer = next
            currentTitle = title
            isPlaying = true
        }

        Thread({ pump(next) }, "akkord-audio-${title ?: "track"}").apply {
            isDaemon = true
            start()
        }
    }

    fun setGain(gain: Float) {
        synchronized(lock) {
            activePlayer?.fadeTo(gain, 180, false)
        }
    }

    fun stop(fadeMs: Int = 320) {
        synchronized(lock) {
            players.toList().forEach { it.fadeTo(0f, fadeMs.coerceAtLeast(60), true) }
        }
    }

    fun hardStop() {
        synchronized(lock) {
            players.toList().forEach { player ->
                player.stopped = true
                runCatching { player.line.stop() }
                runCatching { player.line.close() }
            }
            players.clear()
            activePlayer = null
            isPlaying = false
            currentTitle = null
        }
    }

    /** Читает WAV/MP3/Ogg/AIFF/AU в PCM. Декодеры MP3/Ogg поставляются runtime-зависимостями. */
    fun load(file: File): Pcm {
        AudioSystem.getAudioInputStream(file).use { src ->
            val channels = src.format.channels.coerceIn(1, 2)
            val target = AudioFormat(
                AudioFormat.Encoding.PCM_SIGNED,
                44100f, 16, channels, channels * 2, 44100f, false,
            )
            AudioSystem.getAudioInputStream(target, src).use { conv ->
                return Pcm(44100, channels, conv.readBytes())
            }
        }
    }

    private fun openLine(pcm: Pcm): SourceDataLine {
        val format = AudioFormat(pcm.sampleRate.toFloat(), 16, pcm.channels, true, false)
        val line = AudioSystem.getSourceDataLine(format)
        line.open(format, 16384)
        line.start()
        return line
    }

    private fun pump(player: Player) {
        val pcm = player.pcm
        val frameSize = pcm.channels * 2
        val buffer = ByteArray(512 * frameSize)
        var position = 0
        try {
            while (!player.stopped && player.line.isOpen) {
                val now = System.nanoTime()
                if (player.finished(now)) break

                val count = minOf(buffer.size, pcm.data.size - position)
                if (count <= 0) {
                    position = 0
                    continue
                }
                System.arraycopy(pcm.data, position, buffer, 0, count)
                position += count

                val frames = count / frameSize
                val initialGain = player.gainAt(now)
                for (frame in 0 until frames) {
                    val progressTime = now + frame * 1_000_000_000L / pcm.sampleRate
                    val gain = player.gainAt(progressTime).coerceIn(0f, 1f)
                    for (channel in 0 until pcm.channels) {
                        val index = frame * frameSize + channel * 2
                        val sample = ((buffer[index + 1].toInt() shl 8) or (buffer[index].toInt() and 0xFF)).toShort()
                        val value = (sample * gain).toInt().coerceIn(-32768, 32767)
                        buffer[index] = (value and 0xFF).toByte()
                        buffer[index + 1] = ((value shr 8) and 0xFF).toByte()
                    }
                }
                player.line.write(buffer, 0, count)
                if (position >= pcm.data.size) position = 0
                if (initialGain <= 0f && player.finished(System.nanoTime())) break
            }
            runCatching { player.line.drain() }
        } catch (_: Throwable) {
            // Закрытие аудиолинии при остановке/переключении — штатный сценарий.
        } finally {
            runCatching { player.line.stop() }
            runCatching { player.line.close() }
            synchronized(lock) {
                players.remove(player)
                if (activePlayer === player) {
                    activePlayer = null
                    currentTitle = null
                }
                isPlaying = players.isNotEmpty()
            }
        }
    }
}
