package dev.akkord.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.akkord.core.ContentKind
import dev.akkord.data.AiBackend
import dev.akkord.data.AppState
import dev.akkord.ui.AdminTestScope

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AdminAiLabScreen(vm: AppViewModel, state: AppState) {
    val lab by vm.adminAi.state.collectAsState()
    val settings = state.settings
    val mangaOptions = remember(state.mangas) {
        state.mangas
            .filter { it.kind == ContentKind.MANGA }
            .sortedBy { displayTitle(it).lowercase() }
    }
    val chapterCounts = remember(state.chapters) {
        state.chapters.groupingBy { it.mangaId }.eachCount()
    }
    val selected = mangaOptions.firstOrNull { it.id == lab.selectedMangaId }
    val selectedChapters = selected?.let { chapterCounts[it.id] ?: 0 } ?: 0
    val engineText = when (settings.aiBackend) {
        AiBackend.OLLAMA -> "Ollama · ${settings.aiModel.ifBlank { "модель авто" }}"
        AiBackend.OPENCODE_CLI -> "OpenCode CLI"
        AiBackend.OPENCODE -> "OpenCode HTTP · ${settings.opencodeModel.ifBlank { "opencode" }}"
    }
    val pageScroll = rememberScrollState()

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 1040.dp
        Column(
            Modifier.fillMaxSize().verticalScroll(pageScroll)
                .padding(start = 26.dp, end = 36.dp, top = 24.dp, bottom = 34.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("АДМИН · ТЕСТ ИИ", style = AkkordEyebrow, color = Accent)
                    Text("AI-лаборатория", style = MaterialTheme.typography.displaySmall)
                    Text(
                        "Берёт манхву или мангу, распознаёт страницы через ИИ и собирает из них текстовую книгу. " +
                            "Это отдельный тестовый сценарий: читалка и библиотека не блокируются.",
                        color = TextDim,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Spacer(Modifier.width(16.dp))
                Pill("ТЕСТОВЫЙ РЕЖИМ", color = Amber)
            }

            if (wide) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(Modifier.weight(0.9f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        SelectionPanel(
                            vm = vm,
                            options = mangaOptions,
                            chapterCounts = chapterCounts,
                            selectedId = lab.selectedMangaId,
                            selected = selected,
                            selectedChapters = selectedChapters,
                            lab = lab,
                            engineText = engineText,
                        )
                    }
                    Column(Modifier.weight(1.35f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        JournalPanel(lab)
                        ResultPanel(vm, lab)
                    }
                }
            } else {
                SelectionPanel(
                    vm = vm,
                    options = mangaOptions,
                    chapterCounts = chapterCounts,
                    selectedId = lab.selectedMangaId,
                    selected = selected,
                    selectedChapters = selectedChapters,
                    lab = lab,
                    engineText = engineText,
                )
                JournalPanel(lab)
                ResultPanel(vm, lab)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SelectionPanel(
    vm: AppViewModel,
    options: List<dev.akkord.core.Manga>,
    chapterCounts: Map<String, Int>,
    selectedId: String?,
    selected: dev.akkord.core.Manga?,
    selectedChapters: Int,
    lab: AdminAiState,
    engineText: String,
) {
    LabPanel("1 · Произведение", "Выбери манхву или мангу из библиотеки") {
        if (options.isEmpty()) {
            EmptyState(
                "В библиотеке нет манги",
                "Добавь манхву из каталога в библиотеку, затем вернись сюда — она появится в списке для теста.",
            )
            Button(onClick = { vm.go(Screen.Browse) }, shape = ControlShape) {
                Text("Открыть источники")
            }
        } else {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 236.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                options.forEach { manga ->
                    val active = manga.id == selectedId
                    val count = chapterCounts[manga.id] ?: 0
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (active) Accent.copy(alpha = 0.12f) else Surface0.copy(alpha = 0.5f))
                            .border(
                                1.dp,
                                if (active) Accent.copy(alpha = 0.52f) else Border.copy(alpha = 0.55f),
                                RoundedCornerShape(12.dp),
                            )
                            .clickable(enabled = !lab.busy) { vm.adminAi.select(manga.id) }
                            .padding(9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Cover(manga, Modifier.width(34.dp).height(48.dp), corner = 7.dp)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                displayTitle(manga),
                                color = if (active) TextMain else TextMain.copy(alpha = 0.88f),
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "${manga.format.label} · $count гл.",
                                color = TextDim,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                            )
                        }
                        if (active) {
                            AkkordIcon(Glyph.CHECK, Modifier.size(15.dp), Accent)
                        }
                    }
                }
            }
        }
    }

    LabPanel("2 · Объём и запуск", "Сколько глав отдать ИИ за один тест") {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            AdminTestScope.entries.forEach { scope ->
                AkkordChip(
                    text = scope.label,
                    selected = lab.scope == scope,
                    onClick = { vm.adminAi.setScope(scope) },
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        LabStat("ИИ-бэкенд", engineText)
        LabStat(
            "Выбрано",
            selected?.let { "${displayTitle(it)} · $selectedChapters глав" }
                ?: "произведение не выбрано",
        )
        Spacer(Modifier.height(4.dp))

        val canStart = selected != null && selectedChapters > 0 && !lab.busy
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (lab.busy) {
                OutlinedButton(
                    onClick = { vm.adminAi.cancel() },
                    shape = ControlShape,
                    colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(contentColor = Danger),
                    border = BorderStroke(1.dp, Danger.copy(alpha = 0.45f)),
                ) {
                    AkkordIcon(Glyph.STOP, Modifier.size(11.dp), Danger)
                    Spacer(Modifier.width(6.dp))
                    Text("Остановить тест")
                }
            } else {
                Button(
                    onClick = { vm.adminAi.startTest() },
                    enabled = canStart,
                    shape = ControlShape,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    AkkordIcon(Glyph.SPARK, Modifier.size(13.dp), MaterialTheme.colorScheme.onPrimary)
                    Spacer(Modifier.width(7.dp))
                    Text("Запустить тест ИИ")
                }
            }
            TextButton(
                onClick = { vm.adminAi.clear() },
                enabled = !lab.busy && (lab.result != null || lab.logs.isNotEmpty() || lab.error != null),
            ) { Text("Очистить") }
        }
        if (selected != null && selectedChapters == 0 && !lab.busy) {
            Text(
                "У этого произведения пока нет загруженных глав. Открой его карточку и нажми «Обновить главы».",
                color = Amber,
                style = MaterialTheme.typography.labelSmall,
            )
        }
        if (lab.busy || lab.progressTotal > 0) {
            Spacer(Modifier.height(2.dp))
            AkkordProgress(
                value = if (lab.progressTotal <= 0) 0f else lab.progressDone.toFloat() / lab.progressTotal,
                height = 6.dp,
                color = Accent2,
            )
            Text(
                buildString {
                    if (lab.stage.isNotBlank()) append(lab.stage)
                    if (lab.progressTotal > 0) {
                        if (isNotEmpty()) append(" · ")
                        append("страниц ${lab.progressDone}/${lab.progressTotal}")
                    }
                },
                color = if (lab.busy) Accent2 else TextDim,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        lab.error?.takeIf { it.isNotBlank() }?.let { message ->
            Surface(
                color = Danger.copy(alpha = 0.08f),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, Danger.copy(alpha = 0.28f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    message,
                    color = Danger,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(11.dp),
                )
            }
        }
    }
}

@Composable
private fun JournalPanel(lab: AdminAiState) {
    LabPanel(
        title = "Журнал теста",
        subtitle = if (lab.busy) "ИИ работает…" else "Здесь видно каждый этап: главы, страницы, ошибки и модель",
    ) {
        val logScroll = rememberScrollState()
        LaunchedEffect(lab.logs.size) {
            logScroll.animateScrollTo(logScroll.maxValue)
        }
        Surface(
            color = Ink.copy(alpha = 0.72f),
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, Border.copy(alpha = 0.62f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (lab.logs.isEmpty()) {
                Text(
                    if (lab.busy) "Запускаю…" else "Журнал появится после запуска теста.",
                    color = TextDim,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(14.dp),
                )
            } else {
                Column(
                    Modifier.fillMaxWidth().height(214.dp).verticalScroll(logScroll).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    lab.logs.forEach { line ->
                        val color = when (line.level) {
                            2 -> Danger
                            1 -> Amber
                            else -> if (line.text.startsWith("  ")) TextDim else TextMain.copy(alpha = 0.86f)
                        }
                        Text(
                            line.text,
                            color = color,
                            fontFamily = MonoFont,
                            fontSize = 10.5.sp,
                            lineHeight = 15.sp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ResultPanel(vm: AppViewModel, lab: AdminAiState) {
    val result = lab.result
    if (result == null) {
        LabPanel("Результат", "Книга появится здесь после распознавания") {
            Text(
                "AI-лаборатория прогоняет выбранные главы через OCR, склеивает текст по главам " +
                    "и показывает, сколько страниц реально распознано. Результат можно сохранить как .txt " +
                    "или превратить в локальную книгу, которая откроется в обычной читалке Akkord.",
                color = TextDim,
                style = MaterialTheme.typography.bodySmall,
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                InfoChip("1", "Выбери манхву")
                InfoChip("2", "Запусти OCR")
                InfoChip("3", "Получи книгу")
            }
        }
        return
    }
    LabPanel("Результат", "«${result.title}»") {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ResultStat("Глав с текстом", "${result.chaptersWithText}/${result.chaptersTested}")
            ResultStat("Страниц", "${result.recognizedPages}/${result.pages}")
            ResultStat("Символов", result.characters.toString())
            ResultStat("Время", String.format(java.util.Locale.ROOT, "%.1f с", result.elapsedMs / 1000.0))
        }
        Text("Модель: ${result.engine}", color = TextDim, style = MaterialTheme.typography.labelSmall)

        Surface(
            color = Surface0.copy(alpha = 0.72f),
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, Border.copy(alpha = 0.65f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 300.dp).verticalScroll(rememberScrollState()).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    result.text.take(14000),
                    color = TextMain.copy(alpha = 0.9f),
                    style = MaterialTheme.typography.bodySmall.copy(lineHeight = 20.sp),
                )
                if (result.text.length > 14000) {
                    Text(
                        "…предпросмотр обрезан; в книгу попадёт весь текст (${result.characters} символов).",
                        color = TextDim,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }

        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(onClick = { vm.adminAi.saveTxt() }, shape = ControlShape) {
                AkkordIcon(Glyph.DOWNLOAD, Modifier.size(13.dp), TextDim)
                Spacer(Modifier.width(6.dp))
                Text("Сохранить .txt")
            }
            if (result.createdManga != null) {
                Button(onClick = { result.createdManga?.let(vm::openManga) }, shape = ControlShape) {
                    AkkordIcon(Glyph.BOOK, Modifier.size(13.dp), MaterialTheme.colorScheme.onPrimary)
                    Spacer(Modifier.width(6.dp))
                    Text("Открыть книгу")
                }
            } else {
                Button(
                    onClick = { vm.adminAi.saveToLibrary() },
                    enabled = !lab.busy,
                    shape = ControlShape,
                ) {
                    AkkordIcon(Glyph.BOOK, Modifier.size(13.dp), MaterialTheme.colorScheme.onPrimary)
                    Spacer(Modifier.width(6.dp))
                    Text(if (lab.busy) "Собираю…" else "Сделать книгой в библиотеке")
                }
            }
        }
        result.savedPath?.takeIf { it.isNotBlank() }?.let { path ->
            Text(
                (if (result.addedToLibrary) "Книга: " else "Файл: ") + path,
                color = if (result.addedToLibrary) Success else TextDim,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (result.addedToLibrary) {
            Text(
                "Книга добавлена в локальную библиотеку. Её можно читать как обычную книгу — с прогрессом и музыкой.",
                color = Success,
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

@Composable
private fun LabPanel(
    title: String,
    subtitle: String? = null,
    content: @Composable () -> Unit,
) {
    Surface(
        color = Surface1.copy(alpha = 0.82f),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, Border.copy(alpha = 0.72f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.headlineSmall)
            if (subtitle != null) {
                Text(subtitle, color = TextDim, style = MaterialTheme.typography.bodySmall)
            }
            content()
        }
    }
}

@Composable
private fun LabStat(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 1.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(label, color = TextDim, style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(78.dp))
        Text(
            value,
            color = TextMain,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ResultStat(label: String, value: String) {
    Surface(
        color = Surface0.copy(alpha = 0.62f),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, Border.copy(alpha = 0.55f)),
    ) {
        Column(Modifier.padding(horizontal = 11.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(label.uppercase(), color = TextDim, style = AkkordEyebrow)
            Text(value, color = TextMain, fontFamily = DisplayFont, fontSize = 19.sp, lineHeight = 22.sp)
        }
    }
}

@Composable
private fun InfoChip(index: String, label: String) {
    Row(
        Modifier.clip(RoundedCornerShape(10.dp))
            .background(Surface0.copy(alpha = 0.58f))
            .border(1.dp, Border.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Text(
            index,
            color = Ink,
            fontFamily = MonoFont,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.clip(RoundedCornerShape(50)).background(Accent).padding(horizontal = 5.dp, vertical = 1.dp),
        )
        Text(label, color = TextMain, style = MaterialTheme.typography.labelSmall)
    }
}
