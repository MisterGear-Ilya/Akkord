package dev.akkord.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import dev.akkord.data.ReadingAssistant

/**
 * Помощник в виде героя книги.
 *
 * Верхний блок — мини-портрет и «память»: сколько глав прочитано, сколько раз
 * герой упомянут, где он появлялся. Дальше — сводка, прошлые события,
 * персонажи и вопрос по прочитанному.
 */
@Composable
fun AssistantHeroDialog(
    vm: AppViewModel,
    mangaTitle: String,
    onClose: () -> Unit,
) {
    val assistant by vm.assistant.collectAsState()
    val busy by vm.assistantBusy.collectAsState()
    val status by vm.assistantStatus.collectAsState()
    val answer by vm.assistantAnswer.collectAsState()
    val questionBusy by vm.assistantQuestionBusy.collectAsState()
    val appState by vm.repo.state.collectAsState()
    val aiModels by vm.aiModels.collectAsState()
    var question by remember { mutableStateOf("") }
    var showAiChoice by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()

    val knownHero = assistant?.knownCharacters?.firstOrNull { it.name.isNotBlank() }
    val mentionedHero = assistant?.characters?.firstOrNull()
    val heroName = knownHero?.name?.takeIf { it.isNotBlank() }
        ?: mentionedHero?.name?.takeIf { it.isNotBlank() }
        ?: "Герой книги"
    val heroRole = knownHero?.role?.takeIf { it.isNotBlank() } ?: "Герой книги"
    val heroNote = knownHero?.description?.takeIf { it.isNotBlank() }
        ?: if (knownHero != null || mentionedHero != null) {
            "Портрет собран по имени и событиям прочитанных глав."
        } else {
            "Книга: $mangaTitle · портрет появится после анализа главы."
        }
    val memory = buildString {
        if (assistant != null) {
            val visible = assistant!!.visibleChapters
            append("Память: $visible ")
            append(pluralRu(visible, "глава", "главы", "глав"))
            mentionedHero?.let {
                append(" · ${it.mentions} ")
                append(pluralRu(it.mentions, "упоминание", "упоминания", "упоминаний"))
            }
        } else {
            append("Память пополняется по мере чтения")
        }
    }

    Dialog(onDismissRequest = onClose) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.95f).widthIn(max = 720.dp),
            color = Surface1,
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, Border),
            shadowElevation = 22.dp,
        ) {
            Column {
                Row(
                    Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    HeroPortrait(
                        name = heroName,
                        modifier = Modifier.size(64.dp),
                        showBadge = true,
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            "ПОМОЩНИК · ГЕРОЙ КНИГИ",
                            color = Accent,
                            fontSize = 9.sp,
                            letterSpacing = 0.7.sp,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                heroName,
                                style = MaterialTheme.typography.titleLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            AiChoiceButton(
                                enabled = appState.settings.aiEnabled,
                                model = appState.settings.aiModel,
                                onClick = { showAiChoice = true },
                            )
                            TextButton(onClick = onClose) { Text("Закрыть") }
                        }
                        Text(heroRole, color = Accent2, style = MaterialTheme.typography.labelMedium)
                        Text(
                            heroNote,
                            color = TextDim,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(memory, color = TextDim, style = MaterialTheme.typography.labelSmall)
                        val chapters = mentionedHero?.chapters.orEmpty().takeLast(3).map(::shortChapter)
                        if (chapters.isNotEmpty()) {
                            Text(
                                "Помню: " + chapters.joinToString(" · "),
                                color = TextDim.copy(alpha = 0.8f),
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(Border))

                Column(
                    Modifier.fillMaxWidth().heightIn(max = 480.dp)
                        .verticalScroll(scroll)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(11.dp),
                ) {
                    val spoilerText = assistant?.let {
                        "Защита от спойлеров: доступно ${it.visibleChapters} из ${it.totalChapters} " +
                            pluralRu(it.totalChapters, "главы", "глав", "глав")
                    } ?: "Помощник использует только уже прочитанное"
                    Pill(
                        spoilerText,
                        color = if (appState.settings.spoilerProtection) Accent2 else Amber,
                    )

                    if (busy && assistant == null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(9.dp),
                        ) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Text("Собираю героя и события…", color = TextDim, style = MaterialTheme.typography.bodySmall)
                        }
                    }

                    assistant?.let { result -> HeroAssistantBody(result) }

                    status?.takeIf { it.isNotBlank() }?.let {
                        Text(it, color = TextDim, style = MaterialTheme.typography.labelSmall)
                    }

                    Box(Modifier.fillMaxWidth().height(1.dp).background(Border))

                    Text("Спросить по прочитанному", style = MaterialTheme.typography.titleSmall)
                    OutlinedTextField(
                        value = question,
                        onValueChange = { question = it.take(600) },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("Например: почему герой доверился Каю?") },
                        singleLine = true,
                        enabled = !questionBusy,
                        shape = RoundedCornerShape(6.dp),
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = {
                                vm.askAssistant(question)
                                question = ""
                            },
                            enabled = question.isNotBlank() && !questionBusy,
                            shape = RoundedCornerShape(6.dp),
                        ) {
                            Text(if (questionBusy) "Отвечаю…" else "Спросить")
                        }
                        if (questionBusy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    }
                    answer?.takeIf { it.isNotBlank() }?.let { response ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            color = Surface0,
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, Border),
                        ) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text("Ответ героя", style = MaterialTheme.typography.labelMedium, color = Accent2)
                                Text(response, color = TextMain, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                    Text(
                        "Сводка и персонажи считаются локально. Если Ollama доступна, анализ дополняет локальная модель.",
                        color = TextDim,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }

                Box(Modifier.fillMaxWidth().height(1.dp).background(Border))
                Row(
                    Modifier.fillMaxWidth().background(Surface0).padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = { vm.analyzeReading() }, enabled = !busy) {
                        Text(if (busy) "Считаю…" else "Пересчитать")
                    }
                    TextButton(
                        onClick = { vm.saveAssistantRecapAsBookmark() },
                        enabled = assistant != null,
                    ) {
                        Text("В закладку")
                    }
                    Spacer(Modifier.weight(1f))
                    Text(
                        "Локальный анализ",
                        color = TextDim,
                        style = MaterialTheme.typography.labelSmall,
                    )
                    Spacer(Modifier.width(10.dp))
                    Button(onClick = onClose, shape = RoundedCornerShape(6.dp)) { Text("Готово") }
                }
            }
        }
    }
    if (showAiChoice) {
        val settings = appState.settings
        AiChoiceDialog(
            enabled = settings.aiEnabled,
            model = settings.aiModel,
            models = aiModels,
            onRules = {
                vm.setSettings(settings.copy(aiEnabled = false))
                showAiChoice = false
            },
            onModel = { selectedModel ->
                vm.setSettings(settings.copy(aiEnabled = true, aiModel = selectedModel))
                vm.checkAi()
                showAiChoice = false
            },
            onClose = { showAiChoice = false },
        )
    }
}

