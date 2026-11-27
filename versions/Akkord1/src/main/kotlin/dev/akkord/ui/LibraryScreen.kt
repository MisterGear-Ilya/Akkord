package dev.akkord.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.akkord.core.ContentKind
import dev.akkord.core.LibraryStatus
import dev.akkord.data.AppState
import dev.akkord.data.progressOf

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LibraryScreen(vm: AppViewModel, state: AppState) {
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf<Long?>(null) }
    var kind by remember { mutableStateOf<ContentKind?>(null) }
    var status by remember { mutableStateOf<LibraryStatus?>(null) }

    val items = remember(state.mangas, state.chapters, query, category, kind, status) {
        state.mangas
            .filter { category == null || category in it.categoryIds }
            .filter { kind == null || it.kind == kind }
            .filter { status == null || it.libraryStatus == status }
            .filter { query.isBlank() || it.title.contains(query, ignoreCase = true) }
            .sortedBy { it.title.lowercase() }
    }

    val recent = remember(state.history, state.mangas, state.chapters) {
        val fromHistory: List<Pair<dev.akkord.core.Manga, dev.akkord.core.HistoryItem?>> =
            state.history.mapNotNull { h ->
                state.mangas.firstOrNull { it.id == h.mangaId }?.let { it to h }
            }
        val ids = fromHistory.mapTo(HashSet<String>()) { it.first.id }
        val fromSavedChapters = state.mangas
            .filter { it.id !in ids && progressOf(state, it.id).hasProgress }
            .map { it to null }
        (fromHistory + fromSavedChapters).distinctBy { it.first.id }.take(8)
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 28.dp, end = 28.dp, top = 22.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Библиотека", style = MaterialTheme.typography.displaySmall)
                Text(
                    "${state.mangas.size} " +
                        pluralRu(state.mangas.size, "тайтл", "тайтла", "тайтлов") +
                        " · ${state.chapters.count { !it.read }} не прочитано",
                    color = TextDim,
                )
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Поиск") },
                singleLine = true,
                modifier = Modifier.width(230.dp),
            )
            Spacer(Modifier.width(10.dp))
            OutlinedButton(onClick = { vm.importLocal() }) { Text("Сканировать") }
            Spacer(Modifier.width(8.dp))
            Button(onClick = { vm.pickLibraryFolder() }) { Text("Папка книг") }
        }

        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp)) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    selected = category == null && kind == null && status == null,
                    onClick = { category = null; kind = null; status = null },
                    label = { Text("Все") },
                )
                FilterChip(
                    selected = kind == ContentKind.MANGA,
                    onClick = { kind = if (kind == ContentKind.MANGA) null else ContentKind.MANGA },
                    label = { Text("Манга") },
                )
                FilterChip(
                    selected = kind == ContentKind.BOOK,
                    onClick = { kind = if (kind == ContentKind.BOOK) null else ContentKind.BOOK },
                    label = { Text("Книги") },
                )
                Spacer(Modifier.width(10.dp))
                LibraryStatus.entries.filter { it != LibraryStatus.NONE }.forEach { entry ->
                    val count = state.mangas.count { it.libraryStatus == entry }
                    FilterChip(
                        selected = status == entry,
                        onClick = { status = if (status == entry) null else entry },
                        label = { Text(if (count > 0) "${entry.label} · $count" else entry.label) },
                    )
                }
            }
            // Полки — отдельная строка: их названия могут совпадать со статусами,
            // и в одном ряду было непонятно, что выбрано.
            if (state.categories.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Полки:",
                        color = TextDim,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(end = 2.dp),
                    )
                    state.categories.sortedBy { it.order }.forEach { cat ->
                        FilterChip(
                            selected = category == cat.id,
                            onClick = { category = if (category == cat.id) null else cat.id },
                            label = { Text(cat.name) },
                        )
                    }
                }
            }
        }

        if (recent.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                Text(
                    "Продолжить",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(start = 28.dp, bottom = 8.dp),
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    items(recent.size) { index ->
                        val (manga, _) = recent[index]
                        val progress = progressOf(state, manga.id)
                        ContinueCard(manga, progress.summary, onClick = { vm.resume(manga) })
                    }
                }
            }
        }

        if (items.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                EmptyState(
                    "Пока пусто",
                    "Открой «Источники» и добавь что-нибудь, либо укажи папку с книгами и мангой.",
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(148.dp),
                contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 6.dp, bottom = 28.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                items(items, key = { it.id }) { manga ->
                    val unread = state.chapters.count { it.mangaId == manga.id && !it.read }
                    val progress = progressOf(state, manga.id)
                    Column {
                        MangaCard(manga, unread, onClick = { vm.openManga(manga) })
                        if (state.history.any { it.mangaId == manga.id } || progress.hasProgress) {
                            Text(
                                "${progress.chapterLabel} · ${progress.positionLabel}",
                                color = TextDim,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ContinueCard(manga: dev.akkord.core.Manga, progress: String, onClick: () -> Unit) {
    Row(
        Modifier
            .width(250.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Surface2)
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(manga, Modifier.width(52.dp).height(72.dp), corner = 8.dp)
        Spacer(Modifier.width(10.dp))
        Column {
            Text(manga.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
            Text(progress, color = TextDim, style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("продолжить →", color = Accent, style = MaterialTheme.typography.labelSmall)
        }
    }
}
