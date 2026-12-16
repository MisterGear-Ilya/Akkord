package dev.akkord.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import dev.akkord.audio.AudioPlaybackState
import dev.akkord.audio.CodeNarrator
import dev.akkord.auth.Account
import dev.akkord.core.LibraryStatus
import dev.akkord.core.Manga
import dev.akkord.data.AppState
import dev.akkord.data.groupLibrary
import dev.akkord.data.progressOf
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
    val aiStatus by vm.aiStatus.collectAsState()
    val accountDialogOpen by vm.accountDialogOpen.collectAsState()
    var commandPaletteOpen by remember { mutableStateOf(false) }
    val rootFocus = remember { FocusRequester() }
    val saveableStateHolder = rememberSaveableStateHolder()

    // История переходов между экранами (Назад / Вперёд в верхней панели).
    val navHistory = remember { mutableStateListOf<Screen>(Screen.Home) }
    var navIndex by remember { mutableIntStateOf(0) }
    var navigatingHistory by remember { mutableStateOf(false) }

    LaunchedEffect(screen) {
        if (navigatingHistory) {
            navigatingHistory = false
        } else if (navHistory.getOrNull(navIndex) != screen) {
            while (navHistory.lastIndex > navIndex) {
                navHistory.removeAt(navHistory.lastIndex)
            }
            navHistory.add(screen)
            navIndex = navHistory.lastIndex
        }
    }

    val canGoBack = navIndex > 0
    val canGoForward = navIndex < navHistory.lastIndex

    fun goBack() {
        if (canGoBack) {
            navigatingHistory = true
            navIndex -= 1
            vm.go(navHistory[navIndex])
        }
    }

    fun goForward() {
        if (canGoForward) {
            navigatingHistory = true
            navIndex += 1
            vm.go(navHistory[navIndex])
        }
    }

    val lastRead = remember(state.history, state.mangas) {
        state.history.firstOrNull()?.let { entry ->
            state.mangas.firstOrNull { it.id == entry.mangaId }
        }
    }

    fun toggleSidebar() {
        vm.setSettings(state.settings.copy(compactSidebar = !state.settings.compactSidebar))
    }

    AkkordTheme(state.settings) {
        Box(
            Modifier.fillMaxSize()
                .background(Ink)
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
                        event.type == KeyEventType.KeyDown && event.isCtrlPressed && event.key == Key.B -> {
                            toggleSidebar()
                            true
                        }
                        event.type == KeyEventType.KeyDown && event.isAltPressed && event.key == Key.DirectionLeft -> {
                            goBack()
                            true
                        }
                        event.type == KeyEventType.KeyDown && event.isAltPressed && event.key == Key.DirectionRight -> {
                            goForward()
                            true
                        }
                        else -> false
                    }
                }
                .focusable(),
        ) {
            LaunchedEffect(Unit) { runCatching { rootFocus.requestFocus() } }

            BoxWithConstraints(Modifier.fillMaxSize()) {
                val mobile = maxWidth < 700.dp
                val compact = state.settings.compactSidebar || maxWidth < 1000.dp

                Column(Modifier.fillMaxSize()) {
                    if (screen != Screen.Reader) {
                        WorkbenchTopBar(
                            vm = vm,
                            screen = screen,
                            detailTitle = detail?.let(::displayTitle),
                            network = network,
                            playback = playback,
                            account = state.account,
                            canGoBack = canGoBack,
                            canGoForward = canGoForward,
                            onBack = ::goBack,
                            onForward = ::goForward,
                            onToggleSidebar = ::toggleSidebar,
                            onAccount = { vm.openAccountDialog() },
                            openPalette = { commandPaletteOpen = true },
                            openSettings = { vm.go(Screen.Settings) },
                            toggleFullscreen = onToggleFullscreen,
                            mobile = mobile,
                        )
                    }

                    Row(Modifier.weight(1f).fillMaxWidth()) {
                        if (!mobile && screen != Screen.Reader) {
                            WorkbenchSidebar(
                                vm = vm,
                                screen = screen,
                                compact = compact,
                                state = state,
                                lastRead = lastRead,
                                onToggleCompact = ::toggleSidebar,
                            )
                        }
                        Box(Modifier.weight(1f).fillMaxHeight().background(Ink)) {
                            WorkbenchBackdrop()
                            AkkordAuroraBackdrop(
                                Modifier.fillMaxSize(),
                                visible = screen != Screen.Reader,
                            )
                            Column(Modifier.fillMaxSize()) {
                                Box(Modifier.weight(1f).fillMaxWidth()) {
                                    saveableStateHolder.SaveableStateProvider(screenStateKey(screen)) {
                                        when (val current = screen) {
                                            Screen.Home -> HomeScreen(vm, state)
                                            Screen.Library -> LibraryScreen(vm, state)
                                            Screen.Browse -> BrowseScreen(vm, state)
                                            Screen.History -> HistoryScreen(vm, state)
                                            Screen.Bookmarks -> BookmarksScreen(vm, state)
                                            Screen.NewChapters -> NewChaptersScreen(vm, state)
                                            Screen.Settings -> SettingsScreen(vm, state)
                                            Screen.AdminAiLab -> AdminAiLabScreen(vm, state)
                                            Screen.Reader -> ReaderScreen(vm)
                                            is Screen.MangaDetail -> if (detail != null) {
                                                MangaDetailScreen(vm, detail!!, state)
                                            } else {
                                                LibraryScreen(vm, state)
                                            }
                                            is Screen.SourceCatalog -> CatalogScreen(vm, current.sourceId, state)
                                            Screen.GlobalSearch -> GlobalSearchScreen(vm, state)
                                        }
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
                                            source = playback.source,
                                            detail = playback.detail,
                                            error = playback.error,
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
                                            source = playback.source,
                                            detail = playback.detail,
                                            error = playback.error,
                                            onToggle = vm::toggleAudioPause,
                                            onStop = vm::stopPreview,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (mobile && screen != Screen.Reader) {
                        MobileBottomBar(
                            screen = screen,
                            onGo = vm::go,
                            onSearch = vm::openGlobalSearch,
                        )
                    } else if (!mobile && screen != Screen.Reader) {
                        WorkbenchStatusBar(
                            state = state,
                            network = network,
                            aiStatus = aiStatus,
                            onOpenPalette = { commandPaletteOpen = true },
                        )
                    }
                }
            }

            pendingTitleReading?.let { request ->
                TitleReadingModeDialog(
                    request = request,
                    aiEnabled = state.settings.aiEnabled,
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

            if (accountDialogOpen) {
                AccountDialog(vm = vm, onClose = vm::closeAccountDialog)
            }

            if (!message.isNullOrBlank()) {
                LaunchedEffect(message) {
                    delay(4200)
                    vm.clearMessage()
                }
                Toast(message!!, Modifier.align(Alignment.BottomCenter).padding(bottom = 36.dp))
            }
        }
    }
}

@Composable
internal fun TitleReadingModeDialog(
    request: PendingTitleReadingRequest,
    aiEnabled: Boolean,
    initialMode: TitleReadingMode = TitleReadingMode.PLAIN,
    confirmLabel: String = "Начать чтение",
    onSelect: (TitleReadingMode) -> Unit,
    onDismiss: () -> Unit,
) {
    var selected by remember(request.manga.id, initialMode) { mutableStateOf(initialMode) }
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.92f).widthIn(max = 640.dp),
            color = Surface1,
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(1.dp, Border.copy(alpha = 0.75f)),
            shadowElevation = 24.dp,
        ) {
            Column(
                Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Выбор чтения", style = MaterialTheme.typography.displaySmall)
                        Text(
                            "«${request.manga.title}»",
                            color = TextDim,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    KeyCap("ESC")
                }

                Text(
                    "Как открыть эту главу? Выбор сохранится для произведения и его можно изменить в карточке.",
                    color = TextDim,
                    style = MaterialTheme.typography.bodySmall,
                )

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ReadingChoiceCard(
                        mode = TitleReadingMode.PLAIN,
                        selected = selected == TitleReadingMode.PLAIN,
                        onSelect = { selected = TitleReadingMode.PLAIN },
                        modifier = Modifier.weight(1f),
                    )
                    ReadingChoiceCard(
                        mode = TitleReadingMode.AI_SILENT,
                        selected = selected == TitleReadingMode.AI_SILENT,
                        onSelect = { selected = TitleReadingMode.AI_SILENT },
                        modifier = Modifier.weight(1f),
                    )
                }

                Text("Дополнительно", color = TextDim, style = MaterialTheme.typography.labelMedium)

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ReadingChoiceRow(
                        mode = TitleReadingMode.AI_WITH_VOICE,
                        selected = selected == TitleReadingMode.AI_WITH_VOICE,
                        onSelect = { selected = TitleReadingMode.AI_WITH_VOICE },
                    )
                    ReadingChoiceRow(
                        mode = TitleReadingMode.VOICE_ONLY,
                        selected = selected == TitleReadingMode.VOICE_ONLY,
                        onSelect = { selected = TitleReadingMode.VOICE_ONLY },
                    )
                }

                val notices = buildList {
                    if (selected.usesAi && !aiEnabled) {
                        add("ИИ выключен в настройках. Глава откроется, но атмосфера будет выбрана правилами.")
                    }
                    if (selected.usesVoice && !CodeNarrator.isSupported()) {
                        add("Системная озвучка доступна только в Windows.")
                    }
                    if (selected.usesVoice && request.manga.format != dev.akkord.core.MangaFormat.BOOK) {
                        add("Для манги и манхвы озвучка требует распознанного текста (OCR). Если источник отдаёт только изображения, голос будет недоступен.")
                    }
                }
                if (notices.isNotEmpty()) {
                    Surface(
                        color = Amber.copy(alpha = 0.08f),
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(1.dp, Amber.copy(alpha = 0.25f)),
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            notices.forEach { notice ->
                                Text(notice, color = Amber, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }

                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        "Позже: карточка произведения → «Способ чтения»",
                        color = TextDim,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = onDismiss,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    ) { Text("Отмена") }
                    Button(
                        onClick = { onSelect(selected) },
                        shape = ControlShape,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        AkkordIcon(Glyph.PLAY, Modifier.size(12.dp), MaterialTheme.colorScheme.onPrimary)
                        Spacer(Modifier.width(6.dp))
                        Text(confirmLabel)
                    }
                }
            }
        }
    }
}

@Composable
private fun ReadingChoiceCard(
    mode: TitleReadingMode,
    selected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.height(138.dp).clickable(onClick = onSelect),
        color = if (selected) Accent.copy(alpha = 0.10f) else Surface0,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) Accent else Border),
    ) {
        Column(
            Modifier.fillMaxSize().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(28.dp).clip(RoundedCornerShape(6.dp))
                        .background(if (selected) Accent.copy(alpha = 0.18f) else Surface2),
                    contentAlignment = Alignment.Center,
                ) {
                    AkkordIcon(
                        if (mode.usesAi) Glyph.SPARK else Glyph.BOOK,
                        Modifier.size(15.dp),
                        if (selected) Accent else TextDim,
                    )
                }
                Spacer(Modifier.weight(1f))
                ChoiceDot(selected, if (selected) Accent else Border)
            }
            Text(mode.title, style = MaterialTheme.typography.titleMedium, color = TextMain)
            Text(
                mode.description,
                color = TextDim,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ReadingChoiceRow(
    mode: TitleReadingMode,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onSelect),
        color = if (selected) Surface2 else Surface0,
        shape = RoundedCornerShape(6.dp),
        border = BorderStroke(1.dp, if (selected) Accent.copy(alpha = 0.55f) else Border),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            AkkordIcon(
                if (mode.usesAi) Glyph.MUSIC else Glyph.PLAY,
                Modifier.size(14.dp),
                if (selected) Accent else TextDim,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(mode.title, style = MaterialTheme.typography.labelLarge, color = TextMain)
                Text(
                    mode.description,
                    style = MaterialTheme.typography.labelSmall,
                    color = TextDim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ChoiceDot(selected, if (selected) Accent else Border)
        }
    }
}

