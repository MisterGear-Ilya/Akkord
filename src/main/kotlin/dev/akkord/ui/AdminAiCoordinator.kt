package dev.akkord.ui

import dev.akkord.audio.AiRuntime
import dev.akkord.audio.LocalAiMoodAnalyzer
import dev.akkord.audio.OpenCodeCliClient
import dev.akkord.core.Chapter
import dev.akkord.core.ChapterPayload
import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import dev.akkord.core.MangaFormat
import dev.akkord.data.AiBackend
import dev.akkord.data.Media
import dev.akkord.data.Repository
import dev.akkord.data.sources.Source
import dev.akkord.data.sources.SourceUnavailable
import dev.akkord.data.sources.Sources
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/** Объём тестового прогона в AI-лаборатории. */
internal enum class AdminTestScope(val label: String, val limit: Int?) {
    FIRST("1 глава", 1),
    FIRST_3("3 главы", 3),
    FIRST_5("5 глав", 5),
    ALL("Все главы", null),
}

internal data class AdminLogLine(
    val level: Int = 0,
    val text: String,
)

internal data class AdminBookResult(
    val title: String,
    val text: String,
    val chaptersTested: Int,
    val chaptersWithText: Int,
    val pages: Int,
    val recognizedPages: Int,
    val failedChapters: Int,
    val characters: Int,
    val elapsedMs: Long,
    val engine: String,
    val savedPath: String? = null,
    val addedToLibrary: Boolean = false,
    val createdManga: Manga? = null,
)

internal data class AdminAiState(
    val selectedMangaId: String? = null,
    val scope: AdminTestScope = AdminTestScope.FIRST,
    val busy: Boolean = false,
    val progressDone: Int = 0,
    val progressTotal: Int = 0,
    val stage: String = "",
    val logs: List<AdminLogLine> = emptyList(),
    val error: String? = null,
    val result: AdminBookResult? = null,
)

/**
 * AI-лаборатория для администратора: берёт мангу/манхву, распознаёт страницы
 * через текущий ИИ-бэкенд и собирает из них полноценную текстовую книгу.
 *
 * Это отдельный сценарий, который не зависит от открытой читалки. Он умеет
 * брать главы из офлайн-кэша или загружать заново, ведёт журнал и позволяет
 * сохранить результат как .txt или добавить готовую книгу в локальную библиотеку.
 */
