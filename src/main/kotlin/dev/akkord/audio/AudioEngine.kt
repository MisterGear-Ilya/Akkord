package dev.akkord.audio

import java.io.ByteArrayOutputStream
import java.io.File
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Локальный аудиодвижок с потоковым декодированием и crossfade. */
object AudioEngine {

    private interface Source : AutoCloseable {
        val format: AudioFormat
        fun read(buffer: ByteArray): Int
    }

    private class PcmSource(
        private val pcm: Pcm,
        private val loop: Boolean,
    ) : Source {
        override val format = AudioFormat(pcm.sampleRate.toFloat(), 16, pcm.channels, true, false)
        private var position = 0

        override fun read(buffer: ByteArray): Int {
            val frameSize = format.frameSize.coerceAtLeast(1)
            val available = pcm.data.size - position
            if (available <= 0) {
                if (!loop) return -1
                position = 0
            }
            val count = minOf(buffer.size, pcm.data.size - position)
            val aligned = count - count % frameSize
            if (aligned <= 0) return -1
            System.arraycopy(pcm.data, position, buffer, 0, aligned)
            position += aligned
            return aligned
        }

        override fun close() = Unit
    }

    private class FileSource(
        private val fileStream: AudioFileStream,
    ) : Source {
        override val format: AudioFormat = fileStream.format
        override fun read(buffer: ByteArray): Int = fileStream.read(buffer, 0, buffer.size)
        override fun close() = fileStream.close()
    }

    private class Player(
        val source: Source,
        val line: SourceDataLine,
        val title: String?,
        val sourceLabel: String?,
        val detail: String?,
    ) {
        @Volatile var stopped = false
        @Volatile var currentGain = 0f
        @Volatile private var fadeFrom = 0f
        @Volatile private var fadeTo = 0f
        @Volatile private var fadeStarted = System.nanoTime()
        @Volatile private var fadeDurationNanos = 1L
        @Volatile var stopAfterFade = false
        @Volatile private var pausedAt = 0L

        fun fadeTo(gain: Float, durationMs: Int, stop: Boolean) {
            fadeFrom = currentGain
            fadeTo = gain.coerceIn(0f, 1f)
            val pausedTime = pausedAt
            fadeStarted = if (pausedTime > 0L) pausedTime else System.nanoTime()
            fadeDurationNanos = durationMs.coerceAtLeast(0) * 1_000_000L
            stopAfterFade = stop
            if (fadeDurationNanos == 0L) currentGain = fadeTo
        }

        fun pause(time: Long) {
            if (pausedAt == 0L) pausedAt = time
        }

        fun resume(time: Long) {
            val pausedTime = pausedAt
            if (pausedTime == 0L) return
            fadeStarted += (time - pausedTime).coerceAtLeast(0L)
            pausedAt = 0L
        }

        private fun effectiveTime(time: Long): Long = pausedAt.takeIf { it > 0L } ?: time

        fun gainAt(time: Long): Float {
            val duration = fadeDurationNanos
            if (duration <= 0L) return fadeTo
            val progress = ((effectiveTime(time) - fadeStarted).toDouble() / duration)
                .coerceIn(0.0, 1.0).toFloat()
            val gain = fadeFrom + (fadeTo - fadeFrom) * progress
            currentGain = gain
            return gain
        }

        fun finished(time: Long): Boolean =
            stopAfterFade && fadeTo <= 0f && effectiveTime(time) - fadeStarted >= fadeDurationNanos
    }

    private val lock = Any()
    private val players = linkedSetOf<Player>()
    private var activePlayer: Player? = null
    private var commandGeneration = 0L
    private var paused = false
    private val mutablePlaybackState = MutableStateFlow(AudioPlaybackState())
    val playbackState: StateFlow<AudioPlaybackState> = mutablePlaybackState.asStateFlow()

    @Volatile
    var isPlaying: Boolean = false
        private set

    @Volatile
    var currentTitle: String? = null
        private set

    @Volatile
    private var currentSource: String? = null

    @Volatile
    private var currentDetail: String? = null

    @Volatile
    private var lastError: String? = null

