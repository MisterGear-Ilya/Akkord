package dev.akkord.audio

/**
 * Локальный «ИИ» для музыки: читает текст главы и подбирает настроение.
 *
 * Никакой облачный сервис не нужен — это набор признаков, которые неплохо
 * работают на русской и английской прозе: ключевые слова, пунктуация, длина
 * фраз и количество диалогов. Результат объясним: видно, какие слова повлияли
 * на выбор, поэтому автор может поправить партитуру руками.
 */
data class MoodAnalysis(
    val mood: Mood,
    val scores: Map<Mood, Double>,
    val keywords: List<String>,
    val intensity: Float,
    val summary: String,
)

object MoodAnalyzer {

    private val stems: Map<Mood, List<String>> = mapOf(
        Mood.TENSION to listOf(
            "кров", "смерт", "убий", "убей", "оруж", "опасн", "крик", "боль", "страх",
            "беги", "удар", "войн", "битв", "монстр", "тень", "тьм", "ловуш", "погон",
            "преслед", "взрыв", "огон", "клин", "меч", "драк", "ярост", "зл", "угроз",
            "дрож", "рыч", "стон", "ранен", "пада", "схват", "напад", "западн", "прицел",
            "blood", "death", "kill", "weapon", "danger", "scream", "pain", "fear",
            "run", "hit", "war", "battle", "monster", "shadow", "dark", "trap", "chase",
            "explosion", "fire", "sword", "fight", "rage", "threat", "wound", "attack",
        ),
        Mood.CHASE to listOf(
            "беги", "погон", "быстре", "догон", "скорост", "вперёд", "вперед", "стреля",
            "взрыв", "прыж", "удар", "схват", "мчится", "несёт", "несет", "ускор",
            "run", "chase", "faster", "catch", "speed", "forward", "shoot", "explode",
            "jump", "strike", "rush", "escape", "pursuit",
        ),
        Mood.SORROW to listOf(
            "слез", "плак", "смерт", "потер", "прощай", "одинок", "печал", "гор",
            "могил", "похорон", "боль", "жаль", "страда", "тоск", "утрат", "плач",
            "рыда", "прости", "последн", "тишин", "пепел", "холод", "пуст",
            "tear", "cry", "death", "loss", "farewell", "lonely", "sad", "grief",
            "grave", "funeral", "pain", "suffer", "regret", "last", "empty", "cold",
        ),
        Mood.MYSTERY to listOf(
            "тайн", "загад", "странн", "шёпот", "шепот", "секрет", "неизвест",
            "тень", "зеркал", "туман", "ноч", "холод", "тишин", "маги", "древн",
            "предчувств", "след", "исчез", "пропал", "двер", "ключ", "лабиринт",
            "mystery", "secret", "strange", "whisper", "unknown", "shadow", "mirror",
            "fog", "night", "cold", "silence", "magic", "ancient", "clue", "vanish",
            "missing", "door", "key", "labyrinth",
        ),
        Mood.DAWN to listOf(
            "солнц", "свет", "утр", "рассвет", "тепл", "улыб", "смех", "друг",
            "дом", "надежд", "любов", "счасть", "цвет", "весн", "небо", "звезд",
            "начал", "вперёд", "вперед", "мечт", "радост", "свобод",
            "sun", "light", "morning", "dawn", "warm", "smile", "laugh", "friend",
            "home", "hope", "love", "happy", "flower", "spring", "sky", "star",
            "begin", "forward", "dream", "joy", "free",
        ),
        Mood.CALM to listOf(
            "тихо", "спокой", "ровн", "дом", "тепл", "друг", "отдых", "мир",
            "мягк", "нежн", "медлен", "вечер", "чай", "книг", "сон", "утр",
            "calm", "quiet", "still", "home", "warm", "friend", "rest", "peace",
            "soft", "gentle", "slow", "evening", "tea", "book", "sleep", "morning",
        ),
    )

    private val wordRe = Regex("[а-яёa-z]+", RegexOption.IGNORE_CASE)
    private val sentenceRe = Regex("[^.!?…]+[.!?…]?")

