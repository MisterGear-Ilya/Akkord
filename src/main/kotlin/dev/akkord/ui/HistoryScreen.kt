package dev.akkord.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.akkord.core.Chapter
import dev.akkord.core.HistoryItem
import dev.akkord.core.Manga
import dev.akkord.data.AppState
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private data class HistoryEntry(val manga: Manga, val chapter: Chapter?, val item: HistoryItem)

private data class HistoryDay(val label: String, val entries: List<HistoryEntry>)

/** История чтения: хроника по дням, а не безликий список строк. */
@Composable
fun HistoryScreen(vm: AppViewModel, state: AppState) {
    val rows = remember(state.history, state.mangas, state.chapters) {
        state.history.mapNotNull { item ->
            val manga = state.mangas.firstOrNull { it.id == item.mangaId } ?: return@mapNotNull null
            val chapter = state.chapters.firstOrNull { it.id == item.chapterId }
            HistoryEntry(manga, chapter, item)
        }
    }
    val days = remember(rows) {
        rows.groupBy { dayLabel(it.item.at) }.map { (label, entries) -> HistoryDay(label, entries) }
    }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 16.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("История", style = MaterialTheme.typography.displaySmall)
                Text(
                    if (rows.isEmpty()) "Здесь появятся открытые главы"
                    else "Последние ${rows.size} записей · по дням",
                    color = TextDim,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            TextButton(onClick = { vm.go(Screen.Library) }) {
                Text("К библиотеке")
                Spacer(Modifier.width(4.dp))
                AkkordIcon(Glyph.ARROW_RIGHT, Modifier.height(11.dp).width(11.dp), Accent)
            }
        }

        if (rows.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                EmptyState("Пока ничего не читали", "Открой главу — она появится здесь вместе с позицией.")
            }
            return
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(start = 24.dp, end = 34.dp, bottom = 30.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                days.forEach { day ->
                    item(key = "day-${day.label}") {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 4.dp, top = 12.dp, bottom = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(9.dp),
                        ) {
                            Text(day.label, color = TextDim, style = MaterialTheme.typography.labelLarge)
                            Box(Modifier.weight(1f).height(1.dp).background(Border.copy(alpha = 0.45f)))
                            Text("${day.entries.size}", color = TextDim, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    items(day.entries, key = { it.item.chapterId + ":" + it.item.at }) { entry ->
                        HistoryCard(
                            entry = entry,
                            onOpen = {
                                if (entry.chapter != null) vm.openChapter(entry.manga, entry.chapter)
                                else vm.openManga(entry.manga)
                            },
                            onDetails = { vm.openManga(entry.manga) },
                            onToggleRead = { entry.chapter?.let(vm::toggleChapterRead) },
                        )
                    }
                }
            }
            AkkordScrollbar(
                listState,
                Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 10.dp, horizontal = 4.dp),
            )
        }
    }
}

@Composable
private fun HistoryCard(
    entry: HistoryEntry,
    onOpen: () -> Unit,
    onDetails: () -> Unit,
    onToggleRead: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pageProgress = entry.chapter?.let { chapter ->
        if (chapter.pageCount > 0) (entry.item.page + 1).toFloat() / chapter.pageCount else 0f
    } ?: 0f

    ContextMenuArea(
        items = {
            listOf(
                ContextMenuItem("Продолжить", onOpen),
                ContextMenuItem("Открыть карточку", onDetails),
                ContextMenuItem(
                    if (entry.chapter?.read == true) "Отметить непрочитанной" else "Отметить прочитанной",
                    onToggleRead,
                ),
            )
        },
    ) {
        BoxWithConstraints {
            val narrow = maxWidth < 540.dp
            Row(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (hovered) Surface2 else Surface1)
                    .border(
                        1.dp,
                        if (hovered) Accent.copy(alpha = 0.35f) else Border.copy(alpha = 0.6f),
                        RoundedCornerShape(8.dp),
                    )
                    .clickable(onClick = onOpen)
                    .hoverable(interaction)
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box {
                    Cover(entry.manga, Modifier.width(52.dp).height(74.dp), corner = 8.dp)
                    Box(
                        Modifier.align(Alignment.TopEnd).padding(4.dp).width(10.dp).height(10.dp)
                            .clip(CircleShape).background(Accent)
                            .border(2.dp, Surface1, CircleShape),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text(
                            displayTitle(entry.manga),
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Text(ago(entry.item.at), color = TextDim, style = MaterialTheme.typography.labelSmall)
                    }
                    Text(
                        entry.chapter?.name ?: "Глава недоступна",
                        color = if (entry.chapter == null) TextDim else TextMain.copy(alpha = 0.78f),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AkkordProgress(
                            value = pageProgress,
                            color = Accent2,
                            height = 3.dp,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            if (entry.chapter != null && entry.chapter.pageCount > 0) {
                                "${entry.item.page + 1} / ${entry.chapter.pageCount}"
                            } else {
                                "поз. ${entry.item.page + 1}"
                            },
                            color = Accent2,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
                if (!narrow) {
                    Text(
                        "Продолжить",
                        color = Accent,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(start = 10.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                }
                AkkordIcon(Glyph.CHEVRON_RIGHT, Modifier.width(11.dp).height(11.dp), TextDim)
            }
        }
    }
}

private fun dayLabel(timestamp: Long): String {
    val zone = ZoneId.systemDefault()
    val date = Instant.ofEpochMilli(timestamp).atZone(zone).toLocalDate()
    val today = LocalDate.now(zone)
    return when {
        date == today -> "Сегодня"
        date == today.minusDays(1) -> "Вчера"
        date == today.minusDays(2) -> "Позавчера"
        else -> date.format(DateTimeFormatter.ofPattern("d MMMM", Locale("ru")))
    }
}

private fun ago(timestamp: Long): String {
    val diff = (System.currentTimeMillis() - timestamp) / 1000
    return when {
        diff < 60 -> "только что"
        diff < 3600 -> "${diff / 60} мин назад"
        diff < 86_400 -> "${diff / 3600} ч назад"
        diff < 86_400 * 7 -> "${diff / 86_400} дн назад"
        else -> Instant.ofEpochMilli(timestamp)
            .atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale("ru")))
    }
}

