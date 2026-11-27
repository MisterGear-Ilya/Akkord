package dev.akkord.audio

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals

class AudioMetadataReaderTest {

    @Test
    fun readsBasicId3v23Fields() {
        val frames = byteArrayOf(
            *frame("TIT2", "Night Drive"),
            *frame("TPE1", "Akkord Artist"),
            *frame("TALB", "Cinema OST"),
            *frame("TCON", "(26)Ambient"),
            *frame("TBPM", "128"),
        )
        val header = byteArrayOf(
            'I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(),
            3, 0, 0,
            ((frames.size shr 21) and 0x7F).toByte(),
            ((frames.size shr 14) and 0x7F).toByte(),
            ((frames.size shr 7) and 0x7F).toByte(),
            (frames.size and 0x7F).toByte(),
        )
        val file = File.createTempFile("akkord-tags", ".mp3")
        try {
            file.writeBytes(header + frames)
            val metadata = AudioMetadataReader.read(file)
            assertEquals("Night Drive", metadata.title)
            assertEquals("Akkord Artist", metadata.artist)
            assertEquals("Cinema OST", metadata.album)
            assertEquals("Ambient", metadata.genre)
            assertEquals(128, metadata.bpm)
        } finally {
            file.delete()
        }
    }

    @Test
    fun readsVorbisCommentsIncludingBpm() {
        val comments = listOf(
            "TITLE=Moonlit Road",
            "ARTIST=Local Composer",
            "ALBUM=Quiet Worlds",
            "GENRE=Ambient",
            "BPM=84",
        )
        val packet = ByteArrayOutputStream().apply {
            write(byteArrayOf(3) + "vorbis".toByteArray(Charsets.ISO_8859_1))
            writeLeInt("Akkord".toByteArray().size)
            write("Akkord".toByteArray())
            writeLeInt(comments.size)
            comments.forEach { comment ->
                val bytes = comment.toByteArray(Charsets.UTF_8)
                writeLeInt(bytes.size)
                write(bytes)
            }
        }.toByteArray()

        val metadata = AudioMetadataReader.parseVorbisCommentPacket(packet)
        assertEquals("Moonlit Road", metadata.title)
        assertEquals("Local Composer", metadata.artist)
        assertEquals("Quiet Worlds", metadata.album)
        assertEquals("Ambient", metadata.genre)
        assertEquals(84, metadata.bpm)
    }

    private fun ByteArrayOutputStream.writeLeInt(value: Int) {
        write(value and 0xFF)
        write((value shr 8) and 0xFF)
        write((value shr 16) and 0xFF)
        write((value shr 24) and 0xFF)
    }

    private fun frame(id: String, text: String): ByteArray {
        val payload = byteArrayOf(3) + text.toByteArray(Charsets.ISO_8859_1)
        val result = ByteArray(10 + payload.size)
        id.toByteArray(Charsets.ISO_8859_1).copyInto(result, 0)
        ByteBuffer.wrap(result, 4, 4).order(ByteOrder.BIG_ENDIAN).putInt(payload.size)
        payload.copyInto(result, 10)
        return result
    }
}
