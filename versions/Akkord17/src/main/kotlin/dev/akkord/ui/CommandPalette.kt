package dev.akkord.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog

private data class PaletteAction(
    val icon: String,
    val title: String,
    val description: String,
    val keywords: String = "",
    val shortcut: String? = null,
    val run: () -> Unit,
)

@Composable
fun CommandPaletteDialog(
    vm: AppViewModel,
    screen: Screen,
    state: dev.akkord.data.AppState,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var selectedIndex by remember { mutableIntStateOf(0) }
    val focusRequester = remember { FocusRequester() }
    val listState = rememberLazyListState()
    val playback by vm.audioPlaybackState.collectAsState()
    val currentTitle = playback.currentTitle
    val reduceMotion = AkkordReducedMotion
    val lastRead = state.history.firstOrNull()?.let { history ->
        state.mangas.firstOrNull { it.id == history.mangaId }
    }
    val actions = remember(vm, lastRead, onDismiss, currentTitle, playback.isPaused) {
        buildList {
            add(
                PaletteAction("▶", "Продолжить чтение", "Вернуться к последнему произведению", "continue resume last read") {
                    if (lastRead != null) vm.resume(lastRead) else vm.go(Screen.Library)
                    onDismiss()
                },
            )
            add(PaletteAction("⌂", "Главная", "Открыть Dashboard", "home dashboard") { vm.go(Screen.Home); onDismiss() })
            add(PaletteAction("▤", "Моя библиотека", "Все книги, манга и манхва", "library collection works") { vm.go(Screen.Library); onDismiss() })
            add(PaletteAction("◈", "Источники", "Каталоги и подключённые сервисы", "sources browse catalog") { vm.go(Screen.Browse); onDismiss() })
            add(PaletteAction("⌕", "Поиск по каталогам", "Искать по всем подключённым источникам", "search discover manga book") { vm.openGlobalSearch(); onDismiss() })
            add(PaletteAction("◷", "История чтения", "Вернуться к недавно открытым главам", "history recent") { vm.go(Screen.History); onDismiss() })
            add(PaletteAction("★", "Закладки", "Сохранённые главы и страницы", "bookmarks saved") { vm.go(Screen.Bookmarks); onDismiss() })
            add(PaletteAction("✦", "Новые главы", "Проверить обновления отслеживаемых произведений", "updates latest chapters") { vm.openNewChapters(); onDismiss() })
            add(PaletteAction("⚙", "Настройки", "Внешний вид, музыка, AI и источники", "settings preferences theme") { vm.go(Screen.Settings); onDismiss() })
            if (currentTitle != null) {
                val title = if (playback.isPaused) "Продолжить музыку" else "Пауза музыки"
                add(PaletteAction("♫", title, currentTitle, "music audio playback pause resume") { vm.toggleAudioPause(); onDismiss() })
            }
        }
    }
    val filtered = remember(query, actions) {
        actions.filter { action ->
            query.isBlank() || listOf(action.title, action.description, action.keywords)
                .any { it.contains(query.trim(), ignoreCase = true) }
        }
    }

    LaunchedEffect(selectedIndex, filtered.size, reduceMotion) {
        if (filtered.isNotEmpty()) {
            val index = selectedIndex.coerceIn(0, filtered.lastIndex)
            if (reduceMotion) listState.scrollToItem(index)
            else listState.animateScrollToItem(index)
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = Surface1,
            shape = RoundedCornerShape(22.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, Border),
            shadowElevation = 24.dp,
        ) {
            Column(Modifier.padding(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Командная палитра", style = MaterialTheme.typography.titleLarge)
                        Text("Быстрый переход по Akkord", color = TextDim, style = MaterialTheme.typography.labelSmall)
                    }
                    Surface(color = Surface2, shape = RoundedCornerShape(8.dp)) {
                        Text("ESC", color = TextDim, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp))
                    }
                }
                Spacer(Modifier.height(14.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it; selectedIndex = 0 },
                    modifier = Modifier.fillMaxWidth().focusRequester(focusRequester).onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (event.key) {
                            Key.DirectionDown -> {
                                if (filtered.isNotEmpty()) selectedIndex = (selectedIndex + 1) % filtered.size
                                true
                            }
                            Key.DirectionUp -> {
                                if (filtered.isNotEmpty()) selectedIndex = (selectedIndex - 1 + filtered.size) % filtered.size
                                true
                            }
                            Key.Enter -> {
                                filtered.getOrNull(selectedIndex)?.run?.invoke()
                                filtered.isNotEmpty()
                            }
                            Key.Escape -> { onDismiss(); true }
                            else -> false
                        }
                    },
                    placeholder = { Text("Что открыть? Например: библиотека, музыка, источники") },
                    singleLine = true,
                    shape = RoundedCornerShape(13.dp),
                )
                Spacer(Modifier.height(10.dp))
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxWidth().height(340.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    itemsIndexed(filtered, key = { _, action -> action.title }) { index, action ->
                        Row(
                            Modifier.fillMaxWidth().clickable(onClick = action.run)
                                .background(
                                    if (index == selectedIndex) Accent.copy(alpha = 0.15f)
                                    else if (action.title == currentScreenTitle(screen)) Accent.copy(alpha = 0.06f)
                                    else Color.Transparent,
                                    RoundedCornerShape(12.dp),
                                )
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(11.dp),
                        ) {
                            Surface(color = Surface2, shape = RoundedCornerShape(9.dp)) {
                                Text(action.icon, color = Accent, modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp))
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(action.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                Text(action.description, color = TextDim, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            action.shortcut?.let { Text(it, color = TextDim, style = MaterialTheme.typography.labelSmall) }
                        }
                    }
                    if (filtered.isEmpty()) {
                        item {
                            Text("Ничего не найдено", color = TextDim, modifier = Modifier.padding(16.dp))
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("↑ ↓ выбор · Enter открыть · Ctrl + K показать палитру", color = TextDim, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
                    Text("Закрыть", color = Accent, style = MaterialTheme.typography.labelSmall, modifier = Modifier.clickable(onClick = onDismiss).padding(8.dp))
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }
}

private fun currentScreenTitle(screen: Screen): String = when (screen) {
    Screen.Home -> "Главная"
    Screen.Library -> "Моя библиотека"
    Screen.Browse -> "Источники"
    Screen.History -> "История чтения"
    Screen.Bookmarks -> "Закладки"
    Screen.NewChapters -> "Новые главы"
    Screen.Settings -> "Настройки"
    Screen.Reader -> "Чтение"
    Screen.GlobalSearch -> "Глобальный поиск"
    is Screen.MangaDetail -> "Произведение"
    is Screen.SourceCatalog -> "Каталог источника"
}
