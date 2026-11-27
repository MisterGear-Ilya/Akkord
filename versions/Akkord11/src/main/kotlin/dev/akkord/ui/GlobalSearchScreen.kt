package dev.akkord.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import dev.akkord.core.MangaFormat
import dev.akkord.core.RightsStatus
import dev.akkord.data.AppState
import dev.akkord.data.CrossSourceGroup
import dev.akkord.data.attachStoredCrossSourceMetadata
import dev.akkord.data.groupLibrary
import dev.akkord.data.sources.Sources
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine

private enum class RightsFilter { ALL, KNOWN, UNKNOWN }

@Composable
private fun FilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    enabled: Boolean = true,
    label: @Composable () -> Unit,
) {
    val foreground = if (selected) TextMain else TextDim
    Surface(
        modifier = Modifier.heightIn(min = 23.dp).clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(8.dp),
        color = if (selected) Accent.copy(alpha = 0.20f) else Surface1,
        contentColor = foreground,
        border = BorderStroke(1.dp, if (selected) Accent.copy(alpha = 0.7f) else Surface2),
    ) {
        Box(Modifier.padding(horizontal = 7.dp, vertical = 2.dp), contentAlignment = Alignment.Center) {
            CompositionLocalProvider(
                LocalContentColor provides foreground,
                LocalTextStyle provides MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
            ) { label() }
        }
    }
}

