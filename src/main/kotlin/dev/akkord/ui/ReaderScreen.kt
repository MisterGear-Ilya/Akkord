package dev.akkord.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.akkord.audio.AudioPlaybackState
import dev.akkord.audio.LocalAiMoodAnalyzer
import dev.akkord.auth.Privilege
import dev.akkord.core.BlockType
import dev.akkord.core.ContentKind
import dev.akkord.core.MangaFormat
import dev.akkord.core.ReadingMode
import dev.akkord.data.ReadingAssistant
import dev.akkord.data.Settings
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal fun resolveReadingMode(format: MangaFormat, saved: ReadingMode?, fallback: ReadingMode): ReadingMode =
    // Явный выбор пользователя (для тайтла или глобально) всегда важнее
    // автоматики формата. Иначе манхву невозможно перевести в постраничный
    // режим: формат снова и снова возвращал её в «ленту».
    saved ?: fallback

/**
 * Читалка: текст и манга в одном экране.
 *
 * Позиция чтения (первый видимый абзац или страница) уходит в [AppViewModel],
 * а тот переключает музыку и сохраняет прогресс. Поэтому «музыка для части
 * главы» работает и для книг, и для манги без отдельного кода.
 */
@Composable
fun ReaderScreen(vm: AppViewModel) {
    val reader by vm.reader.collectAsState()
    val appState by vm.repo.state.collectAsState()
    val musicLabel by vm.musicLabel.collectAsState()
    val audioPlaybackState by vm.audioPlaybackState.collectAsState()
    val aiModels by vm.aiModels.collectAsState()
    val aiStatus by vm.aiStatus.collectAsState()
    val assistant by vm.assistant.collectAsState()
    val readingPosition by vm.readerPosition.collectAsState()
    var showScore by remember { mutableStateOf(false) }
    var showSound by remember { mutableStateOf(false) }
    var showAssistant by remember { mutableStateOf(false) }
    var showChapters by remember { mutableStateOf(false) }
    var showReadingMode by remember { mutableStateOf(false) }
    var showShortcuts by remember { mutableStateOf(false) }
    var showMangaText by remember { mutableStateOf(false) }
    var specialEffects by remember { mutableStateOf(false) }
    val imageEntries by ImagePipelineMonitor.entries.collectAsState()
    var readerBarVisible by remember { mutableStateOf(true) }

    val state = reader
    if (state == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Глава закрыта", color = TextDim)
        }
        return
    }

    val settings = appState.settings
    val knownHero = assistant?.knownCharacters?.firstOrNull { it.name.isNotBlank() }
    val mentionedHero = assistant?.characters?.firstOrNull()
    val heroName = knownHero?.name?.takeIf { it.isNotBlank() }
        ?: mentionedHero?.name?.takeIf { it.isNotBlank() }
        ?: "Герой книги"
    val heroRole = knownHero?.role?.takeIf { it.isNotBlank() } ?: "Герой книги"
    val mode = resolveReadingMode(state.manga.format, state.manga.readingMode, settings.readingMode)
    val titleMode = TitleReadingMode.fromKey(settings.titleNarrationModes[state.manga.id])
        ?: TitleReadingMode.PLAIN
    val remoteScores = settings.scoreServerEnabled &&
        appState.account?.has(Privilege.REMOTE_SCORE) == true
    LaunchedEffect(state.manga.id, state.chapter.id) { readerBarVisible = true }

    Box(
        Modifier.fillMaxSize().onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) {
                false
            } else if (event.key == Key.F && !event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed) {
                readerBarVisible = !readerBarVisible
                true
            } else if (event.key != Key.Escape) {
                false
            } else {
                when {
                    // Сначала закрываем наложенные панели, иначе Esc выкинул бы
                    // из читалки вместе с открытым диалогом.
                    showScore -> {
                        vm.stopPreview()
                        showScore = false
                    }
                    showSound -> showSound = false
                    showChapters -> showChapters = false
                    showReadingMode -> showReadingMode = false
                    showShortcuts -> showShortcuts = false
                    showMangaText -> showMangaText = false
                    showAssistant -> {
                        vm.closeAssistant()
                        showAssistant = false
                    }
                    else -> vm.closeReader()
                }
                true
            }
        },
    ) {
        Column(Modifier.fillMaxSize()) {
            if (readerBarVisible) {
                ReaderBar(
                    vm = vm,
                    state = state,
                    settings = settings,
                    musicLabel = musicLabel,
                    position = readingPosition,
                    mode = mode,
                    readingMode = titleMode,
                    heroName = heroName,
                    heroRole = heroRole,
                    serverAvailable = remoteScores,
                    onMode = { vm.setReadingMode(it) },
                    onReadingMode = { showReadingMode = true },
                    onServerScore = { vm.reanalyzeScore() },
                    onPresentation = { vm.applyPresentationScore() },
                    onShortcuts = { showShortcuts = true },
                    onMangaText = { showMangaText = true },
                    effectsEnabled = specialEffects,
                    onEffects = { specialEffects = !specialEffects },
                    onScore = { showScore = true },
                    onSound = { showSound = true },
                    onAssistant = {
                        showAssistant = true
                        vm.openAssistant()
                    },
                    onChapters = { showChapters = true },
                    onSpotify = { vm.openSpotifySearch(musicLabel) },
                    onHide = { readerBarVisible = false },
                )
                HorizontalDivider(color = Border.copy(alpha = 0.72f))
            }
            if (aiStatus.contains("анализ", ignoreCase = true) ||
                aiStatus.contains("проанализирована", ignoreCase = true) ||
                aiStatus.contains("не завершён", ignoreCase = true) ||
                aiStatus.contains("Озвучка без ИИ", ignoreCase = true) ||
                aiStatus.contains("без нейросети", ignoreCase = true)) {
                ReaderAiStatus(aiStatus)
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (state.payload.kind == ContentKind.BOOK) {
                    TextReader(vm, state, settings)
                } else if (mode == ReadingMode.PAGED) {
                    PagedImageReader(vm, state)
                } else {
                    WebtoonImageReader(vm, state)
                }
                if (!readerBarVisible) {
                    Surface(
                        modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp)
                            .clickable { readerBarVisible = true },
                        color = Surface1.copy(alpha = 0.96f),
                        shape = RoundedCornerShape(50),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Border),
                    ) {
                        Text(
                            "Показать панель  ↑",
                            modifier = Modifier.padding(horizontal = 15.dp, vertical = 8.dp),
                            color = TextMain,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
                if (specialEffects) {
                    SpecialEffectsOverlay(Modifier.matchParentSize())
                    ImagePipelineHud(
                        entries = imageEntries,
                        modifier = Modifier.align(Alignment.TopEnd).padding(top = 12.dp, end = 12.dp),
                    )
                }
            }
        }

        if (showScore) {
            Box(
                Modifier.fillMaxSize().background(Ink.copy(alpha = 0.82f)),
                contentAlignment = Alignment.Center,
            ) {
                ScoreDialog(
                    initial = state.score,
                    blocks = state.payload.pageCount,
                    aiSupported = remoteScores || (settings.aiEnabled && when (state.payload.kind) {
                        ContentKind.BOOK -> aiModels.isNotEmpty()
                        ContentKind.MANGA -> aiModels.any { LocalAiMoodAnalyzer.supportsVision(it) }
                    }),
                    aiDisabledLabel = when {
                        remoteScores -> ""
                        !settings.aiEnabled -> "Включи нейросеть в настройках"
                        state.payload.kind == ContentKind.MANGA -> "Установи vision-модель в настройках"
                        else -> "Проверь Ollama в настройках"
                    },
                    serverAvailable = remoteScores,
                    onPreview = { vm.previewMood(it) },
                    onStopPreview = { vm.stopPreview() },
                    onReanalyze = { vm.reanalyzeScore() },
                    onPresentation = { vm.applyPresentationScore() },
                    onSpotify = { vm.openSpotifySearch(it) },
                    onClose = {
                        vm.stopPreview()
                        showScore = false
                    },
                    onSave = { score ->
                        vm.stopPreview()
                        vm.saveScore(score)
                        showScore = false
                    },
                )
            }
        }

        if (showSound) {
            SoundDialog(
                vm = vm,
                settings = settings,
                musicLabel = musicLabel,
                audioPlaybackState = audioPlaybackState,
                onToggleAudioPause = vm::toggleAudioPause,
                onClose = { showSound = false },
                onSpotify = { vm.openSpotifySearch(musicLabel) },
            )
        }

        if (showAssistant) {
            AssistantHeroDialog(
                vm = vm,
                mangaTitle = displayTitle(state.manga),
                onClose = {
                    vm.closeAssistant()
                    showAssistant = false
                },
            )
        }

        if (showChapters) {
            ChapterSwitcherDialog(
                chapters = state.chapters,
                currentChapterId = state.chapter.id,
                onSelect = { chapter -> vm.openChapter(state.manga, chapter) },
                onClose = { showChapters = false },
            )
        }

        if (showReadingMode) {
            TitleReadingModeDialog(
                request = PendingTitleReadingRequest(state.manga, state.chapter),
                aiEnabled = settings.aiEnabled,
                initialMode = titleMode,
                confirmLabel = "Применить",
                onSelect = { selected ->
                    vm.changeTitleReadingMode(state.manga.id, selected)
                    showReadingMode = false
                },
                onDismiss = { showReadingMode = false },
            )
        }

        if (showShortcuts) {
            ReaderKeysDialog(onClose = { showShortcuts = false })
        }

        if (showMangaText) {
            MangaTextDialog(
                vm = vm,
                pageCount = state.payload.images.size,
                onClose = { showMangaText = false },
            )
        }
    }
}

