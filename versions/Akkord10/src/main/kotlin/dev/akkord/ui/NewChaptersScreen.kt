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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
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

    Column(Modifier.fillMaxSize().background(Color.Transparent).padding(26.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Новинки", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                Text(
                    if (items.isEmpty()) "Новых глав пока нет"
                    else "Новых глав: ${items.size} · тайтлов: ${items.map { it.manga.id }.distinct().size}",
                    color = TextDim,
                )
            }
            if (items.isNotEmpty()) {
                TextButton(onClick = { vm.markAllNewChaptersSeen() }) { Text("Отметить всё просмотренным") }
            }
            Spacer(Modifier.width(8.dp))
            Button(onClick = { vm.refreshTracked(force = true) }, enabled = !trackingBusy) {
                if (trackingBusy) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                }
                Text(if (trackingBusy) "Проверяю…" else "Проверить сейчас")
            }
        }
        trackingStatus?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, color = TextDim, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(18.dp))

        when {
            items.isEmpty() -> EmptyNewChapters(tracked = tracked.size)
            else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(items, key = { it.chapter.id }) { item ->
                    val progress = progressOf(state, item.manga.id)
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp))
                            .background(Surface1)
                            .clickable { vm.openChapter(item.manga, item.chapter) }
                            .padding(15.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            modifier = Modifier.size(42.dp),
                            color = Accent.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            androidx.compose.foundation.layout.Box(contentAlignment = Alignment.Center) {
                                Text("+", color = Accent, style = MaterialTheme.typography.titleLarge)
                            }
                        }
                        Spacer(Modifier.width(13.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                displayTitle(item.manga),
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                item.chapter.name,
                                color = TextMain,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                buildString {
                                    append(vm.sourceName(item.chapter.sourceId ?: item.manga.sourceId))
                                    if (progress.started) {
                                        append(" · остановился на: ").append(progress.chapterLabel)
                                    }
                                },
                                color = TextDim,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        OutlinedButton(
                            onClick = { vm.markNewChaptersSeen(item.manga.id) },
                            modifier = Modifier.padding(start = 8.dp),
                        ) { Text("Скрыть") }
                        Spacer(Modifier.width(8.dp))
                        Text("Читать →", color = Accent, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyNewChapters(tracked: Int) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = Surface1,
        shape = RoundedCornerShape(18.dp),
    ) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Здесь появятся новые главы", style = MaterialTheme.typography.titleLarge)
            Text(
                if (tracked == 0) {
                    "Открой карточку тайтла и включи «Следить за новыми главами». " +
                        "Akkord будет периодически проверять источник и складывать новые главы сюда."
                } else {
                    "Слежение включено для $tracked ${pluralRu(tracked, "тайтла", "тайтлов", "тайтлов")}. " +
                        "Можно проверить прямо сейчас или подождать — частота задаётся в настройках."
                },
                color = TextDim,
            )
        }
    }
}
