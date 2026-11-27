package dev.akkord.audio

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.io.path.extension
import kotlin.io.path.name
import kotlin.io.path.nameWithoutExtension

/** Трек из личной папки с музыкой. */
data class MusicTrack(
    val path: String,
    val title: String,
    val artist: String? = null,
    /** Настроение, угаданное по названию папки или файла. */
    val mood: Mood? = null,
)

/**
 * Локальная музыкальная библиотека.
 *
 * Пользователь указывает папку — Akkord рекурсивно находит аудиофайлы и
 * сопоставляет их с настроениями по словам в пути. Дальше партитура главы
 * автоматически подставляет подходящий трек вместо синтеза. Уже выбранные
 * вручную файлы никогда не перезаписываются.
 */
object MusicLibrary {

    // Форматы, которые Java Sound может декодировать со встроенными SPI.
    // MP3 поддерживает mp3spi, OGG/Vorbis — vorbisspi.
    val audioExtensions: Set<String> = setOf("mp3", "wav", "ogg", "aiff", "aif", "au")

    private val moodKeywords: List<Pair<Mood, List<String>>> = listOf(
        Mood.CHASE to listOf(
            "chase", "погон", "battle", "битв", "fight", "драк", "сраж", "action",
            "экшен", "боев", "fast", "speed", "скорост", "pursuit", "running",
        ),
        Mood.SORROW to listOf(
            "sorrow", "печал", "груст", "sad", "траур", "loss", "потер", "утрат",
            "melancholy", "меланхол", "mourn", "funeral", "похорон", "tears",
            "слёз", "слез", "lonely", "одинок", "трагич", "tragic",
        ),
        Mood.TENSION to listOf(
            "tension", "напряж", "тревог", "suspense", "threat", "угроз", "danger",
            "опасн", "horror", "хоррор", "страх", "fear", "panic", "паник",
            "dramatic", "драматич", "conflict", "конфликт",
        ),
        Mood.MYSTERY to listOf(
            "mystery", "тайн", "загад", "mysterious", "secret", "секрет", "detective",
            "детектив", "investigation", "расслед", "magic", "маги", "witch", "ведьм",
            "ethereal", "night", "ночь", "dark ambient", "тёмн", "темн",
        ),
        Mood.DAWN to listOf(
            "dawn", "рассвет", "hope", "надежд", "joy", "радост", "light", "свет",
            "sunrise", "восход", "morning", "утро", "victory", "победа", "love",
            "любов", "happy", "счасть", "warm", "тепл", "dream", "мечт",
        ),
        Mood.CALM to listOf(
            "calm", "спокой", "ambient", "chill", "relax", "расслаб", "умиротвор",
            "piano", "фортепиан", "lofi", "lo-fi", "лоу-фай", "meditation", "медитац",
            "peaceful", "тих", "тишин", "home", "дом", "повседнев",
        ),
    )

    /** Рекурсивно сканирует папку. Ошибки доступа пропускаются, а не роняют приложение. */
    fun scan(root: String, limit: Int = 5000): List<MusicTrack> {
        if (root.isBlank()) return emptyList()
        val dir = runCatching { Paths.get(root) }.getOrNull() ?: return emptyList()
        if (!Files.isDirectory(dir)) return emptyList()
        val tracks = ArrayList<MusicTrack>()
        runCatching {
            Files.walk(dir).use { stream ->
                stream.filter { Files.isRegularFile(it) }
                    .filter { Files.isReadable(it) }
                    .filter { it.extension.lowercase() in audioExtensions }
                    .limit(limit.coerceIn(1, 10_000).toLong())
                    .forEach { path -> tracks += toTrack(dir, path) }
            }
        }
        return tracks.sortedWith(
            compareBy<MusicTrack>({ it.mood?.ordinal ?: Int.MAX_VALUE }, { it.title.lowercase() }),
        )
    }

    /** Ищет настроение по любому фрагменту пути: папка, имя файла, подпапка. */
    fun moodOf(text: String): Mood? {
        val value = text.lowercase()
        return moodKeywords.firstOrNull { (_, words) -> words.any(value::contains) }?.first
    }

    /**
     * Подставляет треки в фрагменты партитуры. Для каждого настроения берётся
     * свой список, поэтому спокойная глава не получит «Погоню». Если подходящих
     * треков нет — используется общий список. Ручной выбор сохраняется.
     */
    fun apply(score: ChapterScore, tracks: List<MusicTrack>): ChapterScore {
        if (tracks.isEmpty() || score.segments.isEmpty()) return score
        val byMood = tracks.filter { it.mood != null }.groupBy { it.mood!! }
        val general = tracks.filter { it.mood == null }.ifEmpty { tracks }
        val counters = mutableMapOf<Mood, Int>()
        val segments = score.segments.map { segment ->
            if (!segment.audioFile.isNullOrBlank()) return@map segment
            val pool = byMood[segment.mood].orEmpty()
            val track = if (pool.isNotEmpty()) {
                val index = counters.getOrDefault(segment.mood, 0)
                counters[segment.mood] = index + 1
                pool[index % pool.size]
            } else {
                val index = counters.getOrDefault(segment.mood, 0)
                counters[segment.mood] = index + 1
                general[index % general.size]
            }
            segment.copy(audioFile = track.path)
        }
        return score.copy(segments = segments)
    }

    private fun toTrack(root: Path, path: Path): MusicTrack {
        val relative = runCatching { root.relativize(path).toString() }.getOrDefault(path.name)
        return MusicTrack(
            path = path.toAbsolutePath().toString(),
            title = path.nameWithoutExtension.ifBlank { path.name },
            artist = path.parent?.fileName?.toString()?.takeIf { it.isNotBlank() && it != root.fileName?.toString() },
            mood = moodOf(relative),
        )
    }
}
