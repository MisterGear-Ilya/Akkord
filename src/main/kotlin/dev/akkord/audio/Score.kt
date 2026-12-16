package dev.akkord.audio

import dev.akkord.core.ChapterPayload
import dev.akkord.core.ContentKind
import kotlinx.serialization.Serializable
import java.io.File
import kotlin.random.Random

/**
 * Фрагмент главы со своей музыкой. Границы — индексы абзацев (для книг) или
 * страниц (для манги), включительно.
 */
@Serializable
data class Segment(
    val fromBlock: Int,
    val toBlock: Int,
    val mood: Mood,
    val gain: Float = 0.7f,
    /** Свой файл вместо синтеза: mp3/wav/ogg/aiff/au. */
    val audioFile: String? = null,
    /** true, если файл назначен автоматически из подключённой библиотеки. */
    val libraryAssigned: Boolean = false,
)

@Serializable
data class ChapterScore(
    val chapterId: String,
    val segments: List<Segment> = emptyList(),
    val masterGain: Float = 0.8f,
    val enabled: Boolean = true,
    /** Партитура собрана анализом текста, а не случайной дугой. */
    val analyzed: Boolean = false,
    /** Человеческое объяснение: какие слова и настроения нашёл анализатор. */
    val analysis: String? = null,
    /** Идентификатор фактического метода: rules-v1, ollama-v2:<model>, ollama-v5:<model>:vision или random-v1. */
    val analysisEngine: String = "rules-v1",
) {
    fun segmentAt(index: Int): Segment? =
        segments.firstOrNull { index in it.fromBlock..it.toBlock }
}

/**
 * Автоматическая партитура: главы анализируются по тексту или страницам.
 * Без доступной модели используется явно помеченный резервный анализ.
 */
object ScoreComposer {

    private val arc = listOf(
        Mood.CALM, Mood.DAWN, Mood.MYSTERY,
        Mood.TENSION, Mood.CHASE, Mood.SORROW,
    )

    /**
     * Один запрос к модели не должен быть длиннее этого куска. Раньше длинные
     * главы обрезались до 8 фрагментов, а их середина выбрасывалась. Теперь
     * число фрагментов растёт вместе с текстом, но остаётся разумным.
     */
    private const val TEXT_CHARS_PER_PART = 6000
    private const val MAX_TEXT_PARTS = 24
    private const val MAX_ANALYSIS_CHARS = 8000

    /** Старая случайная дуга. Остаётся запасным вариантом и для тестов. */
    fun auto(chapterId: String, blocks: Int, seed: Int = chapterId.hashCode()): ChapterScore {
        if (blocks <= 0) return ChapterScore(chapterId)
        val rnd = Random(seed)
        val segments = mutableListOf<Segment>()
        val start = rnd.nextInt(arc.size)
        var from = 0
        var i = 0
        while (from < blocks) {
            val len = if (blocks - from <= 10) blocks - from else 12 + rnd.nextInt(16)
            val to = minOf(blocks - 1, from + len - 1)
            segments += Segment(
                fromBlock = from,
                toBlock = to,
                mood = arc[(start + i) % arc.size],
                gain = 0.6f + rnd.nextFloat() * 0.25f,
            )
            from = to + 1
            i += 1
        }
        return ChapterScore(chapterId, segments, 0.8f, true, analyzed = false, analysisEngine = "random-v1")
    }

    /**
     * Главный вход: анализ реального текста главы.
     *
     * Для книги фрагменты анализируются по тексту, для манги — по изображениям
     * страниц через мультимодальную локальную модель. При недоступности ИИ
     * используется явный резервный анализ, а не случайная последовательность.
     */
    fun analyzeChapter(
        chapterId: String,
        payload: ChapterPayload,
        chapterName: String,
        hint: String = "",
    ): ChapterScore {
        val pages = payload.pageCount
        if (pages <= 0) return ChapterScore(chapterId)
        return if (payload.kind == ContentKind.BOOK) {
            autoFromTexts(chapterId, payload.blocks.map { it.text }, hint)
        } else {
            autoForManga(chapterId, pages, "$chapterName $hint")
        }
    }

