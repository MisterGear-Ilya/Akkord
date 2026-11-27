package dev.akkord.data

import dev.akkord.core.BlockType
import dev.akkord.core.Chapter
import dev.akkord.core.ChapterPayload
import dev.akkord.core.ContentKind
import dev.akkord.core.Manga

/** Персонаж, которого помощник нашёл в доступных главах. */
data class CharacterMention(
    val name: String,
    /** Сколько раз имя встретилось в тексте. */
    val mentions: Int,
    /** Названия глав, где персонаж появлялся. */
    val chapters: List<String> = emptyList(),
)

/** Термин или понятие мира произведения. */
data class LoreTerm(
    val term: String,
    val mentions: Int,
)

/** Пара персонажей, которые встречаются рядом. */
data class RelationshipMention(
    val first: String,
    val second: String,
    val mentions: Int,
)

/**
 * Результат работы локального помощника. Всё считается на компьютере, без
 * облачных запросов, и (при включённой защите) только по главам до текущей.
 */
data class ReadingAssistant(
    val chapterLabel: String,
    val summary: String,
    val recap: String,
    val characters: List<CharacterMention>,
    val lore: List<LoreTerm>,
    val relationships: List<RelationshipMention>,
    val spoilerProtected: Boolean,
    val visibleChapters: Int,
    val totalChapters: Int,
    val storyAnalysis: StoryAnalysisCache? = null,
    val knownCharacters: List<StoryCharacter> = emptyList(),
    val knownLore: List<StoryLore> = emptyList(),
) {
    val hasSpoilerWarning: Boolean get() = spoilerProtected && visibleChapters < totalChapters
}

/**
 * Reading Intelligence — локальный помощник читателя.
 *
 * Никакого облачного ИИ: анализ строится на эвристиках по уже загруженному
 * тексту, названиям глав и сохранённым кратким содержаниям. Это работает даже
 * для манги, где страницы — картинки: помощник не требует OCR на каждом
 * перелистывании и не ломается без него.
 *
 * Spoiler Protection — главное правило: если включено, в анализ попадают
 * только главы до текущей включительно. Следующие главы не читаются, даже
 * если они уже лежат в библиотеке.
 */
object ReadingIntelligence {

    /** Максимум предложений в кратком содержании. */
    private const val SUMMARY_SENTENCES = 4
    private const val SUMMARY_CHARS = 520
    private const val RECAP_CHAPTERS = 5
    private const val MIN_NAME_MENTIONS = 2

    /** Главы, которые помощнику разрешено видеть. */
    fun visibleChapters(
        all: List<Chapter>,
        current: Chapter,
        spoilerProtection: Boolean,
    ): List<Chapter> {
        val sorted = all.sortedWith(compareBy({ it.volume }, { it.number }, { it.name }))
        if (!spoilerProtection) return sorted
        val index = sorted.indexOfFirst { it.id == current.id }
        if (index >= 0) return sorted.take(index + 1)
        // Текущей главы нет в списке (например, открыта из поиска) — сравниваем
        // по номеру, а при его отсутствии оставляем только саму главу.
        val byNumber = current.number.takeIf { it >= 0 }
        return if (byNumber != null) {
            sorted.filter { it.number >= 0 && it.number <= byNumber } + current
        } else {
            listOf(current)
        }.distinctBy { it.id }
    }

    /** При строгой защите предыдущие главы учитываются только после отметки о прочтении. */
    fun visibleReadChapters(
        all: List<Chapter>,
        current: Chapter,
        spoilerProtection: Boolean,
    ): List<Chapter> {
        val ordered = visibleChapters(all, current, spoilerProtection)
        return if (!spoilerProtection) ordered else ordered.filter { it.id == current.id || it.read }
    }

    /** Не даёт помощнику прочитать страницы/абзацы после текущей позиции. */
    fun visiblePayload(
        payload: ChapterPayload,
        position: Int,
        spoilerProtection: Boolean,
    ): ChapterPayload {
        if (!spoilerProtection) return payload
        val count = position.coerceAtLeast(0) + 1
        return when (payload.kind) {
            ContentKind.BOOK -> payload.copy(blocks = payload.blocks.take(count))
            ContentKind.MANGA -> payload.copy(images = payload.images.take(count))
        }
    }

