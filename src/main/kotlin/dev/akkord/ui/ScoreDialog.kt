package dev.akkord.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.akkord.audio.ChapterScore
import dev.akkord.audio.Mood
import dev.akkord.audio.ScoreComposer
import dev.akkord.audio.Segment


private data class ScoreAnalysisInfo(
    val tag: String,
    val title: String,
    val subtitle: String,
)

private fun scoreAnalysisInfo(engine: String): ScoreAnalysisInfo = when {
    engine.startsWith("opencode-ai:") -> ScoreAnalysisInfo(
        tag = "OPENCODE",
        title = "OpenCode AI · партитура",
        subtitle = "Модель: ${engine.removePrefix("opencode-ai:")}. Ответ через OpenAI-совместимый endpoint.",
    )
    engine.startsWith("akkord-presenter") -> ScoreAnalysisInfo(
        tag = "AKKORD",
        title = "Akkord · презентационная партитура",
        subtitle = "Кинематографичная дуга собрана мгновенно по названию, жанрам и описанию. Без Ollama и сети.",
    )
    engine.startsWith("server:") -> ScoreAnalysisInfo(
        tag = "SERVER",
        title = "Серверная партитура",
        subtitle = "Структуру прислал сервер: ${engine.removePrefix("server:").ifBlank { "akkord-score" }}. Синтез и воспроизведение — локально.",
    )
    engine.startsWith("ollama-v2:") || engine.startsWith("ollama-v3:") || engine.startsWith("ollama-v4:") || engine.startsWith("ollama-v5:") -> {
        val versionPrefix = when {
            engine.startsWith("ollama-v5:") -> "ollama-v5:"
            engine.startsWith("ollama-v4:") -> "ollama-v4:"
            engine.startsWith("ollama-v3:") -> "ollama-v3:"
            else -> "ollama-v2:"
        }
        val vision = engine.endsWith(":vision")
        val model = engine.removePrefix(versionPrefix).removeSuffix(":vision")
        ScoreAnalysisInfo(
            tag = "OLLAMA",
            title = "Локальная нейросеть",
            subtitle = "Модель: $model · ${if (vision) "анализ изображений" else "анализ текста"}",
        )
    }
    engine.contains("vision-unavailable") || engine.contains("heuristic:vision-") -> ScoreAnalysisInfo(
        tag = "RULES",
        title = "Vision-анализ не завершён",
        subtitle = "Vision не завершился: использован локальный алгоритм LA по названию и описанию. Диагностика страниц доступна ниже.",
    )
    engine.contains("ollama-unavailable") -> ScoreAnalysisInfo(
        tag = "RULES",
        title = "Алгоритм правил · без нейросети",
        subtitle = "Ollama не ответила. Использованы словари и признаки текста.",
    )
    engine.startsWith("rules-v1:metadata") -> ScoreAnalysisInfo(
        tag = "RULES",
        title = "Эвристика по метаданным",
        subtitle = "Настроение оценено по названию и описанию произведения. Изображения не анализировались.",
    )
    engine.startsWith("rules-v1:text") || engine == "heuristic" || engine.startsWith("rules-v1") -> ScoreAnalysisInfo(
        tag = "RULES",
        title = "Эвристический анализ текста",
        subtitle = "Правила и словари ключевых слов. Это алгоритм, а не нейросеть.",
    )
    engine.startsWith("random-v1") -> ScoreAnalysisInfo(
        tag = "RANDOM",
        title = "Случайная партитура",
        subtitle = "Музыкальные фрагменты распределены без анализа текста или изображений.",
    )
    else -> ScoreAnalysisInfo(
        tag = "LEGACY",
        title = "Метод старой версии",
        subtitle = "Для этой партитуры нет полной информации об использованном анализаторе.",
    )
}

/**
 * Редактор партитуры главы.
 *
 * Глава уже порезана на фрагменты автоматически; здесь можно поменять
 * настроение и громкость, разделить фрагмент или убрать. Границы всегда
 * пересобираются [ScoreComposer] так, чтобы не было дыр.
 */
