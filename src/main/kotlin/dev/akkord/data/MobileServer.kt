package dev.akkord.data

import dev.akkord.audio.AiRuntime
import dev.akkord.audio.LocalAiMoodAnalyzer
import dev.akkord.audio.OpenCodeAiClient
import dev.akkord.audio.OpenCodeCliClient
import dev.akkord.core.Chapter
import dev.akkord.core.ChapterPayload
import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import dev.akkord.core.MangaFormat
import dev.akkord.data.sources.Source
import dev.akkord.data.sources.Sources
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Встроенный сервер для телефона.
 *
 * Он живёт внутри десктопного Akkord, поэтому телефону не нужны Python,
 * отдельный exe или скачанные главы: поиск и главы запрашиваются у источников
 * на лету, пока приложение на компьютере открыто.
 */
class MobileServer(
    private val repo: Repository,
    private val port: Int = 8787,
) {
    private data class Session(val manga: Manga, val chapter: Chapter)

    private val sessions = ConcurrentHashMap<String, Session>()
    private val payloads = ConcurrentHashMap<String, ChapterPayload>()
    private val payloadErrors = ConcurrentHashMap<String, String>()
    private var http: HttpServer? = null
    private var discoverySocket: DatagramSocket? = null
    private var discoveryThread: Thread? = null
    val status = MutableStateFlow("Сервер для телефона выключен")

    fun start() {
        if (http != null) return
        var lastError: Throwable? = null
        for (candidate in listOf(port, 8789, 8790, 8791)) {
            runCatching {
                val server = HttpServer.create(InetSocketAddress("0.0.0.0", candidate), 0)
                server.executor = Executors.newFixedThreadPool(8)
                server.createContext("/", ::handle)
                server.start()
                http = server
                val ip = localIp()
                status.value = "http://$ip:$candidate/mobile"
                startDiscovery()
                return
            }.onFailure { lastError = it }
        }
        status.value = "Не удалось запустить сервер: ${lastError?.message ?: "порт занят"}"
    }

    fun stop() {
        runCatching { http?.stop(0) }
        http = null
        runCatching { discoverySocket?.close() }
        discoverySocket = null
        discoveryThread?.interrupt()
        discoveryThread = null
        status.value = "Сервер для телефона выключен"
    }

    private fun handle(exchange: HttpExchange) {
        try {
            val path = exchange.requestURI.path
            val query = parseQuery(exchange.requestURI.rawQuery)
            when {
                path == "/" || path == "/mobile" -> sendResource(exchange, "mobile.html", "text/html; charset=utf-8")
                path == "/mobile/manifest.webmanifest" -> sendResource(exchange, "mobile.webmanifest", "application/manifest+json")
                path == "/mobile/icon.svg" -> sendResource(exchange, "mobile-icon.svg", "image/svg+xml")
                path == "/health" -> sendJson(exchange, 200, buildJsonObject {
                    put("ok", true)
                    put("embedded", true)
                    put("version", "6.0")
                    put("mobile", status.value)
                })
                path == "/api/ai/status" -> sendJson(exchange, 200, aiStatus())
                path == "/api/ai/chat" -> {
                    val raw = exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    sendJson(exchange, 200, aiChat(raw))
                }
                path == "/api/ai/music" -> {
                    val raw = exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    sendJson(exchange, 200, aiMusic(raw))
                }
                path == "/api/score" -> {
                    val raw = exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    sendJson(exchange, 200, aiScore(raw))
                }
                path == "/api/library" -> sendJson(exchange, 200, buildJsonObject {
                    put("items", libraryItems())
                })
                path == "/api/search" -> sendJson(exchange, 200, buildJsonObject {
                    put("items", search(query["q"].orEmpty(), query["source"].orEmpty()))
                })
                path == "/api/sources" -> sendJson(exchange, 200, buildJsonObject {
                    put("items", sourcesJson())
                })
                path == "/api/browse" -> sendJson(exchange, 200, buildJsonObject {
                    put("items", browse(query["source"].orEmpty(), query["page"]?.toIntOrNull() ?: 0))
                })
                path == "/api/open" -> sendJson(exchange, 200, openRemote(query))
                path == "/api/add" -> sendJson(exchange, 200, addToLibrary(query))
                path.startsWith("/api/manga/") -> {
                    val id = decode(path.removePrefix("/api/manga/"))
                    val manga = repo.manga(id)
                    if (manga == null) sendJson(exchange, 404, error("manga not found"))
                    else sendJson(exchange, 200, mangaDetails(manga, repo.chaptersOf(id)))
                }
                path.startsWith("/api/chapter/") -> {
                    val id = decode(path.removePrefix("/api/chapter/"))
                    sendJson(exchange, 200, chapterPayload(id))
                }
                path.startsWith("/api/page/") -> servePage(exchange, path.removePrefix("/api/page/"))
                path.startsWith("/api/cover/") -> serveCover(exchange, decode(path.removePrefix("/api/cover/")))
                else -> sendJson(exchange, 404, error("not found"))
            }
        } catch (t: Throwable) {
            runCatching { sendJson(exchange, 500, error(t.message ?: "server error")) }
        } finally {
            runCatching { exchange.close() }
        }
    }

    private fun libraryItems(): JsonArray {
        val counts = repo.current.chapters.groupingBy { it.mangaId }.eachCount()
        return buildJsonArray {
            repo.mangas().forEach { manga ->
                add(mangaJson(manga, "/api/cover/${manga.id}", counts[manga.id] ?: 0))
            }
        }
    }

    private fun enabledSources(): List<Source> {
        val settings = repo.settings
        return Sources.all(
            settings.customSources,
            settings.suwayomiUrl,
            settings.suwayomiSources,
            settings.senkuroBearerToken,
        ).filter { settings.sourceEnabled(it.id) }
    }

    private fun sourcesJson(): JsonArray = buildJsonArray {
        enabledSources().forEach { source ->
            add(buildJsonObject {
                put("id", source.id)
                put("name", source.name)
                put("lang", source.lang)
                put("description", source.description)
                put("online", source.online)
                put("kinds", buildJsonArray {
                    source.kinds.forEach { kind -> add(kind.name) }
                })
            })
        }
    }

    private fun browse(sourceId: String, page: Int): JsonArray {
        val source = sourceById(sourceId) ?: return buildJsonArray { }
        val found = runCatching {
            runBlocking { withTimeout(15_000) { source.popular(page).take(60) } }
        }.getOrDefault(emptyList())
        return buildJsonArray {
            found.forEach { manga ->
                add(mangaJson(manga, manga.coverUrl.orEmpty(), 0, searchable = true))
            }
        }
    }

    private fun search(text: String, onlySource: String = ""): JsonArray {
        val query = text.trim()
        if (query.isEmpty()) return buildJsonArray { }
        val sources = enabledSources().filter { onlySource.isBlank() || it.id == onlySource }
        val found = runBlocking {
            coroutineScope {
                sources.map { source ->
                    async(Dispatchers.IO) {
                        runCatching {
                            withTimeout(8_000) { source.search(query, 0).take(24) }
                        }.getOrDefault(emptyList())
                    }
                }.awaitAll().flatten()
            }
        }
        return buildJsonArray {
            found.distinctBy { "${it.sourceId}:${it.id}" }.take(100).forEach { manga ->
                add(mangaJson(manga, manga.coverUrl.orEmpty(), 0, searchable = true))
            }
        }
    }

    private fun openRemote(query: Map<String, String>): JsonElement {
        val source = sourceById(query["source"].orEmpty())
            ?: return error("Источник не подключён")
        val manga = mangaFromQuery(query, source)
        val chapters = runCatching { runBlocking { source.chapters(manga) } }
            .getOrElse { return error(it.message ?: "Не удалось получить главы") }
        chapters.forEach { chapter -> sessions[chapter.id] = Session(manga, chapter) }
        return mangaDetails(manga, chapters)
    }

    private fun addToLibrary(query: Map<String, String>): JsonElement {
        val source = sourceById(query["source"].orEmpty())
            ?: return error("Источник не подключён")
        val manga = mangaFromQuery(query, source)
        val chapters = runCatching { runBlocking { source.chapters(manga) } }
            .getOrElse { return error(it.message ?: "Не удалось получить главы") }
        repo.addManga(manga, chapters)
        chapters.forEach { chapter -> sessions[chapter.id] = Session(manga, chapter) }
        return mangaDetails(manga, chapters)
    }

    private fun mangaFromQuery(query: Map<String, String>, source: Source): Manga = Manga(
        id = query["id"].orEmpty(),
        sourceId = source.id,
        url = query["url"].orEmpty(),
        title = query["title"].orEmpty().ifBlank { "Без названия" },
        kind = runCatching { ContentKind.valueOf(query["kind"].orEmpty()) }.getOrDefault(ContentKind.MANGA),
        format = runCatching { MangaFormat.valueOf(query["format"].orEmpty()) }.getOrDefault(MangaFormat.UNKNOWN),
        coverUrl = query["cover"]?.takeIf { it.isNotBlank() },
    )

    private fun mangaDetails(manga: Manga, chapters: List<Chapter>): JsonElement {
        chapters.forEach { chapter -> sessions[chapter.id] = Session(manga, chapter) }
        return buildJsonObject {
            put("manga", mangaJson(manga, "/api/cover/${manga.id}", chapters.size))
            put("chapters", buildJsonArray {
                chapters.forEach { chapter ->
                    add(buildJsonObject {
                        put("id", chapter.id)
                        put("mangaId", chapter.mangaId)
                        put("name", chapter.name)
                        put("number", chapter.number)
                        put("read", chapter.read)
                        put("pageCount", chapter.pageCount)
                    })
                }
            })
        }
    }

    private fun chapterPayload(id: String): JsonElement {
        val payload = payloadFor(id) ?: return error(payloadErrors[id] ?: "Глава не загрузилась")
        val session = sessions[id]
        val chapter = session?.chapter ?: repo.chapter(id)
        val manga = session?.manga ?: chapter?.let { repo.manga(it.mangaId) }
        return buildJsonObject {
            put("chapterId", id)
            put("name", chapter?.name.orEmpty())
            put("mangaId", manga?.id.orEmpty())
            put("mangaTitle", manga?.title.orEmpty())
            put("kind", payload.kind.name)
            put("pageCount", payload.images.size)
            put("blocks", buildJsonArray {
                payload.blocks.forEach { block ->
                    add(buildJsonObject {
                        put("type", block.type.name)
                        put("text", block.text)
                    })
                }
            })
        }
    }

    private fun payloadFor(id: String): ChapterPayload? {
        payloads[id]?.let { return it }
        repo.offlinePayload(id)?.let { payloads[id] = it; return it }
        val session = sessions[id] ?: findSession(id) ?: return null
        val source = sourceById(session.chapter.sourceId ?: session.manga.sourceId) ?: run {
            payloadErrors[id] = "Источник главы не подключён"
            return null
        }
        val result = runCatching { runBlocking { source.load(session.chapter) } }
        val loaded = result.getOrNull()
        if (loaded == null) {
            payloadErrors[id] = result.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }
                ?: "Глава не загрузилась"
            return null
        }
        payloadErrors.remove(id)
        payloads[id] = loaded
        return loaded
    }

    private fun findSession(chapterId: String): Session? {
        val chapter = repo.chapter(chapterId) ?: return null
        val manga = repo.manga(chapter.mangaId) ?: return null
        return Session(manga, chapter).also { sessions[chapterId] = it }
    }

    private fun servePage(exchange: HttpExchange, tail: String) {
        val chapterId = tail.substringBeforeLast('/')
        val index = tail.substringAfterLast('/').toIntOrNull() ?: -1
        val payload = payloads[decode(chapterId)] ?: payloadFor(decode(chapterId))
        val ref = payload?.images?.getOrNull(index) ?: run {
            sendJson(exchange, 404, error("page not found")); return
        }
        if (ref.startsWith("http")) {
            val bytes = fetchRemote(ref)
            if (bytes != null) {
                sendBytes(exchange, bytes, mime(ref))
            } else {
                exchange.responseHeaders.add("Location", ref)
                exchange.sendResponseHeaders(302, -1)
            }
            return
        }
        val bytes = runCatching { Media.resolve(ref) }.getOrNull()
        if (bytes == null) sendJson(exchange, 404, error("page bytes not found"))
        else sendBytes(exchange, bytes, mime(ref))
    }

    private fun serveCover(exchange: HttpExchange, mangaId: String) {
        val manga = repo.manga(mangaId) ?: run {
            sendJson(exchange, 404, error("cover not found")); return
        }
        val ref = manga.coverFile?.takeIf { it.isNotBlank() }
            ?: manga.coverUrl?.takeIf { it.isNotBlank() }
            ?: run { sendJson(exchange, 404, error("cover not found")); return }
        if (ref.startsWith("http")) {
            val bytes = fetchRemote(ref)
            if (bytes != null) {
                sendBytes(exchange, bytes, mime(ref))
            } else {
                exchange.responseHeaders.add("Location", ref)
                exchange.sendResponseHeaders(302, -1)
            }
            return
        }
        val bytes = runCatching { Media.resolve(ref) }.getOrNull()
        if (bytes == null) sendJson(exchange, 404, error("cover bytes not found"))
        else sendBytes(exchange, bytes, mime(ref))
    }

    private fun mangaJson(
        manga: Manga,
        cover: String,
        chapters: Int,
        searchable: Boolean = false,
    ): JsonElement = buildJsonObject {
        put("id", manga.id)
        put("sourceId", manga.sourceId)
        put("title", manga.title)
        put("author", manga.author)
        put("url", manga.url)
        put("kind", manga.kind.name)
        put("format", manga.format.name)
        put("cover", cover)
        put("chapters", chapters)
        put("searchable", searchable)
    }

    private fun sourceById(id: String): Source? {
        val settings = repo.settings
        return Sources.byId(
            id,
            settings.customSources,
            settings.suwayomiUrl,
            settings.suwayomiSources,
            settings.senkuroBearerToken,
        )
    }

    private fun sendResource(exchange: HttpExchange, name: String, contentType: String) {
        val bytes = javaClass.classLoader.getResourceAsStream(name)?.use { it.readBytes() }
        if (bytes == null) sendJson(exchange, 404, error("resource not found"))
        else sendBytes(exchange, bytes, contentType)
    }

    private fun sendJson(exchange: HttpExchange, code: Int, body: JsonElement) {
        sendBytes(exchange, body.toString().toByteArray(StandardCharsets.UTF_8), "application/json; charset=utf-8", code)
    }

    private fun sendBytes(
        exchange: HttpExchange,
        bytes: ByteArray,
        contentType: String,
        code: Int = 200,
    ) {
        exchange.responseHeaders.set("Content-Type", contentType)
        exchange.responseHeaders.set("Access-Control-Allow-Origin", "*")
        exchange.responseHeaders.set("Cache-Control", "no-store")
        exchange.sendResponseHeaders(code, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    private fun aiStatus(): JsonElement {
        val backend = AiRuntime.backend
        val settings = repo.settings
        val cli = runCatching { OpenCodeCliClient.detect(settings.opencodeCliPath) }.getOrNull()
        val models = runCatching {
            runBlocking {
                withTimeoutOrNull(6_000) {
                    LocalAiMoodAnalyzer.installedModels(settings.aiEndpoint)
                }
            }
        }.getOrNull()
        val ollamaModel = if (!models.isNullOrEmpty()) {
            runCatching {
                runBlocking {
                    withTimeoutOrNull(3_000) {
                        LocalAiMoodAnalyzer.resolveModel(
                            settings.aiEndpoint,
                            settings.aiModel,
                            needVision = false,
                        )
                    }
                }
            }.getOrNull()
        } else {
            null
        }
        val ollamaReady = ollamaModel != null
        val openCodeReady = if (backend == AiBackend.OPENCODE) {
            runCatching {
                runBlocking {
                    withTimeoutOrNull(4_000) {
                        OpenCodeAiClient.isReachable(settings.opencodeEndpoint, settings.opencodeApiKey)
                    }
                }
            }.getOrNull() == true
        } else {
            null
        }
        val ready = when (backend) {
            AiBackend.OPENCODE_CLI -> cli != null || ollamaReady
            AiBackend.OPENCODE -> openCodeReady == true || ollamaReady
            AiBackend.OLLAMA -> ollamaReady
        }
        return buildJsonObject {
            put("ok", true)
            put("ready", ready)
            put("backend", backend.name)
            put("cli", cli != null)
            put("ollama", ollamaReady)
            put("ollamaModel", ollamaModel.orEmpty())
            if (openCodeReady != null) put("openCode", openCodeReady)
            put("endpoint", settings.aiEndpoint)
            put("model", settings.aiModel)
            put("opencodeModel", settings.opencodeModel)
            put("message", when {
                backend == AiBackend.OPENCODE_CLI && cli != null -> "OpenCode CLI готов."
                backend == AiBackend.OPENCODE && openCodeReady == true -> "OpenCode HTTP отвечает."
                ollamaReady && backend == AiBackend.OPENCODE ->
                    "OpenCode HTTP не отвечает; используется локальная Ollama."
                ollamaReady && backend == AiBackend.OPENCODE_CLI ->
                    "OpenCode CLI не найден; используется локальная Ollama."
                ollamaReady -> "Ollama отвечает."
                models != null -> "Ollama работает, но подходящая модель не найдена."
                backend == AiBackend.OPENCODE -> "OpenCode HTTP и Ollama не отвечают."
                else -> "Ollama не отвечает по адресу ${settings.aiEndpoint}."
            })
        }
    }

    private fun aiChat(raw: String): JsonElement {        val root = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull()
        val question = root?.get("q")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val context = root?.get("context")?.jsonPrimitive?.contentOrNull.orEmpty().take(12_000)
        if (question.isBlank()) return error("Пустой вопрос")
        val prompt = buildString {
            appendLine("Ты помощник по чтению в приложении Akkord.")
            appendLine("Отвечай по-русски, кратко и по делу. Не выдумывай факты.")
            appendLine()
            appendLine("Вопрос: $question")
            if (context.isNotBlank()) {
                appendLine()
                appendLine("Контекст книги или главы:")
                appendLine(context)
            }
        }.trim()
        val completion = runCatching {
            runBlocking {
                LocalAiMoodAnalyzer.completeTextDetailed(
                    prompt = prompt,
                    endpoint = repo.settings.aiEndpoint,
                    model = repo.settings.aiModel,
                    system = "Ты литературный помощник. Отвечай на русском языке.",
                    maxChars = 4000,
                )
            }
        }.getOrNull()
        return buildJsonObject {
            put("ok", completion != null)
            put("text", completion?.text.orEmpty())
            put("model", completion?.model ?: LocalAiMoodAnalyzer.lastUsedModel.orEmpty())
            put("error", if (completion == null) LocalAiMoodAnalyzer.lastError ?: "ИИ не ответил" else "")
        }
    }

    private fun aiMusic(raw: String): JsonElement {
        val root = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull()
        val context = root?.get("context")?.jsonPrimitive?.contentOrNull.orEmpty().take(8_000)
        val prompt = buildString {
            appendLine("Определи настроение отрывка для фоновой музыки.")
            appendLine("Верни строго JSON без markdown:")
            appendLine("{\"mood\":\"CALM\",\"reason\":\"кратко\"}")
            appendLine("mood: CALM, DAWN, MYSTERY, TENSION, CHASE, SORROW.")
            if (context.isNotBlank()) {
                appendLine()
                appendLine("Текст:")
                appendLine(context)
            }
        }.trim()
        val completion = runCatching {
            runBlocking {
                LocalAiMoodAnalyzer.completeTextDetailed(
                    prompt = prompt,
                    endpoint = repo.settings.aiEndpoint,
                    model = repo.settings.aiModel,
                    system = "Ты музыкальный редактор. Отвечай только JSON.",
                    maxChars = 800,
                )
            }
        }.getOrNull()
        val rawAnswer = completion?.text.orEmpty()
        val mood = Regex("\"mood\"\\s*:\\s*\"([A-Z_]+)\"")
            .find(rawAnswer)?.groupValues?.getOrNull(1)
            ?: moodFromText(context)
        val reason = Regex("\"reason\"\\s*:\\s*\"([^\"]*)\"")
            .find(rawAnswer)?.groupValues?.getOrNull(1).orEmpty()
        return buildJsonObject {
            put("ok", true)
            put("mood", mood)
            put("reason", reason.ifBlank { if (completion == null) "локальная оценка" else "ИИ" })
            put("model", completion?.model ?: "local")
        }
    }

    private fun aiScore(raw: String): JsonElement {
        val root = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull()
        val context = root?.get("context")?.jsonPrimitive?.contentOrNull.orEmpty().take(10_000)
        val prompt = buildString {
            appendLine("Разбей отрывок на 6 музыкальных фрагментов.")

            appendLine("Верни строго JSON без markdown:")
            appendLine("{\"segments\":[{\"from\":0,\"to\":0,\"mood\":\"CALM\",\"label\":\"Спокойно\"}]}")
            appendLine("mood: CALM, DAWN, MYSTERY, TENSION, CHASE, SORROW.")
            appendLine("from и to — номера фрагментов 0..5.")
            if (context.isNotBlank()) {
                appendLine()
                appendLine("Текст:")
                appendLine(context)
            }
        }.trim()
        val completion = runCatching {
            runBlocking {
                LocalAiMoodAnalyzer.completeTextDetailed(
                    prompt = prompt,
                    endpoint = repo.settings.aiEndpoint,
                    model = repo.settings.aiModel,
                    system = "Ты музыкальный редактор. Отвечай только JSON.",
                    maxChars = 1600,
                )
            }
        }.getOrNull()
        val answer = completion?.text.orEmpty()
        val segments = runCatching {
            val jsonStart = answer.indexOf('{')
            val jsonEnd = answer.lastIndexOf('}')
            val body = if (jsonStart >= 0 && jsonEnd > jsonStart) answer.substring(jsonStart, jsonEnd + 1) else answer
            val parsed = Json.parseToJsonElement(body).jsonObject
            parsed["segments"]?.jsonArray ?: JsonArray(emptyList())
        }.getOrNull()
        if (segments != null && segments.isNotEmpty()) {
            return buildJsonObject {
                put("ok", true)
                put("segments", segments)
                put("source", "pc")
                put("model", completion?.model.orEmpty())
            }
        }
        val chunks = splitChunks(context, 6)
        return buildJsonObject {
            put("ok", true)
            put("segments", buildJsonArray {
                chunks.forEachIndexed { index, chunk ->
                    val mood = moodFromText(chunk)
                    add(buildJsonObject {
                        put("from", index)
                        put("to", index)
                        put("mood", mood)
                        put("label", moodLabel(mood))
                    })
                }
            })
            put("source", "local")
        }
    }

    private fun splitChunks(text: String, count: Int): List<String> {
        val clean = text.trim()
        if (clean.isEmpty()) return listOf("")
        val part = (clean.length / count).coerceAtLeast(1)
        return (0 until count).map { index ->
            val start = index * part
            val end = if (index == count - 1) clean.length else (start + part).coerceAtMost(clean.length)
            if (start >= clean.length) "" else clean.substring(start, end)
        }
    }

    private fun moodLabel(mood: String): String = when (mood) {
        "DAWN" -> "Рассвет"
        "MYSTERY" -> "Тайна"
        "TENSION" -> "Тревога"
        "CHASE" -> "Погоня"
        "SORROW" -> "Грусть"
        else -> "Спокойно"
    }

    private fun moodFromText(text: String): String {        val lower = text.lowercase()
        return when {
            listOf("погон", "бег", "битв", "атак", "chase", "fight", "battle").any(lower::contains) -> "CHASE"
            listOf("смерт", "потер", "груст", "печал", "слез", "sorrow", "sad", "death").any(lower::contains) -> "SORROW"
            listOf("ужас", "страх", "тревог", "опасн", "кров", "tension", "fear").any(lower::contains) -> "TENSION"
            listOf("тайн", "загад", "мрак", "ноч", "mystery", "dark", "secret").any(lower::contains) -> "MYSTERY"
            listOf("рассвет", "утро", "надежд", "свет", "dawn", "morning", "hope").any(lower::contains) -> "DAWN"
            else -> "CALM"
        }
    }

    private fun error(message: String) = buildJsonObject { put("error", message) }

    private fun parseQuery(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return raw.split('&').mapNotNull { pair ->
            val key = pair.substringBefore('=', "").let(::decode)
            if (key.isBlank()) null else key to decode(pair.substringAfter('=', ""))
        }.toMap()
    }

    private fun decode(value: String): String =
        runCatching { URLDecoder.decode(value, StandardCharsets.UTF_8) }.getOrDefault(value)

    private fun mime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "avif" -> "image/avif"
        "svg" -> "image/svg+xml"
        else -> "image/jpeg"
    }

    /** Проксирует картинки источника, чтобы телефон не упирался в CORS и хотлинк. */
    private fun fetchRemote(url: String): ByteArray? = runCatching {
        val connection = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        connection.connectTimeout = 12_000
        connection.readTimeout = 25_000
        connection.instanceFollowRedirects = true
        connection.setRequestProperty(
            "User-Agent",
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/126.0 Safari/537.36",
        )
        connection.setRequestProperty("Accept", "image/avif,image/webp,image/*,*/*;q=0.8")
        val referer = runCatching {
            val parsed = java.net.URL(url)
            "${parsed.protocol}://${parsed.host}/"
        }.getOrDefault("")
        if (referer.isNotEmpty()) connection.setRequestProperty("Referer", referer)
        if (connection.responseCode !in 200..299) return null
        val length = connection.contentLengthLong
        if (length > 40L * 1024 * 1024) return null
        connection.inputStream.use { it.readBytes() }
    }.getOrNull()

    private fun localIp(): String {
        runCatching {
            DatagramSocket().use { probe ->
                probe.connect(java.net.InetAddress.getByName("8.8.8.8"), 80)
                probe.localAddress?.hostAddress?.takeIf { it.contains('.') }?.let { return it }
            }
        }
        return runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { !it.isLoopbackAddress && it.hostAddress?.contains(':') == false }
                ?.hostAddress
        }.getOrNull() ?: "127.0.0.1"
    }

    private fun startDiscovery() {
        if (discoverySocket != null) return
        discoveryThread = Thread {
            runCatching {
                val socket = DatagramSocket(null)
                socket.reuseAddress = true
                socket.broadcast = true
                socket.bind(InetSocketAddress(8788))
                discoverySocket = socket
                val buffer = ByteArray(64)
                while (!socket.isClosed) {
                    val packet = DatagramPacket(buffer, buffer.size)
                    socket.receive(packet)
                    val text = String(packet.data, 0, packet.length).trim()
                    if (text == "AKKORD_DISCOVER") {
                        val reply = status.value.toByteArray(StandardCharsets.UTF_8)
                        socket.send(DatagramPacket(reply, reply.size, packet.address, packet.port))
                    }
                }
            }
        }.also { it.isDaemon = true; it.start() }
    }
}
