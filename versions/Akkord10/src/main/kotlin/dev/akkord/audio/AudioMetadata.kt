package dev.akkord.audio

import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import javax.sound.sampled.AudioSystem
import kotlin.math.roundToInt

/** Метаданные аудиофайла, которые можно прочитать без отправки файла в облако. */
data class AudioMetadata(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val genre: String? = null,
    val bpm: Int? = null,
    val durationMs: Long? = null,
)

object AudioMetadataReader {

    fun read(file: java.io.File): AudioMetadata {
        if (!file.isFile || !file.canRead()) return AudioMetadata()
        val tags = runCatching {
            when (file.extension.lowercase()) {
                "ogg", "oga" -> readVorbisComments(file).merge(readId3(file))
                else -> readId3(file)
            }
        }.getOrDefault(AudioMetadata())
        val duration = readDuration(file)
        return tags.copy(durationMs = duration)
    }

    private fun readId3(file: java.io.File): AudioMetadata {
        val values = linkedMapOf<String, String>()
        RandomAccessFile(file, "r").use { input ->
            if (input.length() >= 10) {
                val header = ByteArray(10)
                input.readFully(header)
                if (header.copyOfRange(0, 3).decodeToString() == "ID3") {
                    val version = header[3].toInt() and 0xFF
                    val tagSize = synchsafe(header, 6)
                    if (version in 3..4 && tagSize in 1..2_000_000 && tagSize.toLong() <= input.length() - 10) {
                        val data = ByteArray(tagSize)
                        input.readFully(data)
                        parseFrames(data, version, values)
                    }
                }
            }
            if (values.isEmpty() && input.length() >= 128) {
                input.seek(input.length() - 128)
                val tag = ByteArray(128)
                input.readFully(tag)
                if (tag.copyOfRange(0, 3).decodeToString() == "TAG") {
                    put(values, "title", latin(tag, 3, 30))
                    put(values, "artist", latin(tag, 33, 30))
                    put(values, "album", latin(tag, 63, 30))
                    put(values, "genre", genreName(tag[127].toInt() and 0xFF))
                }
            }
        }
        val bpm = values["bpm"]?.replace(',', '.')?.toDoubleOrNull()
            ?.roundToInt()?.takeIf { it in 30..300 }
        return AudioMetadata(
            title = values["title"],
            artist = values["artist"],
            album = values["album"],
            genre = values["genre"],
            bpm = bpm,
        )
    }


    /** Читает Vorbis comments из заголовка OGG без декодирования аудиопотока. */
    private fun readVorbisComments(file: java.io.File): AudioMetadata {
        RandomAccessFile(file, "r").use { input ->
            val size = minOf(input.length(), 2L * 1024L * 1024L).toInt()
            if (size < 16) return AudioMetadata()
            val data = ByteArray(size)
            input.readFully(data)
            val marker = byteArrayOf(3) + "vorbis".toByteArray(StandardCharsets.ISO_8859_1)
            val start = findBytes(data, marker)
            if (start < 0) return AudioMetadata()
            return parseVorbisCommentPacket(data, start)
        }
    }