@Composable
private fun ChoiceDot(selected: Boolean, border: Color) {
    Box(
        Modifier.size(14.dp)
            .clip(CircleShape)
            .border(1.dp, border, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Box(
                Modifier.size(7.dp).clip(CircleShape).background(Accent),
            )
        }
    }
}

private data class BreadcrumbPath(
    val sectionLabel: String,
    val parentScreen: Screen?,
    val detailLabel: String? = null,
)

private fun screenStateKey(screen: Screen): String = when (screen) {
    Screen.Home -> "home"
    Screen.Library -> "library"
    Screen.Browse -> "browse"
    Screen.History -> "history"
    Screen.Bookmarks -> "bookmarks"
    Screen.NewChapters -> "new"
    Screen.Settings -> "settings"
    Screen.AdminAiLab -> "admin-ai"
    Screen.Reader -> "reader"
    Screen.GlobalSearch -> "search"
    is Screen.MangaDetail -> "detail:${screen.mangaId}"
    is Screen.SourceCatalog -> "catalog:${screen.sourceId}"
}

private fun breadcrumbFor(screen: Screen, detailTitle: String?): BreadcrumbPath = when (screen) {
    Screen.Home -> BreadcrumbPath("Главная", null)
    Screen.Library -> BreadcrumbPath("Библиотека", null)
    Screen.GlobalSearch -> BreadcrumbPath("Поиск", null)
    Screen.Browse -> BreadcrumbPath("Источники", null)
    Screen.History -> BreadcrumbPath("История", null)
    Screen.Bookmarks -> BreadcrumbPath("Закладки", null)
    Screen.NewChapters -> BreadcrumbPath("Новинки", null)
    Screen.Settings -> BreadcrumbPath("Настройки", null)
    Screen.AdminAiLab -> BreadcrumbPath("AI-лаборатория", null)
    Screen.Reader -> BreadcrumbPath("Чтение", Screen.Library)
    is Screen.MangaDetail -> BreadcrumbPath("Библиотека", Screen.Library, detailTitle ?: "Тайтл")
    is Screen.SourceCatalog -> BreadcrumbPath("Источники", Screen.Browse, screen.sourceId)
}

