package dev.akkord.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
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
import androidx.compose.ui.draw.clip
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
    val icon: Glyph,
    val group: String,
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
    val actions = remember(vm, lastRead, onDismiss, currentTitle, playback.isPaused, query, state.mangas, state.history) {
        buildList {
            add(
                PaletteAction(
                    Glyph.PLAY,
                    "Действия",
                    "Продолжить чтение",
                    "Открыть последнюю главу",
                    "continue resume last read",
                    "↵",
                ) {
                    if (lastRead != null) vm.resume(lastRead) else vm.go(Screen.Library)
                    onDismiss()
                },
            )
            add(PaletteAction(Glyph.SEARCH, "Действия", "Поиск по каталогам", "Искать по всем подключённым источникам", "search discover manga book") { vm.openGlobalSearch(); onDismiss() })
            add(PaletteAction(Glyph.SPARK, "Действия", "Новые главы", "Проверить обновления отслеживаемых тайтлов", "updates latest chapters") { vm.openNewChapters(); onDismiss() })
            add(PaletteAction(Glyph.USER, "Аккаунт", "Аккаунт и привилегии", "Войти в Akkord ID или сменить тариф", "account login profile plus pro") { vm.openAccountDialog(); onDismiss() })
            add(PaletteAction(Glyph.SPARK, "Сервер", "Партитура с сервера", "Запросить структуру музыки у сервера для текущей главы", "server score remote ai") { vm.reanalyzeScore(); onDismiss() })
            add(PaletteAction(Glyph.SPARK, "Akkord", "Презентационная партитура", "Мгновенно собрать красивую партитуру без Ollama", "presenter presentation demo fast") { vm.applyPresentationScore(); onDismiss() })
            add(PaletteAction(Glyph.WIFI, "Сервер", "Проверить сервер партитур", "Запрос /health и статус сервера", "server health check") { vm.checkScoreServer(); onDismiss() })

            val recentIds = state.history.map { it.mangaId }.distinct()
            val works = if (query.isBlank()) {
                recentIds.mapNotNull { id -> state.mangas.firstOrNull { it.id == id } }.take(3)
            } else {
                val needle = query.trim()
                state.mangas
                    .asSequence()
                    .filter { manga ->
                        displayTitle(manga).contains(needle, ignoreCase = true) ||
                            manga.title.contains(needle, ignoreCase = true) ||
                            manga.alternateTitles.any { it.contains(needle, ignoreCase = true) } ||
                            manga.author?.contains(needle, ignoreCase = true) == true
                    }
                    .sortedBy { displayTitle(it).lowercase() }
                    .take(14)
                    .toList()
            }
            works.forEach { manga ->
                add(
                    PaletteAction(
                        Glyph.BOOK,
                        "Библиотека",
                        displayTitle(manga),
                        listOfNotNull(
                            manga.author,
                            manga.format.takeUnless { it == dev.akkord.core.MangaFormat.UNKNOWN }?.label,
                            manga.libraryStatus.takeUnless { it == dev.akkord.core.LibraryStatus.NONE }?.label,
                        ).joinToString(" · ").ifBlank { "Открыть карточку" },
                        "${manga.title} ${manga.alternateTitles.joinToString(" ")} ${manga.author.orEmpty()}",
                    ) {
                        vm.openManga(manga)
                        onDismiss()
                    },
                )
            }

            add(PaletteAction(Glyph.HOME, "Переход", "Главная", "Обзор и статистика", "home dashboard") { vm.go(Screen.Home); onDismiss() })
            add(PaletteAction(Glyph.LIBRARY, "Переход", "Моя библиотека", "Все книги, манга и манхва", "library collection works") { vm.go(Screen.Library); onDismiss() })
            add(PaletteAction(Glyph.COMPASS, "Переход", "Источники", "Каталоги и сервисы", "sources browse catalog") { vm.go(Screen.Browse); onDismiss() })
            add(PaletteAction(Glyph.HISTORY, "Переход", "История чтения", "Недавно открытые главы", "history recent") { vm.go(Screen.History); onDismiss() })
            add(PaletteAction(Glyph.BOOKMARK, "Переход", "Закладки", "Сохранённые главы и страницы", "bookmarks saved") { vm.go(Screen.Bookmarks); onDismiss() })
            add(PaletteAction(Glyph.SETTINGS, "Переход", "Настройки", "Оформление, музыка, ИИ и источники", "settings preferences theme") { vm.go(Screen.Settings); onDismiss() })
            add(PaletteAction(Glyph.SPARK, "Админ", "AI-лаборатория", "Тест ИИ: манхва → текстовая книга", "admin lab test ocr ai book manhwa") { vm.go(Screen.AdminAiLab); onDismiss() })

            if (currentTitle != null) {
                val title = if (playback.isPaused) "Продолжить музыку" else "Пауза музыки"
                add(PaletteAction(Glyph.MUSIC, "Аудио", title, currentTitle, "music audio playback pause resume") { vm.toggleAudioPause(); onDismiss() })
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
            modifier = Modifier.width(600.dp).fillMaxWidth(),
            color = Surface1,
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, Border),
            shadowElevation = 18.dp,
        ) {
            Column {
                // Поле ввода команды
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AkkordIcon(Glyph.SEARCH, Modifier.size(16.dp), TextDim)
                    Spacer(Modifier.width(8.dp))
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it; selectedIndex = 0 },
                        modifier = Modifier.weight(1f).focusRequester(focusRequester).onPreviewKeyEvent { event ->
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
                        placeholder = {
                            Text("Командная палитра — поиск разделов и книг…", color = TextDim, style = MaterialTheme.typography.bodyMedium)
                        },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            cursorColor = Accent,
                        ),
                    )
                    KeyCap("ESC")
                }

                Box(Modifier.fillMaxWidth().height(1.dp).background(Border))

                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxWidth().height(340.dp).padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    itemsIndexed(filtered, key = { index, _ -> index }) { index, action ->
                        val showHeader = index == 0 || filtered[index - 1].group != action.group
                        Column {
                            if (showHeader) {
                                Text(
                                    action.group,
                                    color = TextDim,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(
                                        start = 8.dp,
                                        top = if (index == 0) 2.dp else 8.dp,
                                        bottom = 3.dp,
                                    ),
                                )
                            }
                            val selected = index == selectedIndex
                            Row(
                                Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (selected) Surface2 else Color.Transparent)
                                    .clickable(onClick = action.run)
                                    .padding(horizontal = 8.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                AkkordIcon(
                                    action.icon,
                                    Modifier.size(15.dp),
                                    if (selected) Accent else TextDim,
                                )
                                Text(
                                    action.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = TextMain,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    action.description,
                                    color = TextDim,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                action.shortcut?.let { KeyCap(it) }
                            }
                        }
                    }
                    if (filtered.isEmpty()) {
                        item {
                            Box(
                                Modifier.fillMaxWidth().padding(vertical = 36.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("Ничего не найдено", color = TextDim, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }

                Box(Modifier.fillMaxWidth().height(1.dp).background(Border))

                Row(
                    Modifier.fillMaxWidth().background(Surface0).padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Командная палитра", color = TextDim, style = MaterialTheme.typography.labelSmall)
                    Spacer(Modifier.width(12.dp))
                    KeyCap("↑↓")
                    Spacer(Modifier.width(4.dp))
                    Text("выбор", color = TextDim, style = MaterialTheme.typography.labelSmall)
                    Spacer(Modifier.width(10.dp))
                    KeyCap("↵")
                    Spacer(Modifier.width(4.dp))
                    Text("открыть", color = TextDim, style = MaterialTheme.typography.labelSmall)
                    Spacer(Modifier.weight(1f))
                    Text(
                        "Закрыть",
                        color = Accent,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.clickable(onClick = onDismiss).padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }
}