    fun analyze(raw: String): MoodAnalysis {
        val text = raw.replace('\u00A0', ' ').trim()
        if (text.isEmpty()) return moodOnly(Mood.CALM, "пустой фрагмент")

        val lower = text.lowercase()
        val words = wordRe.findAll(lower).map { it.value }.toList()
        val scores = linkedMapOf<Mood, Double>().apply {
            Mood.entries.forEach { put(it, 0.0) }
        }
        val hits = linkedMapOf<Mood, MutableList<String>>()
        for ((mood, list) in stems) {
            for (stem in list) {
                val count = words.count { it.startsWith(stem) }
                if (count == 0) continue
                scores[mood] = (scores[mood] ?: 0.0) + count * 1.0
                hits.getOrPut(mood) { mutableListOf() }.add(stem)
            }
        }

        val sentences = sentenceRe.findAll(text).map { it.value.trim() }.filter { it.isNotEmpty() }.toList()
        val letters = text.count { it.isLetter() }.coerceAtLeast(1)
        val exclamations = text.count { it == '!' } / letters.toDouble() * 100
        val questions = text.count { it == '?' } / letters.toDouble() * 100
        val ellipsis = text.count { it == '…' } + text.windowed(3, 1).count { it == "..." }
        val quotes = text.count { it == '«' || it == '“' || it == '"' }
        val avgSentence = if (sentences.isEmpty()) words.size.toDouble()
        else sentences.sumOf { wordRe.findAll(it).count() }.toDouble() / sentences.size
        val caps = text.split(Regex("\\s+")).count { it.length >= 3 && it.all { ch -> !ch.isLetter() || ch.isUpperCase() } }

        // Пунктуация и ритм: короткие рубленые фразы — тревога, вопросы — тайна,
        // многоточия — печаль, восклицания — погоня/напряжение.
        scores[Mood.TENSION] = scores[Mood.TENSION]!! + exclamations * 4 + if (avgSentence < 7) 2.0 else 0.0
        scores[Mood.CHASE] = scores[Mood.CHASE]!! + exclamations * 3 + caps * 0.8
        scores[Mood.MYSTERY] = scores[Mood.MYSTERY]!! + questions * 3 + ellipsis * 0.7
        scores[Mood.SORROW] = scores[Mood.SORROW]!! + ellipsis * 0.9
        scores[Mood.DAWN] = scores[Mood.DAWN]!! + if (quotes > 4) 0.5 else 0.0
        scores[Mood.CALM] = scores[Mood.CALM]!! + if (avgSentence > 12) 1.0 else 0.0

        // Нормализуем, чтобы confidence не зависел от длины фрагмента.
        val total = scores.values.sum().coerceAtLeast(1.0)
        val normalized = scores.mapValues { it.value / total }
        val mood = normalized.maxByOrNull { it.value }?.key ?: Mood.CALM
        val top = normalized[mood] ?: 0.0
        val intensity = ((normalized[Mood.TENSION] ?: 0.0) + (normalized[Mood.CHASE] ?: 0.0) * 1.2)
            .coerceIn(0.0, 1.0).toFloat()
        val keywords = (hits[mood] ?: emptyList())
            .map { it.trimEnd('-') }
            .distinct()
            .take(5)
            .ifEmpty { fallbackWords(text) }
        val summary = buildString {
            append(mood.title.lowercase())
            if (keywords.isNotEmpty()) append(" · ").append(keywords.joinToString(", "))
            if (top > 0.45) append(" · уверенно")
        }
        return MoodAnalysis(mood, normalized, keywords, intensity, summary)
    }

    /** Настроение для манги, где текста нет: используем название/описание. */
    fun analyzeHint(text: String): MoodAnalysis =
        if (text.isBlank()) moodOnly(Mood.MYSTERY, "без текста — загадочное начало")
        else analyze(text)

    /**
     * Дуга настроений для манги: даже без текста музыка не стоит на месте,
     * а развивается вокруг настроения названия главы.
     */
    fun arc(base: Mood, index: Int, count: Int): Mood {
        val palette = when (base) {
            Mood.CALM -> listOf(Mood.CALM, Mood.DAWN, Mood.MYSTERY, Mood.CALM, Mood.SORROW)
            Mood.DAWN -> listOf(Mood.DAWN, Mood.CALM, Mood.MYSTERY, Mood.TENSION, Mood.DAWN)
            Mood.MYSTERY -> listOf(Mood.MYSTERY, Mood.CALM, Mood.TENSION, Mood.MYSTERY, Mood.SORROW)
            Mood.TENSION -> listOf(Mood.TENSION, Mood.MYSTERY, Mood.CHASE, Mood.TENSION, Mood.SORROW)
            Mood.CHASE -> listOf(Mood.CHASE, Mood.TENSION, Mood.CHASE, Mood.CALM, Mood.DAWN)
            Mood.SORROW -> listOf(Mood.SORROW, Mood.CALM, Mood.MYSTERY, Mood.SORROW, Mood.DAWN)
        }
        if (count <= 1) return base
        // Дуга всегда начинается с базового настроения и заканчивается последним
        // элементом палитры. Раньше последний фрагмент ошибочно получал palette[1],
        // поэтому финал главы почти всегда звучал как «Рассвет».
        val eased = when (index) {
            0 -> 0
            count - 1 -> palette.lastIndex
            else -> {
                val middleSpan = (palette.size - 2).coerceAtLeast(1)
                val middleIndex = ((index - 1).toDouble() / (count - 2).coerceAtLeast(1) * (middleSpan - 1))
                    .toInt()
                    .coerceIn(0, middleSpan - 1)
                1 + middleIndex
            }
        }
        return palette[eased.coerceIn(0, palette.lastIndex)]
    }

    fun gainFor(mood: Mood, intensity: Float): Float = when (mood) {
        Mood.CHASE -> 0.78f + intensity * 0.12f
        Mood.TENSION -> 0.70f + intensity * 0.14f
        Mood.SORROW -> 0.50f + intensity * 0.10f
        Mood.MYSTERY -> 0.58f + intensity * 0.12f
        Mood.DAWN -> 0.64f + intensity * 0.10f
        Mood.CALM -> 0.56f + intensity * 0.10f
    }.coerceIn(0.35f, 1f)

    private fun moodOnly(mood: Mood, summary: String) =
        MoodAnalysis(mood, mapOf(mood to 1.0), emptyList(), 0.2f, summary)

    private fun fallbackWords(text: String): List<String> =
        wordRe.findAll(text.lowercase()).map { it.value }
            .filter { it.length >= 4 }
            .distinct()
            .take(3)
            .toList()
}
