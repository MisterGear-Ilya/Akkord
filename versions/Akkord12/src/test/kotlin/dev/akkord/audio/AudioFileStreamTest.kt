package dev.akkord.audio

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class AudioFileStreamTest {

    @Test
    fun `wav is decoded in bounded chunks and reaches eof without loading whole file`() {
        val file = Files.createTempFile("akkord-stream", ".wav")
        try {
            val pcm = Pcm(44_100, 2, ByteArray(44_100 * 4) { (it % 97).toByte() })
            Files.write(file, pcm.wav)
            val buffer = ByteArray(2_048)
            var total = 0
            AudioFileStream(file.toFile(), loop = false).use { stream ->
                assertEquals(44_100f, stream.format.sampleRate)
                assertEquals(2, stream.format.channels)
                while (true) {
                    val count = stream.read(buffer, 0, buffer.size)
                    if (count < 0) break
                    assertTrue(count <= buffer.size)
                    assertEquals(0, count % stream.format.frameSize)
                    total += count
                }
                assertEquals(-1, stream.read(buffer, 0, buffer.size))
            }
            assertEquals(pcm.data.size, total)
        } finally {
            Files.deleteIfExists(file)
        }
    }

    @Test
    fun `looping stream restarts at eof`() {
        val file = Files.createTempFile("akkord-loop", ".wav")
        try {
            val pcm = Pcm(44_100, 2, ByteArray(4_096) { (it % 113).toByte() })
            Files.write(file, pcm.wav)
            AudioFileStream(file.toFile(), loop = true).use { stream ->
                val buffer = ByteArray(8_192)
                val first = stream.read(buffer, 0, buffer.size)
                val second = stream.read(buffer, 0, buffer.size)
                assertEquals(pcm.data.size, first)
                assertEquals(pcm.data.size, second)
            }
        } finally {
            Files.deleteIfExists(file)
        }
    }

    @Test
    fun `missing file is rejected before playback`() {
        val missing = Files.createTempDirectory("akkord-missing").resolve("missing.wav")
        assertFailsWith<IllegalArgumentException> {
            AudioFileStream(missing.toFile(), loop = false)
        }
    }
    @Test
    fun `mono wav keeps mono output instead of forcing stereo conversion`() {
        val file = Files.createTempFile("akkord-mono", ".wav")
        try {
            val pcm = Pcm(44_100, 1, ByteArray(4_096) { (it % 71).toByte() })
            Files.write(file, pcm.wav)
            AudioFileStream(file.toFile(), loop = false).use { stream ->
                assertEquals(1, stream.format.channels)
                val buffer = ByteArray(1_024)
                var total = 0
                while (true) {
                    val count = stream.read(buffer, 0, buffer.size)
                    if (count < 0) break
                    total += count
                }
                assertEquals(pcm.data.size, total)
            }
        } finally {
            Files.deleteIfExists(file)
        }
    }

}