@Composable
private fun ReaderKeysDialog(onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Клавиши читалки") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                listOf(
                    "Space / PageDown / →" to "вперёд",
                    "PageUp / ←" to "назад",
                    "↓ / ↑" to "прокрутить страницу или ленту",
                    "F" to "скрыть или показать панель",
                    "Esc" to "закрыть панель, диалог или читалку",
                    "Ctrl+K" to "командная палитра",
                    "F11" to "полноэкранный режим",
                ).forEach { (keys, action) ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(keys, color = Accent, style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(170.dp))
                        Text(action, color = TextDim, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = { Button(onClick = onClose) { Text("Готово") } },
    )
}

@Composable
private fun ReaderAiStatus(status: String) {
    val working = status.contains("анализирует", ignoreCase = true) ||
        status.contains("проверяю", ignoreCase = true)
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
        color = if (working) Surface2 else Surface1,
        shape = RoundedCornerShape(10.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Border.copy(alpha = 0.8f)),
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            if (working) CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp)
            else Text(if (status.contains("проанализирована", true)) "AI" else "INFO", color = Accent, style = MaterialTheme.typography.labelSmall)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(status, color = TextDim, style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (working) {
                    Text("Читать можно сразу — анализ продолжается в фоне", color = TextDim.copy(alpha = 0.78f), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

// ------------------------------------------------------------------ верхняя панель

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReaderBar(
    vm: AppViewModel,
    state: ReaderState,
    settings: Settings,
    musicLabel: String?,
    position: Int,
    mode: ReadingMode,
    readingMode: TitleReadingMode,
    heroName: String,
    heroRole: String,
    serverAvailable: Boolean,
    onMode: (ReadingMode) -> Unit,
    onReadingMode: () -> Unit,
    onServerScore: () -> Unit,
    onPresentation: () -> Unit,
    onShortcuts: () -> Unit,
    onMangaText: () -> Unit,
    effectsEnabled: Boolean,
    onEffects: () -> Unit,
    onScore: () -> Unit,
    onSound: () -> Unit,
    onAssistant: () -> Unit,
    onChapters: () -> Unit,
    onSpotify: () -> Unit,
    onHide: () -> Unit,
) {
    val chapterIndex = state.chapters.indexOfFirst { it.id == state.chapter.id }
    val canGoPrevious = chapterIndex > 0
    val canGoNext = chapterIndex >= 0 && chapterIndex < state.chapters.lastIndex
    val pageCount = state.payload.pageCount
    val currentPosition = if (pageCount > 0) position.coerceIn(0, pageCount - 1) else 0
    val progress = if (pageCount > 0) (currentPosition + 1f) / pageCount else 0f

    Column(
        Modifier.fillMaxWidth().background(Surface0.copy(alpha = 0.96f)).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = { vm.closeReader() },
                modifier = Modifier.testTag("reader-back"),
            ) { Text("← Назад") }
            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                Text(
                    displayTitle(state.manga),
                    style = MaterialTheme.typography.headlineSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    buildString {
                        append(state.chapter.name)
                        if (pageCount > 0) append(" · ").append(currentPosition + 1).append(" / ").append(pageCount)
                    },
                    color = TextDim,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(onClick = { vm.stepChapter(-1) }, enabled = canGoPrevious) { Text("← Пред.") }
            TextButton(onClick = { vm.stepChapter(1) }, enabled = canGoNext) { Text("След. →") }
            TextButton(onClick = onShortcuts) { Text("Клавиши") }
            TextButton(onClick = onHide) { Text("Скрыть панель") }
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            itemVerticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            TextButton(onClick = onPresentation) { Text("Akkord", color = Accent) }
            ModeChip(
                if (readingMode.usesAi) "ИИ: включён" else "ИИ: обычное чтение",
                readingMode.usesAi,
            ) { onReadingMode() }
            ModeChip(if (state.chapter.bookmark) "★ В закладках" else "☆ Закладка", state.chapter.bookmark) {
                vm.toggleCurrentBookmark()
            }
            ModeChip(if (state.chapter.read) "✓ Прочитано" else "Отметить прочитанной", state.chapter.read) {
                vm.toggleCurrentRead()
            }
            if (state.payload.kind == ContentKind.BOOK) {
                ModeChip("A−", false) { vm.adjustReaderFontSize(-1f) }
                ModeChip("A+", false) { vm.adjustReaderFontSize(1f) }
            }
            if (state.payload.kind == ContentKind.MANGA) {
                ModeChip("Страница", mode == ReadingMode.PAGED) { onMode(ReadingMode.PAGED) }
                ModeChip("Лента", mode == ReadingMode.WEBTOON) { onMode(ReadingMode.WEBTOON) }
                OutlinedButton(onClick = onMangaText) { Text("В текст") }
            }
            ModeChip("Спецэффекты", effectsEnabled) { onEffects() }
            Text(
                "♪ ${musicLabel ?: "тишина"}",
                color = if (settings.musicEnabled) Amber else TextDim,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 170.dp),
            )
            TextButton(onClick = onSound) {
                Text(
                    if (settings.musicEnabled) {
                        "Звук: ${(settings.volume * 100).roundToInt()}%"
                    } else {
                        "Звук выключен"
                    },
                )
            }
            TextButton(onClick = onSpotify) { Text("Spotify ↗") }
            if (serverAvailable) {
                OutlinedButton(onClick = onServerScore) { Text("Партитура с сервера") }
            }
            HeroAssistantButton(heroName = heroName, heroRole = heroRole, onClick = onAssistant)
            OutlinedButton(onClick = onChapters) { Text("Главы") }
            OutlinedButton(onClick = onScore) { Text("Партитура") }
        }

        if (pageCount > 0) {
            Box(
                Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(Surface2),
                contentAlignment = Alignment.CenterStart,
            ) {
                Box(
                    Modifier.fillMaxWidth(progress.coerceIn(0f, 1f))
                        .height(4.dp).clip(CircleShape).background(Accent2),
                )
            }
        }
    }
}

@Composable
private fun HeroAssistantButton(heroName: String, heroRole: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Surface(
        modifier = Modifier
            .clickable(onClick = onClick)
            .hoverable(interaction)
            .semantics { contentDescription = "Помощник: $heroName, $heroRole" },
        color = if (hovered) Surface2 else Surface1,
        shape = RoundedCornerShape(6.dp),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (hovered) Accent.copy(alpha = 0.55f) else Border,
        ),
    ) {
        Row(
            Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            HeroPortrait(heroName, Modifier.size(24.dp), ring = false)
            Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
                Text("Помощник", style = MaterialTheme.typography.labelLarge, color = TextMain)
                Text(
                    heroName,
                    style = MaterialTheme.typography.labelSmall,
                    color = TextDim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 110.dp),
                )
            }
        }
    }
}

