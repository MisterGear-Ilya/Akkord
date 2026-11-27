package dev.akkord.ui

import androidx.compose.animation.AnimatedVisibility
import dev.akkord.audio.CodeNarrator
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

@Composable
fun App(vm: AppViewModel, onToggleFullscreen: (() -> Unit)? = null) {
    val state by vm.repo.state.collectAsState()
    val screen by vm.screen.collectAsState()
    val detail by vm.detail.collectAsState()
    val message by vm.message.collectAsState()
    val network by vm.network.collectAsState()
    val playback by vm.audioPlaybackState.collectAsState()
    val pendingTitleReading by vm.pendingTitleReading.collectAsState()
    var commandPaletteOpen by remember { mutableStateOf(false) }
    val rootFocus = remember { FocusRequester() }

    AkkordTheme(state.settings) {
        Box(
            Modifier.fillMaxSize()
                .background(Brush.verticalGradient(listOf(Ink, Surface0.copy(alpha = 0.92f))))
                .focusRequester(rootFocus)
                .onPreviewKeyEvent { event ->
                    when {
                        event.type == KeyEventType.KeyDown && event.key == Key.F11 &&
                            onToggleFullscreen != null -> {
                            onToggleFullscreen()
                            true
                        }
                        event.type == KeyEventType.KeyDown && event.isCtrlPressed && event.key == Key.K -> {
                            commandPaletteOpen = true
                            true
                        }
                        else -> false
                    }
                }
                .focusable(),
        ) {
            LaunchedEffect(Unit) { runCatching { rootFocus.requestFocus() } }

            BoxWithConstraints(Modifier.fillMaxSize()) {
                // Фирменный фон: глубокая база и два мягких цветовых пятна.
                Box(
                    Modifier.align(Alignment.TopEnd).offset(x = 150.dp, y = (-180).dp).size(520.dp)
                        .clip(CircleShape)
                        .background(Brush.radialGradient(listOf(Accent.copy(alpha = 0.20f), Color.Transparent))),
                )
                Box(
                    Modifier.align(Alignment.BottomStart).offset(x = (-190).dp, y = 170.dp).size(480.dp)
                        .clip(CircleShape)
                        .background(Brush.radialGradient(listOf(Accent2.copy(alpha = 0.13f), Color.Transparent))),
                )
                val compact = state.settings.compactSidebar || maxWidth < 960.dp
                Row(
                    Modifier.fillMaxSize().padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    NavigationSidebar(vm, screen, compact)
                    Surface(
                        modifier = Modifier.fillMaxSize().weight(1f),
                        shape = RoundedCornerShape(19.dp),
                        color = MaterialTheme.colorScheme.background,
                        border = androidx.compose.foundation.BorderStroke(1.dp, Border.copy(alpha = 0.78f)),
                    ) {
                        Column(Modifier.fillMaxSize()) {
                            if (screen != Screen.Reader) {
                                AppTopBar(
                                    screen = screen,
                                    detailTitle = detail?.let(::displayTitle),
                                    networkLabel = when (network) {
                                        NetworkState.CHECKING -> "Проверка сети"
                                        NetworkState.ONLINE -> "Онлайн"
                                        NetworkState.OFFLINE -> "Офлайн"
                                        null -> "Сеть не проверена"
                                    },
                                    openPalette = { commandPaletteOpen = true },
                                    openSettings = { vm.go(Screen.Settings) },
                                    toggleFullscreen = onToggleFullscreen,
                                )
                            }
                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                when (val current = screen) {
                                    Screen.Home -> HomeScreen(vm, state)
                                    Screen.Library -> LibraryScreen(vm, state)
                                    Screen.Browse -> BrowseScreen(vm, state)
                                    Screen.History -> HistoryScreen(vm, state)
                                    Screen.Bookmarks -> BookmarksScreen(vm, state)
                                    Screen.NewChapters -> NewChaptersScreen(vm, state)
                                    Screen.Settings -> SettingsScreen(vm, state)
                                    Screen.Reader -> ReaderScreen(vm)
                                    is Screen.MangaDetail -> if (detail != null) MangaDetailScreen(vm, detail!!, state) else LibraryScreen(vm, state)
                                    is Screen.SourceCatalog -> CatalogScreen(vm, current.sourceId, state)
                                    Screen.GlobalSearch -> GlobalSearchScreen(vm, state)
                                }
                            }
                            val showMiniPlayer = screen != Screen.Reader &&
                                state.settings.showMiniPlayer && playback.currentTitle != null
                            if (AkkordReducedMotion) {
                                if (showMiniPlayer) {
                                    MiniPlayer(
                                        title = playback.currentTitle.orEmpty(),
                                        isPlaying = playback.isPlaying,
                                        isPaused = playback.isPaused,
                                        onToggle = vm::toggleAudioPause,
                                        onStop = vm::stopPreview,
                                    )
                                }
                            } else {
                                AnimatedVisibility(
                                    visible = showMiniPlayer,
                                    enter = fadeIn() + slideInVertically { it / 3 },
                                    exit = fadeOut() + slideOutVertically { it / 3 },
                                ) {
                                    MiniPlayer(
                                        title = playback.currentTitle.orEmpty(),
                                        isPlaying = playback.isPlaying,
                                        isPaused = playback.isPaused,
                                        onToggle = vm::toggleAudioPause,
                                        onStop = vm::stopPreview,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            pendingTitleReading?.let { request ->
                TitleReadingModeDialog(
                    request = request,
                    onSelect = vm::confirmTitleReadingMode,
                    onDismiss = vm::dismissTitleReadingMode,
                )
            }

            if (commandPaletteOpen) {
                CommandPaletteDialog(
                    vm = vm,
                    screen = screen,
                    state = state,
                    onDismiss = { commandPaletteOpen = false },
                )
            }

            if (!message.isNullOrBlank()) {
                LaunchedEffect(message) {
                    delay(4200)
                    vm.clearMessage()
                }
                Surface(
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 26.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = Surface3,
                    contentColor = TextMain,
                    shadowElevation = 12.dp,
                ) {
                    Text(message!!, modifier = Modifier.padding(horizontal = 20.dp, vertical = 13.dp))
                }
            }
        }
    }
}

@Composable
private fun TitleReadingModeDialog(
    request: PendingTitleReadingRequest,
    onSelect: (TitleReadingMode) -> Unit,
    onDismiss: () -> Unit,
) {
    var selected by remember(request.manga.id) { mutableStateOf(TitleReadingMode.AI_SILENT) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Как читать «${request.manga.title}»?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Выбери режим для этого произведения. Выбор сохранится и не будет спрашиваться при каждом открытии.", color = TextDim)
                TitleReadingMode.entries.forEach { mode ->
                    Surface(
                        modifier = Modifier.fillMaxWidth().clickable { selected = mode },
                        color = if (selected == mode) Accent.copy(alpha = 0.15f) else Surface1,
                        shape = RoundedCornerShape(11.dp),
                        border = androidx.compose.foundation.BorderStroke(
                            if (selected == mode) 1.5.dp else 1.dp,
                            if (selected == mode) Accent else Border,
                        ),
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(mode.title, color = TextMain, fontWeight = FontWeight.SemiBold)
                            Text(mode.description, color = TextDim, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                if (request.manga.format != dev.akkord.core.MangaFormat.BOOK) {
                    Text("Для манхвы озвучка требует распознанного текста (OCR). Если источник отдаёт только изображения, голосовое чтение страниц пока недоступно.", color = Amber, style = MaterialTheme.typography.labelSmall)
                }
                if (!CodeNarrator.isSupported()) {
                    Text("Системная озвучка этой версии доступна в Windows.", color = Amber, style = MaterialTheme.typography.labelSmall)
                }
            }
        },
        confirmButton = { Button(onClick = { onSelect(selected) }) { Text("Продолжить") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
private fun AppTopBar(
    screen: Screen,
    detailTitle: String?,
    networkLabel: String,
    openPalette: () -> Unit,
    openSettings: () -> Unit,
    toggleFullscreen: (() -> Unit)? = null,
) {
    val title = when (screen) {
        Screen.Home -> "Главная"
        Screen.Library -> "Моя библиотека"
        Screen.Browse -> "Источники"
        Screen.History -> "История чтения"
        Screen.Bookmarks -> "Закладки"
        Screen.NewChapters -> "Новые главы"
        Screen.Settings -> "Настройки"
        Screen.Reader -> "Чтение"
        Screen.GlobalSearch -> "Поиск по каталогам"
        is Screen.MangaDetail -> detailTitle ?: "Произведение"
        is Screen.SourceCatalog -> "Каталог источника"
    }
    val subtitle = when (screen) {
        Screen.Home -> "Твоё пространство для чтения и атмосферы"
        Screen.Library -> "Все произведения и прогресс в одном месте"
        Screen.Browse, is Screen.SourceCatalog, Screen.GlobalSearch -> "Открывай новые истории в подключённых каталогах"
        Screen.Settings -> "Настрой Akkord под себя"
        else -> "Твоя библиотека · твоя история"
    }

    Row(
        Modifier.fillMaxWidth().padding(start = 24.dp, end = 20.dp, top = 14.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = TextDim, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Surface(
            color = Surface2.copy(alpha = 0.72f),
            shape = RoundedCornerShape(50),
        ) {
            Row(
                Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Box(
                    Modifier.size(7.dp).clip(CircleShape)
                        .background(if (networkLabel == "Онлайн") Success else if (networkLabel == "Офлайн") Amber else Accent),
                )
                Text(networkLabel, color = TextDim, style = MaterialTheme.typography.labelSmall)
            }
        }
        OutlinedButton(onClick = openPalette, shape = RoundedCornerShape(12.dp)) {
            Text("⌕  Поиск", fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(7.dp))
            Text("Ctrl K", color = TextDim, style = MaterialTheme.typography.labelSmall)
        }
        if (toggleFullscreen != null) {
            OutlinedButton(
                onClick = toggleFullscreen,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.semantics { contentDescription = "Полноэкранный режим, F11" },
            ) {
                Text("⛶", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(6.dp))
                Text("F11", color = TextDim, style = MaterialTheme.typography.labelSmall)
            }
        }
        TextButton(
            onClick = openSettings,
            modifier = Modifier.semantics { contentDescription = "Открыть настройки" },
        ) {
            Text("⚙", fontSize = 18.sp, color = Accent)
        }
    }
}

@Composable
private fun NavigationSidebar(vm: AppViewModel, screen: Screen, compact: Boolean) {
    val width = if (compact) 76.dp else 224.dp
    Column(
        Modifier.width(width).fillMaxHeight()
            .clip(RoundedCornerShape(18.dp))
            .background(Surface0)
            .border(1.dp, Border.copy(alpha = 0.85f), RoundedCornerShape(18.dp))
            .padding(if (compact) 9.dp else 14.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (compact) Arrangement.Center else Arrangement.spacedBy(11.dp),
        ) {
            Box(
                Modifier.size(42.dp).clip(RoundedCornerShape(14.dp))
                    .background(Brush.linearGradient(listOf(Accent, Accent2))),
                contentAlignment = Alignment.Center,
            ) {
                Text("A", fontSize = 25.sp, color = Ink, fontWeight = FontWeight.Black)
            }
            if (!compact) {
                Column {
                    Text("AKKORD", fontWeight = FontWeight.ExtraBold, letterSpacing = 1.5.sp, fontSize = 15.sp)
                    Text("READ · FEEL · LISTEN", color = TextDim, fontSize = 9.sp, letterSpacing = 1.sp)
                }
            }
        }
        Spacer(Modifier.height(24.dp))
        SidebarGroupLabel("ПРОСТРАНСТВО", compact)
        SidebarItem("⌂", "Главная", screen is Screen.Home, compact) { vm.go(Screen.Home) }
        SidebarItem("▤", "Моя библиотека", screen is Screen.Library || screen is Screen.Reader || screen is Screen.MangaDetail, compact) { vm.go(Screen.Library) }
        SidebarItem("◈", "Источники", screen is Screen.Browse || screen is Screen.SourceCatalog, compact) { vm.go(Screen.Browse) }
        SidebarItem("⌕", "Глобальный поиск", screen is Screen.GlobalSearch, compact) { vm.openGlobalSearch() }
        Spacer(Modifier.height(12.dp))
        SidebarGroupLabel("МОЯ АКТИВНОСТЬ", compact)
        SidebarItem("◷", "История чтения", screen is Screen.History, compact) { vm.go(Screen.History) }
        SidebarItem("★", "Закладки", screen is Screen.Bookmarks, compact) { vm.go(Screen.Bookmarks) }
        SidebarItem(
            glyph = "✦",
            label = "Новинки",
            selected = screen is Screen.NewChapters,
            compact = compact,
            badge = vm.newChaptersCount(),
            onClick = { vm.openNewChapters() },
        )
        Spacer(Modifier.weight(1f))
        if (!compact) {
            Surface(color = Color.White.copy(alpha = 0.055f), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text("LOCAL FIRST", color = Accent2, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    Spacer(Modifier.height(4.dp))
                    Text("Книги, главы и настройки хранятся на этом устройстве.", color = TextDim, fontSize = 11.sp, lineHeight = 16.sp)
                }
            }
            Spacer(Modifier.height(10.dp))
        }
        SidebarItem("⚙", "Настройки", screen is Screen.Settings, compact) { vm.go(Screen.Settings) }
        if (compact) {
            Spacer(Modifier.height(6.dp))
            Text("v1.8", color = TextDim, style = MaterialTheme.typography.labelSmall, modifier = Modifier.align(Alignment.CenterHorizontally))
        }
    }
}

@Composable
private fun SidebarGroupLabel(label: String, compact: Boolean) {
    if (!compact) {
        Text(
            label,
            color = TextDim,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.15.sp,
            modifier = Modifier.padding(start = 11.dp, bottom = 7.dp, top = 2.dp),
        )
    }
}

@Composable
private fun SidebarItem(
    glyph: String,
    label: String,
    selected: Boolean,
    compact: Boolean = false,
    badge: Int = 0,
    onClick: () -> Unit,
) {
    val background = if (selected) Accent.copy(alpha = 0.17f) else Color.Transparent
    val foreground = if (selected) Accent else TextDim
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(12.dp))
            .background(background).clickable(onClick = onClick)
            .semantics { contentDescription = label }
            .padding(horizontal = if (compact) 0.dp else 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (compact) Arrangement.Center else Arrangement.spacedBy(11.dp),
    ) {
        Box(
            Modifier.size(29.dp).clip(RoundedCornerShape(9.dp))
                .background(if (selected) Accent.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.045f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(glyph, color = foreground, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        }
        if (!compact) {
            Text(
                label,
                color = if (selected) TextMain else TextDim,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (badge > 0) {
                Box(Modifier.clip(RoundedCornerShape(50)).background(Accent).padding(horizontal = 7.dp, vertical = 1.dp)) {
                    Text("$badge", color = Ink, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            } else if (selected) {
                Box(Modifier.size(5.dp).clip(CircleShape).background(Accent))
            }
        } else if (badge > 0) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(Accent).align(Alignment.Top))
        }
    }
}

@Composable
private fun MiniPlayer(
    title: String,
    isPlaying: Boolean,
    isPaused: Boolean,
    onToggle: () -> Unit,
    onStop: () -> Unit,
) {
    Surface(
        Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 13.dp, top = 6.dp),
        color = Surface1,
        shape = RoundedCornerShape(14.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Border.copy(alpha = 0.72f)),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            Box(
                Modifier.size(34.dp).clip(RoundedCornerShape(10.dp))
                    .background(Brush.linearGradient(listOf(Accent.copy(alpha = 0.30f), Accent2.copy(alpha = 0.18f)))),
                contentAlignment = Alignment.Center,
            ) { Text("♫", color = Accent2, fontSize = 18.sp) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(title, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    when {
                        isPaused -> "На паузе"
                        isPlaying -> "Сейчас играет"
                        else -> "Завершение воспроизведения"
                    },
                    color = TextDim,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            TextButton(onClick = onToggle, enabled = isPlaying || isPaused) {
                Text(if (isPaused) "▶ Продолжить" else "Ⅱ Пауза")
            }
            TextButton(onClick = onStop) { Text("Остановить", color = TextDim) }
        }
    }
}