    /** Краткое содержание одной главы. */
    fun summarize(
        chapter: Chapter,
        payload: ChapterPayload? = null,
        engine: String = "heuristic",
    ): String {
        chapter.summary?.takeIf { it.isNotBlank() }?.let { return it }
        val text = payload?.blocks
            ?.filter { it.type != BlockType.IMAGE && it.text.isNotBlank() }
            ?.joinToString(" ") { it.text.trim() }
            .orEmpty()
        if (text.isBlank()) {
            val label = chapterLabel(chapter)
            return if (chapter.number >= 0) {
                "$label. Локальный текст недоступен: для манги страницы — изображения. " +
                    "Кратко: $label."
            } else {
                "$label. Локальный текст недоступен."
            }
        }
        val sentences = splitSentences(text)
            .filter { it.length >= 25 }
            .take(SUMMARY_SENTENCES)
        val body = if (sentences.isEmpty()) {
            text.take(SUMMARY_CHARS)
        } else {
            sentences.joinToString(" ").take(SUMMARY_CHARS)
        }
        return body.trim()
    }

    /**
     * Полный разбор для диалога «Помощник».
     *
     * [payload] — содержимое текущей главы, если оно уже загружено. Остальные
     * главы представлены названиями и сохранёнными краткими содержаниями.
     */
    fun analyze(
        manga: Manga,
        chapters: List<Chapter>,
        current: Chapter,
        payload: ChapterPayload? = null,
        summaries: Map<String, String> = emptyMap(),
        spoilerProtection: Boolean = true,
    ): ReadingAssistant {
        val visible = visibleChapters(chapters, current, spoilerProtection)
        val documents = documents(
            manga = manga,
            visible = visible,
            current = current,
            payload = payload,
            summaries = summaries,
            includeWorkDescription = !spoilerProtection,
        )
        val characters = findCharacters(documents)
        val lore = findLore(documents)
        val relationships = findRelationships(documents, characters)
        return ReadingAssistant(
            chapterLabel = chapterLabel(current),
            summary = summarize(current, payload),
            recap = buildRecap(visible, current, summaries),
            characters = characters,
            lore = lore,
            relationships = relationships,
            spoilerProtected = spoilerProtection,
            visibleChapters = visible.size,
            totalChapters = chapters.size,
        )
    }

    /**
     * Автоматическое описание закладки. Для книги берёт фразу рядом с местом
     * закладки, для манги — название главы и номер страницы.
     */
    fun bookmarkNote(
        chapter: Chapter,
        page: Int,
        payload: ChapterPayload? = null,
    ): String {
        val label = chapterLabel(chapter)
        val position = if (payload != null && payload.kind == ContentKind.BOOK) {
            payload.blocks.getOrNull(page)?.text?.trim()
        } else {
            null
        }
        val snippet = position?.takeIf { it.isNotBlank() }?.let { extractSnippet(it) }
        return when {
            snippet != null -> "$label · $snippet"
            payload != null && payload.kind == ContentKind.MANGA -> "$label · стр. ${page + 1}"
            else -> "$label · позиция ${page + 1}"
        }
    }

    // ------------------------------------------------------------- эвристики

    private data class Document(val chapter: Chapter, val text: String)

    private fun documents(
        manga: Manga,
        visible: List<Chapter>,
        current: Chapter,
        payload: ChapterPayload?,
        summaries: Map<String, String>,
        includeWorkDescription: Boolean,
    ): List<Document> {
        val result = ArrayList<Document>(visible.size + 1)
        val description = if (includeWorkDescription) listOfNotNull(manga.title, manga.description).joinToString(" ")
            else manga.title
        if (description.isNotBlank()) result += Document(current, description)
        visible.forEach { chapter ->
            val parts = ArrayList<String>(3)
            parts += chapter.name
            chapter.summary?.takeIf { it.isNotBlank() }?.let { parts += it }
            summaries[chapter.id]?.takeIf { it.isNotBlank() }?.let { parts += it }
            if (chapter.id == current.id && payload != null) {
                payload.blocks.filter { it.text.isNotBlank() }.forEach { parts += it.text }
            }
            result += Document(chapter, parts.joinToString(" "))
        }
        return result
    }

    /** Имена: слова с заглавной буквы, которые встречаются несколько раз. */
    private fun findCharacters(documents: List<Document>): List<CharacterMention> {
        val occurrences = LinkedHashMap<String, MutableSet<String>>()
        val counts = LinkedHashMap<String, Int>()
        documents.forEach { document ->
            nameCandidates(document.text).forEach { name ->
                counts[name] = (counts[name] ?: 0) + 1
                occurrences.getOrPut(name) { LinkedHashSet() } += chapterLabel(document.chapter)
            }
        }
        return counts.entries
            .filter { it.value >= MIN_NAME_MENTIONS }
            .sortedByDescending { it.value }
            .take(12)
            .map { (name, count) ->
                CharacterMention(name, count, occurrences[name].orEmpty().take(4).toList())
            }
    }

