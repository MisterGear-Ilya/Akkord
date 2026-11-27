package dev.akkord.audio

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.io.path.extension
import kotlin.io.path.name
import kotlin.io.path.nameWithoutExtension
import kotlin.math.abs
import kotlin.math.roundToInt

/** Трек из личной папки с локально прочитанными метаданными. */
data class MusicTrack(
    val path: String,
    val title: String,
    val artist: String? = null,
    val mood: Mood? = null,
    val album: String? = null,
    val genre: String? = null,
    val bpm: Int? = null,
    val durationMs: Long? = null,
    val moodConfidence: Float = 0f,
)

/**
 * Локальная библиотека Akkord. Она читает ID3-теги MP3, длительность,
 * жанр и BPM, а затем сопоставляет треки с настроением и темпом сцены.
 * Сами аудиофайлы не перемещаются и не отправляются в сеть.
 */
object MusicLibrary {

    val audioExtensions: Set<String> = setOf("mp3", "wav", "ogg", "aiff", "aif", "au")

    private val moodKeywords: List<Pair<Mood, List<String>>> = listOf(
        Mood.CHASE to listOf(
            "chase", "погон", "battle", "битв", "fight", "драк", "сраж", "action",
            "экшен", "боев", "fast", "speed", "скорост", "pursuit", "running", "metal",
            "drum and bass", "drum & bass", "dnb", "hard rock", "punk", "aggressive",
        ),
        Mood.SORROW to listOf(
            "sorrow", "печал", "груст", "sad", "траур", "loss", "потер", "утрат",
            "melancholy", "меланхол", "mourn", "funeral", "похорон", "tears", "слёз",
            "слез", "lonely", "одинок", "трагич", "tragic", "grief", "эмбиент печаль",
        ),
        Mood.TENSION to listOf(
            "tension", "напряж", "тревог", "suspense", "threat", "угроз", "danger",
            "опасн", "horror", "хоррор", "страх", "fear", "panic", "паник", "dramatic",
            "драматич", "conflict", "конфликт", "industrial", "darkwave", "trailer",
        ),
        Mood.MYSTERY to listOf(
            "mystery", "тайн", "загад", "mysterious", "secret", "секрет", "detective",
            "детектив", "investigation", "расслед", "magic", "маги", "witch", "ведьм",
            "ethereal", "night", "ночь", "dark ambient", "тёмн", "темн", "gothic",
            "space", "new age", "psychedelic", "cinematic mystery",
        ),
        Mood.DAWN to listOf(
            "dawn", "рассвет", "hope", "надежд", "joy", "радост", "light", "свет",
            "sunrise", "восход", "morning", "утро", "victory", "победа", "love",
            "любов", "happy", "счасть", "warm", "тепл", "dream", "мечт", "epic",
            "orchestral", "soundtrack", "cinematic", "heroic", "adventure",
        ),
        Mood.CALM to listOf(
            "calm", "спокой", "ambient", "chill", "relax", "расслаб", "умиротвор",
            "piano", "фортепиан", "lofi", "lo-fi", "лоу-фай", "meditation", "медитац",
            "peaceful", "тих", "тишин", "home", "дом", "повседнев", "classical",
            "acoustic", "jazz", "new age", "soft", "minimal", "meditative",
        ),
    )

    fun scan(root: String, limit: Int = 10_000): List<MusicTrack> {
        if (root.isBlank()) return emptyList()
        val dir = runCatching { Paths.get(root) }.getOrNull() ?: return emptyList()
        if (!Files.isDirectory(dir)) return emptyList()
        val tracks = ArrayList<MusicTrack>()
        runCatching {
            Files.walk(dir).use { stream ->
                stream.filter { Files.isRegularFile(it) }
                    .filter { Files.isReadable(it) }
                    .filter { it.extension.lowercase() in audioExtensions }
                    .limit(limit.coerceIn(1, 25_000).toLong())
                    .forEach { path -> tracks += toTrack(dir, path) }
            }
        }
        return tracks.sortedWith(
            compareBy<MusicTrack>({ it.mood?.ordinal ?: Int.MAX_VALUE }, { it.title.lowercase() }),
        )
    }

    fun moodOf(text: String): Mood? = classify(text)?.first

    fun moodConfidence(text: String): Float = classify(text)?.second ?: 0f

    private fun classify(text: String): Pair<Mood, Float>? {
        val value = text.lowercase()
        if (value.isBlank()) return null
        val ranked = moodKeywords.map { (mood, words) ->
            val score = words.count { value.contains(it) }
            mood to score
        }.filter { it.second > 0 }.sortedByDescending { it.second }
        val best = ranked.firstOrNull() ?: return null
        val runnerUp = ranked.getOrNull(1)?.second ?: 0
        val confidence = (0.42f + best.second * 0.13f - runnerUp * 0.05f).coerceIn(0.35f, 0.98f)
        return best.first to confidence
    }

    /**
     * Подбирает музыку с учётом настроения и темпа. Треки с точным настроением
     * получают приоритет, затем учитывается близость BPM. Последовательные
     * фрагменты одного настроения получают разные композиции, если они есть.
     * Уже выбранные вручную файлы не перезаписываются.
     */
    fun apply(score: ChapterScore, tracks: List<MusicTrack>): ChapterScore {
        if (tracks.isEmpty() || score.segments.isEmpty()) return score
        val counters = mutableMapOf<Mood, Int>()
        val segments = score.segments.map { segment ->
            if (!segment.audioFile.isNullOrBlank()) return@map segment
            val exact = tracks.filter { it.mood == segment.mood }
            val pool = (if (exact.isNotEmpty()) exact else tracks)
                .sortedWith(compareByDescending<MusicTrack> { fitScore(it, segment.mood) }.thenBy { it.title.lowercase() })
            if (pool.isEmpty()) return@map segment
            val counter = counters.getOrDefault(segment.mood, 0)
            counters[segment.mood] = counter + 1
            val offset = (score.chapterId.hashCode() and Int.MAX_VALUE) % pool.size
            val track = pool[(offset + counter) % pool.size]
            segment.copy(audioFile = track.path)
        }
        return score.copy(segments = segments)
    }

    private fun fitScore(track: MusicTrack, mood: Mood): Int {
        val moodScore = when (track.mood) {
            mood -> 100
            null -> 25
            else -> 0
        }
        val tempoScore = track.bpm?.let { (24 - abs(it - mood.tempo) / 3).coerceAtLeast(0) } ?: 0
        val confidenceScore = (track.moodConfidence * 15f).roundToInt()
        return moodScore + tempoScore + confidenceScore
    }

    private fun toTrack(root: Path, path: Path): MusicTrack {
        val relative = runCatching { root.relativize(path).toString() }.getOrDefault(path.name)
        val metadata = AudioMetadataReader.read(path.toFile())
        val title = metadata.title ?: path.nameWithoutExtension.ifBlank { path.name }
        val artist = metadata.artist ?: path.parent?.fileName?.toString()
            ?.takeIf { it.isNotBlank() && it != root.fileName?.toString() }
        val classificationText = listOfNotNull(
            relative,
            title,
            artist,
            metadata.album,
            metadata.genre,
        ).joinToString(" ")
        val match = classify(classificationText)
        return MusicTrack(
            path = path.toAbsolutePath().toString(),
            title = title,
            artist = artist,
            mood = match?.first,
            album = metadata.album,
            genre = metadata.genre,
            bpm = metadata.bpm,
            durationMs = metadata.durationMs,
            moodConfidence = match?.second ?: 0f,
        )
    }
}