/**
 * Нормальная панель звука вместо одного ползунка: громкость в процентах,
 * быстрый mute, включение музыки и плавность перехода. Значения применяются
 * сразу, поэтому слышно результат ещё до закрытия окна.
 */
@Composable
private fun SoundDialog(
    vm: AppViewModel,
    settings: Settings,
    musicLabel: String?,
    audioPlaybackState: AudioPlaybackState,
    onToggleAudioPause: () -> Unit,
    onClose: () -> Unit,
    onSpotify: () -> Unit,
) {
    var volume by remember(settings.volume) { mutableStateOf(settings.volume) }
    var lastAudible by remember {
        mutableStateOf(if (settings.volume > 0.02f) settings.volume else 0.75f)
    }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Звук в читалке") },
        text = {
            Column(
                Modifier.widthIn(min = 340.dp, max = 460.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    "Сейчас: ${musicLabel ?: "тишина"}",
                    color = TextDim,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onToggleAudioPause,
                        enabled = audioPlaybackState.isPlaying,
                    ) {
                        Text(if (audioPlaybackState.isPaused) "Продолжить" else "Пауза")
                    }
                    Text(
                        when {
                            audioPlaybackState.isPaused -> "Воспроизведение приостановлено"
                            audioPlaybackState.isPlaying -> "Воспроизводится"
                            else -> "Нет активного трека"
                        },
                        color = TextDim,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                Text(
                    "Громкость: ${(volume * 100).roundToInt()}%",
                    style = MaterialTheme.typography.titleMedium,
                )
                Slider(
                    value = volume,
                    onValueChange = {
                        volume = it
                        if (it > 0.02f) lastAudible = it
                        vm.previewVolume(it)
                    },
                    onValueChangeFinished = { vm.setVolume(volume) },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        val next = if (volume > 0.02f) {
                            lastAudible = volume
                            0f
                        } else {
                            lastAudible
                        }
                        volume = next
                        vm.setVolume(next)
                    }) { Text(if (volume > 0.02f) "Без звука" else "Вернуть звук") }
                    OutlinedButton(onClick = { vm.setMusicEnabled(!settings.musicEnabled) }) {
                        Text(if (settings.musicEnabled) "Выключить музыку" else "Включить музыку")
                    }
                }
                Text(
                    "Плавный переход между треками",
                    color = TextDim,
                    style = MaterialTheme.typography.labelSmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        0 to "Без перехода",
                        1_500 to "1.5 с",
                        3_000 to "3 с",
                        5_000 to "5 с",
                    ).forEach { (ms, label) ->
                        ModeChip(label, settings.musicCrossfadeMs == ms) {
                            vm.setMusicCrossfadeMs(ms)
                        }
                    }
                }
                if (!settings.musicEnabled) {
                    Text(
                        "Музыка выключена. Включи её, чтобы услышать саундтрек главы.",
                        color = Amber,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = { Button(onClick = onClose) { Text("Готово") } },
        dismissButton = { TextButton(onClick = onSpotify) { Text("Spotify ↗") } },
    )
}

@Composable
private fun ModeChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(9.dp))
            .background(if (selected) Accent.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.045f))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 6.dp),
    ) {
        Text(
            label,
            color = if (selected) Accent else TextDim,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

// ------------------------------------------------------------------- текст книги

@Composable
private fun TextReader(vm: AppViewModel, state: ReaderState, settings: Settings) {
    val blocks = state.payload.blocks
    val reduceMotion = AkkordReducedMotion
    // Состояние прокрутки привязано к главе. Без этого при переходе на
    // следующую главу LazyColumn оставался на старой позиции — читалка
    // открывалась не на начале новой главы.
    val listState = remember(state.chapter.id) {
        LazyListState(
            firstVisibleItemIndex = state.chapter.lastPageRead.coerceIn(
                0,
                (blocks.size - 1).coerceAtLeast(0),
            ),
        )
    }

    LaunchedEffect(listState.firstVisibleItemIndex, state.manga.id, state.chapter.id) {
        val visibleIndex = listState.firstVisibleItemIndex.coerceIn(0, (blocks.size - 1).coerceAtLeast(0))
        vm.onPosition(visibleIndex)
        val visibleBlock = blocks.getOrNull(visibleIndex)
        if (visibleBlock != null && (visibleBlock.type == BlockType.PARAGRAPH || visibleBlock.type == BlockType.QUOTE)) {
            vm.speakReaderText(state.manga.id, visibleBlock.text)
        } else {
            vm.stopReaderNarration()
        }
    }

    val bodySize = settings.readerFontSize
    val readerScope = rememberCoroutineScope()
    val bodyStyle = MaterialTheme.typography.bodyLarge.copy(
        fontFamily = ReadingFont,
        fontSize = bodySize.sp,
        lineHeight = (bodySize * settings.lineHeight).sp,
        color = TextMain,
    )

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().background(Ink)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val step = listState.layoutInfo.visibleItemsInfo.size.coerceAtLeast(4)
                val target = when (event.key) {
                    Key.PageDown, Key.DirectionDown, Key.Spacebar ->
                        (listState.firstVisibleItemIndex + step).coerceAtMost(blocks.size)
                    Key.PageUp, Key.DirectionUp ->
                        (listState.firstVisibleItemIndex - step).coerceAtLeast(0)
                    else -> return@onPreviewKeyEvent false
                }
                readerScope.launch {
                    if (reduceMotion) listState.scrollToItem(target)
                    else listState.animateScrollToItem(target)
                }
                true
            },
        contentPadding = PaddingValues(top = 22.dp, bottom = 70.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        itemsIndexed(blocks) { index, block ->
            val base = Modifier
                .widthIn(max = settings.readerTextWidth.dp)
                .fillMaxWidth()
                .padding(horizontal = 40.dp, vertical = 10.dp)

            when (block.type) {
                BlockType.HEADING -> Text(
                    block.text,
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontFamily = ReadingFont,
                        fontSize = (bodySize * 1.4).sp,
                        lineHeight = (bodySize * 1.9).sp,
                    ),
                    color = TextMain,
                    modifier = base.padding(top = 16.dp, bottom = 6.dp),
                )

                BlockType.QUOTE -> Text(
                    block.text,
                    style = bodyStyle.copy(fontStyle = FontStyle.Italic),
                    color = TextDim,
                    modifier = base
                        .clickable { vm.onPosition(index) }
                        .padding(start = 16.dp),
                )

                BlockType.IMAGE -> block.imageRef?.let { ref ->
                    Box(base, contentAlignment = Alignment.Center) {
                        PageImage(ref, Modifier.widthIn(max = 680.dp).fillMaxWidth())
                    }
                }

                BlockType.PARAGRAPH -> Text(
                    block.text,
                    style = bodyStyle,
                    modifier = base.clickable { vm.onPosition(index) },
                )
            }
        }

        item { EndOfChapter(vm, state) }
    }
}