    /** Парсер comment packet вынесен отдельно, чтобы его можно было проверить без аудиофайла. */
    internal fun parseVorbisCommentPacket(data: ByteArray, packetStart: Int = 0): AudioMetadata {
        var offset = packetStart
        if (offset < 0 || offset + 7 > data.size) return AudioMetadata()
        if (data[offset].toInt() != 3 ||
            String(data, offset + 1, 6, StandardCharsets.ISO_8859_1) != "vorbis"
        ) return AudioMetadata()
        offset += 7

        fun readLength(): Int? {
            if (offset + 4 > data.size) return null
            val value = littleEndianInt(data, offset)
            offset += 4
            return value.takeIf { it >= 0 }
        }

        val vendorLength = readLength() ?: return AudioMetadata()
        if (vendorLength > data.size - offset) return AudioMetadata()
        offset += vendorLength
        val commentCount = readLength()?.takeIf { it in 0..2_048 } ?: return AudioMetadata()
        val values = linkedMapOf<String, String>()
        repeat(commentCount) {
            val length = readLength() ?: return AudioMetadata()
            if (length > data.size - offset) return AudioMetadata()
            val comment = String(data, offset, length, StandardCharsets.UTF_8)
            offset += length
            val separator = comment.indexOf('=')
            if (separator <= 0) return@repeat
            val key = comment.substring(0, separator).trim().uppercase()
            val value = comment.substring(separator + 1).trim()
            when (key) {
                "TITLE" -> put(values, "title", value)
                "ARTIST", "PERFORMER" -> put(values, "artist", value)
                "ALBUM" -> put(values, "album", value)
                "GENRE" -> put(values, "genre", value)
                "BPM", "TEMPO" -> put(values, "bpm", value)
            }
        }
        val bpm = values["bpm"]?.replace(',', '.')?.toDoubleOrNull()
            ?.roundToInt()?.takeIf { it in 30..300 }
        return AudioMetadata(
            title = values["title"],
            artist = values["artist"],
            album = values["album"],
            genre = values["genre"],
            bpm = bpm,
        )
    }

    private fun littleEndianInt(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)

    private fun findBytes(data: ByteArray, pattern: ByteArray): Int {
        if (pattern.isEmpty() || pattern.size > data.size) return -1
        for (index in 0..data.size - pattern.size) {
            var matches = true
            for (offset in pattern.indices) {
                if (data[index + offset] != pattern[offset]) {
                    matches = false
                    break
                }
            }
            if (matches) return index
        }
        return -1
    }

    private fun AudioMetadata.merge(other: AudioMetadata): AudioMetadata = copy(
        title = title ?: other.title,
        artist = artist ?: other.artist,
        album = album ?: other.album,
        genre = genre ?: other.genre,
        bpm = bpm ?: other.bpm,
    )

    private fun parseFrames(data: ByteArray, version: Int, out: MutableMap<String, String>) {
        var offset = 0
        while (offset + 10 <= data.size) {
            val id = String(data, offset, 4, StandardCharsets.ISO_8859_1)
            if (id.all { it == '\u0000' || it == ' ' }) break
            val size = if (version == 4) synchsafe(data, offset + 4) else bigEndianInt(data, offset + 4)
            if (size <= 0 || size > data.size - offset - 10) break
            val start = offset + 10
            val frame = data.copyOfRange(start, start + size)
            val key = when (id) {
                "TIT2" -> "title"
                "TPE1" -> "artist"
                "TALB" -> "album"
                "TCON" -> "genre"
                "TBPM" -> "bpm"
                else -> null
            }
            if (key != null && frame.isNotEmpty()) put(out, key, decodeText(frame))
            offset = start + size
        }
    }

    private fun decodeText(frame: ByteArray): String {
        val encoding = frame[0].toInt() and 0xFF
        val bytes = frame.copyOfRange(1, frame.size)
        val charset = when (encoding) {
            1 -> StandardCharsets.UTF_16
            2 -> StandardCharsets.UTF_16BE
            3 -> StandardCharsets.UTF_8
            else -> StandardCharsets.ISO_8859_1
        }
        return runCatching { charset.decode(java.nio.ByteBuffer.wrap(bytes)).toString() }
            .getOrDefault(String(bytes, charset))
            .trim('\u0000', ' ', '\n', '\r', '\t')
            .substringBefore('\u0000')
            .takeIf { it.isNotBlank() }
            .orEmpty()
            .let(::cleanGenre)
    }

    private fun readDuration(file: java.io.File): Long? = runCatching {
        val format = AudioSystem.getAudioFileFormat(file)
        val properties = format.properties()
        val property = (properties["duration"] as? Number)?.toLong()
        if (property != null && property > 0L) return@runCatching property / 1000L
        val frames = format.frameLength
        val rate = format.format.frameRate
        if (frames > 0 && rate > 0f) (frames / rate * 1000.0).toLong() else null
    }.getOrNull()