internal class AdminAiCoordinator(
    private val repo: Repository,
    private val scope: CoroutineScope,
    private val notify: (String) -> Unit,
) {
    val state = MutableStateFlow(AdminAiState())

    private var job: Job? = null

    fun select(mangaId: String) {
        if (state.value.busy) return
        state.value = state.value.copy(
            selectedMangaId = mangaId,
            error = null,
            result = null,
            logs = emptyList(),
            progressDone = 0,
            progressTotal = 0,
            stage = "",
        )
    }

    fun setScope(scope: AdminTestScope) {
        if (state.value.busy) return
        state.value = state.value.copy(scope = scope)
    }

    fun clear() {
        if (state.value.busy) return
        state.value = state.value.copy(
            logs = emptyList(),
            error = null,
            result = null,
            progressDone = 0,
            progressTotal = 0,
            stage = "",
        )
    }

    fun cancel() {
        job?.cancel()
        job = null
        if (state.value.busy) {
            state.value = state.value.copy(busy = false, stage = "Остановлено")
            addLog("Тест остановлен администратором", 1)
        }
    }

    fun startTest() {
        if (state.value.busy) return
        val current = state.value
        val manga = current.selectedMangaId?.let(repo::manga) ?: run {
            state.value = current.copy(error = "Сначала выбери мангу или манхву из библиотеки")
            return
        }
        val chapters = repo.chaptersOf(manga.id)
        if (chapters.isEmpty()) {
            state.value = current.copy(
                error = "У произведения «${manga.title}» нет глав. Открой карточку и обнови главы.",
            )
            return
        }
        val limit = current.scope.limit
        val selected = if (limit == null) chapters else chapters.take(limit.coerceAtLeast(1))
        if (selected.isEmpty()) {
            state.value = current.copy(error = "Нет глав для теста")
            return
        }
        state.value = current.copy(
            busy = true,
            progressDone = 0,
            progressTotal = 0,
            stage = "Подготовка…",
            logs = emptyList(),
            error = null,
            result = null,
        )
        addLog("Старт AI-лаборатории: «${manga.title}» · глав: ${selected.size}")
        addLog("Бэкенд: ${engineLabel()}")
        if (current.scope == AdminTestScope.ALL && chapters.size > MAX_CHAPTERS_FOR_TEST) {
            addLog("Для одного теста взяты первые $MAX_CHAPTERS_FOR_TEST глав из ${chapters.size}", 1)
        }
        job = scope.launch {
            val started = System.currentTimeMillis()
            var totalPages = 0
            var donePages = 0
            var recognizedPages = 0
            var chaptersWithText = 0
            var failedChapters = 0
            // Первая строка — заголовок книги: TextSplitter распознаёт его как
            // отдельную часть и корректно выделяет главы даже в книге из одной главы.
            val book = StringBuilder("Книга «${manga.title}»\n\n")
            try {
                selected.forEachIndexed { index, chapter ->
                    if (!isActive) return@launch
                    val chapterLabel = "Глава ${index + 1}/${selected.size}: ${chapter.name}"
                    state.value = state.value.copy(stage = chapterLabel)
                    addLog("$chapterLabel — загружаю страницы…")
                    val payload = withContext(Dispatchers.IO) {
                        runCatching { loadPages(manga, chapter) }
                    }
                    val pagesPayload = payload.getOrNull()
                    if (pagesPayload == null || pagesPayload.images.isEmpty()) {
                        failedChapters += 1
                        val reason = payload.exceptionOrNull()?.message ?: "в главе нет страниц"
                        addLog("  Не удалось открыть главу: $reason", 2)
                        return@forEachIndexed
                    }
                    val pageCount = pagesPayload.images.size
                    val baseDone = donePages
                    totalPages += pageCount
                    state.value = state.value.copy(
                        progressDone = baseDone,
                        progressTotal = totalPages,
                    )
                    addLog("  Страниц: $pageCount · распознаю через ИИ…")
                    val pages = withContext(Dispatchers.IO) {
                        LocalAiMoodAnalyzer.transcribeImages(
                            refs = pagesPayload.images,
                            endpoint = repo.settings.aiEndpoint,
                            model = repo.settings.aiModel,
                            context = "${manga.title} · ${chapter.name}",
                            onProgress = { chapterDone, _ ->
                                state.value = state.value.copy(
                                    progressDone = baseDone + chapterDone.coerceIn(0, pageCount),
                                    progressTotal = totalPages,
                                )
                            },
                        )
                    }
                    donePages = baseDone + pageCount
                    state.value = state.value.copy(progressDone = donePages, progressTotal = totalPages)
                    if (pages == null) {
                        failedChapters += 1
                        addLog(
                            "  ИИ не распознал главу: ${LocalAiMoodAnalyzer.lastError ?: "нет ответа модели"}",
                            2,
                        )
                        return@forEachIndexed
                    }
                    val recognized = pages.filter { it.text.isNotBlank() }
                    recognizedPages += recognized.size
                    if (recognized.isEmpty()) {
                        addLog("  На страницах не найдено текста", 1)
                        return@forEachIndexed
                    }
                    val body = recognized.joinToString("\n\n") { it.text.trim() }
                    if (chaptersWithText > 0) book.append("\n\n")
                    book.append(chapterHeading(chapter, index)).append("\n\n").append(body)
                    chaptersWithText += 1
                    addLog("  Распознано страниц: ${recognized.size}/$pageCount · символов: ${body.length}")
                }
                if (!isActive) return@launch
                val text = book.toString().trim()
                val elapsed = System.currentTimeMillis() - started
                if (text.isBlank()) {
                    addLog("Тест завершён без текста", 2)
                    state.value = state.value.copy(
                        busy = false,
                        stage = "Нет текста",
                        error = LocalAiMoodAnalyzer.lastError
                            ?: "ИИ не нашёл читаемый текст. Проверь модель, изображения и журнал Ollama/OpenCode.",
                    )
                    return@launch
                }
                val result = AdminBookResult(
                    title = manga.title,
                    text = text,
                    chaptersTested = selected.size,
                    chaptersWithText = chaptersWithText,
                    pages = totalPages,
                    recognizedPages = recognizedPages,
                    failedChapters = failedChapters,
                    characters = text.length,
                    elapsedMs = elapsed,
                    engine = engineLabel(),
                    savedPath = null,
                )
                addLog(
                    "Готово: глав с текстом $chaptersWithText/${selected.size} · " +
                        "страниц $recognizedPages/$totalPages · ${elapsed / 1000.0} с",
                )
                state.value = state.value.copy(
                    busy = false,
                    stage = "Готово",
                    result = result,
                    error = if (failedChapters > 0) "Не удалось обработать глав: $failedChapters" else null,
                )
                notify("AI-тест завершён: «${manga.title}» · ${text.length} символов")
            } catch (c: CancellationException) {
                state.value = state.value.copy(busy = false, stage = "Остановлено")
                addLog("Тест остановлен", 1)
                throw c
            } catch (t: Throwable) {
                state.value = state.value.copy(
                    busy = false,
                    stage = "Ошибка",
                    error = t.message ?: t::class.simpleName ?: "Неизвестная ошибка",
                )
                addLog("Ошибка выполнения: ${t.message ?: t::class.simpleName}", 2)
            }
        }
    }

    fun saveTxt() {
        val result = state.value.result ?: return
        runCatching {
            val dir = Media.root.resolve("exports")
            Files.createDirectories(dir)
            val file = dir.resolve("${safeName(result.title)}-AI-book.txt")
            Files.writeString(file, result.text, Charsets.UTF_8)
            state.value = state.value.copy(
                result = state.value.result?.copy(savedPath = file.toString()),
                error = null,
            )
            addLog("Текст сохранён: $file")
            notify("Текстовая книга сохранена: ${file.fileName}")
        }.onFailure { error ->
            state.value = state.value.copy(error = "Не удалось сохранить .txt: ${error.message}")
        }
    }

    fun saveToLibrary() {
        val result = state.value.result ?: return
        if (state.value.busy) return
        state.value = state.value.copy(stage = "Собираю книгу…", error = null)
        scope.launch {
            val prepared = withContext(Dispatchers.IO) {
                runCatching {
                    val root = Sources.local.ensureRoot()
                    val folderName = safeName("${result.title} (ИИ-книга)").take(70)
                    val folder = root.resolve(folderName)
                    Files.createDirectories(folder)
                    val file = folder.resolve("${safeName(result.title)} — ИИ-книга.txt")
                    Files.writeString(file, result.text, Charsets.UTF_8)
                    val local = Manga(
                        id = "local:" + Media.sha1(folder.toAbsolutePath().normalize().toString()),
                        sourceId = Sources.local.id,
                        url = folder.toAbsolutePath().normalize().toString(),
                        title = folderName,
                        author = "Akkord AI",
                        description = "Текстовая книга, полученная из манхвы через AI OCR: " +
                            "${result.chaptersWithText} глав, ${result.recognizedPages} страниц.",
                        kind = ContentKind.BOOK,
                        format = MangaFormat.BOOK,
                        addedAt = System.currentTimeMillis(),
                    )
                    val chapters = Sources.local.chapters(local)
                    Triple(local, file, chapters)
                }
            }
            prepared.onSuccess { (local, file, chapters) ->
                repo.addManga(local, chapters)
                state.value = state.value.copy(
                    stage = "Книга в библиотеке",
                    result = state.value.result?.copy(
                        savedPath = file.toString(),
                        addedToLibrary = true,
                        createdManga = local,
                    ),
                )
                addLog("Книга добавлена в библиотеку: «${local.title}» · глав: ${chapters.size}")
                notify("Книга создана в библиотеке: ${local.title}")
            }.onFailure { error ->
                state.value = state.value.copy(
                    stage = "Ошибка",
                    error = "Не удалось создать книгу: ${error.message ?: error::class.simpleName}",
                )
                addLog("Не удалось создать книгу: ${error.message}", 2)
            }
        }
    }

    fun close() {
        job?.cancel()
        job = null
    }

    private suspend fun loadPages(manga: Manga, chapter: Chapter): ChapterPayload {
        repo.offlinePayload(chapter.id)
            ?.takeIf { it.images.isNotEmpty() }
            ?.let { return it }
        val sourceId = chapter.sourceId ?: manga.sourceId
        val source = sourceById(sourceId)
            ?: throw SourceUnavailable("Источник «$sourceId» не подключён")
        return source.load(chapter)
    }

    private fun sourceById(id: String): Source? = Sources.byId(
        id,
        repo.settings.customSources,
        repo.settings.suwayomiUrl,
        repo.settings.suwayomiSources,
        repo.settings.senkuroBearerToken,
    )

    private fun engineLabel(): String = when (AiRuntime.backend) {
        AiBackend.OLLAMA -> "Ollama · ${repo.settings.aiModel.ifBlank { "модель авто" }}"
        AiBackend.OPENCODE_CLI -> "OpenCode CLI · ${LocalAiMoodAnalyzer.lastUsedModel ?: OpenCodeCliClient.lastUsedModel ?: "opencode-cli"}"
        AiBackend.OPENCODE -> "OpenCode HTTP · ${repo.settings.opencodeModel.ifBlank { "opencode" }}"
    }

    private fun chapterHeading(chapter: Chapter, index: Int): String {
        val clean = chapter.name.replace(Regex("\\s+"), " ").trim().take(84)
        val lower = clean.lowercase()
        return if (clean.isBlank()) {
            "Глава ${index + 1}"
        } else if (lower.startsWith("глава") || lower.startsWith("chapter") || lower.startsWith("том")) {
            clean
        } else {
            "Глава ${index + 1}. $clean".take(84)
        }
    }

    private fun addLog(text: String, level: Int = 0) {
        state.value = state.value.copy(
            logs = (state.value.logs + AdminLogLine(level, text)).takeLast(MAX_LOG_LINES),
        )
    }

    private fun safeName(raw: String): String = raw
        .replace(Regex("[\\\\/:*?\"<>|]+"), "_")
        .replace(Regex("\\s+"), " ")
        .trim()
        .take(90)
        .ifBlank { "akkord-book" }

    private companion object {
        const val MAX_CHAPTERS_FOR_TEST = 25
        const val MAX_LOG_LINES = 240
    }
}
