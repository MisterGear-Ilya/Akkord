package dev.akkord.audio

import dev.akkord.core.Chapter
import dev.akkord.core.ChapterPayload
import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/**
 * Клиент серверной партитуры.
 *
 * Akkord отправляет главу, а сервер возвращает **только структуру**:
 * какие фрагменты, какое настроение, громкость и пояснение. Синтез, кэш,
 * громкость и воспроизведение остаются на стороне Akkord.
 *
 * Контракт описан в SCORE_SERVER_RU.md. Если сервер недоступен, вызывающий
 * код обязан откатиться на локальный анализ.
 */
object ScoreServerClient {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
    }
    private val client = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(6))
        .build()

    @Serializable
    data class RemoteBlock(
        val index: Int,
        val text: String,
    )

    @Serializable
    data class ScoreRequest(
        val chapterId: String,
        val title: String,
        val chapterName: String,
        val kind: String,
        val pageCount: Int,
        val totalBlocks: Int,
        val truncated: Boolean,
        val hint: String = "",
        val blocks: List<RemoteBlock> = emptyList(),
    )

    @Serializable
    data class ScoreResponse(
        val engine: String = "akkord-score-v1",
        val masterGain: Float = 0.8f,
        val analysis: String? = null,
        val segments: List<ScoreSegment> = emptyList(),
    )

    @Serializable
    data class ScoreSegment(
        val fromBlock: Int? = null,
        val toBlock: Int? = null,
        val from: Int? = null,
        val to: Int? = null,
        val mood: String = "CALM",
        val gain: Float? = null,
        val intensity: Float? = null,
        val reason: String? = null,
    )

    suspend fun request(
        serverUrl: String,
        token: String,
        chapter: Chapter,
        manga: Manga,
        payload: ChapterPayload,
    ): ChapterScore = withContext(Dispatchers.IO) {
        require(serverUrl.isNotBlank()) { "Адрес сервера партитур не задан" }
        val body = json.encodeToString(
            ScoreRequest.serializer(),
            buildRequest(chapter, manga, payload),
        )
        val endpoint = if (serverUrl.trimEnd('/').endsWith("/score")) {
            serverUrl.trim()
        } else {
            serverUrl.trimEnd('/') + "/score"
        }
        val builder = HttpRequest.newBuilder(URI.create(endpoint))
            .timeout(Duration.ofSeconds(90))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
        if (token.isNotBlank()) builder.header("Authorization", "Bearer $token")
        val response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString())
        if (response.statusCode() !in 200..299) {
            throw IllegalArgumentException(
                "Сервер партитур ответил HTTP ${response.statusCode()}: ${response.body().take(300)}",
            )
        }
        val dto = runCatching {
            json.decodeFromString(ScoreResponse.serializer(), response.body())
        }.getOrElse {
            throw IllegalArgumentException("Сервер партитур вернул неверный JSON: ${it.message}")
        }
        toChapterScore(chapter.id, payload, dto)
    }

    suspend fun health(serverUrl: String): Boolean = withContext(Dispatchers.IO) {
        require(serverUrl.isNotBlank()) { "Адрес сервера партитур не задан" }
        val endpoint = serverUrl.trimEnd('/') + "/health"
        val request = HttpRequest.newBuilder(URI.create(endpoint))
            .timeout(Duration.ofSeconds(6))
            .header("Accept", "application/json")
            .GET()
            .build()
        val response = client.send(request, HttpResponse.BodyHandlers.ofString())
        response.statusCode() in 200..299
    }

    internal fun buildRequest(
        chapter: Chapter,
        manga: Manga,
        payload: ChapterPayload,
    ): ScoreRequest {
        val totalBlocks = if (payload.kind == ContentKind.BOOK) payload.blocks.size else payload.pageCount
        val hint = buildString {
            append(manga.title)
            manga.description?.takeIf { it.isNotBlank() }?.let { append(". ").append(it.take(600)) }
            if (manga.genres.isNotEmpty()) append(". Жанры: ").append(manga.genres.joinToString(", "))
        }
        val blocks = ArrayList<RemoteBlock>()
        var budget = 24_000
        if (payload.kind == ContentKind.BOOK) {
            payload.blocks.forEachIndexed { index, block ->
                if (budget <= 0) return@forEachIndexed
                val text = block.text.take(budget.coerceAtMost(1_200))
                if (text.isBlank()) return@forEachIndexed
                blocks += RemoteBlock(index, text)
                budget -= text.length
            }
        }
        return ScoreRequest(
            chapterId = chapter.id,
            title = manga.title,
            chapterName = chapter.name,
            kind = payload.kind.name,
            pageCount = payload.pageCount,
            totalBlocks = totalBlocks,
            truncated = payload.kind == ContentKind.BOOK && blocks.size < payload.blocks.size,
            hint = hint,
            blocks = blocks,
        )
    }

    internal fun toChapterScore(
        chapterId: String,
        payload: ChapterPayload,
        dto: ScoreResponse,
    ): ChapterScore {
        val maxBlocks = if (payload.kind == ContentKind.BOOK) payload.blocks.size else payload.pageCount
        if (maxBlocks <= 0) return ChapterScore(chapterId)
        val ordered = dto.segments
            .mapNotNull { raw ->
                val from = raw.fromBlock ?: raw.from ?: return@mapNotNull null
                val to = raw.toBlock ?: raw.to ?: return@mapNotNull null
                val mood = parseMood(raw.mood) ?: return@mapNotNull null
                val gain = raw.gain
                    ?: raw.intensity?.let { MoodAnalyzer.gainFor(mood, it.coerceIn(0f, 1f)) }
                    ?: 0.7f
                Segment(
                    fromBlock = minOf(from, to).coerceIn(0, maxBlocks - 1),
                    toBlock = maxOf(from, to).coerceIn(0, maxBlocks - 1),
                    mood = mood,
                    gain = gain.coerceIn(0.2f, 1f),
                )
            }
            .sortedBy { it.fromBlock }

        val normalized = ArrayList<Segment>(ordered.size + 2)
        var cursor = 0
        for (segment in ordered) {
            if (segment.toBlock < cursor) continue
            val from = segment.fromBlock.coerceAtLeast(cursor)
            if (from > cursor) {
                normalized += Segment(cursor, from - 1, normalized.lastOrNull()?.mood ?: Mood.CALM, 0.6f)
            }
            normalized += segment.copy(fromBlock = from)
            cursor = segment.toBlock + 1
        }
        if (cursor < maxBlocks) {
            normalized += Segment(cursor, maxBlocks - 1, normalized.lastOrNull()?.mood ?: Mood.CALM, 0.6f)
        }
        val merged = mergeAdjacent(normalized)
        return ChapterScore(
            chapterId = chapterId,
            segments = merged,
            masterGain = dto.masterGain.coerceIn(0f, 1f),
            enabled = true,
            analyzed = true,
            analysis = dto.analysis?.takeIf { it.isNotBlank() }
                ?: "Серверная партитура: ${merged.size} фрагментов.",
            analysisEngine = "server:${dto.engine.ifBlank { "akkord-score-v1" }}",
        )
    }

    private fun mergeAdjacent(segments: List<Segment>): List<Segment> {
        if (segments.size <= 1) return segments
        val result = ArrayList<Segment>(segments.size)
        for (segment in segments) {
            val last = result.lastOrNull()
            if (last != null && last.mood == segment.mood && last.toBlock + 1 == segment.fromBlock) {
                result[result.lastIndex] = last.copy(
                    toBlock = segment.toBlock,
                    gain = maxOf(last.gain, segment.gain),
                )
            } else {
                result += segment
            }
        }
        return result
    }

    internal fun parseMood(value: String): Mood? {
        val clean = value.trim()
        Mood.entries.firstOrNull {
            it.name.equals(clean, ignoreCase = true) || it.title.equals(clean, ignoreCase = true)
        }?.let { return it }
        return when (clean.lowercase()) {
            "calm", "спокойствие", "спокойно" -> Mood.CALM
            "dawn", "рассвет", "начало" -> Mood.DAWN
            "mystery", "тайна", "загадка" -> Mood.MYSTERY
            "tension", "напряжение", "тревога" -> Mood.TENSION
            "chase", "погоня", "экшен", "action" -> Mood.CHASE
            "sorrow", "печаль", "грусть" -> Mood.SORROW
            else -> null
        }
    }
}