    /** Анализирует всю главу одним запросом к локальной Ollama-модели. */
    suspend fun analyzeChapterWithLocalAi(
        chapterId: String,
        payload: ChapterPayload,
        chapterName: String,
        hint: String,
        endpoint: String,
        model: String,
    ): ChapterScore {
        if (payload.pageCount <= 0) return ChapterScore(chapterId)

        if (payload.kind == ContentKind.MANGA) {
            val ranges = pageRanges(payload.images.size)
            // Для быстрой первой партитуры берём одну репрезентативную страницу
            // из каждого фрагмента. Полная выборка изображений остаётся доступна
            // для отдельного Story Intelligence.
            val imageGroups = ranges.map { (from, to) ->
                val middle = (from + to) / 2
                listOf(payload.images[middle])
            }
            val ai = LocalAiMoodAnalyzer.analyzeImages(
                imageGroups,
                ranges,
                endpoint,
                model,
                "$chapterName. $hint",
            ) ?: return autoForManga(chapterId, payload.images.size, "$chapterName $hint").copy(
                analysisEngine = "rules-v1:vision-unavailable",
                analysis = buildString {
                    append("Vision-анализ не завершён. ")
                    append("Использован резервный локальный анализатор LA по названию и описанию, без нейросети. ")
                    append(LocalAiMoodAnalyzer.lastError ?: "Проверь Ollama, модель и доступ к изображениям.")
                    LocalAiMoodAnalyzer.lastVisionDiagnostics?.let { append(" ").append(it) }
                },
            )
            val usedModel = LocalAiMoodAnalyzer.lastUsedModel ?: model
            val segments = mergeAdjacent(
                ranges.mapIndexed { index, (from, to) ->
                    val result = ai[index]
                    Segment(
                        fromBlock = from,
                        toBlock = to,
                        mood = result.mood,
                        gain = MoodAnalyzer.gainFor(result.mood, result.intensity),
                    )
                },
            )
            val explanation = ai.mapIndexed { index, result ->
                "${index + 1}. страницы ${ranges[index].first + 1}–${ranges[index].second + 1}: ${result.mood.title.lowercase()}" +
                    if (result.reason.isBlank()) "" else " — ${result.reason}"
            }.joinToString("; ")
            val imageDiagnostics = LocalAiMoodAnalyzer.lastVisionDiagnostics.orEmpty()
            return ChapterScore(
                chapterId = chapterId,
                segments = segments,
                masterGain = 0.8f,
                enabled = true,
                analyzed = true,
                analysis = withConfidenceNote(
                    "Визуальный анализ локальной моделью $usedModel: $explanation. $imageDiagnostics",
                    ai,
                ),
                analysisEngine = "ollama-v5:$usedModel:vision",
            )
        }

        val texts = payload.blocks.map { it.text }
        if (texts.isEmpty()) return ChapterScore(chapterId)
        val ranges = textRanges(texts)
        val parts = ranges.map { (from, to) ->
            val raw = texts.subList(from, to + 1).joinToString("\n").ifBlank { hint }
            compactForAnalysis(raw, limit = MAX_ANALYSIS_CHARS)
        }
        val ai = LocalAiMoodAnalyzer.analyze(
            parts,
            endpoint,
            model,
            "$chapterName. $hint",
        ) ?: return autoFromTexts(chapterId, texts, hint).copy(
            analysisEngine = "rules-v1:ollama-unavailable",
            analysis = "Локальная модель Ollama недоступна. Использован резервный анализ текста. " +
                (LocalAiMoodAnalyzer.lastError ?: ""),
        )
        val usedModel = LocalAiMoodAnalyzer.lastUsedModel ?: model
        val segments = mergeAdjacent(
            ranges.mapIndexed { index, (from, to) ->
                val result = ai[index]
                Segment(
                    fromBlock = from,
                    toBlock = to,
                    mood = result.mood,
                    gain = MoodAnalyzer.gainFor(result.mood, result.intensity),
                )
            },
        )
        val explanation = ai.mapIndexed { index, result ->
            "${index + 1}. ${result.mood.title.lowercase()}" +
                if (result.reason.isBlank()) "" else " — ${result.reason}"
        }.joinToString("; ")
        return ChapterScore(
            chapterId = chapterId,
            segments = segments,
            masterGain = 0.8f,
            enabled = true,
            analyzed = true,
            analysis = withConfidenceNote("Локальная ИИ-модель $usedModel: $explanation", ai),
            analysisEngine = "ollama-v2:$usedModel",
        )
    }

