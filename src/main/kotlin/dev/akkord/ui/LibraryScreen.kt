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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.akkord.core.ContentKind
import dev.akkord.core.LibraryStatus
import dev.akkord.core.Manga
import dev.akkord.data.AppState
import dev.akkord.data.CrossSourceIndex
import dev.akkord.data.ReadingProgress
import dev.akkord.data.groupLibrary
import dev.akkord.data.progressOf

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LibraryScreen(vm: AppViewModel, state: AppState) {
    var query by remember { mutableStateOf("") }
    var categories by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var kind by remember { mutableStateOf<ContentKind?>(null) }
    var statuses by remember { mutableStateOf<Set<LibraryStatus>>(emptySet()) }
    var onlyUnread by remember { mutableStateOf(false) }
    var sortMode by remember { mutableStateOf("По названию") }
    var listMode by remember { mutableStateOf(false) }
    var showLinkImport by remember { mutableStateOf(false) }
    val gridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()

    val unreadCountByManga = remember(state.chapters) {
        state.chapters.asSequence()
            .filter { !it.read }
            .groupingBy { it.mangaId }
            .eachCount()
    }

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

    val unreadByWork = remember(crossIndex, unreadCountByManga) {
        crossIndex.works.associate { work ->
            work.id to (work.sources.maxOfOrNull { source ->
                unreadCountByManga[source.id] ?: 0
            } ?: 0)
        }
    }
    val totalUnread = unreadByWork.values.sum()

    val historyTime = remember(state.history) {
        state.history.groupBy { it.mangaId }.mapValues { (_, entries) -> entries.maxOfOrNull { it.at } ?: 0L }
    }
    val items = remember(crossIndex, query, categories, kind, statuses, onlyUnread, unreadCountByManga, sortMode, historyTime) {
        val filtered = crossIndex.works
            .filter { work ->
                work.sources.any { source ->
                    (categories.isEmpty() || source.categoryIds.any { it in categories }) &&
                        (kind == null || source.kind == kind) &&
                        (statuses.isEmpty() || source.libraryStatus in statuses) &&
                        (query.isBlank() || source.title.contains(query, ignoreCase = true) ||
                            source.alternateTitles.any { it.contains(query, ignoreCase = true) } ||
                            source.author?.contains(query, ignoreCase = true) == true)
                }
            }
            .filter { work -> !onlyUnread || work.sources.any { unreadCountByManga.containsKey(it.id) } }
        when (sortMode) {
            "Сначала новые" -> filtered.sortedByDescending { it.primary.addedAt }
            "Недавно читали" -> filtered.sortedByDescending { work ->
                work.sources.maxOfOrNull { historyTime[it.id] ?: 0L } ?: 0L
            }
            else -> filtered.sortedBy { it.title.lowercase() }
        }
    }

    val recent = remember(state.history, state.mangas, state.chapters, crossIndex) {
        val fromHistory = state.history.mapNotNull { h ->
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

    // Верхняя часть библиотеки теперь прокручивается вместе с полкой: фильтры
    // не занимают половину экрана и не мешают листать длинный список.
    val headerContent: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth()) {
            BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 22.dp)) {
                val stacked = maxWidth < 1050.dp
                val title: @Composable () -> Unit = {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("АРХИВ ЧИТАТЕЛЯ", style = AkkordEyebrow, color = Accent)
                        Text(
                            "Библиотека",
                            style = MaterialTheme.typography.displaySmall,
                        )
                        Text(
                            "${crossIndex.groups.size} " +
                                pluralRu(crossIndex.groups.size, "тайтл", "тайтла", "тайтлов") +
                                (if (state.mangas.size > crossIndex.groups.size) " · ${state.mangas.size} записей источников" else "") +
                                " · $totalUnread не прочитано",
                            color = TextDim,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                val search: @Composable (Modifier) -> Unit = { modifier ->
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text("Фильтр по названию или автору", color = TextDim) },
                        leadingIcon = { AkkordIcon(Glyph.SEARCH, Modifier.size(15.dp), TextDim) },
                        singleLine = true,
                        shape = ControlShape,
                        modifier = modifier,
                    )
                }
                if (stacked) {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        title()
                        search(Modifier.fillMaxWidth())
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { vm.importLocal() },
                                shape = ControlShape,
                                modifier = Modifier.weight(1f),
                            ) {
                                AkkordIcon(Glyph.REFRESH, Modifier.size(13.dp), TextDim)
                                Spacer(Modifier.width(6.dp))
                                Text("Сканировать")
                            }
                            Button(
                                onClick = { vm.pickLibraryFolder() },
                                shape = ControlShape,
                                modifier = Modifier.weight(1f),
                            ) {
                                AkkordIcon(Glyph.PLUS, Modifier.size(13.dp), MaterialTheme.colorScheme.onPrimary)
                                Spacer(Modifier.width(6.dp))
                                Text("Папка книг")
                            }
                        }
                        OutlinedButton(
                            onClick = { showLinkImport = true },
                            shape = ControlShape,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            AkkordIcon(Glyph.EXTERNAL, Modifier.size(13.dp), TextDim)
                            Spacer(Modifier.width(6.dp))
                            Text("Импорт по ссылке")
                        }
                    }
                } else {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(Modifier.weight(1f)) { title() }
                        search(Modifier.width(230.dp))
                        OutlinedButton(onClick = { showLinkImport = true }, shape = ControlShape) {
                            AkkordIcon(Glyph.EXTERNAL, Modifier.size(13.dp), TextDim)
                            Spacer(Modifier.width(6.dp))
                            Text("Ссылка")
                        }
                        OutlinedButton(onClick = { vm.importLocal() }, shape = ControlShape) {
                            AkkordIcon(Glyph.REFRESH, Modifier.size(13.dp), TextDim)
                            Spacer(Modifier.width(6.dp))
                            Text("Сканировать")
                        }
                        Button(onClick = { vm.pickLibraryFolder() }, shape = ControlShape) {
                            AkkordIcon(Glyph.PLUS, Modifier.size(13.dp), MaterialTheme.colorScheme.onPrimary)
                            Spacer(Modifier.width(6.dp))
                            Text("Папка книг")
                        }
                    }
                }
            }
    
            Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    AkkordChip(
                        text = "Все",
                        selected = categories.isEmpty() && kind == null && statuses.isEmpty() && !onlyUnread,
                        onClick = { categories = emptySet(); kind = null; statuses = emptySet(); onlyUnread = false },
                    )
                    AkkordChip(
                        text = "Манга",
                        selected = kind == ContentKind.MANGA,
                        onClick = { kind = if (kind == ContentKind.MANGA) null else ContentKind.MANGA },
                        tint = Accent2,
                    )
                    AkkordChip(
                        text = "Книги",
                        selected = kind == ContentKind.BOOK,
                        onClick = { kind = if (kind == ContentKind.BOOK) null else ContentKind.BOOK },
                        tint = Amber,
                    )
                    AkkordChip(
                        text = run {
                            val unreadTitles = crossIndex.works.count { work -> work.sources.any { unreadCountByManga.containsKey(it.id) } }
                            if (unreadTitles > 0) "Непрочитанные · $unreadTitles" else "Непрочитанные"
                        },
                        selected = onlyUnread,
                        onClick = { onlyUnread = !onlyUnread },
                    )
                }
                Spacer(Modifier.height(7.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Статус:",
                        color = TextDim,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(end = 4.dp),
                    )
                    LibraryStatus.entries.filter { it != LibraryStatus.NONE }.forEach { entry ->
                        val count = crossIndex.works.count { work -> work.sources.any { it.libraryStatus == entry } }
                        AkkordChip(
                            text = if (count > 0) "${entry.label} · $count" else entry.label,
                            selected = entry in statuses,
                            onClick = {
                                statuses = if (entry in statuses) statuses - entry else statuses + entry
                            },
                            tint = libraryStatusColor(entry),
                        )
                    }
                }
                if (state.categories.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Полки",
                            color = TextDim,
                            style = AkkordEyebrow,
                            modifier = Modifier.padding(end = 4.dp),
                        )
                        state.categories.sortedBy { it.order }.forEach { cat ->
                            AkkordChip(
                                text = cat.name,
                                selected = cat.id in categories,
                                onClick = {
                                    categories = if (cat.id in categories) categories - cat.id else categories + cat.id
                                },
                                tint = Accent2,
                            )
                        }
                    }
                }
            }
    
            Row(
                Modifier.fillMaxWidth().padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "${items.size} из ${crossIndex.groups.size} произведений",
                    color = TextDim,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.weight(1f),
                )
                AkkordChip(
                    text = "Сортировка: $sortMode",
                    selected = false,
                    onClick = {
                        sortMode = when (sortMode) {
                            "По названию" -> "Сначала новые"
                            "Сначала новые" -> "Недавно читали"
                            else -> "По названию"
                        }
                    },
                )
                AkkordChip(
                    text = if (listMode) "Сетка" else "Список",
                    selected = listMode,
                    onClick = { listMode = !listMode },
                    tint = Accent2,
                )
            }
        }
    }

    val continueContent: @Composable () -> Unit = {
        if (recent.isNotEmpty() && state.settings.libraryContinueVisible) {
            Column(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp)) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Продолжить", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                    Text("с того места, где остановился", color = TextDim, style = MaterialTheme.typography.labelSmall)
                    Spacer(Modifier.width(8.dp))
                    TextButton(
                        onClick = {
                            vm.setSettings(state.settings.copy(libraryContinueVisible = false))
                        },
                    ) {
                        AkkordIcon(Glyph.CLOSE, Modifier.size(11.dp), TextDim)
                        Spacer(Modifier.width(4.dp))
                        Text("Скрыть", color = TextDim, style = MaterialTheme.typography.labelSmall)
                    }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(recent.size) { index ->
                        val (manga, _) = recent[index]
                        ContinueCard(manga, progressOf(state, manga.id)) { vm.resume(manga) }
                    }
                }
            }
        }
    }

    val emptyContent: @Composable () -> Unit = {
        Box(Modifier.fillMaxWidth().height(300.dp), contentAlignment = Alignment.Center) {
            EmptyState(
                "Пока пусто",
                "Открой «Источники» и добавь что-нибудь, либо укажи папку с книгами и мангой.",
            )
        }
    }

    val showContinue = recent.isNotEmpty() && state.settings.libraryContinueVisible

    Box(Modifier.fillMaxSize()) {
        if (listMode) {
            Box(Modifier.fillMaxSize()) {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(start = 26.dp, end = 36.dp, bottom = 34.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxSize().testTag("library-list"),
                ) {
                    item(key = "library-header") { headerContent() }
                    if (showContinue) item(key = "library-continue") { continueContent() }
                    if (items.isEmpty()) item(key = "library-empty") { emptyContent() }
                    items(items, key = { it.id }) { work ->
                        val manga = work.primary
                        val unread = unreadByWork[work.id] ?: 0
                        val progress = progressOf(state, manga.id)
                        ListRow(
                            manga = manga,
                            unread = unread,
                            sourceCount = work.sourceCount,
                            progress = progress,
                            onClick = { vm.openManga(manga) },
                            menuItems = menuFor(vm, manga),
                        )
                    }
                }
                AkkordScrollbar(
                    listState,
                    Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 10.dp, horizontal = 4.dp),
                )
            }
        } else {
            Box(Modifier.fillMaxSize()) {
                LazyVerticalGrid(
                    state = gridState,
                    columns = if (state.settings.libraryColumns in 2..10) {
                        GridCells.Fixed(state.settings.libraryColumns)
                    } else {
                        GridCells.Adaptive(172.dp)
                    },
                    contentPadding = PaddingValues(start = 26.dp, end = 36.dp, bottom = 34.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(22.dp),
                    modifier = Modifier.fillMaxSize().testTag("library-grid"),
                ) {
                    item(key = "library-header", span = { GridItemSpan(maxLineSpan) }) { headerContent() }
                    if (showContinue) {
                        item(key = "library-continue", span = { GridItemSpan(maxLineSpan) }) { continueContent() }
                    }
                    if (items.isEmpty()) {
                        item(key = "library-empty", span = { GridItemSpan(maxLineSpan) }) { emptyContent() }
                    }
                    items(items, key = { it.id }) { work ->
                        val manga = work.primary
                        val unread = unreadByWork[work.id] ?: 0
                        val progress = progressOf(state, manga.id)
                        Column {
                            MangaCard(
                                manga,
                                unread,
                                onClick = { vm.openManga(manga) },
                                modifier = Modifier.testTag("library-card-${manga.id}"),
                                sourceCount = work.sourceCount,
                                menuItems = menuFor(vm, manga),
                                progressLabel = if (progress.hasProgress) progress.short else null,
                                dense = state.settings.libraryColumns >= 8,
                            )
                        }
                    }
                }
                AkkordScrollbar(
                    gridState,
                    Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 10.dp, horizontal = 4.dp),
                )
            }
        }
    }

    if (showLinkImport) {
        LinkImportDialog(vm) { showLinkImport = false }
    }
}

