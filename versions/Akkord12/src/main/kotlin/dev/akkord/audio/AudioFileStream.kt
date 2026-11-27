package dev.akkord.audio

import java.io.File
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.UnsupportedAudioFileException

/** Потоковый декодер аудиофайла. В памяти находится только внутренний буфер декодера. */
internal class AudioFileStream(
    private val file: File,
    private val loop: Boolean,
) : AutoCloseable {

    private var input: AudioInputStream? = null
    private var closed = false
    private var outputFormat: AudioFormat = OUTPUT_FORMAT
    val format: AudioFormat get() = outputFormat

    init {
        require(file.isFile && file.canRead()) { "Аудиофайл недоступен: ${file.absolutePath}" }
        input = openInput()
    }

    @Synchronized
    fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        check(!closed) { "Аудиопоток уже закрыт" }
        require(offset >= 0 && length >= 0 && offset + length <= buffer.size)
        if (length == 0) return 0

        var stream = input ?: return -1
        var count = stream.read(buffer, offset, length)
        if (count < 0 && loop) {
            stream.close()
            stream = openInput()
            input = stream
            count = stream.read(buffer, offset, length)
        }
        if (count <= 0) return count

        val frameSize = format.frameSize.coerceAtLeast(1)
        return count - count % frameSize
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        runCatching { input?.close() }
        input = null
    }

    private fun openInput(): AudioInputStream {
        val source = AudioSystem.getAudioInputStream(file)
        val sourceFormat = source.format
        val sampleRate = sourceFormat.sampleRate.takeIf { it.isFinite() && it > 0f } ?: 44_100f
        val channels = sourceFormat.channels.coerceIn(1, 2)
        val target = AudioFormat(
            AudioFormat.Encoding.PCM_SIGNED,
            sampleRate,
            16,
            channels,
            channels * 2,
            sampleRate,
            false,
        )
        outputFormat = target
        if (samePcmFormat(sourceFormat, target)) return source
        if (!AudioSystem.isConversionSupported(target, sourceFormat)) {
            source.close()
            throw UnsupportedAudioFileException(
                "Нельзя преобразовать ${sourceFormat.encoding}, ${sourceFormat.sampleRate} Hz, " +
                    "${sourceFormat.channels} ch в PCM ${target.sampleRate} Hz",
            )
        }
        return try {
            AudioSystem.getAudioInputStream(target, source)
        } catch (t: Throwable) {
            runCatching { source.close() }
            throw t
        }
    }

    private fun samePcmFormat(a: AudioFormat, b: AudioFormat): Boolean =
        a.encoding == AudioFormat.Encoding.PCM_SIGNED &&
            a.sampleRate == b.sampleRate &&
            a.sampleSizeInBits == b.sampleSizeInBits &&
            a.channels == b.channels &&
            a.frameSize == b.frameSize &&
            a.isBigEndian == b.isBigEndian

    companion object {
        val OUTPUT_FORMAT = AudioFormat(
            AudioFormat.Encoding.PCM_SIGNED,
            44_100f,
            16,
            2,
            4,
            44_100f,
            false,
        )
    }
}
