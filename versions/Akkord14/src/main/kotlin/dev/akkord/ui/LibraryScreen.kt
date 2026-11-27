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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.akkord.core.ContentKind
import dev.akkord.core.LibraryStatus
import dev.akkord.data.AppState
import dev.akkord.data.CrossSourceIndex
import dev.akkord.data.groupLibrary
import dev.akkord.data.progressOf

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LibraryScreen(vm: AppViewModel, state: AppState) {
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf<Long?>(null) }
    var kind by remember { mutableStateOf<ContentKind?>(null) }
    var status by remember { mutableStateOf<LibraryStatus?>(null) }
    var onlyUnread by remember { mutableStateOf(false) }
    var sortMode by remember { mutableStateOf("По названию") }
    var listMode by remember { mutableStateOf(false) }

    val unreadByManga = remember(state.chapters) {
        state.chapters.filter { !it.read }.mapTo(HashSet()) { it.mangaId }
    }

    // Cross-source: одна карточка на произведение, даже если оно добавлено с
    // нескольких сайтов. Исходные записи остаются в состоянии — библиотека
    // прячет только дубликаты, не теряя главы и прогресс.
    val crossIndex: CrossSourceIndex = remember(
        state.mangas,
        state.chapters,
        state.history,
        state.settings.crossSourceLibrary,
    ) {
        groupLibrary(
            mangas = state.mangas,
            chapters = state.chapters,
            history = state.history,
            enabled = state.settings.crossSourceLibrary,
        )
    }

    val unreadByWork = remember(crossIndex, state.chapters) {
        crossIndex.works.associate { work ->
            work.id to (work.sources.maxOfOrNull { source ->
                state.chapters.count { it.mangaId == source.id && !it.read }
            } ?: 0)
        }
    }
    val totalUnread = unreadByWork.values.sum()

    val historyTime = remember(state.history) {
        state.history.groupBy { it.mangaId }.mapValues { (_, entries) -> entries.maxOfOrNull { it.at } ?: 0L }
    }
    val items = remember(crossIndex, query, category, kind, status, onlyUnread, unreadByManga, sortMode, historyTime) {
        val filtered = crossIndex.works
            .filter { work ->
                work.sources.any { source ->
                    (category == null || category in source.categoryIds) &&
                        (kind == null || source.kind == kind) &&
                        (status == null || source.libraryStatus == status) &&
                        (query.isBlank() || source.title.contains(query, ignoreCase = true) ||
                            source.alternateTitles.any { it.contains(query, ignoreCase = true) } ||
                            source.author?.contains(query, ignoreCase = true) == true)
                }
            }
            .filter { work -> !onlyUnread || work.sources.any { it.id in unreadByManga } }
        when (sortMode) {
            "Сначала новые" -> filtered.sortedByDescending { it.primary.addedAt }
            "Недавно читали" -> filtered.sortedByDescending { work ->
                work.sources.maxOfOrNull { historyTime[it.id] ?: 0L } ?: 0L
            }
            else -> filtered.sortedBy { it.title.lowercase() }
        }
    }

    val recent = remember(state.history, state.mangas, state.chapters, crossIndex) {
        val fromHistory: List<Pair<dev.akkord.core.Manga, dev.akkord.core.HistoryItem?>> =
            state.history.mapNotNull { h ->
                state.mangas.firstOrNull { it.id == h.mangaId }?.let { manga ->
                    (crossIndex.primaryFor(manga.id) ?: manga) to h
                }
            }
        val ids = fromHistory.mapTo(HashSet<String>()) { it.first.id }
        val fromSavedChapters = state.mangas
            .map { crossIndex.primaryFor(it.id) ?: it }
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
                    "${crossIndex.groups.size} " +
                        pluralRu(crossIndex.groups.size, "тайтл", "тайтла", "тайтлов") +
                        (if (state.mangas.size > crossIndex.groups.size) " · ${state.mangas.size} записей источников" else "") +
                        " · $totalUnread не прочитано",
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
                    selected = category == null && kind == null && status == null && !onlyUnread,
                    onClick = { category = null; kind = null; status = null; onlyUnread = false },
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
                FilterChip(
                    selected = onlyUnread,
                    onClick = { onlyUnread = !onlyUnread },
                    label = {
                        val unreadTitles = crossIndex.works.count { work -> work.sources.any { it.id in unreadByManga } }
                        Text(if (unreadTitles > 0) "Непрочитанные · $unreadTitles" else "Непрочитанные")
                    },
                )
                Spacer(Modifier.width(10.dp))
                LibraryStatus.entries.filter { it != LibraryStatus.NONE }.forEach { entry ->
                    val count = crossIndex.works.count { work -> work.sources.any { it.libraryStatus == entry } }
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

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "${items.size} из ${crossIndex.groups.size} произведений",
                color = TextDim,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = {
                sortMode = when (sortMode) {
                    "По названию" -> "Сначала новые"
                    "Сначала новые" -> "Недавно читали"
                    else -> "По названию"
                }
            }) { Text("Сортировка: $sortMode") }
            OutlinedButton(onClick = { listMode = !listMode }) {
                Text(if (listMode) "Сетка" else "Список")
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
        } else if (listMode) {
            LazyColumn(
                contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 6.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                items(items, key = { it.id }) { work ->
                    val manga = work.primary
                    val unread = unreadByWork[work.id] ?: 0
                    val progress = progressOf(state, manga.id)
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(13.dp))
                            .background(Surface1)
                            .clickable { vm.openManga(manga) }
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Cover(manga, Modifier.width(54.dp).height(76.dp), corner = 8.dp)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(displayTitle(manga), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(manga.author ?: manga.format.label, color = TextDim, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                buildList {
                                    if (progress.hasProgress) add("${progress.chapterLabel} · ${progress.positionLabel}")
                                    if (unread > 0) add("$unread непрочитанных")
                                    if (work.sourceCount > 1) add("${work.sourceCount} источника")
                                }.ifEmpty { listOf(manga.libraryStatus.label.takeUnless { manga.libraryStatus == dev.akkord.core.LibraryStatus.NONE } ?: "В библиотеке") }.joinToString(" · "),
                                color = TextDim,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TextButton(onClick = { vm.openManga(manga) }) { Text("Открыть") }
                    }
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(166.dp),
                contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 6.dp, bottom = 28.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                items(items, key = { it.id }) { work ->
                    val manga = work.primary
                    val ids = work.sources.mapTo(HashSet()) { it.id }
                    val unread = unreadByWork[work.id] ?: 0
                    val progress = progressOf(state, manga.id)
                    Column {
                        MangaCard(
                            manga,
                            unread,
                            onClick = { vm.openManga(manga) },
                            modifier = Modifier.testTag("library-card-${manga.id}"),
                            sourceCount = work.sourceCount,
                        )
                        if (state.history.any { it.mangaId in ids } || progress.hasProgress) {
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
            Text(displayTitle(manga), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
            Text(progress, color = TextDim, style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("продолжить →", color = Accent, style = MaterialTheme.typography.labelSmall)
        }
    }
}
