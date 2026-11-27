package dev.akkord.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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

    Column(Modifier.fillMaxSize().background(Color.Transparent).padding(26.dp)) {
        Text("Закладки", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
        Text("Сохранённые главы и места, к которым можно быстро вернуться", color = TextDim)
        Spacer(Modifier.height(20.dp))

        if (entries.isEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = Surface1,
                shape = RoundedCornerShape(18.dp),
            ) {
                Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Пока нет закладок", style = MaterialTheme.typography.titleLarge)
                    Text("Во время чтения нажми «☆ Закладка», чтобы сохранить главу здесь.", color = TextDim)
                }
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(entries, key = { it.chapter.id }) { entry ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp))
                            .background(Surface1).clickable { vm.openBookmark(entry.manga, entry.chapter) }
                            .padding(15.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            modifier = Modifier.size(42.dp),
                            color = Accent.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            androidx.compose.foundation.layout.Box(contentAlignment = Alignment.Center) {
                                Text("★", color = Accent, style = MaterialTheme.typography.titleLarge)
                            }
                        }
                        Spacer(Modifier.width(13.dp))
                        Column(Modifier.weight(1f)) {
                            Text(entry.mangaTitle, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                buildString {
                                    append(entry.chapter.name)
                                    entry.chapter.bookmarkPage?.let { append(" · позиция ").append(it + 1) }
                                },
                                color = TextDim,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            entry.chapter.bookmarkNote?.takeIf { it.isNotBlank() }?.let { note ->
                                Text(
                                    note,
                                    color = TextDim,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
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
                        }
                        Text("Открыть →", color = Accent, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}
