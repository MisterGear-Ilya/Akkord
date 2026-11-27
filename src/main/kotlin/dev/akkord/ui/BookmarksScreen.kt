package dev.akkord.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.akkord.core.Chapter
import dev.akkord.data.AppState

private data class BookmarkEntry(val mangaTitle: String, val chapter: Chapter, val manga: dev.akkord.core.Manga)

@Composable
fun BookmarksScreen(vm: AppViewModel, state: AppState) {
    val entries = state.chapters.asSequence()
        .filter { it.bookmark }
        .mapNotNull { chapter ->
            val manga = state.mangas.firstOrNull { it.id == chapter.mangaId } ?: return@mapNotNull null
            BookmarkEntry(displayTitle(manga), chapter, manga)
        }
        .sortedWith(compareBy<BookmarkEntry>({ it.mangaTitle.lowercase() }, { it.chapter.volume }, { it.chapter.number }))
        .toList()
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 16.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Сохранённые закладки", style = MaterialTheme.typography.displaySmall)
                Text(
                    if (entries.isEmpty()) "Сохранённые главы и заметки"
                    else "${entries.size} ${pluralRu(entries.size, "запись", "записи", "записей")} с позицией и заметками",
                    color = TextDim,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (entries.isNotEmpty()) {
                TextButton(onClick = { vm.go(Screen.Library) }) {
                    Text("К библиотеке")
                    Spacer(Modifier.width(4.dp))
                    AkkordIcon(Glyph.ARROW_RIGHT, Modifier.size(11.dp), Accent)
                }
            }
        }

        if (entries.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                EmptyState(
                    "Пока нет закладок",
                    "Во время чтения нажми «☆ Закладка», чтобы сохранить главу здесь.",
                )
            }
            return
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(start = 24.dp, end = 34.dp, top = 6.dp, bottom = 30.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(entries, key = { it.chapter.id }) { entry ->
                    BookmarkCard(entry) { vm.openBookmark(entry.manga, entry.chapter) }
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
private fun BookmarkCard(entry: BookmarkEntry, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Surface(
        Modifier.fillMaxWidth().clickable(onClick = onClick).hoverable(interaction),
        color = if (hovered) Surface2 else Surface1,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(
            1.dp,
            if (hovered) Accent.copy(alpha = 0.4f) else Border.copy(alpha = 0.65f),
        ),
    ) {
        Row(Modifier.padding(11.dp), verticalAlignment = Alignment.Top) {
            Box {
                Cover(entry.manga, Modifier.width(58.dp).height(82.dp), corner = 9.dp)
                Box(
                    Modifier.align(Alignment.TopEnd).padding(4.dp).size(21.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(Brush.linearGradient(listOf(Accent, Accent.copy(alpha = 0.7f)))),
                    contentAlignment = Alignment.Center,
                ) {
                    AkkordIcon(Glyph.BOOKMARK, Modifier.size(11.dp), Ink)
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    entry.mangaTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    buildString {
                        append(entry.chapter.name)
                        entry.chapter.bookmarkPage?.let { append(" · позиция ").append(it + 1) }
                    },
                    color = Accent2,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                entry.chapter.bookmarkNote?.takeIf { it.isNotBlank() }?.let { note ->
                    Row(
                        Modifier.fillMaxWidth().padding(top = 2.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Accent.copy(alpha = 0.08f))
                            .border(1.dp, Accent.copy(alpha = 0.18f), RoundedCornerShape(8.dp)),
                    ) {
                        Box(Modifier.width(2.dp).height(34.dp).background(Accent))
                        Text(
                            note,
                            color = TextMain.copy(alpha = 0.82f),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                        )
                    }
                }
                entry.chapter.summary?.takeIf { it.isNotBlank() }?.let { summary ->
                    Text(
                        summary,
                        color = TextDim,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Открыть →", color = Accent, style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.weight(1f))
                    entry.chapter.bookmarkPage?.let { page ->
                        Pill("стр. ${page + 1}", color = Amber)
                    }
                }
            }
        }
    }
}

