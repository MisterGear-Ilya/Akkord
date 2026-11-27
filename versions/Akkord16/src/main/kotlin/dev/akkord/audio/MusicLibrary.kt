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
    /** ID3 — жанр из файла, AI — локальная классификация, пусто — пока не определён. */
    val genreSource: String = "",
    val genreConfidence: Float = 0f,
    val genreSubgenre: String = "",
    /** Жанр из исходного ID3-тега, сохраняется отдельно от результата ИИ. */
    val id3Genre: String? = null,
    /** Размер и время изменения; при изменении файла AI-кэш будет пересчитан. */
    val fingerprint: String = "",
)

/**
 * Локальная библиотека Akkord. Она читает ID3-теги MP3, длительность,
 * жанр и BPM, а затем сопоставляет треки с настроением и темпом сцены.
 * Сами аудиофайлы не перемещаются и не отправляются в сеть.
 */
object MusicLibrary {

    val audioExtensions: Set<String> = setOf("mp3", "wav", "ogg", "oga", "aiff", "aif", "au")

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
     * Подбирает треки по музыкальному профилю сцены. Ручные назначения сохраняются,
     * а повтор одного файла между соседними сегментами получает сильный штраф.
     */
    fun apply(score: ChapterScore, tracks: List<MusicTrack>): ChapterScore {
        if (tracks.isEmpty() || score.segments.isEmpty()) return score
        val uniqueTracks = tracks.distinctBy { normalizedPath(it.path) }
        val availablePaths = uniqueTracks.mapTo(hashSetOf()) { normalizedPath(it.path) }
        val usedPaths = mutableSetOf<String>()
        val counters = mutableMapOf<Mood, Int>()

        val segments = score.segments.map { segment ->
            val existing = segment.audioFile
            if (!existing.isNullOrBlank() && !segment.libraryAssigned) {
                usedPaths += normalizedPath(existing)
                return@map segment
            }
            if (!existing.isNullOrBlank() && normalizedPath(existing) in availablePaths) {
                usedPaths += normalizedPath(existing)
                return@map segment
            }

            val profile = MusicProfiles.forScene(segment.mood, (segment.gain / 1.15f).coerceIn(0f, 1f))
            val ranked = uniqueTracks.sortedWith(
                compareByDescending<MusicTrack> { fitScore(it, profile, usedPaths) }
                    .thenBy { it.title.lowercase() },
            )
            if (ranked.isEmpty()) return@map segment

            val bestScore = fitScore(ranked.first(), profile, usedPaths)
            val bestPool = ranked.takeWhile { fitScore(it, profile, usedPaths) >= bestScore - 8 }
            val counter = counters.getOrDefault(segment.mood, 0)
            counters[segment.mood] = counter + 1
            val seed = (score.chapterId.hashCode() xor segment.fromBlock xor segment.mood.ordinal) and Int.MAX_VALUE
            val offset = seed % bestPool.size
            val selected = bestPool[(offset + counter) % bestPool.size]
            usedPaths += normalizedPath(selected.path)
            segment.copy(audioFile = selected.path, libraryAssigned = true)
        }
        return score.copy(segments = segments)
    }

    internal fun fitScore(track: MusicTrack, profile: MusicProfile, usedPaths: Set<String> = emptySet()): Int {
        val moodScore = when (track.mood) {
            profile.mood -> 52
            null -> 17
            else -> -10
        }
        val bpmScore = track.bpm?.let {
            (25.0 - abs(it - profile.targetBpm) * 0.42).roundToInt().coerceAtLeast(0)
        } ?: 7
        val energyScore = track.bpm?.let {
            val estimatedEnergy = ((it - 40f) / 160f).coerceIn(0f, 1f)
            (12f * (1f - kotlin.math.abs(estimatedEnergy - profile.energy))).roundToInt()
        } ?: 0
        val genre = track.genre.orEmpty().lowercase()
        val text = listOfNotNull(track.title, track.album, track.artist, track.genre, track.genreSubgenre)
            .joinToString(" ").lowercase()
        val genreScore = profile.preferredGenres.map { keyword ->
            when {
                genre.contains(keyword) -> 7
                text.contains(keyword) -> 4
                else -> 0
            }
        }.sum().coerceAtMost(18)
        val keywordScore = profile.preferredKeywords.count { text.contains(it) }.coerceAtMost(5) * 2
        val confidenceScore = (track.moodConfidence.coerceIn(0f, 1f) * 8f).roundToInt()
        val repeatPenalty = if (normalizedPath(track.path) in usedPaths) 80 else 0
        return moodScore + bpmScore + energyScore + genreScore + keywordScore + confidenceScore - repeatPenalty
    }

    private fun normalizedPath(path: String): String =
        runCatching { Paths.get(path).toAbsolutePath().normalize().toString().lowercase() }
            .getOrDefault(path.trim().lowercase())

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
            genreSource = metadata.genre?.takeIf { it.isNotBlank() }?.let { "ID3" }.orEmpty(),
            genreConfidence = if (metadata.genre.isNullOrBlank()) 0f else 1f,
            id3Genre = metadata.genre?.takeIf { it.isNotBlank() },
            fingerprint = "${runCatching { Files.size(path) }.getOrDefault(0L)}:${runCatching { Files.getLastModifiedTime(path).toMillis() }.getOrDefault(0L)}",
        )
    }
}
