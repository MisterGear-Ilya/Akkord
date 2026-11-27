package dev.akkord.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.akkord.data.AppState
import dev.akkord.data.progressOf

/**
 * «Новинки»: главы, появившиеся после предыдущей проверки отслеживаемых
 * тайтлов. Раздел не дублирует библиотеку — здесь только то, что пользователь
 * ещё не видел.
 */
@Composable
fun NewChaptersScreen(vm: AppViewModel, state: AppState) {
    val trackingBusy by vm.trackingBusy.collectAsState()
    val trackingStatus by vm.trackingStatus.collectAsState()
    val items = remember(state) { vm.newChapterItems() }
    val tracked = remember(state) { state.mangas.filter { it.tracked } }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()

    Column(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 16.dp, bottom = 10.dp)) {
            val stacked = maxWidth < 700.dp
            val title: @Composable () -> Unit = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Новые главы", style = MaterialTheme.typography.displaySmall)
                    Text(
                        if (items.isEmpty()) "Новых глав пока нет"
                        else "Новых глав: ${items.size} · тайтлов: ${items.map { it.manga.id }.distinct().size}",
                        color = TextDim,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            val actions: @Composable () -> Unit = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (items.isNotEmpty()) {
                        TextButton(onClick = { vm.markAllNewChaptersSeen() }) { Text("Отметить всё") }
                    }
                    Button(onClick = { vm.refreshTracked(force = true) }, enabled = !trackingBusy) {
                        if (trackingBusy) {
                            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(7.dp))
                        }
                        AkkordIcon(Glyph.REFRESH, Modifier.size(12.dp), MaterialTheme.colorScheme.onPrimary)
                        Spacer(Modifier.width(6.dp))
                        Text(if (trackingBusy) "Проверяю…" else "Проверить")
                    }
                }
            }
            if (stacked) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    title()
                    actions()
                }
            } else {
                Row(verticalAlignment = Alignment.Bottom) {
                    Box(Modifier.weight(1f)) { title() }
                    actions()
                }
            }
        }
        trackingStatus?.let {
            Text(
                it,
                color = TextDim,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(horizontal = 26.dp, vertical = 2.dp),
            )
        }

        if (items.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                EmptyNewChapters(tracked = tracked.size)
            }
        } else {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(start = 24.dp, end = 34.dp, top = 4.dp, bottom = 30.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(items, key = { it.chapter.id }) { item ->
                        NewChapterCard(
                            vm = vm,
                            state = state,
                            item = item,
                            onOpen = { vm.openChapter(item.manga, item.chapter) },
                        )
                    }
                }
                AkkordScrollbar(
                    listState,
                    Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 10.dp, horizontal = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun NewChapterCard(
    vm: AppViewModel,
    state: AppState,
    item: NewChapterItem,
    onOpen: () -> Unit,
) {
    val progress = remember(state.chapters, state.history, item.manga.id) {
        progressOf(state, item.manga.id)
    }
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Surface(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).hoverable(interaction),
        color = if (hovered) Surface2 else Surface1,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(
            1.dp,
            if (hovered) Accent.copy(alpha = 0.4f) else Border.copy(alpha = 0.65f),
        ),
    ) {
        BoxWithConstraints {
            val narrow = maxWidth < 560.dp
            Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box {
                    Cover(item.manga, Modifier.width(52.dp).height(74.dp), corner = 8.dp)
                    Box(
                        Modifier.align(Alignment.TopEnd).padding(4.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(Accent)
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    ) {
                        Text("NEW", color = Ink, style = MaterialTheme.typography.labelSmall)
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        displayTitle(item.manga),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        item.chapter.name,
                        color = TextMain.copy(alpha = 0.82f),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        buildString {
                            append(vm.sourceName(item.chapter.sourceId ?: item.manga.sourceId))
                            if (progress.started) append(" · остановился на: ").append(progress.chapterLabel)
                        },
                        color = TextDim,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (narrow) {
                    androidx.compose.material3.IconButton(
                        onClick = { vm.markNewChaptersSeen(item.manga.id) },
                        modifier = Modifier.size(34.dp),
                    ) {
                        AkkordIcon(Glyph.CLOSE, Modifier.size(13.dp), TextDim)
                    }
                } else {
                    OutlinedButton(
                        onClick = { vm.markNewChaptersSeen(item.manga.id) },
                        shape = RoundedCornerShape(9.dp),
                        modifier = Modifier.padding(start = 8.dp),
                    ) {
                        AkkordIcon(Glyph.CLOSE, Modifier.size(11.dp), TextDim)
                        Spacer(Modifier.width(5.dp))
                        Text("Скрыть")
                    }
                    Spacer(Modifier.width(6.dp))
                    Text("Читать →", color = Accent, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun EmptyNewChapters(tracked: Int) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(24.dp),
        color = Surface1,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, Border.copy(alpha = 0.6f)),
    ) {
        Column(
            Modifier.padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier.size(52.dp).clip(RoundedCornerShape(16.dp))
                    .background(Accent.copy(alpha = 0.10f)),
                contentAlignment = Alignment.Center,
            ) {
                AkkordIcon(Glyph.SPARK, Modifier.size(23.dp), Accent)
            }
            Text("Здесь появятся новые главы", style = MaterialTheme.typography.headlineSmall)
            Text(
                if (tracked == 0) {
                    "Открой карточку тайтла и включи «Следить за новыми главами». " +
                        "Akkord будет периодически проверять источник и складывать новые главы сюда."
                } else {
                    "Слежение включено для $tracked ${pluralRu(tracked, "тайтла", "тайтлов", "тайтлов")}. " +
                        "Можно проверить прямо сейчас или подождать — частота задаётся в настройках."
                },
                color = TextDim,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
    }
}

