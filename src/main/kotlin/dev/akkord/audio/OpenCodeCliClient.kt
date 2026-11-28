package dev.akkord.audio

import dev.akkord.core.ChapterPayload
import dev.akkord.core.ContentKind
import dev.akkord.data.Media
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/**
 * Прямая интеграция с локальным OpenCode CLI.
 *
 * Никакого API-ключа: Akkord находит установленный `opencode-cli.exe`,
 * запускает его с промптом и читает JSON-события. Если CLI не найден,
 * приложение автоматически остаётся на Ollama.
 */
object OpenCodeCliClient {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private const val TIMEOUT_SECONDS = 180L

    @Volatile
    var lastError: String? = null
        private set

    @Volatile
    var lastUsedModel: String? = null
        private set

    fun detect(configured: String = ""): String? {
        if (configured.isNotBlank()) {
            val file = File(configured)
            if (file.isFile) return file.absolutePath
        }
        System.getenv("OPENCODE_CLI")?.let { value ->
            if (File(value).isFile) return value
        }
        val candidates = ArrayList<File>()
        val appData = System.getenv("APPDATA")
        if (appData != null) {
            val cliRoot = File(appData, "ai.opencode.desktop/cli")
            if (cliRoot.isDirectory) {
                cliRoot.walkTopDown().maxDepth(4).forEach { file ->
                    if (file.isFile && file.name.equals("opencode-cli.exe", ignoreCase = true)) candidates += file
                }
            }
        }
        val localAppData = System.getenv("LOCALAPPDATA")
        if (localAppData != null) {
            listOf("Programs/@opencode-aidesktop", "Programs/opencode").forEach { relative ->
                val root = File(localAppData, relative)
                if (root.isDirectory) {
                    root.walkTopDown().maxDepth(4).forEach { file ->
                        if (file.isFile && file.name.equals("opencode-cli.exe", ignoreCase = true)) candidates += file
                    }
                }
            }
        }
        listOf("opencode-cli.exe", "opencode.exe").forEach { name ->
            System.getenv("PATH").orEmpty().split(File.pathSeparator).forEach { dir ->
                val file = File(dir, name)
                if (file.isFile) candidates += file
            }
        }
        return candidates.maxByOrNull { it.lastModified() }?.absolutePath
    }

    fun isAvailable(configured: String = ""): Boolean = detect(configured) != null