@Composable
private fun WorkbenchTopBar(
    vm: AppViewModel,
    screen: Screen,
    detailTitle: String?,
    network: NetworkState?,
    playback: AudioPlaybackState,
    account: Account?,
    canGoBack: Boolean,
    canGoForward: Boolean,
    onBack: () -> Unit,
    onForward: () -> Unit,
    onToggleSidebar: () -> Unit,
    onAccount: () -> Unit,
    openPalette: () -> Unit,
    openSettings: () -> Unit,
    toggleFullscreen: (() -> Unit)?,
    mobile: Boolean,
) {
    val crumb = breadcrumbFor(screen, detailTitle)
    Column(Modifier.fillMaxWidth().background(Surface0.copy(alpha = 0.92f))) {
        Row(
            Modifier.fillMaxWidth().height(46.dp).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (!mobile) {
                TopIconButton(
                    glyph = Glyph.SIDEBAR,
                    description = "Переключить боковую панель (Ctrl+B)",
                    onClick = onToggleSidebar,
                )
                TopIconButton(
                    glyph = Glyph.ARROW_LEFT,
                    description = "Назад (Alt+←)",
                    enabled = canGoBack,
                    onClick = onBack,
                )
                TopIconButton(
                    glyph = Glyph.ARROW_RIGHT,
                    description = "Вперёд (Alt+→)",
                    enabled = canGoForward,
                    onClick = onForward,
                )
                Box(Modifier.width(1.dp).height(16.dp).background(Border))
            }

            // Хлебные крошки с кликабельным родителем
            Row(
                Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    Modifier.clip(RoundedCornerShape(4.dp))
                        .clickable { vm.go(Screen.Home) }
                        .padding(horizontal = 5.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        Modifier.size(18.dp).clip(RoundedCornerShape(4.dp)).background(Accent),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("A", color = Ink, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    Text(
                        "Akkord",
                        style = MaterialTheme.typography.titleSmall,
                        color = TextMain,
                    )
                }
                Text("/", color = TextDim, style = MaterialTheme.typography.labelSmall)
                if (crumb.parentScreen != null && crumb.detailLabel != null) {
                    Text(
                        crumb.sectionLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = TextDim,
                        maxLines = 1,
                        modifier = Modifier.clip(RoundedCornerShape(4.dp))
                            .clickable { vm.go(crumb.parentScreen) }
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                    Text("/", color = TextDim, style = MaterialTheme.typography.labelSmall)
                    Text(
                        crumb.detailLabel,
                        style = MaterialTheme.typography.titleSmall,
                        color = TextMain,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Text(
                        crumb.sectionLabel,
                        style = MaterialTheme.typography.titleSmall,
                        color = TextMain,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Центральная командная строка
            SearchTrigger(
                modifier = if (mobile) Modifier.width(110.dp) else Modifier.widthIn(min = 210.dp, max = 320.dp),
                compact = mobile,
                showShortcut = true,
                onClick = openPalette,
            )

            if (!mobile) {
                Spacer(Modifier.width(4.dp))
                NetworkBadge(network, onClick = { vm.checkNetwork() })
                if (toggleFullscreen != null) {
                    TopIconButton(
                        glyph = Glyph.FULLSCREEN,
                        description = "Полноэкранный режим, F11",
                        onClick = toggleFullscreen,
                    )
                }
            }
            AccountChip(account = account, compact = mobile, onClick = onAccount)
            TopIconButton(
                glyph = Glyph.SETTINGS,
                description = "Открыть настройки",
                onClick = openSettings,
            )
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Border.copy(alpha = 0.7f)))
    }
}

@Composable
private fun SearchTrigger(
    modifier: Modifier = Modifier,
    compact: Boolean,
    showShortcut: Boolean = true,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Surface(
        modifier = modifier.height(30.dp).clickable(onClick = onClick).hoverable(interaction),
        color = if (hovered) Surface2 else Surface1.copy(alpha = 0.62f),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, if (hovered) Accent.copy(alpha = 0.45f) else Border.copy(alpha = 0.65f)),
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            AkkordIcon(Glyph.SEARCH, Modifier.size(13.dp), if (hovered) Accent else TextDim)
            if (!compact) {
                Text(
                    "Поиск и команды…",
                    color = TextDim,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
            if (showShortcut) KeyCap("Ctrl K")
        }
    }
}

@Composable
private fun AccountChip(
    account: Account?,
    compact: Boolean,
    onClick: () -> Unit,
) {
    val signedIn = account?.signedIn == true
    val label = if (signedIn) account?.title.orEmpty() else "Войти"
    val subtitle = if (signedIn) account?.activeTier?.label.orEmpty() else "Akkord ID"
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Surface(
        modifier = Modifier.height(28.dp)
            .testTag("account-chip")
            .clickable(onClick = onClick)
            .hoverable(interaction)
            .semantics { contentDescription = "Аккаунт: $label" },
        color = if (hovered) Surface2 else Surface1,
        shape = RoundedCornerShape(6.dp),
        border = BorderStroke(1.dp, if (hovered) Accent.copy(alpha = 0.55f) else Border),
    ) {
        Row(
            Modifier.padding(horizontal = if (compact) 6.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            AkkordIcon(Glyph.USER, Modifier.size(13.dp), if (signedIn) Accent else TextDim)
            if (!compact) {
                Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
                    Text(
                        label,
                        color = TextMain,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 92.dp),
                    )
                    Text(subtitle, color = TextDim, fontSize = 8.sp, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun NetworkBadge(network: NetworkState?, onClick: () -> Unit) {
    val (label, tint) = when (network) {
        NetworkState.CHECKING -> "Проверка…" to Accent
        NetworkState.ONLINE -> "Онлайн" to Success
        NetworkState.OFFLINE -> "Офлайн" to Amber
        null -> "Сеть" to TextDim
    }
    Row(
        Modifier.height(26.dp)
            .clip(RoundedCornerShape(5.dp))
            .background(Surface1)
            .border(1.dp, Border, RoundedCornerShape(5.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(tint))
        Text(label, color = TextDim, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun TopIconButton(
    glyph: Glyph,
    description: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(30.dp).clip(RoundedCornerShape(9.dp))
            .background(if (hovered && enabled) Surface2.copy(alpha = 0.8f) else Color.Transparent)
            .hoverable(interaction)
            .semantics { contentDescription = description },
    ) {
        AkkordIcon(
            glyph,
            Modifier.size(15.dp),
            when {
                !enabled -> TextDim.copy(alpha = 0.32f)
                hovered -> TextMain
                else -> TextDim
            },
        )
    }
}

private enum class SidebarMode { NAV, SHELF }

@Composable
private fun WorkbenchSidebar(
    vm: AppViewModel,
    screen: Screen,
    compact: Boolean,
    state: AppState,
    lastRead: Manga?,
    onToggleCompact: () -> Unit,
) {
    var mode by remember { mutableStateOf(SidebarMode.NAV) }
    val width = if (compact) 54.dp else 236.dp

    val libraryGroups = remember(state.mangas, state.chapters, state.history, state.settings.crossSourceLibrary) {
        groupLibrary(
            mangas = state.mangas,
            chapters = state.chapters,
            history = state.history,
            enabled = state.settings.crossSourceLibrary,
        )
    }
    val totalTitles = libraryGroups.groups.size
    val shelfWorks = remember(libraryGroups) { libraryGroups.groups.map { it.primary } }
    val bookmarksCount = remember(state.chapters) { state.chapters.count { it.bookmark } }
    val newChaptersCount = vm.newChaptersCount()

    Row(Modifier.width(width).fillMaxHeight()) {
        Column(
            Modifier.weight(1f).fillMaxHeight()
                .background(Brush.verticalGradient(listOf(Surface0, Ink.copy(alpha = 0.94f))))
                .padding(horizontal = if (compact) 6.dp else 10.dp, vertical = 10.dp),
        ) {
            if (!compact) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        Modifier.size(36.dp).clip(RoundedCornerShape(12.dp))
                            .background(Brush.linearGradient(listOf(Accent, Accent2))),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "A",
                            color = Ink,
                            fontFamily = DisplayFont,
                            fontSize = 21.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            "Akkord",
                            color = TextMain,
                            fontFamily = DisplayFont,
                            fontSize = 22.sp,
                            lineHeight = 24.sp,
                        )
                        Text("ЧИТАЛЬНЫЙ ЗАЛ", style = AkkordEyebrow, color = TextDim)
                    }
                }
                Spacer(Modifier.height(8.dp))
                // Переключатель режимов панели: Навигация / Быстрая полка
                Row(
                    Modifier.fillMaxWidth()
                        .height(30.dp)
                        .padding(horizontal = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    SidebarTabButton(
                        text = "Меню",
                        selected = mode == SidebarMode.NAV,
                        modifier = Modifier.weight(1f),
                        onClick = { mode = SidebarMode.NAV },
                    )
                    SidebarTabButton(
                        text = if (totalTitles > 0) "Полка ($totalTitles)" else "Полка",
                        selected = mode == SidebarMode.SHELF,
                        modifier = Modifier.weight(1f),
                        onClick = { mode = SidebarMode.SHELF },
                    )
                }
                Spacer(Modifier.height(8.dp))
                SidebarHeroCard(
                    lastRead = lastRead,
                    onClick = { lastRead?.let(vm::openManga) ?: vm.go(Screen.Library) },
                )
                Spacer(Modifier.height(8.dp))
            }

            if (compact || mode == SidebarMode.NAV) {
                SidebarGroupLabel("01", "ЧТЕНИЕ", compact)
                SidebarItem(
                    glyph = Glyph.HOME,
                    label = "Главная",
                    selected = screen is Screen.Home,
                    compact = compact,
                ) { vm.go(Screen.Home) }

                SidebarItem(
                    glyph = Glyph.LIBRARY,
                    label = "Моя библиотека",
                    selected = screen is Screen.Library || screen is Screen.Reader || screen is Screen.MangaDetail,
                    compact = compact,
                    counter = totalTitles,
                ) { vm.go(Screen.Library) }

                SidebarGroupLabel("02", "ОТКРЫТИЯ", compact)
                SidebarItem(
                    glyph = Glyph.COMPASS,
                    label = "Источники",
                    selected = screen is Screen.Browse || screen is Screen.SourceCatalog,
                    compact = compact,
                ) { vm.go(Screen.Browse) }

                SidebarItem(
                    glyph = Glyph.SEARCH,
                    label = "Поиск",
                    selected = screen is Screen.GlobalSearch,
                    compact = compact,
                ) { vm.openGlobalSearch() }

                SidebarGroupLabel("03", "АРХИВ", compact)
                SidebarItem(
                    glyph = Glyph.HISTORY,
                    label = "История чтения",
                    selected = screen is Screen.History,
                    compact = compact,
                ) { vm.go(Screen.History) }

                SidebarItem(
                    glyph = Glyph.BOOKMARK,
                    label = "Закладки",
                    selected = screen is Screen.Bookmarks,
                    compact = compact,
                    counter = bookmarksCount,
                ) { vm.go(Screen.Bookmarks) }

                SidebarItem(
                    glyph = Glyph.SPARK,
                    label = "Новинки",
                    selected = screen is Screen.NewChapters,
                    compact = compact,
                    badge = newChaptersCount,
                ) { vm.openNewChapters() }

                SidebarGroupLabel("04", "ЛАБОРАТОРИЯ", compact)
                SidebarItem(
                    glyph = Glyph.SPARK,
                    label = "AI-лаборатория",
                    selected = screen is Screen.AdminAiLab,
                    compact = compact,
                ) { vm.go(Screen.AdminAiLab) }

                Spacer(Modifier.weight(1f))

                if (!compact && lastRead != null) {
                    SidebarActiveReadingTicket(
                        manga = lastRead,
                        progress = progressOf(state, lastRead.id),
                        onResume = { vm.resume(lastRead) },
                        onOpenDetail = { vm.openManga(lastRead) },
                    )
                    Spacer(Modifier.height(8.dp))
                }
            } else {
                // Режим «Полка»: быстрое дерево произведений прямо в боковой панели
                SidebarQuickShelf(
                    vm = vm,
                    state = state,
                    works = shelfWorks,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.height(6.dp))
            }

            Box(
                Modifier.fillMaxWidth()
                    .padding(vertical = 4.dp, horizontal = 4.dp)
                    .height(1.dp)
                    .background(Border),
            )

            SidebarAccountCard(
                account = state.account,
                compact = compact,
                onClick = { vm.openAccountDialog() },
            )
            Spacer(Modifier.height(6.dp))

            SidebarItem(
                glyph = Glyph.SETTINGS,
                label = "Настройки",
                selected = screen is Screen.Settings,
                compact = compact,
            ) { vm.go(Screen.Settings) }
        }
        WorkbenchRuler()
    }
}

@Composable
private fun SidebarAccountCard(
    account: Account?,
    compact: Boolean,
    onClick: () -> Unit,
) {
    val signedIn = account?.signedIn == true
    if (compact) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Surface(
                modifier = Modifier.size(36.dp).clickable(onClick = onClick)
                    .semantics { contentDescription = "Аккаунт" },
                color = if (signedIn) Accent else Surface1,
                shape = CircleShape,
                border = BorderStroke(1.dp, if (signedIn) Accent else Border),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        account?.initials ?: "A",
                        color = if (signedIn) Ink else TextDim,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
        return
    }
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
            .semantics { contentDescription = "Аккаунт: ${account?.title ?: "Войти"}" },
        color = Surface1,
        shape = RoundedCornerShape(7.dp),
        border = BorderStroke(1.dp, if (signedIn) Accent.copy(alpha = 0.35f) else Border),
    ) {
        Row(
            Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                Modifier.size(26.dp).clip(CircleShape).background(if (signedIn) Accent else Surface2),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    account?.initials ?: "A",
                    color = if (signedIn) Ink else TextDim,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                Text(
                    if (signedIn) account?.title.orEmpty() else "Войти",
                    color = TextMain,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (signedIn) account?.activeTier?.label.orEmpty() else "Akkord ID",
                    color = TextDim,
                    fontSize = 9.sp,
                    maxLines = 1,
                )
            }
            Text("›", color = TextDim, fontSize = 14.sp)
        }
    }
}

@Composable
private fun WorkbenchRuler() {
    Canvas(Modifier.width(9.dp).fillMaxHeight()) {
        val line = Color.White.copy(alpha = 0.055f)
        val strong = Color.White.copy(alpha = 0.10f)
        drawLine(line, Offset(0f, 0f), Offset(0f, size.height), 1f)
        var y = 0f
        var index = 0
        val step = 8.dp.toPx()
        while (y < size.height) {
            val length = if (index % 5 == 0) 6.dp.toPx() else 3.dp.toPx()
            drawLine(
                if (index % 5 == 0) strong else line,
                Offset(0f, y),
                Offset(length, y),
                1f,
            )
            y += step
            index++
        }
    }
}

@Composable
private fun WorkbenchBackdrop() {
    val accent = Accent
    val accent2 = Accent2
    val ink = Ink
    Canvas(Modifier.fillMaxSize()) {
        // Мягкое цветное свечение от активной темы вместо технической сетки:
        // фон остаётся спокойным, но перестаёт выглядеть пустым админ-дашбордом.
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(
                    accent.copy(alpha = 0.085f),
                    accent.copy(alpha = 0.022f),
                    Color.Transparent,
                ),
                center = Offset(size.width * 0.18f, size.height * 0.02f),
                radius = size.width * 0.72f,
            ),
        )
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(accent2.copy(alpha = 0.055f), Color.Transparent),
                center = Offset(size.width * 0.94f, size.height * 0.94f),
                radius = size.width * 0.58f,
            ),
        )
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(Color.Transparent, ink.copy(alpha = 0.34f)),
            ),
        )
    }
}

@Composable
private fun SidebarGroupLabel(index: String, label: String, compact: Boolean) {
    if (compact) return
    Row(
        Modifier.fillMaxWidth().padding(start = 10.dp, top = 12.dp, bottom = 5.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Text(
            index,
            color = Accent.copy(alpha = 0.8f),
            fontFamily = MonoFont,
            fontSize = 9.sp,
        )
        Text(
            label,
            color = TextDim.copy(alpha = 0.8f),
            fontSize = 9.sp,
            letterSpacing = 0.5.sp,
        )
        Box(Modifier.weight(1f).height(1.dp).background(Border.copy(alpha = 0.7f)))
    }
}

@Composable
private fun SidebarHeroCard(lastRead: Manga?, onClick: () -> Unit) {
    val title = lastRead?.let(::displayTitle) ?: "Выбери историю"
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        color = Surface1,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, Border.copy(alpha = 0.75f)),
    ) {
        Row(
            Modifier.padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (lastRead != null) {
                Cover(lastRead, Modifier.size(36.dp), corner = 6.dp)
            } else {
                Box(
                    Modifier.size(36.dp).clip(RoundedCornerShape(6.dp)).background(Surface2),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("A", color = Accent, fontWeight = FontWeight.Bold)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text("ПРОДОЛЖИТЬ", color = Accent, fontSize = 8.sp, letterSpacing = 0.7.sp)
                Text(
                    title,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun SidebarTabButton(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(7.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text,
                color = if (selected) TextMain else TextDim,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
            )
            Spacer(Modifier.height(4.dp))
            Box(
                Modifier.width(18.dp).height(2.dp).clip(RoundedCornerShape(2.dp))
                    .background(if (selected) Accent else Color.Transparent),
            )
        }
    }
}

@Composable
private fun SidebarQuickShelf(
    vm: AppViewModel,
    state: AppState,
    works: List<Manga>,
    modifier: Modifier = Modifier,
) {
    var filter by remember { mutableStateOf<LibraryStatus?>(null) }
    val filtered = remember(works, filter) {
        if (filter == null) works
        else works.filter { it.libraryStatus == filter }
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            listOf(
                null to "Все",
                LibraryStatus.READING to "Читаю",
                LibraryStatus.PLANNED to "План",
            ).forEach { (status, label) ->
                val active = filter == status
                Box(
                    Modifier.weight(1f)
                        .clip(RoundedCornerShape(4.dp))
                        .background(if (active) Accent.copy(alpha = 0.16f) else Surface1)
                        .border(
                            1.dp,
                            if (active) Accent.copy(alpha = 0.55f) else Border,
                            RoundedCornerShape(4.dp),
                        )
                        .clickable { filter = status }
                        .padding(vertical = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        color = if (active) TextMain else TextDim,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }

        if (filtered.isEmpty()) {
            Box(
                Modifier.fillMaxSize().padding(12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "Список пуст",
                    color = TextDim,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(filtered, key = { it.id }) { item ->
                    val progress = remember(item.id, state.chapters, state.history) {
                        progressOf(state, item.id)
                    }
                    val interaction = remember { MutableInteractionSource() }
                    val hovered by interaction.collectIsHoveredAsState()
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(5.dp))
                            .background(if (hovered) Surface2 else Color.Transparent)
                            .clickable { vm.openManga(item) }
                            .hoverable(interaction)
                            .padding(horizontal = 6.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Box(
                            Modifier.size(6.dp).clip(CircleShape)
                                .background(libraryStatusColor(item.libraryStatus)),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                displayTitle(item),
                                style = MaterialTheme.typography.labelLarge,
                                color = TextMain,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                if (progress.hasProgress) progress.short else item.format.label,
                                fontFamily = MonoFont,
                                fontSize = 10.sp,
                                color = TextDim,
                                maxLines = 1,
                            )
                        }
                        Box(
                            Modifier.size(22.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(if (hovered) Surface3 else Color.Transparent)
                                .clickable { vm.resume(item) },
                            contentAlignment = Alignment.Center,
                        ) {
                            AkkordIcon(Glyph.PLAY, Modifier.size(10.dp), if (hovered) Accent else TextDim)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SidebarItem(
    glyph: Glyph,
    label: String,
    selected: Boolean,
    compact: Boolean = false,
    badge: Int = 0,
    counter: Int = 0,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val background by animateColorAsState(
        when {
            selected -> Accent.copy(alpha = 0.13f)
            hovered -> Surface1.copy(alpha = 0.78f)
            else -> Color.Transparent
        },
        label = "nav-bg",
    )
    Row(
        Modifier.fillMaxWidth()
            .height(36.dp)
            .padding(vertical = 2.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(background)
            .clickable(onClick = onClick)
            .hoverable(interaction)
            .semantics { contentDescription = label }
            .padding(horizontal = if (compact) 0.dp else 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (compact) Arrangement.Center else Arrangement.spacedBy(10.dp),
    ) {
        if (!compact) {
            Box(
                Modifier.width(3.dp).height(if (selected) 18.dp else 0.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (selected) Accent else Color.Transparent),
            )
        }
        AkkordIcon(
            glyph,
            Modifier.size(16.dp),
            if (selected) Accent else if (hovered) TextMain else TextDim,
        )
        if (!compact) {
            Text(
                label,
                color = if (selected) TextMain else TextDim,
                fontSize = 12.5.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (badge > 0) {
                Box(
                    Modifier.clip(RoundedCornerShape(50))
                        .background(Accent)
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                ) {
                    Text(
                        "$badge",
                        color = Ink,
                        fontFamily = MonoFont,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            } else if (counter > 0) {
                Text(
                    "$counter",
                    color = TextDim,
                    fontFamily = MonoFont,
                    fontSize = 11.sp,
                )
            }
        } else if (badge > 0) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(Accent).align(Alignment.Top))
        }
    }
}

@Composable
private fun SidebarActiveReadingTicket(
    manga: Manga,
    progress: dev.akkord.data.ReadingProgress,
    onResume: () -> Unit,
    onOpenDetail: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onResume).hoverable(interaction),
        color = if (hovered) Surface2 else Surface1,
        shape = RoundedCornerShape(6.dp),
        border = BorderStroke(1.dp, if (hovered) Accent.copy(alpha = 0.45f) else Border),
    ) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Cover(manga, Modifier.width(26.dp).height(36.dp), corner = 3.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        "▶ ${displayTitle(manga)}",
                        style = MaterialTheme.typography.labelLarge,
                        color = TextMain,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        progress.short,
                        fontFamily = MonoFont,
                        fontSize = 10.sp,
                        color = TextDim,
                        maxLines = 1,
                    )
                }
                Box(
                    Modifier.size(22.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Surface3)
                        .clickable(onClick = onOpenDetail),
                    contentAlignment = Alignment.Center,
                ) {
                    AkkordIcon(Glyph.CHEVRON_RIGHT, Modifier.size(11.dp), TextDim)
                }
            }
            AkkordProgress(
                value = (progress.chapterPercent / 100f).coerceIn(0f, 1f),
                color = Accent2,
                height = 2.dp,
            )
        }
    }
}

@Composable
private fun WorkbenchStatusBar(
    state: AppState,
    network: NetworkState?,
    aiStatus: String,
    onOpenPalette: () -> Unit,
) {
    val unread = remember(state.chapters) { state.chapters.count { !it.read } }
    Column(Modifier.fillMaxWidth().background(Surface0.copy(alpha = 0.72f))) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Border.copy(alpha = 0.6f)))
        Row(
            Modifier.fillMaxWidth().height(26.dp).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Box(
                    Modifier.size(6.dp).clip(CircleShape).background(
                        when (network) {
                            NetworkState.ONLINE -> Success
                            NetworkState.OFFLINE -> Amber
                            else -> TextDim
                        },
                    ),
                )
                Text(
                    if (state.settings.onlineEnabled) "Сеть активна" else "Локальный режим",
                    color = TextDim,
                    fontSize = 11.sp,
                )
            }
            Text("│", color = Border, fontSize = 11.sp)
            Text(
                "ИИ: " + if (state.settings.aiEnabled) {
                    aiStatus.removePrefix("ИИ ").removePrefix("ИИ: ")
                } else {
                    "правила"
                },
                color = TextDim,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                "Тайтлов: ${state.mangas.size} · В очереди: $unread гл.",
                color = TextDim,
                fontFamily = MonoFont,
                fontSize = 11.sp,
            )
            Text("│", color = Border, fontSize = 11.sp)
            Text(
                "Ctrl+K",
                color = TextDim,
                fontFamily = MonoFont,
                fontSize = 11.sp,
                modifier = Modifier.clickable(onClick = onOpenPalette),
            )
        }
    }
}

private data class MobileTab(
    val glyph: Glyph,
    val label: String,
    val selected: Boolean,
    val action: () -> Unit,
)

@Composable
private fun MobileBottomBar(
    screen: Screen,
    onGo: (Screen) -> Unit,
    onSearch: () -> Unit,
) {
    Surface(
        color = Surface0,
        border = BorderStroke(1.dp, Border),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val tabs = listOf(
                MobileTab(Glyph.HOME, "Главная", screen is Screen.Home) { onGo(Screen.Home) },
                MobileTab(Glyph.LIBRARY, "Библиотека", screen is Screen.Library) { onGo(Screen.Library) },
                MobileTab(Glyph.SEARCH, "Поиск", screen is Screen.GlobalSearch) { onSearch() },
                MobileTab(Glyph.COMPASS, "Источники", screen is Screen.Browse) { onGo(Screen.Browse) },
                MobileTab(Glyph.SETTINGS, "Настройки", screen is Screen.Settings) { onGo(Screen.Settings) },
            )
            tabs.forEach { tab ->
                Column(
                    Modifier.clip(RoundedCornerShape(6.dp))
                        .background(if (tab.selected) Surface2 else Color.Transparent)
                        .clickable(onClick = tab.action)
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    AkkordIcon(tab.glyph, Modifier.size(17.dp), if (tab.selected) Accent else TextDim)
                    Text(
                        tab.label,
                        color = if (tab.selected) TextMain else TextDim,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun Toast(text: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(6.dp),
        color = Surface3,
        contentColor = TextMain,
        border = BorderStroke(1.dp, Border),
        shadowElevation = 8.dp,
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AkkordIcon(Glyph.CHECK, Modifier.size(14.dp), Accent2)
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun MiniPlayer(
    title: String,
    isPlaying: Boolean,
    isPaused: Boolean,
    source: String?,
    detail: String?,
    error: String?,
    onToggle: () -> Unit,
    onStop: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
        color = Surface2.copy(alpha = 0.88f),
        shape = shape,
        border = BorderStroke(1.dp, Border.copy(alpha = 0.72f)),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            Box(
                Modifier.size(30.dp).clip(RoundedCornerShape(10.dp)).background(Accent2.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                AkkordIcon(Glyph.MUSIC, Modifier.size(15.dp), Accent2)
            }
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val subtitle = error?.takeIf { it.isNotBlank() }
                    ?: listOfNotNull(source, detail).filter { it.isNotBlank() }.joinToString(" · ")
                if (subtitle.isNotBlank()) {
                    Text(
                        subtitle,
                        color = if (error != null) Danger else TextDim,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            IconButton(onClick = onToggle, enabled = isPlaying || isPaused, modifier = Modifier.size(28.dp)) {
                AkkordIcon(
                    if (isPaused) Glyph.PLAY else Glyph.PAUSE,
                    Modifier.size(14.dp),
                    if (isPlaying || isPaused) Accent else TextDim,
                )
            }
            IconButton(onClick = onStop, modifier = Modifier.size(28.dp)) {
                AkkordIcon(Glyph.STOP, Modifier.size(12.dp), TextDim)
            }
        }
    }
}

