package dev.akkord.audio

import dev.akkord.core.ChapterPayload
import dev.akkord.core.ContentKind
import dev.akkord.data.Media
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.Base64

/**
 * OpenCode / OpenAI-совместимый AI-клиент.
 *
 * Подходит для OpenCode gateway, локального OpenAI-совместимого сервера и
 * любых endpoints с `/v1/chat/completions`. Изображения передаются как
 * data:image/jpeg;base64.
 */
object OpenCodeAiClient {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val client = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(8))
        .build()

    @Volatile
    var lastError: String? = null
        private set

    @Volatile
    var lastUsedModel: String? = null
        private set

    suspend fun test(endpoint: String, model: String, apiKey: String): Boolean =
        completeTextDetailed(
            prompt = "Ответь одним словом: OK",
            endpoint = endpoint,
            model = model,
            apiKey = apiKey,
            system = "Ты проверяешь соединение. Ответь ровно: OK",
            maxChars = 40,
        )?.text?.isNotBlank() == true

    /** Быстрая проверка, что OpenAI-совместимый сервер вообще отвечает. */
    suspend fun isReachable(endpoint: String, apiKey: String = ""): Boolean = withContext(Dispatchers.IO) {
        if (endpoint.isBlank()) return@withContext false
        runCatching {
            val base = endpoint.trim().trimEnd('/').removeSuffix("/chat/completions")
            val value = if (base.contains("/v1")) base else "$base/v1"
            val builder = HttpRequest.newBuilder(URI.create("$value/models"))
                .timeout(Duration.ofSeconds(3))
                .GET()
            if (apiKey.isNotBlank()) builder.header("Authorization", "Bearer $apiKey")
            val response = client.send(builder.build(), HttpResponse.BodyHandlers.discarding())
            response.statusCode() in 200..299
        }.getOrDefault(false)
    }

    suspend fun completeTextDetailed(
        prompt: String,
        endpoint: String,
        model: String,
        apiKey: String = "",
        system: String = "",
        maxChars: Int = 4000,
    ): LocalAiMoodAnalyzer.CompletionResult? = withContext(Dispatchers.IO) {
        lastError = null
        lastUsedModel = null
        if (prompt.isBlank()) return@withContext null
        runCatching {
            val usedModel = model.ifBlank { "opencode" }
            val messages = buildJsonArray {
                if (system.isNotBlank()) {
                    add(buildJsonObject {
                        put("role", "system")
                        put("content", system)
                    })
                }
                add(buildJsonObject {
                    put("role", "user")
                    put("content", prompt.take(48_000))
                })
            }
            val text = chat(endpoint, usedModel, apiKey, messages, maxChars)
                ?.trim()
                ?.take(maxChars)
                ?.takeIf { it.isNotBlank() }
                ?: error("OpenCode вернул пустой ответ")
            lastUsedModel = usedModel
            LocalAiMoodAnalyzer.CompletionResult(text, usedModel)
        }.getOrElse { error ->
            lastError = friendly(error)
            null
        }
    }

    suspend fun transcribeImages(
        refs: List<String>,
        endpoint: String,
        model: String,
        apiKey: String = "",
        context: String = "",
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): List<LocalAiMoodAnalyzer.PageText>? = withContext(Dispatchers.IO) {
        lastError = null
        lastUsedModel = null
        if (refs.isEmpty()) {
            lastError = "Нет страниц для распознавания"
            return@withContext null
        }
        val usedModel = model.ifBlank { "opencode" }
        val pages = ArrayList<LocalAiMoodAnalyzer.PageText>(refs.size)
        var failed = 0
        refs.forEachIndexed { index, ref ->
            onProgress(index, refs.size)
            val text = runCatching {
                val image = MangaImageValidator.prepare(Media.resolve(ref), index + 1)
                val encoded = Base64.getEncoder().encodeToString(image.jpegBytes)
                val content = buildJsonArray {
                    add(buildJsonObject {
                        put("type", "text")
                        put(
                            "text",
                            "Распознай весь читаемый текст на этой странице манги/манхвы. " +
                                "Сохраняй порядок чтения. Не описывай рисунок. " +
                                "Если текста нет — ответь [NO_TEXT]. Контекст: ${context.take(400)}",
                        )
                    })
                    add(buildJsonObject {
                        put("type", "image_url")
                        put("image_url", buildJsonObject {
                            put("url", "data:image/jpeg;base64,$encoded")
                        })
                    })
                }
                val messages = buildJsonArray {
                    add(buildJsonObject {
                        put("role", "system")
                        put("content", "Ты OCR для манги. Только распознанный текст, без описаний.")
                    })
                    add(buildJsonObject {
                        put("role", "user")
                        put("content", content)
                    })
                }
                chat(endpoint, usedModel, apiKey, messages, 4000)
                    ?.let(::cleanOcr)
                    .orEmpty()
            }.getOrElse {
                failed++
                ""
            }
            pages += LocalAiMoodAnalyzer.PageText(index + 1, text)
        }
        onProgress(refs.size, refs.size)
        if (failed == refs.size) {
            lastError = "OpenCode не смог распознать ни одну страницу"
            null
        } else {
            pages
        }
    }

    /** Текстовая партитура через OpenCode. Для манги без vision — null. */
    suspend fun analyzeScore(
        chapterId: String,
        payload: ChapterPayload,
        chapterName: String,
        hint: String,
        endpoint: String,
        model: String,
        apiKey: String = "",
    ): ChapterScore? = withContext(Dispatchers.IO) {
        if (payload.kind == ContentKind.MANGA || payload.blocks.isEmpty()) return@withContext null
        val text = payload.blocks.mapIndexed { index, block ->
            "$index: ${block.text.take(700)}"
        }.joinToString("\n").take(24_000)
        val prompt = """
            Ты музыкальный композитор. Разметь главу на фрагменты.
            Верни строго JSON:
            {"engine":"opencode-score","masterGain":0.8,"analysis":"кратко","segments":[{"fromBlock":0,"toBlock":3,"mood":"CALM","gain":0.6}]}
            mood: CALM, DAWN, MYSTERY, TENSION, CHASE, SORROW.
            Фрагменты должны покрывать блоки 0..${payload.blocks.lastIndex} без дыр.
            Глава: $chapterName. Контекст: ${hint.take(800)}
            Блоки:
            $text
        """.trimIndent()
        val response = completeTextDetailed(
            prompt = prompt,
            endpoint = endpoint,
            model = model,
            apiKey = apiKey,
            system = "Возвращай только JSON без markdown.",
            maxChars = 6000,
        ) ?: return@withContext null
        runCatching {
            val root = json.parseToJsonElement(extractJson(response.text)).jsonObject
            val segments = root["segments"]?.jsonArray?.mapNotNull { item ->
                val obj = item.jsonObject
                val from = obj["fromBlock"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
                    ?: obj["from"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
                    ?: return@mapNotNull null
                val to = obj["toBlock"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
                    ?: obj["to"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
                    ?: return@mapNotNull null
                val mood = obj["mood"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val gain = obj["gain"]?.jsonPrimitive?.contentOrNull?.toFloatOrNull()
                ScoreServerClient.ScoreSegment(
                    fromBlock = from,
                    toBlock = to,
                    mood = mood,
                    gain = gain,
                )
            }.orEmpty()
            if (segments.isEmpty()) return@withContext null
            val score = ScoreServerClient.toChapterScore(
                chapterId,
                payload,
                ScoreServerClient.ScoreResponse(
                    engine = root["engine"]?.jsonPrimitive?.contentOrNull ?: "opencode-score",
                    masterGain = root["masterGain"]?.jsonPrimitive?.contentOrNull?.toFloatOrNull() ?: 0.8f,
                    analysis = root["analysis"]?.jsonPrimitive?.contentOrNull,
                    segments = segments,
                ),
            )
            score.copy(analysisEngine = "opencode-ai:${lastUsedModel ?: model}")
        }.getOrElse { error ->
            lastError = friendly(error)
            null
        }
    }

    private suspend fun chat(
        endpoint: String,
        model: String,
        apiKey: String,
        messages: JsonArray,
        maxChars: Int,
    ): String? {
        val body = buildJsonObject {
            put("model", model)
            put("messages", messages)
            put("temperature", 0.35)
            put("max_tokens", (maxChars / 3).coerceIn(256, 4096))
            put("stream", false)
        }.toString()
        val request = HttpRequest.newBuilder(URI.create(chatEndpoint(endpoint)))
            .timeout(Duration.ofSeconds(120))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .apply { if (apiKey.isNotBlank()) header("Authorization", "Bearer $apiKey") }
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build()
        val response = client.send(request, HttpResponse.BodyHandlers.ofString())
        if (response.statusCode() !in 200..299) {
            error("OpenCode HTTP ${response.statusCode()}: ${response.body().take(300)}")
        }
        val root = json.parseToJsonElement(response.body()).jsonObject
        root["error"]?.let { throw IllegalStateException(it.toString().take(300)) }
        return parseContent(root)
    }

    private fun parseContent(root: JsonObject): String? {
        root["choices"]?.jsonArray?.firstOrNull()?.jsonObject?.let { choice ->
            choice["message"]?.jsonObject?.get("content")?.let { content ->
                if (content is JsonArray) {
                    return content.mapNotNull { part ->
                        part.jsonObject["text"]?.jsonPrimitive?.contentOrNull
                    }.joinToString("\n")
                }
                content.jsonPrimitive.contentOrNull?.let { return it }
            }
        }
        return root["response"]?.jsonPrimitive?.contentOrNull
            ?: root["output_text"]?.jsonPrimitive?.contentOrNull
            ?: root["text"]?.jsonPrimitive?.contentOrNull
    }

    private fun chatEndpoint(raw: String): String {
        var value = raw.trim().trimEnd('/')
        require(value.isNotBlank()) { "Адрес OpenCode не задан" }
        if (value.endsWith("/chat/completions")) return value
        if (!value.contains("/v1")) value += "/v1"
        return "$value/chat/completions"
    }

    private fun extractJson(raw: String): String {
        val withoutFence = raw.replace("```json", "```").replace("```", "")
        val start = withoutFence.indexOf('{')
        val end = withoutFence.lastIndexOf('}')
        return if (start >= 0 && end > start) withoutFence.substring(start, end + 1) else withoutFence
    }

    private fun cleanOcr(raw: String): String = raw
        .replace("```", "")
        .replace("[NO_TEXT]", "")
        .lines()
        .joinToString("\n") { it.trim() }
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()

    private fun friendly(error: Throwable): String =
        error.message?.take(240) ?: error::class.simpleName.orEmpty()
}