@Composable
fun ScoreDialog(
    initial: ChapterScore,
    blocks: Int,
    aiSupported: Boolean = true,
    aiDisabledLabel: String = "Включи нейросеть в настройках",
    serverAvailable: Boolean = false,
    onPresentation: (() -> Unit)? = null,
    onSave: (ChapterScore) -> Unit,
    onClose: () -> Unit,
    onPreview: (Mood) -> Unit,
    onStopPreview: () -> Unit,
    onReanalyze: () -> Unit,
    onSpotify: (String?) -> Unit,
) {
    var draft by remember(initial) { mutableStateOf(initial) }
    var showImageDiagnostics by remember(initial) { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = Surface1,
        modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth(0.9f).heightIn(max = 700.dp),
    ) {
        Column(Modifier.padding(22.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Партитура главы", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        "${draft.segments.size} " +
                            pluralRu(draft.segments.size, "фрагмент", "фрагмента", "фрагментов") +
                            " · $blocks " + pluralRu(blocks, "позиция", "позиции", "позиций"),
                        color = TextDim,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    val method = scoreAnalysisInfo(draft.analysisEngine)
                    val methodTint = when (method.tag) {
                        "OLLAMA" -> Accent
                        "OPENCODE" -> Accent
                        "AKKORD" -> Accent
                        "SERVER" -> Accent2
                        "RULES" -> Amber
                        else -> TextDim
                    }
                    Surface(
                        color = Surface2,
                        shape = RoundedCornerShape(9.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Border),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(9.dp),
                        ) {
                            Pill(method.tag, color = methodTint)
                            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(method.title, style = MaterialTheme.typography.labelMedium)
                                Text(method.subtitle, color = TextDim, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
                TextButton(onClick = onStopPreview) { Text("Стоп") }
            }

            Spacer(Modifier.height(6.dp))
            Text(
                "Музыка меняется при входе в новый фрагмент: абзац для книг, страница для манги. " +
                    "«♪» прослушивает настроение.",
                color = TextDim,
                style = MaterialTheme.typography.labelSmall,
            )
            draft.analysis?.let { analysis ->
                val diagnosticsMarker = "Изображения проверены:"
                val hasImageDiagnostics = analysis.contains(diagnosticsMarker)
                val summary = if (hasImageDiagnostics) analysis.substringBefore(diagnosticsMarker).trim() else analysis
                Spacer(Modifier.height(6.dp))
                if (summary.isNotBlank()) {
                    Text(
                        summary,
                        color = TextDim,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (hasImageDiagnostics) {
                    TextButton(onClick = { showImageDiagnostics = !showImageDiagnostics }) {
                        Text(if (showImageDiagnostics) "Скрыть проверку страниц" else "Проверка изображений · показать")
                    }
                    if (showImageDiagnostics) {
                        val details = analysis.substringAfter(diagnosticsMarker).trim()
                        Surface(
                            color = Surface2,
                            shape = RoundedCornerShape(8.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, Border),
                        ) {
                            Column(Modifier.fillMaxWidth().padding(10.dp)) {
                                Text("Результат проверки", style = MaterialTheme.typography.labelMedium)
                                Text(
                                    "$diagnosticsMarker $details",
                                    color = TextDim,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = Surface3)
            Spacer(Modifier.height(6.dp))

            Column(
                Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
            ) {
                draft.segments.forEachIndexed { index, segment ->
                    SegmentRow(
                        segment = segment,
                        total = draft.segments.size,
                        blocks = blocks,
                        onMood = { mood ->
                            draft = ScoreComposer.update(draft, index, segment.fromBlock, mood, segment.gain, blocks)
                        },
                        onGain = { gain ->
                            draft = ScoreComposer.update(draft, index, segment.fromBlock, segment.mood, gain, blocks)
                        },
                        onSplit = { draft = ScoreComposer.split(draft, index, blocks) },
                        onRemove = { draft = ScoreComposer.remove(draft, index, blocks) },
                        onPreview = { onPreview(segment.mood) },
                    )
                    HorizontalDivider(color = Surface2)
                }
            }

            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = onReanalyze, enabled = aiSupported) {
                    Text(
                        when {
                            !aiSupported -> aiDisabledLabel
                            serverAvailable -> "Запросить партитуру с сервера"
                            else -> "Повторить анализ нейросетью"
                        },
                    )
                }
                if (onPresentation != null) {
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = onPresentation) {
                        Text("Akkord · мгновенно", color = Accent)
                    }
                }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(
                    onClick = { draft = ScoreComposer.regenerate(draft, blocks) },
                ) { Text("Случайная партитура") }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(
                    onClick = {
                        val longest = draft.segments.maxByOrNull { it.toBlock - it.fromBlock }
                        if (longest != null) onPreview(longest.mood)
                    },
                ) { Text("Прослушать") }
                OutlinedButton(
                    onClick = {
                        val longest = draft.segments.maxByOrNull { it.toBlock - it.fromBlock }
                        onSpotify(longest?.mood?.title)
                    },
                ) { Text("Spotify ↗") }
            }

            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onClose) { Text("Отмена") }
                Spacer(Modifier.width(8.dp))
                Button(onClick = { onSave(draft) }) { Text("Сохранить") }
            }
        }
    }
}

@Composable
private fun SegmentRow(
    segment: Segment,
    total: Int,
    blocks: Int,
    onMood: (Mood) -> Unit,
    onGain: (Float) -> Unit,
    onSplit: () -> Unit,
    onRemove: () -> Unit,
    onPreview: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    var gain by remember(segment.gain) { mutableStateOf(segment.gain) }

    Row(
        Modifier.fillMaxWidth().padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "${segment.fromBlock + 1}–${segment.toBlock + 1}",
            color = TextDim,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.width(64.dp),
        )

        Box {
            OutlinedButton(onClick = { menu = true }, modifier = Modifier.width(150.dp)) {
                Text(
                    segment.mood.title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                Mood.entries.forEach { mood ->
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(mood.title)
                                Text(mood.hint, color = TextDim, style = MaterialTheme.typography.labelSmall)
                            }
                        },
                        onClick = {
                            menu = false
                            onMood(mood)
                        },
                    )
                }
            }
        }

        Spacer(Modifier.width(10.dp))
        Slider(
            value = gain,
            onValueChange = { gain = it },
            onValueChangeFinished = { onGain(gain) },
            modifier = Modifier.width(110.dp),
        )
        Text(
            "${(gain * 100).toInt()}%",
            color = TextDim,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.width(42.dp),
        )

        TextButton(onClick = onPreview) { Text("♪") }
        TextButton(onClick = onSplit, enabled = segment.toBlock > segment.fromBlock) { Text("÷") }
        TextButton(onClick = onRemove, enabled = total > 1) { Text("✕") }
    }
}