// ------------------------------------------------------------------------- манга

@Composable
private fun WebtoonImageReader(vm: AppViewModel, state: ReaderState) {
    val images = state.payload.images
    val reduceMotion = AkkordReducedMotion
    // Та же причина, что и в текстовой читалке: новая глава должна начинаться
    // со своей сохранённой позиции, а не с позиции предыдущей.
    val listState = remember(state.chapter.id) {
        LazyListState(
            firstVisibleItemIndex = state.chapter.lastPageRead.coerceIn(
                0,
                (images.size - 1).coerceAtLeast(0),
            ),
        )
    }

    LaunchedEffect(listState.firstVisibleItemIndex) {
        vm.onPosition(listState.firstVisibleItemIndex.coerceIn(0, (images.size - 1).coerceAtLeast(0)))
    }

    // Лента тоже должна слушаться клавиатуры: PageUp/PageDown, стрелки и
    // пробел прокручивают её на экран, как в текстовой читалке. Focus нужен
    // ещё и для того, чтобы Esc доходил до корневой панели и закрывал главу.
    val focus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    LaunchedEffect(state.chapter.id) { runCatching { focus.requestFocus() } }

    Box(Modifier.fillMaxSize().background(Surface0)) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize()
                .focusRequester(focus)
                .focusable()
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val step = listState.layoutInfo.visibleItemsInfo.size.coerceAtLeast(1)
                    when (event.key) {
                        Key.PageDown, Key.DirectionDown, Key.Spacebar -> {
                            scope.launch {
                                val target = (listState.firstVisibleItemIndex + step).coerceAtMost(images.size)
                                if (reduceMotion) listState.scrollToItem(target)
                                else listState.animateScrollToItem(target)
                            }
                            true
                        }
                        Key.PageUp, Key.DirectionUp -> {
                            scope.launch {
                                val target = (listState.firstVisibleItemIndex - step).coerceAtLeast(0)
                                if (reduceMotion) listState.scrollToItem(target)
                                else listState.animateScrollToItem(target)
                            }
                            true
                        }
                        else -> false
                    }
                },
            contentPadding = PaddingValues(top = 6.dp, bottom = 46.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            itemsIndexed(images, key = { index, _ -> index }) { _, ref ->
                PageImage(ref, Modifier.widthIn(max = 860.dp).fillMaxWidth())
            }
            item { EndOfChapter(vm, state) }
        }

        Surface(
            Modifier.align(Alignment.TopEnd).padding(14.dp),
            color = Surface3.copy(alpha = 0.92f),
            contentColor = TextMain,
            shape = RoundedCornerShape(10.dp),
        ) {
            Text(
                "${(listState.firstVisibleItemIndex + 1).coerceAtMost(images.size)} / ${images.size}",
                modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

/**
 * Компьютерный режим: одна страница на экран, как в PDF-читалке. Длинные
 * страницы манхвы (вертикальные полосы) можно прокрутить внутри страницы —
 * иначе они ужимались целиком и становились нечитаемыми. Стрелки и кнопки
 * листают страницы, колесо мыши сначала прокручивает страницу, а на её краю
 * переходит к следующей.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun PagedImageReader(vm: AppViewModel, state: ReaderState) {
    val images = state.payload.images
    val reduceMotion = AkkordReducedMotion
    if (images.isEmpty()) return
    val start = state.chapter.lastPageRead.coerceIn(0, images.lastIndex)
    var page by remember(state.chapter.id) { mutableStateOf(start) }
    val focus = remember { FocusRequester() }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()

    fun move(delta: Int) {
        page = (page + delta).coerceIn(0, images.lastIndex)
    }

    fun scrollBy(delta: Int) {
        scope.launch {
            val target = (scroll.value + delta).coerceIn(0, scroll.maxValue)
            if (reduceMotion) scroll.scrollTo(target)
            else scroll.animateScrollTo(target)
        }
    }

    LaunchedEffect(page) {
        vm.onPosition(page)
        scroll.scrollTo(0)
    }
    LaunchedEffect(state.chapter.id) { runCatching { focus.requestFocus() } }

    Box(
        Modifier.fillMaxSize()
            .background(Ink)
            .focusRequester(focus)
            .focusable()
            // Колесо листает страницу, но только когда она уже прокручена
            // до края. Так длинную манхву можно читать сверху вниз.
            .onPointerEvent(PointerEventType.Scroll, pass = PointerEventPass.Initial) { event ->
                val delta = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                val atBottom = scroll.value >= scroll.maxValue
                val atTop = scroll.value <= 0
                if (delta > 0f && atBottom) {
                    move(1)
                    event.changes.forEach { it.consume() }
                } else if (delta < 0f && atTop) {
                    move(-1)
                    event.changes.forEach { it.consume() }
                }
            }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) {
                    false
                } else {
                    when (event.key) {
                        Key.DirectionRight, Key.PageDown, Key.Spacebar -> {
                            move(1); true
                        }
                        Key.DirectionLeft, Key.PageUp -> {
                            move(-1); true
                        }
                        Key.DirectionDown -> {
                            scrollBy(260); true
                        }
                        Key.DirectionUp -> {
                            scrollBy(-260); true
                        }
                        else -> false
                    }
                }
            },
    ) {
        Column(
            Modifier.fillMaxSize()
                .verticalScroll(scroll)
                .padding(start = 62.dp, end = 62.dp, top = 8.dp, bottom = 58.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Top,
        ) {
            PageImage(images[page], Modifier.widthIn(max = 920.dp).fillMaxWidth())
        }

        PagedArrow("‹", Modifier.align(Alignment.CenterStart).padding(start = 10.dp)) { move(-1) }
        PagedArrow("›", Modifier.align(Alignment.CenterEnd).padding(end = 10.dp)) { move(1) }

        Surface(
            Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp),
            color = Surface3.copy(alpha = 0.94f),
            contentColor = TextMain,
            shape = RoundedCornerShape(14.dp),
            shadowElevation = 8.dp,
        ) {
            Row(
                Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TextButton(onClick = { vm.stepChapter(-1) }) { Text("← Глава") }
                Text(
                    "${page + 1} / ${images.size}",
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 10.dp),
                )
                TextButton(onClick = { move(-1) }, enabled = page > 0) { Text("‹ Страница") }
                TextButton(onClick = { move(1) }, enabled = page < images.lastIndex) { Text("Страница ›") }
                TextButton(onClick = { vm.stepChapter(1) }) { Text("Глава →") }
                TextButton(onClick = { vm.closeReader() }) { Text("Назад") }
            }
        }
    }
}

@Composable
private fun PagedArrow(glyph: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        modifier = modifier.size(44.dp).clip(CircleShape).clickable(onClick = onClick),
        color = Surface3.copy(alpha = 0.86f),
        contentColor = TextMain,
        shape = CircleShape,
        shadowElevation = 6.dp,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(glyph, fontSize = 26.sp, fontWeight = FontWeight.Medium)
        }
    }
}

// ------------------------------------------------------------------ конец главы

@Composable
private fun EndOfChapter(vm: AppViewModel, state: ReaderState) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 34.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Конец главы", style = MaterialTheme.typography.headlineSmall, color = TextMain)
        Text(
            state.chapter.name,
            color = TextDim,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = { vm.stepChapter(-1) }) { Text("← Предыдущая") }
            Button(onClick = { vm.stepChapter(1) }) { Text("Следующая →") }
            OutlinedButton(
                onClick = { vm.closeReader() },
                modifier = Modifier.testTag("reader-close-end"),
            ) { Text("Закрыть читалку") }
        }
    }
}

// ------------------------------------------------------------------ помощник

/**
 * Локальный помощник читателя. Показывает только то, что разрешено защитой
 * от спойлеров: при включённой настройке — главы до текущей включительно.
 */
@Composable
private fun AssistantDialog(vm: AppViewModel, mangaTitle: String, onClose: () -> Unit) {
    val assistant by vm.assistant.collectAsState()
    val busy by vm.assistantBusy.collectAsState()
    val status by vm.assistantStatus.collectAsState()
    val answer by vm.assistantAnswer.collectAsState()
    val questionBusy by vm.assistantQuestionBusy.collectAsState()
    val appState by vm.repo.state.collectAsState()
    var question by remember { mutableStateOf("") }

    val knownHero = assistant?.knownCharacters?.firstOrNull { it.name.isNotBlank() }
    val mentionedHero = assistant?.characters?.firstOrNull()
    val heroName = knownHero?.name?.takeIf { it.isNotBlank() }
        ?: mentionedHero?.name?.takeIf { it.isNotBlank() }
        ?: mangaTitle
    val heroRole = knownHero?.role?.takeIf { it.isNotBlank() } ?: "Герой книги"
    val heroNote = knownHero?.description?.takeIf { it.isNotBlank() }
        ?: "Портрет собран по имени и событиям прочитанных глав."
    val memoryChapters = mentionedHero?.chapters.orEmpty()

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Помощник по книге") },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Герой, от лица которого говорит помощник. Портрет
                // детерминированный: один и тот же персонаж выглядит одинаково.
                Row(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(Surface2)
                        .border(1.dp, Border, RoundedCornerShape(8.dp))
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(11.dp),
                ) {
                    HeroPortrait(heroName, Modifier.size(54.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(heroName, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(heroRole, color = Accent2, style = MaterialTheme.typography.labelMedium)
                        Text(
                            heroNote,
                            color = TextDim,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            buildString {
                                append("Память: ")
                                append(assistant?.visibleChapters ?: 0)
                                append(" глав")
                                mentionedHero?.let { append(" · ${it.mentions} упоминаний") }
                                if (memoryChapters.isNotEmpty()) {
                                    append(" · ")
                                    append(memoryChapters.takeLast(2).joinToString(", "))
                                }
                            },
                            color = TextDim,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (appState.settings.spoilerProtection) {
                    Text(
                        assistant?.let {
                            "Защита от спойлеров: учтены прочитанные главы и текущая страница; " +
                                "доступно ${it.visibleChapters} из ${it.totalChapters} глав"
                        } ?: "Защита от спойлеров включена: будущие главы и страницы не используются",
                        color = Accent2,
                        style = MaterialTheme.typography.labelMedium,
                    )
                } else {
                    Text(
                        "Защита от спойлеров выключена — помощник может использовать все главы.",
                        color = Amber,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }

                if (busy && assistant == null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text("Анализирую доступные главы…", color = TextDim)
                    }
                }

                assistant?.let { result -> AssistantBody(result) }

                status?.takeIf { it.isNotBlank() }?.let {
                    Text(it, color = TextDim, style = MaterialTheme.typography.labelSmall)
                }
                HorizontalDivider(color = Surface2)
                Text("Задать вопрос по прочитанному", style = MaterialTheme.typography.titleSmall)
                OutlinedTextField(
                    value = question,
                    onValueChange = { question = it.take(600) },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Например: почему герой доверился Каю?") },
                    singleLine = true,
                    enabled = !questionBusy,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            vm.askAssistant(question)
                            question = ""
                        },
                        enabled = question.isNotBlank() && !questionBusy,
                    ) { Text(if (questionBusy) "Отвечаю…" else "Спросить помощника") }
                    if (questionBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                }
                answer?.takeIf { it.isNotBlank() }?.let { response ->
                    Text("Ответ помощника", style = MaterialTheme.typography.titleSmall)
                    Text(response, color = TextMain, style = MaterialTheme.typography.bodyMedium)
                }
                Text(
                    "Базовая сводка и поиск персонажей выполняются локальными правилами. Если Ollama доступна, " +
                        "Story Intelligence дополняет их анализом текста или выборки страниц; вопросы помощнику тоже обрабатывает локальная модель.",
                    color = TextDim,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        },
        confirmButton = { Button(onClick = onClose) { Text("Готово") } },
        dismissButton = {
            TextButton(onClick = { vm.analyzeReading() }, enabled = !busy) {
                Text(if (busy) "Считаю…" else "Пересчитать")
            }
        },
    )
}

@Composable
private fun AssistantBody(result: ReadingAssistant) {
    Text("Краткое содержание", style = MaterialTheme.typography.titleSmall)
    Text(result.summary, color = TextMain, style = MaterialTheme.typography.bodyMedium)

    Text("Предыдущие события", style = MaterialTheme.typography.titleSmall)
    Text(result.recap, color = TextDim, style = MaterialTheme.typography.bodySmall)

    result.storyAnalysis?.let { analysis ->
        if (analysis.events.isNotEmpty()) {
            Text("События текущей главы", style = MaterialTheme.typography.titleSmall)
            analysis.events.forEach { event ->
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        "${event.title} · важность ${event.importance}/5",
                        color = TextMain,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(event.description, color = TextDim, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (analysis.themes.isNotEmpty()) {
            Text("Темы", style = MaterialTheme.typography.titleSmall)
            Text(analysis.themes.joinToString(" · "), color = TextDim, style = MaterialTheme.typography.bodySmall)
        }
        Text(
            "Источник анализа: ${if (analysis.source == "vision") "Vision · выборка страниц" else "текст главы"} · " +
                "модель ${analysis.model}",
            color = TextDim,
            style = MaterialTheme.typography.labelSmall,
        )
    }

    if (result.knownCharacters.isNotEmpty()) {
        Text("Персонажи произведения", style = MaterialTheme.typography.titleSmall)
        result.knownCharacters.forEach { character ->
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    if (character.role.isNotBlank()) "${character.name} · ${character.role}" else character.name,
                    color = TextMain,
                    style = MaterialTheme.typography.bodySmall,
                )
                if (character.description.isNotBlank()) {
                    Text(character.description, color = TextDim, style = MaterialTheme.typography.bodySmall)
                }
                if (character.traits.isNotEmpty()) {
                    Text(character.traits.joinToString(" · "), color = Accent2, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    } else if (result.characters.isNotEmpty()) {
        Text("Персонажи", style = MaterialTheme.typography.titleSmall)
        result.characters.forEach { character ->
            Text(
                buildString {
                    append(character.name)
                    append(" · упоминаний: ").append(character.mentions)
                    if (character.chapters.isNotEmpty()) append(" · ").append(character.chapters.joinToString(", "))
                },
                color = TextMain,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }

    val detailedLore = result.knownLore
    if (detailedLore.isNotEmpty()) {
        Text("Мир и термины", style = MaterialTheme.typography.titleSmall)
        detailedLore.forEach { entry ->
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    if (entry.category.isNotBlank()) "${entry.term} · ${entry.category}" else entry.term,
                    color = TextMain,
                    style = MaterialTheme.typography.bodySmall,
                )
                if (entry.description.isNotBlank()) {
                    Text(entry.description, color = TextDim, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    } else if (result.lore.isNotEmpty()) {
        Text("Термины и мир", style = MaterialTheme.typography.titleSmall)
        Text(result.lore.joinToString(" · ") { "${it.term} (${it.mentions})" }, color = TextDim, style = MaterialTheme.typography.bodySmall)
    }

    val storyRelations = result.storyAnalysis?.relationships.orEmpty()
    if (storyRelations.isNotEmpty()) {
        Text("Отношения персонажей", style = MaterialTheme.typography.titleSmall)
        storyRelations.forEach { relation ->
            Text(
                "${relation.first} — ${relation.second}: ${relation.description}",
                color = TextDim,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    } else if (result.relationships.isNotEmpty()) {
        Text("Связи", style = MaterialTheme.typography.titleSmall)
        result.relationships.forEach { relation ->
            Text(
                "${relation.first} — ${relation.second} · рядом в главах: ${relation.mentions}",
                color = TextDim,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }

    if (result.storyAnalysis == null && result.characters.isEmpty() && result.lore.isEmpty() && result.relationships.isEmpty()) {
        Text(
            "Для этой главы пока мало текста. Для манги можно включить локальную vision-модель Ollama; анализ использует ограниченную выборку страниц.",
            color = TextDim,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

// ------------------------------------------------------------------ помощник


