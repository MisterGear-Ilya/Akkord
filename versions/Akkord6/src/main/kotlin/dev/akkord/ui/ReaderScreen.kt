package dev.akkord.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.akkord.core.BlockType
import dev.akkord.core.ContentKind
import dev.akkord.core.MangaFormat
import dev.akkord.core.ReadingMode
import dev.akkord.data.Settings
import kotlinx.coroutines.launch

internal fun resolveReadingMode(format: MangaFormat, saved: ReadingMode?, fallback: ReadingMode): ReadingMode =
    saved ?: when (format) {
        MangaFormat.MANHWA, MangaFormat.MANHUA, MangaFormat.WEBTOON -> ReadingMode.WEBTOON
        else -> fallback
    }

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
    val readingPosition by vm.readerPosition.collectAsState()
    var showScore by remember { mutableStateOf(false) }

    val state = reader
    if (state == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Глава закрыта", color = TextDim)
        }
        return
    }

    val settings = appState.settings
    val mode = resolveReadingMode(state.manga.format, state.manga.readingMode, settings.readingMode)

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            ReaderBar(
                vm = vm,
                state = state,
                settings = settings,
                musicLabel = musicLabel,
                position = readingPosition,
                mode = mode,
                onMode = { vm.setReadingMode(it) },
                onScore = { showScore = true },
                onSpotify = { vm.openSpotifySearch(musicLabel) },
            )
            HorizontalDivider(color = Surface2)

            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (state.payload.kind == ContentKind.BOOK) {
                    TextReader(vm, state, settings)
                } else if (mode == ReadingMode.PAGED) {
                    PagedImageReader(vm, state)
                } else {
                    WebtoonImageReader(vm, state)
                }
            }
        }

        if (showScore) {
            Box(
                Modifier.fillMaxSize().background(Color(0xCC0B0910)),
                contentAlignment = Alignment.Center,
            ) {
                ScoreDialog(
                    initial = state.score,
                    blocks = state.payload.pageCount,
                    aiSupported = true,
                    onPreview = { vm.previewMood(it) },
                    onStopPreview = { vm.stopPreview() },
                    onReanalyze = { vm.reanalyzeScore() },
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
    }
}

// ------------------------------------------------------------------ верхняя панель

@Composable
private fun ReaderBar(
    vm: AppViewModel,
    state: ReaderState,
    settings: Settings,
    musicLabel: String?,
    position: Int,
    mode: ReadingMode,
    onMode: (ReadingMode) -> Unit,
    onScore: () -> Unit,
    onSpotify: () -> Unit,
) {
    var volume by remember(settings.volume) { mutableStateOf(settings.volume) }
    val chapterIndex = state.chapters.indexOfFirst { it.id == state.chapter.id }
    val canGoPrevious = chapterIndex > 0
    val canGoNext = chapterIndex >= 0 && chapterIndex < state.chapters.lastIndex
    val pageCount = state.payload.pageCount
    val currentPosition = if (pageCount > 0) position.coerceIn(0, pageCount - 1) else 0
    val progress = if (pageCount > 0) (currentPosition + 1f) / pageCount else 0f

    Column(
        Modifier.fillMaxWidth().background(Color(0xFF101626)).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { vm.closeReader() }) { Text("← Главы") }
            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                Text(
                    state.manga.title,
                    style = MaterialTheme.typography.titleMedium,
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
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ModeChip(if (state.chapter.bookmark) "★ В закладках" else "☆ Закладка", state.chapter.bookmark) {
                vm.toggleCurrentBookmark()
            }
            ModeChip(if (state.chapter.read) "✓ Прочитано" else "Отметить прочитанной", state.chapter.read) {
                vm.markCurrentRead()
            }
            if (state.payload.kind == ContentKind.BOOK) {
                ModeChip("A−", false) { vm.adjustReaderFontSize(-1f) }
                ModeChip("A+", false) { vm.adjustReaderFontSize(1f) }
            }
            if (state.payload.kind == ContentKind.MANGA) {
                ModeChip("Страница", mode == ReadingMode.PAGED) { onMode(ReadingMode.PAGED) }
                ModeChip("Лента", mode == ReadingMode.WEBTOON) { onMode(ReadingMode.WEBTOON) }
            }
            Spacer(Modifier.weight(1f))
            Text(
                "♪ ${musicLabel ?: "тишина"}",
                color = if (settings.musicEnabled) Amber else TextDim,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Slider(
                value = volume,
                onValueChange = { volume = it },
                onValueChangeFinished = { vm.setVolume(volume) },
                modifier = Modifier.width(92.dp),
            )
            TextButton(onClick = { vm.setMusicEnabled(!settings.musicEnabled) }) {
                Text(if (settings.musicEnabled) "Музыка: вкл" else "Музыка: выкл")
            }
            TextButton(onClick = onSpotify) { Text("Spotify ↗") }
            OutlinedButton(onClick = onScore) { Text("Партитура") }
        }

        if (pageCount > 0) {
            Box(
                Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(Surface2),
                contentAlignment = Alignment.CenterStart,
            ) {
                Box(
                    Modifier.fillMaxWidth(progress.coerceIn(0f, 1f))
                        .height(4.dp).clip(CircleShape).background(Accent),
                )
            }
        }
    }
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

    LaunchedEffect(listState.firstVisibleItemIndex) {
        vm.onPosition(listState.firstVisibleItemIndex.coerceIn(0, (blocks.size - 1).coerceAtLeast(0)))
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
        modifier = Modifier.fillMaxSize().background(Color(0xFF0B0F19))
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
                readerScope.launch { listState.animateScrollToItem(target) }
                true
            },
        contentPadding = PaddingValues(top = 22.dp, bottom = 70.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        itemsIndexed(blocks) { index, block ->
            val base = Modifier
                .widthIn(max = 780.dp)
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

    Box(Modifier.fillMaxSize().background(Color(0xFF070A12))) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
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
 * Компьютерный режим: одна страница на экран, как в PDF-читалке. Стрелки,
 * пробел и PageUp/PageDown листают; боковые кнопки нужны для мыши.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun PagedImageReader(vm: AppViewModel, state: ReaderState) {
    val images = state.payload.images
    if (images.isEmpty()) return
    val start = state.chapter.lastPageRead.coerceIn(0, images.lastIndex)
    var page by remember(state.chapter.id) { mutableStateOf(start) }
    val focus = remember { FocusRequester() }

    fun move(delta: Int) {
        page = (page + delta).coerceIn(0, images.lastIndex)
    }

    LaunchedEffect(page) { vm.onPosition(page) }
    LaunchedEffect(state.chapter.id) { runCatching { focus.requestFocus() } }

    Box(
        Modifier.fillMaxSize()
            .background(Color(0xFF0B0F19))
            .focusRequester(focus)
            .focusable()
            // Мышь тоже должна листать страницы: раньше в постраничном режиме
            // работали только клавиши и боковые кнопки.
            .onPointerEvent(PointerEventType.Scroll, pass = PointerEventPass.Initial) { event ->
                val delta = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                if (delta > 0f) {
                    move(1)
                    event.changes.forEach { it.consume() }
                } else if (delta < 0f) {
                    move(-1)
                    event.changes.forEach { it.consume() }
                }
            }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) {
                    false
                } else {
                    when (event.key) {
                        Key.DirectionRight, Key.DirectionDown, Key.Spacebar, Key.PageDown -> {
                            move(1); true
                        }
                        Key.DirectionLeft, Key.DirectionUp, Key.PageUp -> {
                            move(-1); true
                        }
                        else -> false
                    }
                }
            },
    ) {
        Box(
            Modifier.fillMaxSize().padding(start = 62.dp, end = 62.dp, top = 8.dp, bottom = 58.dp),
            contentAlignment = Alignment.Center,
        ) {
            PageImageFit(images[page], Modifier.fillMaxSize())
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
                TextButton(onClick = { vm.stepChapter(1) }) { Text("Глава →") }
                TextButton(onClick = { vm.closeReader() }) { Text("Список") }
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
            OutlinedButton(onClick = { vm.closeReader() }) { Text("К списку глав") }
        }
    }
}
