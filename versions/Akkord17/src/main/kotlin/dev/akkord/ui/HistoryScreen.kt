package dev.akkord.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.akkord.core.Chapter
import dev.akkord.core.HistoryItem
import dev.akkord.core.Manga
import dev.akkord.data.AppState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** История чтения — как в Mihon: последнее сверху, клик продолжает главу. */
@Composable
fun HistoryScreen(vm: AppViewModel, state: AppState) {
    val rows = state.history.mapNotNull { item ->
        val manga = state.mangas.firstOrNull { it.id == item.mangaId } ?: return@mapNotNull null
        val chapter = state.chapters.firstOrNull { it.id == item.chapterId }
        Triple(manga, chapter, item)
    }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(start = 28.dp, end = 28.dp, top = 24.dp)) {
            Text("История", style = MaterialTheme.typography.displaySmall)
            Text(
                if (rows.isEmpty()) "Здесь появятся открытые главы"
                else "Последние ${rows.size} записей",
                color = TextDim,
            )
        }

        if (rows.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                EmptyState("Пока ничего не читали", "Открой главу — она появится здесь вместе с позицией.")
            }
            return
        }

        Spacer(Modifier.height(14.dp))
        LazyColumn(Modifier.fillMaxSize()) {
            items(rows, key = { it.third.chapterId }) { (manga, chapter, item) ->
                HistoryRow(
                    manga = manga,
                    chapter = chapter,
                    item = item,
                    onClick = {
                        if (chapter != null) vm.openChapter(manga, chapter) else vm.openManga(manga)
                    },
                )
                HorizontalDivider(color = Surface2)
            }
        }
    }
}

@Composable
private fun HistoryRow(
    manga: Manga,
    chapter: Chapter?,
    item: HistoryItem,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick)
            .padding(horizontal = 28.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(manga, Modifier.width(46.dp).height(64.dp), corner = 8.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                displayTitle(manga),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                chapter?.name ?: "Глава недоступна",
                color = if (chapter == null) TextDim else TextMain.copy(alpha = 0.8f),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (chapter != null && chapter.pageCount > 0) "стр. ${item.page + 1} / ${chapter.pageCount}"
                    else "позиция ${item.page + 1}",
                    color = Accent,
                    style = MaterialTheme.typography.labelSmall,
                )
                Text(ago(item.at), color = TextDim, style = MaterialTheme.typography.labelSmall)
            }
        }
        Text("продолжить →", color = Accent, style = MaterialTheme.typography.labelSmall)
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