@Composable
fun GlobalSearchScreen(vm: AppViewModel, state: AppState) {
    val results by vm.globalSearchResults.collectAsState()
    val stats by vm.globalSearchStats.collectAsState()
    val busy by vm.globalSearchBusy.collectAsState()
    val browseMode by vm.globalBrowseMode.collectAsState()
    val actionBusy by remember(vm.busy, vm.libraryBusy) {
        combine(vm.busy, vm.libraryBusy) { loading, library -> loading || library }
    }.collectAsState(false)
    val sourceCount by vm.globalSearchSources.collectAsState()
    val page by vm.globalSearchPageNumber.collectAsState()
    var query by remember { mutableStateOf(vm.globalSearchQuery.value) }
    var kindFilter by remember { mutableStateOf<ContentKind?>(null) }
    var formatFilter by remember { mutableStateOf<MangaFormat?>(null) }
    var rightsFilter by remember { mutableStateOf(RightsFilter.ALL) }
    var sourceFilter by remember { mutableStateOf<Set<String>>(emptySet()) }
    var filtersExpanded by remember { mutableStateOf(false) }
    val gridState = rememberLazyGridState()
    var lastAutoLoadIndex by remember { mutableIntStateOf(-1) }
    var autoLoadArmed by remember { mutableStateOf(true) }

    val filtered = remember(results, kindFilter, formatFilter, rightsFilter, sourceFilter) {
        results.filter { manga ->
            (sourceFilter.isEmpty() || sourceFilter.any { selected ->
                manga.sourceId.equals(selected, ignoreCase = true) ||
                    manga.id.startsWith("$selected:", ignoreCase = true) ||
                    manga.id.startsWith("$selected/", ignoreCase = true)
            }) &&
                (kindFilter == null || manga.kind == kindFilter) &&
                (formatFilter == null || manga.format == formatFilter) &&
                when (rightsFilter) {
                    RightsFilter.ALL -> true
                    RightsFilter.KNOWN -> manga.rightsStatus != RightsStatus.UNKNOWN
                    RightsFilter.UNKNOWN -> manga.rightsStatus == RightsStatus.UNKNOWN
                }
        }
    }

    // Один и тот же тайтл с разных сайтов — одна карточка. Внутри неё можно
    // переключиться на другой источник, не теряя найденный результат.
    val grouped = remember(filtered, state.mangas, state.settings.crossSourceLibrary) {
        val candidates = attachStoredCrossSourceMetadata(filtered, state.mangas)
        groupLibrary(mangas = candidates, enabled = state.settings.crossSourceLibrary).groups
    }
    LaunchedEffect(query, kindFilter, formatFilter, sourceFilter, rightsFilter) {
        lastAutoLoadIndex = -1
        autoLoadArmed = true
    }

    val canLoadMore = stats.any { !it.loading && it.hasMore }
    val canAutoLoadMore = stats.any { !it.loading && it.hasMore && it.error == null }

    LaunchedEffect(gridState, filtered.size, busy, browseMode, canAutoLoadMore) {
        var previousFirstVisible = -1
        snapshotFlow {
            val layout = gridState.layoutInfo
            val lastVisible = layout.visibleItemsInfo.lastOrNull()?.index ?: -1
            val firstVisible = layout.visibleItemsInfo.firstOrNull()?.index ?: -1
            val isUserScrolling = gridState.isScrollInProgress &&
                (gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 0)
            Triple(lastVisible, firstVisible, isUserScrolling)
        }.collect { (lastVisible, firstVisible, isUserScrolling) ->
            if (shouldRearmAutoLoad(previousFirstVisible, firstVisible, isUserScrolling)) autoLoadArmed = true
            previousFirstVisible = firstVisible

            if (filtered.isNotEmpty() && autoLoadArmed && shouldAutoLoadMore(
                    lastVisibleIndex = lastVisible,
                    lastItemIndex = filtered.lastIndex,
                    previousTriggerIndex = lastAutoLoadIndex,
                    isUserScrolling = isUserScrolling,
                    isBusy = busy,
                    hasMore = canAutoLoadMore,
                )
            ) {
                autoLoadArmed = false
                lastAutoLoadIndex = lastVisible
                if (browseMode) vm.browseEverywhere(kindFilter, formatFilter, append = true)
                else vm.searchEverywhere(query, kindFilter, formatFilter, append = true)
            }
        }
    }

    val completedSources = stats.count { !it.loading }
    val hasIssues = stats.any { it.error != null }
    val hasActiveFilters = sourceFilter.isNotEmpty() || kindFilter != null || formatFilter != null || rightsFilter != RightsFilter.ALL
    val hasCatalogFilter = kindFilter != null || formatFilter != null
    val hasQuery = query.trim().length >= 2
    val selectedFormat = formatFilter
    val actionLabel = when {
        hasQuery && selectedFormat == MangaFormat.MANHWA -> "Искать манхву"
        hasQuery && selectedFormat != null -> "Искать ${selectedFormat.label.lowercase()}"
        hasQuery && kindFilter == ContentKind.MANGA -> "Искать мангу"
        hasQuery && kindFilter == ContentKind.BOOK -> "Искать книги"
        hasQuery -> "Искать везде"
        selectedFormat == MangaFormat.MANHWA -> "Каталог манхвы"
        selectedFormat != null -> "Каталог: ${selectedFormat.label.lowercase()}"
        kindFilter == ContentKind.MANGA -> "Каталог манги"
        kindFilter == ContentKind.BOOK -> "Каталог книг"
        else -> "Искать"
    }

    val runSearch = {
        sourceFilter = emptySet()
        if (hasQuery) vm.searchEverywhere(query, kindFilter, formatFilter)
        else if (hasCatalogFilter) vm.browseEverywhere(kindFilter, formatFilter)
        else vm.notify("Введи название или выбери тип каталога")
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 16.dp)) {
        Column(Modifier.weight(if (filtersExpanded) 0.48f else 0.30f).fillMaxWidth().verticalScroll(rememberScrollState())) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("DISCOVER  /  CATALOG", color = Accent2, style = MaterialTheme.typography.labelLarge.copy(letterSpacing = 1.8.sp))
                Text("Найди свою следующую историю", style = MaterialTheme.typography.displaySmall)
                Text(
                    "Поиск по подключённым каталогам манги, манхвы, книг и ранобэ.",
                    color = TextDim,
                )
            }
            if (hasIssues) {
                TextButton(
                    onClick = {
                        if (browseMode) vm.browseEverywhere(kindFilter, formatFilter)
                        else vm.searchEverywhere(query, kindFilter, formatFilter)
                    },
                    enabled = !busy,
                ) { Text("Повторить") }
            }
            TextButton(onClick = { vm.go(Screen.Browse) }) { Text("Источники") }
        }

        Spacer(Modifier.height(15.dp))
        Surface(
            Modifier.fillMaxWidth(),
            color = Surface1,
            shape = RoundedCornerShape(20.dp),
        ) {
            Column(Modifier.padding(16.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        placeholder = { Text("Название, альтернативное название или автор") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { runSearch() }),
                    )
                    Button(onClick = { runSearch() }, enabled = !busy && (hasQuery || hasCatalogFilter)) {
                        Text(actionLabel)
                    }
                    if (busy) CircularProgressIndicator(modifier = Modifier.width(23.dp), strokeWidth = 2.dp)
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = { filtersExpanded = !filtersExpanded }) {
                        Text(if (filtersExpanded) "Скрыть фильтры" else "Показать фильтры")
                    }
                    Spacer(Modifier.weight(1f))
                    if (hasActiveFilters) {
                        TextButton(onClick = {
                            sourceFilter = emptySet()
                            kindFilter = null
                            formatFilter = null
                            rightsFilter = RightsFilter.ALL
                            if (hasQuery) vm.searchEverywhere(query)
                            else vm.clearGlobalSearch()
                        }) { Text("Сбросить фильтры") }
                    }
                }
                if (filtersExpanded) {
                    Text("ТИП КОНТЕНТА", color = TextDim, style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.sp))
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 7.dp, bottom = 9.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FilterChip(
                            selected = kindFilter == null,
                            onClick = {
                                kindFilter = null
                                if (query.isBlank()) {
                                    if (formatFilter != null) vm.browseEverywhere(null, formatFilter)
                                    else vm.clearGlobalSearch()
                                }
                            },
                            label = { Text("Всё") },
                        )
                        FilterChip(
                            selected = kindFilter == ContentKind.MANGA,
                            onClick = {
                                val next = if (kindFilter == ContentKind.MANGA) null else ContentKind.MANGA
                                kindFilter = next
                                if (formatFilter == MangaFormat.BOOK || formatFilter == MangaFormat.NOVEL || formatFilter == MangaFormat.LIGHT_NOVEL) formatFilter = null
                                if (query.isBlank()) {
                                    if (formatFilter != null) vm.browseEverywhere(next, formatFilter)
                                    else if (next != null) vm.browseEverywhere(next, null)
                                    else vm.clearGlobalSearch()
                                }
                            },
                            label = { Text("Манга") },
                        )
                        FilterChip(
                            selected = kindFilter == ContentKind.BOOK,
                            onClick = {
                                val next = if (kindFilter == ContentKind.BOOK) null else ContentKind.BOOK
                                kindFilter = next
                                if (formatFilter != MangaFormat.BOOK && formatFilter != MangaFormat.NOVEL && formatFilter != MangaFormat.LIGHT_NOVEL) formatFilter = null
                                if (query.isBlank()) {
                                    if (formatFilter != null) vm.browseEverywhere(next, formatFilter)
                                    else if (next != null) vm.browseEverywhere(next, null)
                                    else vm.clearGlobalSearch()
                                }
                            },
                            label = { Text("Книги") },
                        )
                    }
                    Text("ФОРМАТ", color = TextDim, style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.sp))
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 7.dp, bottom = 9.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FilterChip(
                            selected = formatFilter == null,
                            onClick = {
                                formatFilter = null
                                if (query.isBlank()) {
                                    if (kindFilter != null) vm.browseEverywhere(kindFilter, null)
                                    else vm.clearGlobalSearch()
                                }
                            },
                            label = { Text("Все") },
                        )
                        MangaFormat.entries.filter { it != MangaFormat.UNKNOWN }.forEach { format ->
                            FilterChip(
                                selected = formatFilter == format,
                                onClick = {
                                    val next = if (formatFilter == format) null else format
                                    formatFilter = next
                                    if (query.isBlank()) {
                                        if (next != null) {
                                            val formatKind = when (next) {
                                                MangaFormat.BOOK, MangaFormat.NOVEL, MangaFormat.LIGHT_NOVEL -> ContentKind.BOOK
                                                else -> ContentKind.MANGA
                                            }
                                            kindFilter = formatKind
                                            vm.browseEverywhere(formatKind, next)
                                        } else if (kindFilter != null) {
                                            vm.browseEverywhere(kindFilter, null)
                                        } else {
                                            vm.clearGlobalSearch()
                                        }
                                    }
                                },
                                label = { Text(format.label) },
                            )
                        }
                    }
                    Text("ДОПОЛНИТЕЛЬНО", color = TextDim, style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.sp))
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 7.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FilterChip(
                            selected = rightsFilter == RightsFilter.ALL,
                            onClick = { rightsFilter = RightsFilter.ALL },
                            label = { Text("Любые") },
                        )
                        FilterChip(
                            selected = rightsFilter == RightsFilter.KNOWN,
                            onClick = { rightsFilter = if (rightsFilter == RightsFilter.KNOWN) RightsFilter.ALL else RightsFilter.KNOWN },
                            label = { Text("Есть права") },
                        )
                        FilterChip(
                            selected = rightsFilter == RightsFilter.UNKNOWN,
                            onClick = { rightsFilter = if (rightsFilter == RightsFilter.UNKNOWN) RightsFilter.ALL else RightsFilter.UNKNOWN },
                            label = { Text("Неизвестно") },
                        )
                    }
                }
            }
        }

        if (sourceCount > 0) {
            Row(
                Modifier.fillMaxWidth().padding(top = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (browseMode) "Каталог: $completedSources из $sourceCount источников · ${filtered.size} результатов · страниц: ${stats.sumOf { it.pagesLoaded }}"
                    else "Ответили: $completedSources из $sourceCount · показано: ${filtered.size} · всего: ${results.size} · страниц: ${stats.sumOf { it.pagesLoaded }}",
                    color = TextDim,
                    style = MaterialTheme.typography.labelLarge,
                )
                Spacer(Modifier.weight(1f))
                Text("Пакет ${page + 1} · до 100 результатов суммарно", color = TextDim, style = MaterialTheme.typography.labelSmall)
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                FilterChip(
                    selected = sourceFilter.isEmpty(),
                    onClick = { sourceFilter = emptySet() },
                    label = { Text("Все источники") },
                )
                stats.forEach { stat ->
                    val stateLabel = when {
                        stat.loading -> "загрузка"
                        stat.error != null -> "пропущен"
                        stat.hasMore -> "ещё"
                        else -> "готово"
                    }
                    val caption = "${stat.sourceName}: ${stat.resultCount} · ${stat.pagesLoaded} стр. · $stateLabel"
                    val selected = stat.sourceId in sourceFilter
                    FilterChip(
                        selected = selected,
                        onClick = {
                            sourceFilter = if (selected) {
                                sourceFilter - stat.sourceId
                            } else {
                                sourceFilter + stat.sourceId
                            }
                        },
                        enabled = stat.resultCount > 0 || selected,
                        label = { Text(caption) },
                    )
                }
                if (sourceFilter.size > 1) {
                    FilterChip(
                        selected = false,
                        onClick = {
                            sourceFilter = stats.filter { it.resultCount > 0 }.mapTo(linkedSetOf()) { it.sourceId }
                        },
                        label = { Text("Выбрать все") },
                    )
                }
            }

        }

        }

        Column(Modifier.weight(if (filtersExpanded) 0.52f else 0.70f).fillMaxWidth()) {
            if (busy && results.isNotEmpty()) {
                Text("Загрузка продолжается — найденные произведения уже доступны ниже.", color = TextDim,
                    style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 5.dp))
            }

            Spacer(Modifier.height(8.dp))
            when {
            busy && results.isEmpty() -> Column(
                Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                CircularProgressIndicator()
                Spacer(Modifier.height(12.dp))
                Text(if (browseMode) "Загружаем каталог…" else "Ищем по выбранным источникам…", color = TextDim)
                if (sourceCount > 0) {
                    Spacer(Modifier.height(6.dp))
                    Text("Ответили $completedSources из $sourceCount источников. Медленные источники остановятся по таймауту.", color = TextDim, style = MaterialTheme.typography.bodySmall)
                }
            }
            filtered.isEmpty() && results.isNotEmpty() -> Column(
                Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                EmptyState(
                    "Ничего не подходит под фильтры",
                    "Источники ответили, но результаты не соответствуют выбранному формату или дополнительным условиям.",
                )
                Button(onClick = {
                    sourceFilter = emptySet()
                    kindFilter = null
                    formatFilter = null
                    rightsFilter = RightsFilter.ALL
                    if (hasQuery) vm.searchEverywhere(query)
                    else vm.clearGlobalSearch()
                }) { Text("Сбросить фильтры") }
                if (sourceCount > 0 && canLoadMore && (hasQuery || hasCatalogFilter)) {
                    OutlinedButton(onClick = {
                        if (browseMode) vm.browseEverywhere(kindFilter, formatFilter, append = true)
                        else vm.searchEverywhere(query, kindFilter, formatFilter, append = true)
                    }, enabled = !busy) { Text("Загрузить ещё 100 произведений") }
                }
            }
            filtered.isEmpty() -> Column(
                Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                EmptyState(
                    if (hasCatalogFilter) "Каталог готов к просмотру" else "Поиск по библиотеке и сайтам",
                    when {
                        hasCatalogFilter -> "Нажми «$actionLabel», чтобы загрузить популярные произведения выбранного формата."
                        query.isBlank() -> "Введи название или выбери формат — например, «Манхва», чтобы открыть каталог манхвы."
                        hasIssues -> "Некоторые источники недоступны. Остальные можно проверить повторно."
                        else -> "Попробуй другое название или включи дополнительные источники."
                    },
                )
                if (hasCatalogFilter && sourceCount == 0) {
                    Button(onClick = { vm.browseEverywhere(kindFilter, formatFilter) }, enabled = !busy) {
                        Text(actionLabel)
                    }
                }
                if (sourceCount > 0 && canLoadMore && (hasQuery || hasCatalogFilter)) {
                    OutlinedButton(onClick = {
                        if (browseMode) vm.browseEverywhere(kindFilter, formatFilter, append = true)
                        else vm.searchEverywhere(query, kindFilter, formatFilter, append = true)
                    }, enabled = !busy) { Text("Загрузить ещё 100 произведений") }
                }
            }
            else -> Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (sourceFilter.isEmpty()) "Найдено: ${grouped.size}"
                        else {
                            val names = stats.filter { it.sourceId in sourceFilter }.map { it.sourceName }
                            val label = if (names.size <= 2) names.joinToString(", ")
                            else "источников: ${names.size}"
                            "$label · найдено: ${grouped.size}"
                        },
                        color = TextDim,
                        style = MaterialTheme.typography.labelLarge,
                    )
                    if (sourceFilter.isNotEmpty()) {
                        TextButton(onClick = { sourceFilter = emptySet() }) { Text("Показать все") }
                    }
                    Spacer(Modifier.weight(1f))
                }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(184.dp),
                    state = gridState,
                    contentPadding = PaddingValues(bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                ) {
                    items(grouped, key = { group -> "${group.primary.sourceId}:${group.primary.id}" }) { group ->
                        GlobalResultCard(
                            group = group,
                            state = state,
                            libraryMatch = vm.libraryMatchFor(group.primary),
                            onClick = { vm.openManga(group.primary) },
                            onRead = { vm.startReading(group.primary) },
                            onReadSource = { vm.startReading(it) },
                            onLink = { vm.linkSource(group.primary) },
                            readEnabled = !actionBusy,
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    if (canLoadMore) {
                        OutlinedButton(
                            onClick = {
                                if (browseMode) vm.browseEverywhere(kindFilter, formatFilter, append = true)
                                else vm.searchEverywhere(query, kindFilter, formatFilter, append = true)
                            },
                            enabled = !busy,
                        ) {
                            Text("Загрузить ещё 100 произведений")
                        }
                    } else {
                        Text("Все доступные страницы этих источников загружены.", color = TextDim)
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun GlobalResultCard(
    group: CrossSourceGroup,
    state: AppState,
    libraryMatch: Manga?,
    onClick: () -> Unit,
    onRead: () -> Unit,
    onReadSource: (Manga) -> Unit,
    onLink: () -> Unit,
    readEnabled: Boolean,
) {
    val manga = group.primary
    Surface(color = Surface1, shape = MaterialTheme.shapes.large, shadowElevation = 6.dp) {
        Column(Modifier.padding(8.dp)) {
            MangaCard(manga, 0, onClick)
            Spacer(Modifier.height(8.dp))
            Button(onClick = onRead, enabled = readEnabled, modifier = Modifier.fillMaxWidth()) {
                Text("Читать в Akkord")
            }
            Spacer(Modifier.height(7.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                Pill(manga.format.label, color = Amber)
                val sourceName = Sources.byId(manga.sourceId, state.settings.customSources, state.settings.suwayomiUrl, state.settings.suwayomiSources, state.settings.senkuroBearerToken)?.name ?: manga.sourceId
                Pill(sourceName, color = TextDim)
                if (group.moreThanOne) {
                    Pill("источников: ${group.members.size}", color = Accent2)
                }
            }
            when {
                libraryMatch == null -> Unit
                libraryMatch.id == manga.id -> {
                    Text("В библиотеке", color = Success, style = MaterialTheme.typography.labelSmall)
                }
                else -> {
                    TextButton(onClick = onLink, contentPadding = PaddingValues(0.dp)) {
                        Text("Связать с «${displayTitle(libraryMatch)}»")
                    }
                }
            }
            if (group.moreThanOne) {
                // Остальные источники того же произведения: сразу видно, что
                // найден один тайтл, а не три разных результата.
                Text("Этот же тайтл:", color = TextDim, style = MaterialTheme.typography.labelSmall)
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    group.members.forEach { member ->
                        val name = Sources.byId(member.sourceId, state.settings.customSources, state.settings.suwayomiUrl, state.settings.suwayomiSources, state.settings.senkuroBearerToken)?.name ?: member.sourceId
                        TextButton(onClick = { onReadSource(member) }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                            Text(if (member.id == manga.id) "• $name" else name, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
            manga.formatNote?.let {
                Text(it, color = TextDim, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(4.dp))
            val statusColor = if (manga.rightsStatus == RightsStatus.UNKNOWN) TextDim else Success
            Text(manga.rightsStatus.label, color = statusColor, style = MaterialTheme.typography.labelSmall)
            Text(
                manga.rightsNote ?: "Права для этого произведения не проверены. Это не означает, что оно нелицензированное.",
                color = TextDim,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
            )
            manga.officialUrl?.let { url ->
                TextButton(onClick = { openExternal(url) }, contentPadding = PaddingValues(0.dp)) { Text("Официальное издание ↗") }
            }
            manga.rightsUrl?.let { url ->
                TextButton(onClick = { openExternal(url) }, contentPadding = PaddingValues(0.dp)) { Text("Условия лицензии ↗") }
            }
        }
    }
}

private fun openExternal(url: String) {
    runCatching {
        if (java.awt.Desktop.isDesktopSupported()) java.awt.Desktop.getDesktop().browse(java.net.URI(url))
    }
}