private fun menuFor(vm: AppViewModel, manga: Manga): List<Pair<String, () -> Unit>> = buildList {
    add("Открыть карточку" to { vm.openManga(manga) })
    add("Продолжить чтение" to { vm.resume(manga) })
    add((if (manga.tracked) "Не следить за главами" else "Следить за главами") to { vm.toggleTracked(manga) })
    add("Открыть на сайте источника" to { vm.openMangaSite(manga) })
}

@Composable
private fun ListRow(
    manga: Manga,
    unread: Int,
    sourceCount: Int,
    progress: ReadingProgress,
    onClick: () -> Unit,
    menuItems: List<Pair<String, () -> Unit>>,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    androidx.compose.foundation.ContextMenuArea(
        items = { menuItems.map { (label, action) -> androidx.compose.foundation.ContextMenuItem(label, action) } },
    ) {
        Row(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(if (hovered) Surface2.copy(alpha = 0.65f) else Color.Transparent)
                .clickable(onClick = onClick).hoverable(interaction)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                Modifier.width(3.dp).height(58.dp).clip(RoundedCornerShape(50))
                    .background(if (hovered) Accent else Border.copy(alpha = 0.7f)),
            )
            Cover(manga, Modifier.width(54.dp).height(76.dp), corner = 8.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text(
                        displayTitle(manga),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (unread > 0) {
                        Box(
                            Modifier.clip(RoundedCornerShape(50)).background(Accent)
                                .padding(horizontal = 6.dp, vertical = 1.dp),
                        ) {
                            Text("$unread", color = Ink, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                Text(
                    manga.author ?: manga.format.label,
                    color = TextDim,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    buildList {
                        if (progress.hasProgress) add("${progress.chapterLabel} · ${progress.positionLabel}")
                        if (unread > 0) add("$unread непрочитанных")
                        if (sourceCount > 1) add("$sourceCount источника")
                    }.ifEmpty {
                        listOf(
                            manga.libraryStatus.label.takeUnless { manga.libraryStatus == LibraryStatus.NONE }
                                ?: "В библиотеке",
                        )
                    }.joinToString(" · "),
                    color = TextDim,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                AkkordProgress(
                    value = if (progress.hasProgress) (progress.chapterPercent / 100f).coerceIn(0f, 1f) else 0f,
                    color = Accent2,
                    height = 3.dp,
                    modifier = Modifier.width(180.dp),
                )
            }
            Surface(
                color = Color.White.copy(alpha = 0.04f),
                shape = RoundedCornerShape(9.dp),
                border = BorderStroke(1.dp, Border.copy(alpha = 0.5f)),
            ) {
                Row(
                    Modifier.clickable(onClick = onClick).padding(horizontal = 11.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text("Открыть", color = TextMain, style = MaterialTheme.typography.labelMedium)
                    AkkordIcon(Glyph.CHEVRON_RIGHT, Modifier.size(11.dp), TextDim)
                }
            }
        }
    }
}

@Composable
private fun ContinueCard(manga: Manga, progress: ReadingProgress, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Surface(
        modifier = Modifier.width(272.dp).clickable(onClick = onClick).hoverable(interaction),
        color = if (hovered) Surface2 else Surface1.copy(alpha = 0.82f),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, if (hovered) Accent.copy(alpha = 0.42f) else Border.copy(alpha = 0.6f)),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(manga, Modifier.width(54.dp).height(76.dp), corner = 10.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    displayTitle(manga),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    if (progress.hasProgress) progress.short else manga.format.label,
                    color = TextDim,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                AkkordProgress(
                    value = if (progress.hasProgress) (progress.chapterPercent / 100f).coerceIn(0f, 1f) else 0f,
                    color = Accent2,
                    height = 3.dp,
                )
                Text("продолжить", color = Accent, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