    private fun synchsafe(bytes: ByteArray, offset: Int): Int {
        if (offset + 4 > bytes.size) return 0
        return ((bytes[offset].toInt() and 0x7F) shl 21) or
            ((bytes[offset + 1].toInt() and 0x7F) shl 14) or
            ((bytes[offset + 2].toInt() and 0x7F) shl 7) or
            (bytes[offset + 3].toInt() and 0x7F)
    }

    private fun bigEndianInt(bytes: ByteArray, offset: Int): Int {
        if (offset + 4 > bytes.size) return 0
        return ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)
    }

    private fun latin(bytes: ByteArray, start: Int, length: Int): String =
        String(bytes, start, length, StandardCharsets.ISO_8859_1).trim('\u0000', ' ').takeIf { it.isNotBlank() }.orEmpty()

    private fun put(out: MutableMap<String, String>, key: String, value: String?) {
        if (!value.isNullOrBlank()) out.putIfAbsent(key, value.trim())
    }

    private fun cleanGenre(value: String): String {
        val cleaned = value.replace(Regex("^\\(\\d+\\)"), "").trim()
        return when (cleaned) {
            "RX", "CR" -> cleaned
            else -> cleaned
        }
    }

    private fun genreName(code: Int): String? = when (code) {
        0 -> "Blues"
        1 -> "Classic Rock"
        2 -> "Country"
        3 -> "Dance"
        4 -> "Disco"
        5 -> "Funk"
        6 -> "Grunge"
        7 -> "Hip-Hop"
        8 -> "Jazz"
        9 -> "Metal"
        10 -> "New Age"
        11 -> "Oldies"
        12 -> "Other"
        13 -> "Pop"
        14 -> "R&B"
        15 -> "Rap"
        16 -> "Reggae"
        17 -> "Rock"
        18 -> "Techno"
        19 -> "Industrial"
        20 -> "Alternative"
        21 -> "Ska"
        22 -> "Death Metal"
        23 -> "Pranks"
        24 -> "Soundtrack"
        25 -> "Euro-Techno"
        26 -> "Ambient"
        27 -> "Trip-Hop"
        28 -> "Vocal"
        29 -> "Jazz+Funk"
        30 -> "Fusion"
        31 -> "Trance"
        32 -> "Classical"
        33 -> "Instrumental"
        34 -> "Acid"
        35 -> "House"
        36 -> "Game"
        37 -> "Sound Clip"
        38 -> "Gospel"
        39 -> "Noise"
        40 -> "AlternRock"
        41 -> "Bass"
        42 -> "Soul"
        43 -> "Punk"
        44 -> "Space"
        45 -> "Meditative"
        46 -> "Instrumental Pop"
        47 -> "Instrumental Rock"
        48 -> "Ethnic"
        49 -> "Gothic"
        50 -> "Darkwave"
        51 -> "Techno-Industrial"
        52 -> "Electronic"
        53 -> "Pop-Folk"
        54 -> "Eurodance"
        55 -> "Dream"
        56 -> "Southern Rock"
        57 -> "Comedy"
        58 -> "Cult"
        59 -> "Gangsta"
        60 -> "Top 40"
        61 -> "Christian Rap"
        62 -> "Pop/Funk"
        63 -> "Jungle"
        64 -> "Native American"
        65 -> "Cabaret"
        66 -> "New Wave"
        67 -> "Psychedelic"
        68 -> "Rave"
        69 -> "Showtunes"
        70 -> "Trailer"
        71 -> "Lo-Fi"
        72 -> "Tribal"
        73 -> "Acid Punk"
        74 -> "Acid Jazz"
        75 -> "Polka"
        76 -> "Retro"
        77 -> "Musical"
        78 -> "Rock & Roll"
        79 -> "Hard Rock"
        else -> null
    }
}