    /** Воспроизводит PCM. Синтезированные петли остаются в памяти, как и раньше. */
    fun play(
        pcm: Pcm,
        gain: Float,
        title: String? = null,
        crossfadeMs: Int = 1_500,
        detail: String? = null,
    ) {
        if (pcm.data.isEmpty()) return
        start(PcmSource(pcm, loop = true), gain, title, crossfadeMs, "Синтез", detail)
    }

    /**
     * Воспроизводит файл потоково: весь MP3/OGG/WAV не декодируется в ByteArray.
     * loop=true сохраняет прежнее поведение партитуры — трек звучит до смены сцены.
     */
    fun playFile(
        file: File,
        gain: Float,
        title: String? = file.name,
        crossfadeMs: Int = 1_500,
        loop: Boolean = true,
        detail: String? = null,
    ) {
        val source = FileSource(AudioFileStream(file, loop))
        start(source, gain, title, crossfadeMs, "Локальный файл", detail)
    }

    /** Показывает ошибку аудиовыхода, даже если активного трека уже нет. */
    fun reportError(message: String) {
        synchronized(lock) {
            lastError = message
            publishStateLocked()
        }
    }

    private fun start(
        source: Source,
        gain: Float,
        title: String?,
        crossfadeMs: Int,
        sourceLabel: String?,
        detail: String?,
    ) {
        var generation = synchronized(lock) { ++commandGeneration }
        val fade = crossfadeMs.coerceIn(0, 8_000)
        val nextLine = try {
            openLine(source.format)
        } catch (firstError: Throwable) {
            val wasPaused = synchronized(lock) { paused }
            hardStop(resetPaused = false)
            synchronized(lock) {
                paused = wasPaused
                publishStateLocked()
            }
            generation = synchronized(lock) { ++commandGeneration }
            try {
                openLine(source.format)
            } catch (secondError: Throwable) {
                synchronized(lock) {
                    paused = false
                    publishStateLocked()
                }
                runCatching { source.close() }
                secondError.addSuppressed(firstError)
                throw secondError
            }
        }
        val next = Player(source, nextLine, title, sourceLabel, detail)
        next.fadeTo(gain, fade, false)

        val accepted = synchronized(lock) {
            if (generation != commandGeneration) {
                closePlayer(next)
                false
            } else {
                try {
                    if (paused) next.pause(System.nanoTime()) else nextLine.start()
                } catch (t: Throwable) {
                    closePlayer(next)
                    throw t
                }
                val previous = activePlayer
                players.toList().filter { it !== previous }.forEach(::closePlayer)
                previous?.fadeTo(0f, fade, true)
                players += next
                activePlayer = next
                currentTitle = title
                currentSource = sourceLabel
                currentDetail = detail
                lastError = null
                isPlaying = true
                publishStateLocked()
                true
            }
        }
        if (!accepted) return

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
            commandGeneration += 1
            lastError = null
            players.toList().forEach { it.fadeTo(0f, fadeMs.coerceAtLeast(0), true) }
            publishStateLocked()
        }
    }

    fun pause() {
        synchronized(lock) {
            if (players.isEmpty() || paused) return
            paused = true
            val now = System.nanoTime()
            players.forEach { player ->
                player.pause(now)
                runCatching { player.line.stop() }
            }
            publishStateLocked()
        }
    }

    fun resume() {
        synchronized(lock) {
            if (!paused || players.isEmpty()) return
            paused = false
            val now = System.nanoTime()
            players.forEach { player ->
                player.resume(now)
                if (player.line.isOpen) runCatching { player.line.start() }
            }
            publishStateLocked()
        }
    }

    fun togglePause() {
        if (playbackState.value.isPaused) resume() else pause()
    }

    fun hardStop(resetPaused: Boolean = true) {
        synchronized(lock) {
            commandGeneration += 1
            players.toList().forEach(::closePlayer)
            players.clear()
            activePlayer = null
            isPlaying = false
            currentTitle = null
            currentSource = null
            currentDetail = null
            lastError = null
            if (resetPaused) paused = false
            publishStateLocked()
        }
    }

    /** Совместимый декодер для небольших звуков и тестов. Большие треки надо играть через playFile. */
    fun load(file: File, maxDecodedBytes: Long = MAX_IN_MEMORY_DECODE_BYTES): Pcm {
        require(maxDecodedBytes > 0L) { "Лимит декодирования должен быть положительным" }
        AudioFileStream(file, loop = false).use { stream ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(STREAM_BUFFER_BYTES)
            while (true) {
                val count = stream.read(buffer, 0, buffer.size)
                if (count < 0) break
                require(output.size().toLong() + count <= maxDecodedBytes) {
                    "Аудиофайл слишком большой для загрузки в память. Используй потоковое воспроизведение."
                }
                output.write(buffer, 0, count)
            }
            return Pcm(
                stream.format.sampleRate.toInt(),
                stream.format.channels,
                output.toByteArray(),
            )
        }
    }

    private fun openLine(format: AudioFormat): SourceDataLine {
        val line = AudioSystem.getSourceDataLine(format)
        line.open(format, LINE_BUFFER_BYTES)
        return line
    }

    private fun pump(player: Player) {
        val frameSize = player.source.format.frameSize.coerceAtLeast(1)
        val buffer = ByteArray(STREAM_BUFFER_BYTES - STREAM_BUFFER_BYTES % frameSize)
        try {
            while (!player.stopped && player.line.isOpen) {
                val now = System.nanoTime()
                if (player.finished(now)) break

                val count = player.source.read(buffer)
                if (count < 0) break
                if (count == 0) {
                    Thread.sleep(3)
                    continue
                }
                val alignedCount = count - count % frameSize
                if (alignedCount <= 0) continue

                val initialGain = player.gainAt(now)
                applyGain(buffer, alignedCount, frameSize, player.source.format.channels, player, now)
                player.line.write(buffer, 0, alignedCount)
                if (initialGain <= 0f && player.finished(System.nanoTime())) break
            }
            if (!player.stopped) runCatching { player.line.drain() }
        } catch (_: Throwable) {
            // Закрытие линии или потока при остановке/переключении — штатный сценарий.
        } finally {
            closePlayer(player)
            synchronized(lock) {
                players.remove(player)
                if (activePlayer === player) {
                    activePlayer = null
                    currentTitle = null
                    currentSource = null
                    currentDetail = null
                }
                isPlaying = players.isNotEmpty()
                if (players.isEmpty()) paused = false
                publishStateLocked()
            }
        }
    }

    private fun applyGain(
        buffer: ByteArray,
        count: Int,
        frameSize: Int,
        channels: Int,
        player: Player,
        startedAt: Long,
    ) {
        val sampleBytes = 2
        val frames = count / frameSize
        for (frame in 0 until frames) {
            val time = startedAt + frame * 1_000_000_000L / player.source.format.sampleRate.toLong().coerceAtLeast(1L)
            val gain = player.gainAt(time).coerceIn(0f, 1f)
            for (channel in 0 until channels) {
                val index = frame * frameSize + channel * sampleBytes
                val sample = ((buffer[index + 1].toInt() shl 8) or (buffer[index].toInt() and 0xFF)).toShort()
                val value = (sample * gain).toInt().coerceIn(-32768, 32767)
                buffer[index] = (value and 0xFF).toByte()
                buffer[index + 1] = ((value shr 8) and 0xFF).toByte()
            }
        }
    }

    private fun closePlayer(player: Player) {
        player.stopped = true
        runCatching { player.line.stop() }
        runCatching { player.line.close() }
        runCatching { player.source.close() }
    }

    private fun publishStateLocked() {
        val active = activePlayer
        mutablePlaybackState.value = AudioPlaybackState(
            isPlaying = isPlaying,
            isPaused = paused && players.isNotEmpty(),
            currentTitle = currentTitle,
            source = active?.sourceLabel ?: currentSource,
            detail = active?.detail ?: currentDetail,
            error = lastError,
        )
    }

    private const val STREAM_BUFFER_BYTES = 8 * 1024
    private const val LINE_BUFFER_BYTES = 32 * 1024
    private const val MAX_IN_MEMORY_DECODE_BYTES = 64L * 1024L * 1024L
}