    suspend fun completeTextDetailed(
        prompt: String,
        system: String = "",
        model: String = "",
        maxChars: Int = 4000,
        files: List<File> = emptyList(),
    ): LocalAiMoodAnalyzer.CompletionResult? = withContext(Dispatchers.IO) {
        lastError = null
        lastUsedModel = null
        val cli = detect(AiRuntime.openCodeCliPath)
        if (cli == null) {
            lastError = "OpenCode CLI не найден. Установи OpenCode для Windows."
            return@withContext null
        }
        if (prompt.isBlank()) return@withContext null
        runCatching {
            val fullPrompt = buildString {
                if (system.isNotBlank()) append(system).append("\n\n")
                append(prompt)
                append("\n\nОтвечай обычным текстом. Не используй инструменты и не меняй файлы.")
            }.take(48_000)
            val args = mutableListOf(cli, "run", "--format", "json", "--auto", "--title", "Akkord AI")
            files.forEach { file -> args += listOf("--file", file.absolutePath) }
            args += fullPrompt
            val process = ProcessBuilder(args)
                .directory(File(System.getProperty("user.dir")))
                .redirectErrorStream(true)
                .start()
            runCatching { process.outputStream.close() }
            val output = StringBuilder()
            val readThread = Thread {
                runCatching {
                    process.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { line ->
                            synchronized(output) { output.appendLine(line) }
                        }
                    }
                }
            }
            readThread.isDaemon = true
            readThread.start()
            val finished = process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                error("OpenCode CLI не ответил за $TIMEOUT_SECONDS секунд")
            }
            readThread.join(2_000)
            val text = parseOutput(output.toString()).take(maxChars).trim()
            if (text.isBlank()) error("OpenCode CLI вернул пустой ответ")
            lastUsedModel = "opencode-cli"
            LocalAiMoodAnalyzer.CompletionResult(text, "opencode-cli")
        }.getOrElse { error ->
            lastError = error.message?.take(240) ?: error::class.simpleName.orEmpty()
            null
        }
    }

    suspend fun transcribeImages(
        refs: List<String>,
        context: String = "",
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): List<LocalAiMoodAnalyzer.PageText>? = withContext(Dispatchers.IO) {
        lastError = null
        lastUsedModel = null
        if (refs.isEmpty()) return@withContext null
        val pages = ArrayList<LocalAiMoodAnalyzer.PageText>(refs.size)
        var failed = 0
        refs.forEachIndexed { index, ref ->
            onProgress(index, refs.size)
            val text = runCatching {
                val prepared = MangaImageValidator.prepare(Media.resolve(ref), index + 1)
                val temp = Files.createTempFile("akkord-ocr-", ".jpg")
                try {
                    Files.write(temp, prepared.jpegBytes)
                    completeTextDetailed(
                        prompt = "Распознай весь читаемый текст на этой странице манги/манхвы. " +
                            "Сохраняй порядок чтения. Не описывай рисунок. Если текста нет — ответь [NO_TEXT]. " +
                            "Контекст: ${context.take(400)}",
                        system = "Ты OCR для манги. Только распознанный текст.",
                        files = listOf(temp.toFile()),
                        maxChars = 4000,
                    )?.text?.replace("[NO_TEXT]", "")?.trim().orEmpty()
                } finally {
                    runCatching { Files.deleteIfExists(temp) }
                }
            }.getOrElse {
                failed++
                ""
            }
            pages += LocalAiMoodAnalyzer.PageText(index + 1, text)
        }
        onProgress(refs.size, refs.size)
        if (failed == refs.size) {
            lastError = "OpenCode CLI не смог распознать ни одну страницу"
            null
        } else {
            pages
        }
    }

    suspend fun analyzeScore(
        chapterId: String,
        payload: ChapterPayload,
        chapterName: String,
        hint: String,
    ): ChapterScore? = withContext(Dispatchers.IO) {
        if (payload.kind == ContentKind.MANGA || payload.blocks.isEmpty()) return@withContext null
        val text = payload.blocks.mapIndexed { index, block -> "$index: ${block.text.take(700)}" }
            .joinToString("\n").take(24_000)
        val prompt = """
            Ты музыкальный композитор. Разметь главу на фрагменты.
            Верни строго JSON:
            {"engine":"opencode-cli","masterGain":0.8,"analysis":"кратко","segments":[{"fromBlock":0,"toBlock":3,"mood":"CALM","gain":0.6}]}
            mood: CALM, DAWN, MYSTERY, TENSION, CHASE, SORROW.
            Фрагменты должны покрывать блоки 0..${payload.blocks.lastIndex} без дыр.
            Глава: $chapterName. Контекст: ${hint.take(800)}
            Блоки:
            $text
        """.trimIndent()
        val response = completeTextDetailed(
            prompt = prompt,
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
                ScoreServerClient.ScoreSegment(
                    fromBlock = from,
                    toBlock = to,
                    mood = obj["mood"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    gain = obj["gain"]?.jsonPrimitive?.contentOrNull?.toFloatOrNull(),
                )
            }.orEmpty()
            if (segments.isEmpty()) return@withContext null
            ScoreServerClient.toChapterScore(
                chapterId,
                payload,
                ScoreServerClient.ScoreResponse(
                    engine = "opencode-cli",
                    masterGain = 0.8f,
                    analysis = "OpenCode CLI: партитура по тексту главы.",
                    segments = segments,
                ),
            ).copy(analysisEngine = "opencode-ai:opencode-cli")
        }.getOrElse { error ->
            lastError = error.message?.take(240) ?: "Ошибка партитуры OpenCode"
            null
        }
    }

    private fun parseOutput(raw: String): String {
        val parts = ArrayList<String>()
        raw.lineSequence().forEach { line ->
            val clean = line.trim()
            if (!clean.startsWith("{")) return@forEach
            runCatching {
                val obj = json.parseToJsonElement(clean).jsonObject
                if (obj["type"]?.jsonPrimitive?.contentOrNull == "text") {
                    obj["part"]?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull
                        ?.takeIf { it.isNotBlank() }
                        ?.let(parts::add)
                }
            }
        }
        if (parts.isNotEmpty()) return parts.joinToString("\n")
        return raw.lineSequence()
            .filterNot { it.startsWith("{") }
            .joinToString("\n")
    }

    private fun extractJson(raw: String): String {
        val withoutFence = raw.replace("```json", "```").replace("```", "")
        val start = withoutFence.indexOf('{')
        val end = withoutFence.lastIndexOf('}')
        return if (start >= 0 && end > start) withoutFence.substring(start, end + 1) else withoutFence
    }
}
