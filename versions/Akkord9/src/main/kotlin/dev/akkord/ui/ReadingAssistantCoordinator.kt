package dev.akkord.ui

import dev.akkord.audio.LocalAiMoodAnalyzer
import dev.akkord.core.Chapter
import dev.akkord.data.ReadingAssistant
import dev.akkord.data.ReadingIntelligence
import dev.akkord.data.Repository
import dev.akkord.data.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class ReadingAssistantCoordinator(
    private val repo: Repository,
    private val scope: CoroutineScope,
    private val reader: MutableStateFlow<ReaderState?>,
) {
    val assistant = MutableStateFlow<ReadingAssistant?>(null)
    val busy = MutableStateFlow(false)
    val status = MutableStateFlow<String?>(null)
    private var assistantJob: Job? = null
    private var analysisRequestId = 0L

    fun reset() {
        analysisRequestId++
        assistantJob?.cancel()
        assistantJob = null
        busy.value = false
        assistant.value = null
        status.value = null
    }

    fun close() = reset()

    private fun friendly(t: Throwable): String =
        t.message?.takeIf { it.isNotBlank() } ?: t::class.simpleName ?: "Неизвестная ошибка"


    /** Открывает «Помощника» и сразу считает локальный разбор. */
    fun openAssistant() {
        assistant.value = null
        status.value = null
        analyzeReading()
    }

    fun closeAssistant() = reset()

    /**
     * Читает только разрешённые главы. При [Settings.spoilerProtection] это
     * главы до текущей включительно — будущее не попадает ни в эвристику, ни
     * в запрос к локальной модели.
     */
    fun analyzeReading() {
        val state = reader.value ?: return
        assistantJob?.cancel()
        val requestId = ++analysisRequestId
        busy.value = true
        status.value = null
        assistantJob = scope.launch {
            try {
                val allChapters = repo.chaptersOf(state.manga.id).ifEmpty { state.chapters }
                val local = withContext(Dispatchers.Default) {
                    ReadingIntelligence.analyze(
                        manga = state.manga,
                        chapters = allChapters,
                        current = state.chapter,
                        payload = state.payload,
                        spoilerProtection = repo.settings.spoilerProtection,
                    )
                }
                if (requestId != analysisRequestId || reader.value?.chapter?.id != state.chapter.id) return@launch
                assistant.value = local
                // Краткое содержание сохраняем только если был реальный текст:
                // для манги без OCR это была бы просто подпись главы.
                if (state.payload.blocks.any { it.text.isNotBlank() }) {
                    repo.setChapterSummary(state.chapter.id, local.summary)
                }
                if (repo.settings.aiEnabled) {
                    val enhanced = try {
                        requestAiSummary(state, allChapters, local)
                    } catch (t: Throwable) {
                        if (t is kotlinx.coroutines.CancellationException) throw t
                        null
                    }
                    if (requestId != analysisRequestId || reader.value?.chapter?.id != state.chapter.id) return@launch
                    if (enhanced != null && enhanced.isNotBlank()) {
                        assistant.value = local.copy(summary = enhanced)
                        status.value = "Краткое содержание уточнено локальной моделью"
                        if (state.payload.blocks.any { it.text.isNotBlank() }) {
                            repo.setChapterSummary(state.chapter.id, enhanced)
                        }
                    } else {
                        status.value = LocalAiMoodAnalyzer.lastError
                            ?: "Использован локальный анализ без модели"
                    }
                } else {
                    status.value = "Локальный анализ без ИИ"
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                status.value = friendly(t)
            } finally {
                if (requestId == analysisRequestId) busy.value = false
            }
        }
    }

    private suspend fun requestAiSummary(
        state: ReaderState,
        allChapters: List<Chapter>,
        local: ReadingAssistant,
    ): String? {
        val visible = ReadingIntelligence.visibleChapters(
            allChapters,
            state.chapter,
            repo.settings.spoilerProtection,
        )
        // В запрос попадают только разрешённые главы. Никаких названий будущих
        // глав: даже они могут быть спойлером.
        val context = buildString {
            appendLine("Произведение: ${state.manga.title}")
            state.manga.description?.takeIf { it.isNotBlank() }?.let {
                appendLine("Описание: ${it.take(600)}")
            }
            appendLine("Текущая глава: ${local.chapterLabel}")
            appendLine("Доступные главы (только до текущей):")
            visible.forEach { chapter ->
                val summary = chapter.summary?.takeIf { it.isNotBlank() }
                append("- ${chapter.name}")
                if (chapter.id == state.chapter.id) append(" (текущая)")
                if (summary != null) append(": ${summary.take(400)}")
                appendLine()
            }
            val text = state.payload.blocks
                .filter { it.text.isNotBlank() }
                .joinToString("\n") { it.text }
            if (text.isNotBlank()) {
                appendLine("Текст текущей главы:")
                appendLine(text.take(6000))
            }
        }
        val prompt = """
            Составь краткое содержание текущей главы на русском языке, 3–6 предложений.
            Опирайся только на текст и краткие содержания из блока «Доступные главы».
            Не упоминай события, которых там нет. Не добавляй заголовок «Краткое содержание».
            Если текста главы нет (это манга), честно скажи, что доступно только название
            и ранее известные события, и кратко перескажи их.

            $context
        """.trimIndent()
        return withContext(Dispatchers.IO) {
            LocalAiMoodAnalyzer.completeText(
                prompt = prompt,
                endpoint = repo.settings.aiEndpoint,
                model = repo.settings.aiModel,
            )
        }
    }


}