    private fun textRanges(texts: List<String>): List<Pair<Int, Int>> {
        if (texts.isEmpty()) return emptyList()
        val lengths = texts.map { it.length.coerceAtLeast(1) }
        val total = lengths.sum()
        // Не ограничиваемся восемью фрагментами: иначе длинная глава теряет
        // середину при сжатии. Дробим так, чтобы каждый кусок влезал в контекст.
        val target = ((total + TEXT_CHARS_PER_PART - 1) / TEXT_CHARS_PER_PART)
            .coerceIn(1, MAX_TEXT_PARTS)
            .coerceAtMost(texts.size)
        if (target <= 1) return listOf(0 to texts.lastIndex)
        val targetLength = (total + target - 1) / target
        val ranges = ArrayList<Pair<Int, Int>>(target)
        var from = 0
        var length = 0
        for (index in texts.indices) {
            length += lengths[index]
            val groupsLeft = target - ranges.size - 1
            val blocksLeft = texts.lastIndex - index
            if (ranges.size < target - 1 && length >= targetLength && blocksLeft >= groupsLeft) {
                ranges.add(from to index)
                from = index + 1
                length = 0
            }
        }
        if (from <= texts.lastIndex) ranges.add(from to texts.lastIndex)
        return ranges
    }

    private fun pageRanges(pages: Int): List<Pair<Int, Int>> {
        if (pages <= 0) return emptyList()
        val target = minOf(pages, 4)
        val chunk = (pages + target - 1) / target
        val ranges = ArrayList<Pair<Int, Int>>(target)
        var from = 0
        while (from < pages) {
            val to = minOf(pages - 1, from + chunk - 1)
            ranges.add(from to to)
            from = to + 1
        }
        return ranges
    }

    private fun compactForAnalysis(text: String, limit: Int = MAX_ANALYSIS_CHARS): String {
        if (text.length <= limit) return text
        val head = (limit * 0.68).toInt()
        val tail = limit - head
        return text.take(head) + "\n[…часть середины опущена…]\n" + text.takeLast(tail)
    }

    /**
     * Склеивает соседние фрагменты с одинаковым настроением. Это убирает
     * «мигание» музыки, когда модель ставит один и тот же mood на две части.
     * Громкость объединяется по длине, чтобы сцена не стала громче случайно.
     */
    private fun mergeAdjacent(segments: List<Segment>): List<Segment> {
        if (segments.size < 2) return segments
        val out = ArrayList<Segment>(segments.size)
        for (segment in segments) {
            val previous = out.lastOrNull()
            if (previous != null &&
                previous.mood == segment.mood &&
                previous.audioFile == null &&
                segment.audioFile == null
            ) {
                val a = previous.toBlock - previous.fromBlock + 1
                val b = segment.toBlock - segment.fromBlock + 1
                val gain = (previous.gain * a + segment.gain * b) / (a + b)
                out[out.lastIndex] = previous.copy(toBlock = segment.toBlock, gain = gain)
            } else {
                out += segment
            }
        }
        return out
    }

    private fun withConfidenceNote(base: String, results: List<LocalAiMoodAnalyzer.Result>): String {
        val uncertain = results.count { it.confidence < 0.25f }
        return if (uncertain == 0) base
        else "$base · без уверенности: $uncertain из ${results.size}"
    }

    /** Анализ текстовых блоков. Виден для тестов и для повторного анализа. */
    fun autoFromTexts(chapterId: String, texts: List<String>, hint: String = ""): ChapterScore {
        val n = texts.size
        if (n <= 0) return ChapterScore(chapterId)
        val target = when {
            n < 4 -> 1
            n < 10 -> 2
            n < 24 -> 3
            n < 48 -> 4
            n < 90 -> 5
            else -> 8
        }
        val chunk = (n + target - 1) / target
        val segments = ArrayList<Segment>(target)
        val notes = ArrayList<String>()
        var from = 0
        while (from < n) {
            val to = minOf(n - 1, from + chunk - 1)
            val text = texts.subList(from, to + 1).joinToString("\n")
            val analysis = if (text.trim().length >= 20) {
                MoodAnalyzer.analyze(text)
            } else {
                MoodAnalyzer.analyze("$text $hint")
            }
            val mood = analysis.mood
            segments += Segment(
                fromBlock = from,
                toBlock = to,
                mood = mood,
                gain = MoodAnalyzer.gainFor(mood, analysis.intensity),
            )
            notes += analysis.summary
            from = to + 1
        }
        val summary = summarize(notes, hint)
        return ChapterScore(
            chapterId,
            mergeAdjacent(segments),
            0.8f,
            true,
            analyzed = true,
            analysis = summary,
            analysisEngine = "rules-v1:text",
        )
    }

