package dev.akkord.audio

import java.io.File
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine

/**
 * Проигрыватель PCM с плавным входом/выходом и бесшовной петлёй.
 *
 * Специально минимальный: один поток записи в SourceDataLine, громкость
 * меняется шагами по 4% на буфер, поэтому смена трека не щёлкает. Позже на
 * Android этот класс заменяется на MediaPlayer/SoundPool с тем же API.
 */
object AudioEngine {

    private val lock = Any()

    @Volatile private var stopFlag = false
    @Volatile private var gainTarget = 0f
    @Volatile private var gainCurrent = 0f
    @Volatile private var generation = 0

    private var line: SourceDataLine? = null
    private var thread: Thread? = null

    @Volatile
    var isPlaying: Boolean = false
        private set

    @Volatile
    var currentTitle: String? = null
        private set

    fun play(pcm: Pcm, gain: Float, title: String? = null) {
        if (pcm.data.isEmpty()) return
        synchronized(lock) {
            generation += 1
            closeLine()
            val format = AudioFormat(pcm.sampleRate.toFloat(), 16, pcm.channels, true, false)
            val dl = AudioSystem.getSourceDataLine(format)
            dl.open(format, 16384)
            dl.start()
            line = dl
            gainCurrent = 0f
            gainTarget = gain.coerceIn(0f, 1f)
            stopFlag = false
            isPlaying = true
            currentTitle = title
            val worker = Thread({ pump(pcm, dl) }, "akkord-audio")
            worker.isDaemon = true
            worker.start()
            thread = worker
        }
    }

    fun setGain(gain: Float) {
        gainTarget = gain.coerceIn(0f, 1f)
    }

    /** Плавно гасит текущий трек. */
    fun stop(fadeMs: Int = 320) {
        if (!isPlaying) return
        gainTarget = 0f
        val gen = generation
        val killer = Thread {
            runCatching { Thread.sleep(fadeMs.toLong().coerceAtLeast(60)) }
            if (gen == generation) hardStop()
        }
        killer.isDaemon = true
        killer.start()
    }

    fun hardStop() {
        synchronized(lock) {
            generation += 1
            stopFlag = true
            closeLine()
            isPlaying = false
            currentTitle = null
            thread = null
        }
    }

    /** Читает WAV/MP3/Ogg в PCM. Требует mp3spi для MP3 (лежит в runtime-зависимостях). */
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

    // ------------------------------------------------------------------ запись

    private fun pump(pcm: Pcm, dl: SourceDataLine) {
        val frame = pcm.channels * 2
        val buf = ByteArray(512 * frame)
        var pos = 0
        try {
            while (!stopFlag && dl.isOpen) {
                val n = minOf(buf.size, pcm.data.size - pos)
                if (n <= 0) {
                    pos = 0
                    continue
                }
                System.arraycopy(pcm.data, pos, buf, 0, n)
                pos += n

                val frames = n / frame
                val from = gainCurrent
                val to = rampTarget(from)
                for (f in 0 until frames) {
                    val gain = from + (to - from) * (f + 1) / frames
                    for (c in 0 until pcm.channels) {
                        val i = f * frame + c * 2
                        val sample = ((buf[i + 1].toInt() shl 8) or (buf[i].toInt() and 0xFF)).toShort()
                        val value = (sample * gain).toInt().coerceIn(-32768, 32767)
                        buf[i] = (value and 0xFF).toByte()
                        buf[i + 1] = ((value shr 8) and 0xFF).toByte()
                    }
                }
                gainCurrent = to
                dl.write(buf, 0, n)
                if (pos >= pcm.data.size) pos = 0
            }
            runCatching { dl.drain() }
        } catch (_: Throwable) {
            // линию закрыли при смене трека — это штатно
        } finally {
            runCatching { dl.stop() }
            runCatching { dl.close() }
        }
    }

    private fun rampTarget(current: Float): Float {
        val delta = gainTarget - current
        val step = 0.04f
        return when {
            delta > step -> current + step
            delta < -step -> current - step
            else -> gainTarget
        }
    }

    private fun closeLine() {
        runCatching { line?.stop() }
        runCatching { line?.close() }
        line = null
    }
}
