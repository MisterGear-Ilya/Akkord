package dev.akkord.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import dev.akkord.data.sources.Sources
import kotlinx.coroutines.flow.collect

private enum class RightsFilter { ALL, KNOWN, UNKNOWN }

@Composable
fun GlobalSearchScreen(vm: AppViewModel, state: AppState) {
    val results by vm.globalSearchResults.collectAsState()
    val stats by vm.globalSearchStats.collectAsState()
    val issues by vm.globalSearchIssues.collectAsState()
    val busy by vm.globalSearchBusy.collectAsState()
    val browseMode by vm.globalBrowseMode.collectAsState()
    val actionBusy by vm.busy.collectAsState()
    val sourceCount by vm.globalSearchSources.collectAsState()
    val page by vm.globalSearchPageNumber.collectAsState()
    var query by remember { mutableStateOf(vm.globalSearchQuery.value) }
    var kindFilter by remember { mutableStateOf<ContentKind?>(null) }
    var formatFilter by remember { mutableStateOf<MangaFormat?>(null) }
    var rightsFilter by remember { mutableStateOf(RightsFilter.ALL) }
    var sourceFilter by remember { mutableStateOf<String?>(null) }
    var filtersExpanded by remember { mutableStateOf(true) }
    val gridState = rememberLazyGridState()
    var lastAutoLoadIndex by remember { mutableIntStateOf(-1) }
    var autoLoadArmed by remember { mutableStateOf(true) }

    val filtered = remember(results, kindFilter, formatFilter, rightsFilter, sourceFilter) {
        results.filter { manga ->
            (sourceFilter == null || manga.sourceId.equals(sourceFilter, ignoreCase = true) ||
                manga.id.startsWith("$sourceFilter:", ignoreCase = true) ||
                manga.id.startsWith("$sourceFilter/", ignoreCase = true)) &&
                (kindFilter == null || manga.kind == kindFilter) &&
                (formatFilter == null || manga.format == formatFilter) &&
                when (rightsFilter) {
                    RightsFilter.ALL -> true
                    RightsFilter.KNOWN -> manga.rightsStatus != RightsStatus.UNKNOWN
                    RightsFilter.UNKNOWN -> manga.rightsStatus == RightsStatus.UNKNOWN
                }
        }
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
    val hasIssues = stats.any { it.error != null && !it.loading }
    val hasActiveFilters = sourceFilter != null || kindFilter != null || formatFilter != null || rightsFilter != RightsFilter.ALL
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
        sourceFilter = null
        if (hasQuery) vm.searchEverywhere(query, kindFilter, formatFilter)
        else if (hasCatalogFilter) vm.browseEverywhere(kindFilter, formatFilter)
        else vm.notify("Введи название или выбери тип каталога")
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 16.dp)) {
        Column(Modifier.weight(0.44f).fillMaxWidth().verticalScroll(rememberScrollState())) {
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
                            sourceFilter = null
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
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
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
                            label = { Text("Манга и комиксы") },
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
                            label = { Text("Книги и новеллы") },
                        )
                    }
                    Text("ФОРМАТ", color = TextDim, style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.sp))
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 7.dp, bottom = 9.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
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
                            label = { Text("Все форматы") },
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
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = rightsFilter == RightsFilter.ALL,
                            onClick = { rightsFilter = RightsFilter.ALL },
                            label = { Text("Любые права") },
                        )
                        FilterChip(
                            selected = rightsFilter == RightsFilter.KNOWN,
                            onClick = { rightsFilter = if (rightsFilter == RightsFilter.KNOWN) RightsFilter.ALL else RightsFilter.KNOWN },
                            label = { Text("Есть сведения о правах") },
                        )
                        FilterChip(
                            selected = rightsFilter == RightsFilter.UNKNOWN,
                            onClick = { rightsFilter = if (rightsFilter == RightsFilter.UNKNOWN) RightsFilter.ALL else RightsFilter.UNKNOWN },
                            label = { Text("Не проверено") },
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
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                FilterChip(
                    selected = sourceFilter == null,
                    onClick = { sourceFilter = null },
                    label = { Text("Все источники") },
                )
                stats.forEach { stat ->
                    val stateLabel = when {
                        stat.loading -> "загрузка"
                        stat.error != null -> "ошибка"
                        stat.hasMore -> "ещё"
                        else -> "готово"
                    }
                    val caption = "${stat.sourceName}: ${stat.resultCount} · ${stat.pagesLoaded} стр. · $stateLabel"
                    FilterChip(
                        selected = sourceFilter == stat.sourceId,
                        onClick = { sourceFilter = if (sourceFilter == stat.sourceId) null else stat.sourceId },
                        enabled = stat.resultCount > 0 || stat.error != null,
                        label = { Text(caption) },
                    )
                }
            }
            if (issues.isNotEmpty()) {
                Surface(
                    Modifier.fillMaxWidth().padding(top = 8.dp),
                    color = Surface1,
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                        Text("Проблемы источников", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelLarge)
                        issues.take(6).forEach { issue ->
                            Text(
                                "${issue.sourceName}: ${issue.message}",
                                color = TextDim,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (issues.size > 6) Text("И ещё ${issues.size - 6} ошибок", color = TextDim, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }

        }

        Column(Modifier.weight(0.56f).fillMaxWidth()) {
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
                    sourceFilter = null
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
                        if (sourceFilter == null) "Найдено: ${filtered.size}" else "${stats.firstOrNull { it.sourceId == sourceFilter }?.sourceName ?: "Источник"}: ${filtered.size}",
                        color = TextDim,
                        style = MaterialTheme.typography.labelLarge,
                    )
                    if (sourceFilter != null) TextButton(onClick = { sourceFilter = null }) { Text("Показать все") }
                    Spacer(Modifier.weight(1f))
                }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(172.dp),
                    state = gridState,
                    contentPadding = PaddingValues(bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                ) {
                    items(filtered, key = { "${it.sourceId}:${it.id}" }) { manga ->
                        GlobalResultCard(
                            manga = manga,
                            state = state,
                            onClick = { vm.openManga(manga) },
                            onRead = { vm.startReading(manga) },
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
    manga: Manga,
    state: AppState,
    onClick: () -> Unit,
    onRead: () -> Unit,
    readEnabled: Boolean,
) {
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