    /** Для манги текста нет — ведём дугу от настроения названия и описания. */
    fun autoForManga(chapterId: String, pages: Int, hint: String): ChapterScore {
        if (pages <= 0) return ChapterScore(chapterId)
        val base = MoodAnalyzer.analyzeHint(hint)
        val target = when {
            pages <= 3 -> 1
            pages <= 8 -> 2
            pages <= 20 -> 4
            pages <= 45 -> 5
            else -> 8
        }
        val chunk = (pages + target - 1) / target
        val segments = ArrayList<Segment>(target)
        var from = 0
        var i = 0
        while (from < pages) {
            val to = minOf(pages - 1, from + chunk - 1)
            val mood = MoodAnalyzer.arc(base.mood, i, target)
            segments += Segment(
                fromBlock = from,
                toBlock = to,
                mood = mood,
                gain = MoodAnalyzer.gainFor(mood, base.intensity),
            )
            from = to + 1
            i += 1
        }
        val summary = "по названию главы: ${base.summary}"
        return ChapterScore(
            chapterId,
            segments,
            0.8f,
            true,
            analyzed = true,
            analysis = summary,
            analysisEngine = "rules-v1:metadata",
        )
    }

    fun regenerate(old: ChapterScore, blocks: Int): ChapterScore =
        auto(old.chapterId, blocks, old.chapterId.hashCode() * 31 + blocks)
            .copy(analyzed = true, analysisEngine = "random-v1", analysis = "Партитура создана случайным образом.")

    /** Заменяет фрагмент, сохраняя покрытие 0..blocks-1 без дыр. */
    fun update(old: ChapterScore, index: Int, block: Int, mood: Mood, gain: Float, blocks: Int): ChapterScore {
        val list = old.segments.toMutableList()
        if (index !in list.indices) return old
        val cur = list[index]
        list[index] = cur.copy(mood = mood, gain = gain)
        return old.copy(segments = normalise(list, blocks), analyzed = true)
    }

    fun split(old: ChapterScore, index: Int, blocks: Int): ChapterScore {
        val list = old.segments.toMutableList()
        if (index !in list.indices) return old
        val cur = list[index]
        if (cur.toBlock <= cur.fromBlock) return old
        val mid = (cur.fromBlock + cur.toBlock) / 2
        list[index] = cur.copy(toBlock = mid)
        list.add(index + 1, cur.copy(fromBlock = mid + 1))
        return old.copy(segments = normalise(list, blocks), analyzed = true)
    }

    fun remove(old: ChapterScore, index: Int, blocks: Int): ChapterScore {
        if (old.segments.size <= 1 || index !in old.segments.indices) return old
        val list = old.segments.toMutableList()
        val removed = list.removeAt(index)
        if (index < list.size) {
            list[index] = list[index].copy(fromBlock = removed.fromBlock)
        } else if (list.isNotEmpty()) {
            val last = list.last()
            list[list.lastIndex] = last.copy(toBlock = removed.toBlock)
        }
        return old.copy(segments = normalise(list, blocks), analyzed = true)
    }

    private fun summarize(notes: List<String>, hint: String): String {
        val moods = notes.mapNotNull { it.substringBefore(" ·").takeIf { text -> text.isNotBlank() } }
            .distinct()
        val words = notes.flatMap { note ->
            note.split(" · ").drop(1).flatMap { it.split(", ") }
        }.map { it.trim() }.filter { it.isNotBlank() }.distinct().take(6)
        return buildString {
            append("анализ текста: ")
            append(if (moods.isEmpty()) "ровное повествование" else moods.joinToString(" → "))
            if (words.isNotEmpty()) append(" · ").append(words.joinToString(", "))
            if (hint.isNotBlank() && moods.isEmpty()) append(" · ").append(hint.take(60))
        }
    }

    private fun normalise(segments: List<Segment>, blocks: Int): List<Segment> {
        if (blocks <= 0) return segments
        val sorted = segments.sortedBy { it.fromBlock }
        val out = ArrayList<Segment>(sorted.size)
        var cursor = 0
        for (seg in sorted) {
            val from = cursor
            val to = seg.toBlock.coerceIn(from, blocks - 1)
            if (out.isNotEmpty() && from <= out.last().toBlock) {
                out[out.lastIndex] = out.last().copy(toBlock = maxOf(out.last().toBlock, to))
            } else {
                out += seg.copy(fromBlock = from, toBlock = to)
            }
            cursor = to + 1
            if (cursor >= blocks) break
        }
        if (cursor < blocks && out.isNotEmpty()) {
            out[out.lastIndex] = out.last().copy(toBlock = blocks - 1)
        }
        return out.filter { it.toBlock >= it.fromBlock }
    }
}

/**
 * Держит музыку в соответствии с позицией чтения.
 *
 * Позиция приходит из списка абзацев: как только первый видимый абзац попадает
 * в новый фрагмент — трек меняется с плавным переходом. Повторный вызов на том
 * же фрагменте только корректирует громкость, поэтому музыка не перезапускается
 * на каждом абзаце.
 */