@Composable
private fun HeroAssistantBody(result: ReadingAssistant) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = Surface0,
        shape = RoundedCornerShape(6.dp),
        border = BorderStroke(1.dp, Border),
    ) {
        Column(Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Краткое содержание", style = MaterialTheme.typography.labelMedium, color = Accent)
            Text(result.summary, color = TextMain, style = MaterialTheme.typography.bodySmall)
        }
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = Surface0,
        shape = RoundedCornerShape(6.dp),
        border = BorderStroke(1.dp, Border),
    ) {
        Column(Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Что было раньше", style = MaterialTheme.typography.labelMedium, color = Accent)
            Text(result.recap, color = TextDim, style = MaterialTheme.typography.bodySmall)
        }
    }

    result.storyAnalysis?.let { analysis ->
        if (analysis.events.isNotEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = Surface0,
                shape = RoundedCornerShape(6.dp),
                border = BorderStroke(1.dp, Border),
            ) {
                Column(Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("События главы", style = MaterialTheme.typography.labelMedium, color = Accent)
                    analysis.events.forEach { event ->
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                "${event.title} · ${event.importance}/5",
                                color = TextMain,
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text(event.description, color = TextDim, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
        if (analysis.themes.isNotEmpty()) {
            Text(
                "Темы: " + analysis.themes.joinToString(" · "),
                color = TextDim,
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }

    if (result.knownCharacters.isNotEmpty()) {
        CharacterList("Персонажи", result.knownCharacters.map {
            Triple(it.name, it.role, it.description)
        })
    } else if (result.characters.isNotEmpty()) {
        CharacterList("Персонажи", result.characters.map {
            Triple(
                it.name,
                "${it.mentions} " + pluralRu(it.mentions, "упоминание", "упоминания", "упоминаний"),
                it.chapters.takeLast(2).joinToString(" · "),
            )
        })
    }
}

@Composable
private fun CharacterList(title: String, rows: List<Triple<String, String, String>>) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = Surface0,
        shape = RoundedCornerShape(6.dp),
        border = BorderStroke(1.dp, Border),
    ) {
        Column(Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = Accent)
            rows.take(5).forEach { (name, role, description) ->
                Row(
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    HeroPortrait(name, Modifier.size(24.dp), ring = false)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            if (role.isNotBlank()) "$name · $role" else name,
                            color = TextMain,
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (description.isNotBlank()) {
                            Text(
                                description,
                                color = TextDim,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}


private fun shortChapter(label: String): String =
    Regex("Глава\\s*(\\d+)").find(label)?.groupValues?.get(1)?.let { "гл. $it" }
        ?: label.take(24)

@Composable
private fun AiChoiceButton(enabled: Boolean, model: String, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.clickable(onClick = onClick),
        color = if (enabled) Accent.copy(alpha = 0.10f) else Surface0,
        shape = RoundedCornerShape(5.dp),
        border = BorderStroke(1.dp, if (enabled) Accent.copy(alpha = 0.35f) else Border),
    ) {
        Row(
            Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            AkkordIcon(if (enabled) Glyph.SPARK else Glyph.BOOK, Modifier.size(11.dp), if (enabled) Accent else TextDim)
            Text(
                if (enabled) "ИИ" else "Правила",
                color = if (enabled) Accent else TextDim,
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

@Composable
private fun AiChoiceDialog(
    enabled: Boolean,
    model: String,
    models: List<String>,
    onRules: () -> Unit,
    onModel: (String) -> Unit,
    onClose: () -> Unit,
) {
    Dialog(onDismissRequest = onClose) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.92f).widthIn(max = 480.dp),
            color = Surface1,
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, Border),
            shadowElevation = 18.dp,
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Выбор ИИ", style = MaterialTheme.typography.headlineSmall)
                        Text(
                            "Кто будет разбирать главу и отвечать на вопросы",
                            color = TextDim,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                    KeyCap("ESC")
                }
                AiChoiceRow(
                    title = "Правила без нейросети",
                    subtitle = "Быстро, локально, без Ollama. Понимает только простые признаки.",
                    selected = !enabled,
                    onClick = onRules,
                )
                AiChoiceRow(
                    title = "Авто",
                    subtitle = "Выбрать первую подходящую установленную модель.",
                    selected = enabled && model.isBlank(),
                    onClick = { onModel("") },
                )
                models.forEach { name ->
                    AiChoiceRow(
                        title = name,
                        subtitle = "Локальная модель Ollama",
                        selected = enabled && model.equals(name, ignoreCase = true),
                        onClick = { onModel(name) },
                    )
                }
                if (models.isEmpty()) {
                    Text(
                        "Установленные модели не найдены. Запусти Ollama и обнови модели в настройках.",
                        color = Amber,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onClose) { Text("Закрыть") }
                }
            }
        }
    }
}

@Composable
private fun AiChoiceRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        color = if (selected) Accent.copy(alpha = 0.10f) else Surface0,
        shape = RoundedCornerShape(6.dp),
        border = BorderStroke(1.dp, if (selected) Accent.copy(alpha = 0.55f) else Border),
    ) {
        Row(
            Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Box(
                Modifier.size(14.dp).clip(androidx.compose.foundation.shape.CircleShape)
                    .border(1.dp, if (selected) Accent else Border, androidx.compose.foundation.shape.CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Box(Modifier.size(7.dp).clip(androidx.compose.foundation.shape.CircleShape).background(Accent))
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(title, style = MaterialTheme.typography.labelLarge, color = TextMain, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, style = MaterialTheme.typography.labelSmall, color = TextDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