    private fun nameCandidates(text: String): List<String> = text
        .split(Regex("[^\\p{L}\\p{N}'’-]+"))
        .asSequence()
        .map { it.trim('\'', '’', '-') }
        .filter { it.length in 2..28 }
        .filter { it.first().isUpperCase() }
        .filter { token -> token.lowercase() !in STOP_WORDS }
        .filter { token -> token.any { it.isLowerCase() } }
        .toList()

    private fun findLore(documents: List<Document>): List<LoreTerm> {
        val counts = LinkedHashMap<String, Int>()
        documents.forEach { document ->
            Regex("[«\"“]([^»\"”]{2,40})[»\"”]").findAll(document.text).forEach { match ->
                val term = match.groupValues[1].trim()
                if (term.isNotEmpty()) counts[term] = (counts[term] ?: 0) + 1
            }
            Regex("\\b\\p{Lu}{3,}\\b").findAll(document.text).forEach { match ->
                val term = match.value
                if (term.lowercase() !in STOP_WORDS) counts[term] = (counts[term] ?: 0) + 1
            }
        }
        return counts.entries
            .sortedByDescending { it.value }
            .take(16)
            .map { LoreTerm(it.key, it.value) }
    }

    private fun findRelationships(
        documents: List<Document>,
        characters: List<CharacterMention>,
    ): List<RelationshipMention> {
        if (characters.size < 2) return emptyList()
        val names = characters.map { it.name }
        val counts = LinkedHashMap<Pair<String, String>, Int>()
        documents.forEach { document ->
            val sentences = splitSentences(document.text)
            val found = LinkedHashSet<String>()
            sentences.forEach { sentence ->
                names.filter { sentence.contains(it) }.forEach { found += it }
            }
            // Если глава короткая и всё в одном абзаце, считаем пары по главе.
            val pool = if (found.size < 2) names.filter { document.text.contains(it) }.toSet() else found
            val list = pool.toList().sorted()
            for (i in list.indices) {
                for (j in i + 1 until list.size) {
                    val key = list[i] to list[j]
                    counts[key] = (counts[key] ?: 0) + 1
                }
            }
        }
        return counts.entries
            .sortedByDescending { it.value }
            .take(10)
            .map { RelationshipMention(it.key.first, it.key.second, it.value) }
    }

    private fun buildRecap(
        visible: List<Chapter>,
        current: Chapter,
        summaries: Map<String, String>,
    ): String {
        val previous = visible.filter { it.id != current.id }.takeLast(RECAP_CHAPTERS)
        if (previous.isEmpty()) return "Это первая глава: напоминать пока не о чем."
        val parts = previous.mapNotNull { chapter ->
            val summary = chapter.summary?.takeIf { it.isNotBlank() }
                ?: summaries[chapter.id]?.takeIf { it.isNotBlank() }
            if (summary != null) "${chapterLabel(chapter)}: $summary"
            else chapterLabel(chapter)
        }
        return parts.joinToString("\n")
    }

    private fun chapterLabel(chapter: Chapter): String {
        val name = chapter.name.takeIf { it.isNotBlank() }
        return when {
            chapter.number >= 0 && name != null -> "Глава ${formatNumber(chapter.number)} «$name»"
            chapter.number >= 0 -> "Глава ${formatNumber(chapter.number)}"
            name != null -> name
            else -> "Глава"
        }
    }

    private fun formatNumber(value: Double): String =
        if (value % 1.0 == 0.0) value.toInt().toString() else value.toString()

    private fun splitSentences(text: String): List<String> = text
        .replace(Regex("\\s+"), " ")
        .split(Regex("(?<=[.!?…])\\s+"))
        .map { it.trim() }
        .filter { it.isNotBlank() }

    private fun extractSnippet(text: String): String {
        val clean = text.replace(Regex("\\s+"), " ").trim()
        if (clean.length <= 90) return "«$clean»"
        val cut = clean.lastIndexOf(' ', 90).takeIf { it > 30 } ?: 90
        return "«${clean.take(cut).trim()}…»"
    }

    /** Слова, которые часто стоят с заглавной буквы, но персонажами не являются. */
    private val STOP_WORDS = setOf(
        "и", "а", "но", "или", "когда", "если", "потом", "затем", "это", "этот",
        "эта", "эти", "тот", "там", "тут", "здесь", "он", "она", "они", "оно",
        "я", "ты", "мы", "вы", "его", "её", "ее", "их", "мой", "моя", "наш",
        "глава", "книга", "часть", "том", "пролог", "эпилог",
        "the", "a", "an", "and", "but", "or", "when", "if", "then", "this",
        "that", "these", "those", "he", "she", "they", "it", "i", "you", "we",
        "chapter", "book", "part", "volume", "prologue", "epilogue",
    )
}