class ScoreEngine(private val onLabel: (String?) -> Unit = {}) {

    @Volatile private var score: ChapterScore? = null
    @Volatile private var enabled = true
    @Volatile private var volume = 0.8f
    @Volatile private var current: Mood? = null
    @Volatile private var currentSegment: Segment? = null
    @Volatile private var seed = 0
    @Volatile private var token = 0
    @Volatile private var crossfadeMs = 1500
    private val requestLock = Any()

    // В памяти остаются только короткие синтезированные петли.
    // Пользовательские треки воспроизводятся потоково и не занимают PCM-кэш.
    private val synthCache = PcmLruCache<Pair<Mood, Int>>(MAX_SYNTH_CACHE_BYTES)

    fun configure(score: ChapterScore?, enabled: Boolean, volume: Float) {
        synchronized(requestLock) {
            token += 1
            this.score = score
            this.enabled = enabled
            this.volume = volume.coerceIn(0f, 1f)
            this.seed = score?.chapterId?.hashCode() ?: 0
            this.current = null
            this.currentSegment = null
        }
        if (!enabled) stop() else refreshGain()
    }

    fun setEnabled(value: Boolean) {
        enabled = value
        if (!value) stop() else {
            currentSegment?.let { play(it) }
        }
    }

    fun setVolume(value: Float) {
        volume = value.coerceIn(0f, 1f)
        refreshGain()
    }

    fun setCrossfadeMs(value: Int) {
        crossfadeMs = value.coerceIn(0, 8_000)
    }

    fun onPosition(index: Int) {
        if (!enabled) return
        val s = score ?: return
        val seg = s.segmentAt(index) ?: s.segments.lastOrNull() ?: return
        if (seg == currentSegment) {
            refreshGain()
            return
        }
        play(seg)
    }

    fun stop() {
        synchronized(requestLock) {
            token += 1
            current = null
            currentSegment = null
        }
        AudioController.stop()
        onLabel(null)
    }

    fun label(): String? = currentSegment?.let {
        it.audioFile?.let { path -> File(path).name } ?: it.mood.title
    }

    private companion object {
        const val MAX_SYNTH_CACHE_BYTES = 24L * 1024L * 1024L
    }

    private fun refreshGain() {
        val seg = currentSegment ?: return
        val s = score ?: return
        AudioController.setGain((s.masterGain * seg.gain * volume).coerceIn(0f, 1f))
    }

    private fun play(seg: Segment) {
        val s = score ?: return
        currentSegment = seg
        current = seg.mood
        val myToken = synchronized(requestLock) {
            token += 1
            token
        }
        val mySeed = seed
        val gain = (s.masterGain * seg.gain * volume).coerceIn(0f, 1f)
        val title = seg.audioFile?.let { File(it).name } ?: seg.mood.title
        onLabel(title)

        val worker = Thread {
            val file = seg.audioFile?.let(::File)
            var fallbackDetail: String? = null
            if (file != null && file.isFile) {
                var fileError: Throwable? = null
                val streamed = synchronized(requestLock) {
                    if (myToken != token) return@synchronized false
                    runCatching {
                        AudioController.playFile(file, gain, title, crossfadeMs, loop = true)
                    }.onFailure { fileError = it }.isSuccess
                }
                if (streamed) return@Thread
                fallbackDetail = "Файл «${file.name}» не открылся: " +
                    "${fileError?.message ?: "ошибка декодера"} · включён синтез"
            } else if (file != null) {
                fallbackDetail = "Файл «${file.name}» не найден · включён синтез"
            }

            if (synchronized(requestLock) { myToken != token }) return@Thread
            val pcm = synthCache.get(seg.mood to mySeed)
                ?: MelodySynth.render(seg.mood, mySeed)
                    .also { synthCache.put(seg.mood to mySeed, it) }
            if (pcm.data.isEmpty()) return@Thread
            val started = synchronized(requestLock) {
                if (myToken != token) return@synchronized false
                onLabel(seg.mood.title)
                runCatching {
                    AudioController.play(
                        pcm,
                        gain,
                        seg.mood.title,
                        crossfadeMs,
                        detail = fallbackDetail ?: "Синтез по настроению",
                    )
                }.onFailure { error ->
                    val message = "Аудиовыход недоступен: ${error.message ?: "нет устройства"}"
                    onLabel(message)
                    AudioController.reportError(message)
                }
                true
            }
            if (!started) return@Thread
        }
        worker.name = "akkord-score-${seg.mood.name.lowercase()}"
        worker.isDaemon = true
        worker.start()
    }

}
