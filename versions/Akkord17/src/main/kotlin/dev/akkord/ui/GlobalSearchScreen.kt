package dev.akkord.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.window.Dialog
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
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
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
private fun CatalogChoiceChip(
    selected: Boolean,
    onClick: () -> Unit,
    enabled: Boolean = true,
    label: @Composable () -> Unit,
) {
    val foreground = if (selected) TextMain else TextDim
    Surface(
        modifier = Modifier.heightIn(min = 32.dp).clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(50),
        color = if (selected) Accent.copy(alpha = 0.19f) else Surface1,
        contentColor = foreground,
        border = BorderStroke(1.dp, if (selected) Accent.copy(alpha = 0.72f) else Border),
    ) {
        Box(Modifier.padding(horizontal = 13.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
            CompositionLocalProvider(
                LocalContentColor provides foreground,
                LocalTextStyle provides MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
            ) { label() }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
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
    var filtersDialogOpen by remember { mutableStateOf(false) }
    var sourcesDialogOpen by remember { mutableStateOf(false) }
    var searchGeneration by remember { mutableIntStateOf(0) }
    var loadedQuery by remember { mutableStateOf(vm.globalSearchQuery.value.trim()) }
    var loadedKind by remember { mutableStateOf<ContentKind?>(null) }
    var loadedFormat by remember { mutableStateOf<MangaFormat?>(null) }

    val gridState = rememberLazyGridState()
    var lastAutoLoadIndex by remember { mutableIntStateOf(-1) }
    var autoLoadArmed by remember { mutableStateOf(true) }

    val filtered = remember(results, kindFilter, formatFilter, rightsFilter, sourceFilter) {
        results.filter { manga ->
            (sourceFilter.isEmpty() || sourceFilter.any(manga::belongsToSource)) &&
                manga.matchesSearchScope(kindFilter, formatFilter) &&
                when (rightsFilter) {
                    RightsFilter.ALL -> true
                    RightsFilter.KNOWN -> manga.rightsStatus != RightsStatus.UNKNOWN
                    RightsFilter.UNKNOWN -> manga.rightsStatus == RightsStatus.UNKNOWN
                }
        }
    }

    fun passesRightsFilter(manga: Manga): Boolean = when (rightsFilter) {
        RightsFilter.ALL -> true
        RightsFilter.KNOWN -> manga.rightsStatus != RightsStatus.UNKNOWN
        RightsFilter.UNKNOWN -> manga.rightsStatus == RightsStatus.UNKNOWN
    }

    fun sourceVisibleCount(sourceId: String): Int = results.count { manga ->
        manga.belongsToSource(sourceId) && manga.matchesSearchScope(kindFilter, formatFilter) &&
            passesRightsFilter(manga)
    }

    val selectedSourcesNeedingMore = stats.asSequence()
        .filter { it.sourceId in sourceFilter && it.hasMore && sourceVisibleCount(it.sourceId) == 0 }
        .map { it.sourceId }
        .toSet()

    // Один и тот же тайтл из разных каталогов показывается одной карточкой.
    val grouped = remember(filtered, state.mangas, state.settings.crossSourceLibrary) {
        val candidates = attachStoredCrossSourceMetadata(filtered, state.mangas)
        groupLibrary(mangas = candidates, enabled = state.settings.crossSourceLibrary).groups
    }

    val canLoadMore = stats.any { !it.loading && it.hasMore }
    val canAutoLoadMore = stats.any { !it.loading && it.hasMore && it.error == null }
    val completedSources = stats.count { !it.loading }
    val hasIssues = stats.any { it.error != null }
    val hasQuery = query.trim().length >= 2
    val hasCatalogFilter = kindFilter != null || formatFilter != null
    val hasActiveFilters = hasCatalogFilter || rightsFilter != RightsFilter.ALL || sourceFilter.isNotEmpty()
    val activeFilterCount = (if (kindFilter != null) 1 else 0) +
        (if (formatFilter != null) 1 else 0) +
        (if (rightsFilter != RightsFilter.ALL) 1 else 0) +
        (if (sourceFilter.isNotEmpty()) 1 else 0)
    val activeFilterSummary = buildList {
        kindFilter?.let { add(if (it == ContentKind.BOOK) "Книги" else "Манга") }
        formatFilter?.let { add(it.label) }
        if (rightsFilter == RightsFilter.KNOWN) add("Статус известен")
        if (rightsFilter == RightsFilter.UNKNOWN) add("Не проверено")
        if (sourceFilter.isNotEmpty()) add("Источников: ${sourceFilter.size}")
    }.joinToString(" · ")

    val actionLabel = when {
        hasQuery -> "Искать"
        formatFilter == MangaFormat.MANHWA -> "Открыть манхву"
        formatFilter != null -> "Открыть каталог"
        kindFilter == ContentKind.MANGA -> "Открыть мангу"
        kindFilter == ContentKind.BOOK -> "Открыть книги"
        else -> "Искать"
    }

    fun chooseKind(next: ContentKind?) {
        kindFilter = next
        if (next == ContentKind.MANGA && formatFilter in setOf(MangaFormat.BOOK, MangaFormat.NOVEL, MangaFormat.LIGHT_NOVEL)) {
            formatFilter = null
        }
        if (next == ContentKind.BOOK && formatFilter != null && formatFilter !in setOf(MangaFormat.BOOK, MangaFormat.NOVEL, MangaFormat.LIGHT_NOVEL)) {
            formatFilter = null
        }
    }

    fun chooseFormat(next: MangaFormat?) {
        formatFilter = next
        if (next != null) {
            kindFilter = when (next) {
                MangaFormat.BOOK, MangaFormat.NOVEL, MangaFormat.LIGHT_NOVEL -> ContentKind.BOOK
                else -> ContentKind.MANGA
            }
        }
    }

    fun clearFilters() {
        kindFilter = null
        formatFilter = null
        rightsFilter = RightsFilter.ALL
        sourceFilter = emptySet()
    }

    fun runSearch() {
        sourceFilter = emptySet()
        searchGeneration++
        loadedQuery = query.trim()
        loadedKind = kindFilter
        loadedFormat = formatFilter
        when {
            hasQuery -> vm.searchEverywhere(query, kindFilter, formatFilter)
            hasCatalogFilter -> vm.browseEverywhere(kindFilter, formatFilter)
            else -> vm.notify("Введи название или выбери тип каталога")
        }
    }

    LaunchedEffect(searchGeneration, kindFilter, formatFilter, rightsFilter, sourceFilter) {
        gridState.scrollToItem(0)
    }

    LaunchedEffect(query, kindFilter, formatFilter, sourceFilter, rightsFilter) {
        lastAutoLoadIndex = -1
        autoLoadArmed = true
    }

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

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 26.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "КОЛЛЕКЦИЯ ИСТОРИЙ",
                    color = Accent,
                    style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.1.sp, fontWeight = FontWeight.Bold),
                )
                Text("Открой следующую историю", style = MaterialTheme.typography.displaySmall)
                Text(
                    "Один поиск по книгам, манге, манхве и ранобэ из разных источников.",
                    color = TextDim,
                    style = MaterialTheme.typography.bodyMedium,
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
            OutlinedButton(onClick = { vm.go(Screen.Browse) }, shape = RoundedCornerShape(9.dp)) { Text("Источники") }
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = Surface1,
            shape = RoundedCornerShape(13.dp),
            border = BorderStroke(1.dp, Border),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.weight(1f).heightIn(min = 50.dp),
                    singleLine = true,
                    shape = RoundedCornerShape(9.dp),
                    placeholder = { Text("Название, альтернативное название или автор") },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { runSearch() }),
                )
                Button(
                    onClick = { runSearch() },
                    enabled = !busy && (hasQuery || hasCatalogFilter),
                    modifier = Modifier.heightIn(min = 48.dp),
                    shape = RoundedCornerShape(9.dp),
                ) {
                    Text(actionLabel)
                }
                if (busy) CircularProgressIndicator(modifier = Modifier.width(22.dp), strokeWidth = 2.dp)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CatalogChoiceChip(
                selected = hasActiveFilters,
                onClick = { filtersDialogOpen = true },
            ) { Text(if (activeFilterCount == 0) "Фильтры +" else "Фильтры · $activeFilterCount") }
            CatalogChoiceChip(
                selected = sourceFilter.isNotEmpty(),
                onClick = { sourcesDialogOpen = true },
                enabled = stats.isNotEmpty(),
            ) { Text(if (sourceFilter.isEmpty()) "Все источники" else "Источники · ${sourceFilter.size}") }
            if (hasActiveFilters) {
                TextButton(onClick = { clearFilters() }) { Text("Сбросить") }
                Text(
                    activeFilterSummary,
                    modifier = Modifier.weight(1f),
                    color = Accent2,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
            if (stats.isNotEmpty()) {
                Text(
                    "$completedSources/$sourceCount источников ответили",
                    color = TextDim,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }

        if (stats.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (browseMode) "В каталоге ${filtered.size} произведений · проверено ${stats.sumOf { it.pagesLoaded }} страниц"
                    else "Найдено ${filtered.size} · получено ${results.size} · проверено ${stats.sumOf { it.pagesLoaded }} страниц",
                    color = TextDim,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.weight(1f),
                )
                Text("Страница ${page + 1}", color = TextDim, style = MaterialTheme.typography.labelSmall)
            }
        }

        if (busy && results.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(modifier = Modifier.width(14.dp), strokeWidth = 2.dp)
                Text(
                    "Загрузка продолжается — найденные произведения уже доступны ниже.",
                    color = TextDim,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }

        Box(Modifier.fillMaxWidth().weight(1f)) {
            when {
                busy && results.isEmpty() -> Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(14.dp))
                    Text(if (browseMode) "Загружаем каталог…" else "Ищем по выбранным источникам…", color = TextDim)
                    if (sourceCount > 0) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Ответили $completedSources из $sourceCount источников. Медленные источники остановятся по таймауту.",
                            color = TextDim,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }

                filtered.isEmpty() && results.isNotEmpty() -> Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    EmptyState(
                        "Ничего не подходит под фильтры",
                        when {
                            sourceFilter.isNotEmpty() && stats.any { it.sourceId in sourceFilter && it.hasMore } ->
                                "В выбранном источнике пока нет подходящих карточек среди загруженных страниц. У него остались страницы — загрузи следующую партию."
                            sourceFilter.isNotEmpty() ->
                                "В выбранном источнике нет карточек под текущими условиями. Попробуй другой источник или сбрось фильтры."
                            else -> "Сними часть условий или выбери другие форматы и источники."
                        },
                    )
                    Button(onClick = { clearFilters() }, shape = RoundedCornerShape(12.dp)) {
                        Text("Сбросить фильтры")
                    }
                    if (selectedSourcesNeedingMore.isNotEmpty()) {
                        OutlinedButton(
                            onClick = { vm.loadMoreGlobalSources(selectedSourcesNeedingMore) },
                            enabled = !busy,
                        ) { Text("Загрузить ещё из выбранных источников") }
                    } else if (sourceFilter.isEmpty() && canLoadMore && (hasQuery || hasCatalogFilter)) {
                        OutlinedButton(
                            onClick = {
                                if (browseMode) vm.browseEverywhere(kindFilter, formatFilter, append = true)
                                else vm.searchEverywhere(query, kindFilter, formatFilter, append = true)
                            },
                            enabled = !busy,
                        ) { Text("Загрузить ещё 100 произведений") }
                    }
                }

                filtered.isEmpty() -> Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    EmptyState(
                        if (hasCatalogFilter) "Каталог готов к просмотру" else "Найди следующую историю",
                        when {
                            hasCatalogFilter -> "Нажми «$actionLabel», чтобы загрузить произведения выбранного формата."
                            query.isBlank() -> "Введи название или выбери фильтр, чтобы открыть каталог нужного формата."
                            hasIssues -> "Некоторые источники недоступны. Остальные можно проверить повторно."
                            else -> "Попробуй другое название или проверь подключённые источники."
                        },
                    )
                    if (hasCatalogFilter && sourceCount == 0) {
                        Button(onClick = { runSearch() }, enabled = !busy, shape = RoundedCornerShape(12.dp)) {
                            Text(actionLabel)
                        }
                    }
                    if (selectedSourcesNeedingMore.isNotEmpty()) {
                        OutlinedButton(
                            onClick = { vm.loadMoreGlobalSources(selectedSourcesNeedingMore) },
                            enabled = !busy,
                        ) { Text("Загрузить ещё из выбранных источников") }
                    } else if (sourceFilter.isEmpty() && sourceCount > 0 && canLoadMore && (hasQuery || hasCatalogFilter)) {
                        OutlinedButton(
                            onClick = {
                                if (browseMode) vm.browseEverywhere(kindFilter, formatFilter, append = true)
                                else vm.searchEverywhere(query, kindFilter, formatFilter, append = true)
                            },
                            enabled = !busy,
                        ) { Text("Загрузить ещё 100 произведений") }
                    }
                }

                else -> Column(Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Подборка · ${grouped.size}",
                            color = TextDim,
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Spacer(Modifier.weight(1f))
                        if (sourceFilter.isNotEmpty()) {
                            TextButton(onClick = { sourceFilter = emptySet() }) { Text("Все источники") }
                        }
                    }

                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(210.dp),
                        state = gridState,
                        contentPadding = PaddingValues(bottom = 18.dp, top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(13.dp),
                        verticalArrangement = Arrangement.spacedBy(13.dp),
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

                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (canLoadMore) {
                            OutlinedButton(
                                onClick = {
                                    if (browseMode) vm.browseEverywhere(kindFilter, formatFilter, append = true)
                                    else vm.searchEverywhere(query, kindFilter, formatFilter, append = true)
                                },
                                enabled = !busy,
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Text("Загрузить ещё 100 произведений")
                            }
                        } else {
                            Text("Все доступные страницы загружены", color = TextDim, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }

    if (filtersDialogOpen) {
        Dialog(onDismissRequest = { filtersDialogOpen = false }) {
            Surface(
                modifier = Modifier.fillMaxWidth().widthIn(max = 620.dp).heightIn(min = 350.dp, max = 700.dp),
                color = Surface1,
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.dp, Border),
                shadowElevation = 16.dp,
            ) {
                Column(Modifier.fillMaxSize().padding(22.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Фильтры каталога", style = MaterialTheme.typography.headlineSmall)
                            Text("Настрой выдачу под то, что хочется читать", color = TextDim, style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton(onClick = { filtersDialogOpen = false }) { Text("Готово") }
                    }
                    Column(
                        modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(17.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                            Text("ТИП КОНТЕНТА", color = Accent2, style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.2.sp, fontWeight = FontWeight.Bold))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                CatalogChoiceChip(selected = kindFilter == null, onClick = { chooseKind(null) }) { Text("Всё") }
                                CatalogChoiceChip(selected = kindFilter == ContentKind.MANGA, onClick = { chooseKind(ContentKind.MANGA) }) { Text("Манга и комиксы") }
                                CatalogChoiceChip(selected = kindFilter == ContentKind.BOOK, onClick = { chooseKind(ContentKind.BOOK) }) { Text("Книги") }
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                            Text("ФОРМАТ", color = Accent2, style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.2.sp, fontWeight = FontWeight.Bold))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                CatalogChoiceChip(selected = formatFilter == null, onClick = { chooseFormat(null) }) { Text("Любой формат") }
                                MangaFormat.entries.filter { it != MangaFormat.UNKNOWN }.forEach { format ->
                                    CatalogChoiceChip(
                                        selected = formatFilter == format,
                                        onClick = { chooseFormat(if (formatFilter == format) null else format) },
                                    ) { Text(format.label) }
                                }
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                            Text("ПРАВА И ДОСТУП", color = Accent2, style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.2.sp, fontWeight = FontWeight.Bold))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                CatalogChoiceChip(selected = rightsFilter == RightsFilter.ALL, onClick = { rightsFilter = RightsFilter.ALL }) { Text("Любые") }
                                CatalogChoiceChip(selected = rightsFilter == RightsFilter.KNOWN, onClick = { rightsFilter = RightsFilter.KNOWN }) { Text("Статус известен") }
                                CatalogChoiceChip(selected = rightsFilter == RightsFilter.UNKNOWN, onClick = { rightsFilter = RightsFilter.UNKNOWN }) { Text("Не проверено") }
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = { clearFilters() }) { Text("Сбросить всё") }
                        Spacer(Modifier.weight(1f))
                        Button(
                            onClick = {
                                filtersDialogOpen = false
                                val catalogChanged = query.trim() != loadedQuery ||
                                    kindFilter != loadedKind || formatFilter != loadedFormat
                                if (catalogChanged && (hasQuery || hasCatalogFilter)) runSearch()
                            },
                            shape = RoundedCornerShape(12.dp),
                        ) { Text("Показать результаты") }
                    }
                }
            }
        }
    }

    if (sourcesDialogOpen) {
        Dialog(onDismissRequest = { sourcesDialogOpen = false }) {
            Surface(
                modifier = Modifier.fillMaxWidth().widthIn(max = 560.dp).heightIn(min = 340.dp, max = 680.dp),
                color = Surface1,
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.dp, Border),
                shadowElevation = 16.dp,
            ) {
                Column(Modifier.fillMaxSize().padding(22.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Источники", style = MaterialTheme.typography.headlineSmall)
                            Text("Можно выбрать несколько сайтов одновременно", color = TextDim, style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton(onClick = { sourcesDialogOpen = false }) { Text("Готово") }
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CatalogChoiceChip(selected = sourceFilter.isEmpty(), onClick = { sourceFilter = emptySet() }) { Text("Все источники") }
                        Text("Выбрано: ${if (sourceFilter.isEmpty()) "все" else sourceFilter.size}", color = TextDim, style = MaterialTheme.typography.labelMedium)
                    }
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(7.dp),
                        contentPadding = PaddingValues(vertical = 6.dp),
                    ) {
                        items(stats, key = { it.sourceId }) { stat ->
                            val selected = stat.sourceId in sourceFilter
                            val visibleCount = sourceVisibleCount(stat.sourceId)
                            val statusText = when {
                                stat.loading -> "Загружается"
                                stat.error != null -> "Ошибка"
                                visibleCount == 0 && stat.hasMore -> "Проверить дальше"
                                visibleCount == 0 -> "Совпадений нет"
                                stat.hasMore -> "Есть ещё страницы"
                                else -> "Готово"
                            }
                            Surface(
                                modifier = Modifier.fillMaxWidth().clickable {
                                    sourceFilter = if (selected) sourceFilter - stat.sourceId else sourceFilter + stat.sourceId
                                },
                                color = if (selected) Accent.copy(alpha = 0.13f) else Surface2,
                                shape = RoundedCornerShape(13.dp),
                                border = BorderStroke(1.dp, if (selected) Accent.copy(alpha = 0.55f) else Border),
                            ) {
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 11.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        modifier = Modifier.width(24.dp).height(24.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(if (selected) "✓" else "○", color = if (selected) Accent else TextDim, style = MaterialTheme.typography.titleMedium)
                                    }
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(stat.sourceName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("$visibleCount в выдаче · ${stat.pagesLoaded} стр. проверено", color = TextDim, style = MaterialTheme.typography.labelSmall)
                                    }
                                    Text(
                                        statusText,
                                        color = when {
                                            stat.loading -> Accent2
                                            stat.error != null -> Danger
                                            else -> TextDim
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                }
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = { sourceFilter = emptySet() }) { Text("Показать все") }
                        Spacer(Modifier.weight(1f))
                        Button(
                            onClick = {
                                sourcesDialogOpen = false
                                if (selectedSourcesNeedingMore.isNotEmpty()) {
                                    vm.loadMoreGlobalSources(selectedSourcesNeedingMore)
                                }
                            },
                            enabled = !busy,
                            shape = RoundedCornerShape(12.dp),
                        ) { Text(if (selectedSourcesNeedingMore.isNotEmpty()) "Применить и загрузить" else "Применить") }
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
    var expanded by remember(manga.id) { mutableStateOf(false) }
    val sourceName = Sources.byId(
        manga.sourceId,
        state.settings.customSources,
        state.settings.suwayomiUrl,
        state.settings.suwayomiSources,
        state.settings.senkuroBearerToken,
    )?.name ?: manga.sourceId

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = Surface1,
        shape = RoundedCornerShape(13.dp),
        border = BorderStroke(1.dp, Border),
    ) {
        Column(Modifier.fillMaxWidth().padding(9.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier.fillMaxWidth()
                    .aspectRatio(0.70f)
                    .clip(RoundedCornerShape(9.dp))
                    .clickable(onClick = onClick),
            ) {
                Cover(manga, Modifier.fillMaxSize(), corner = 9.dp)
                Surface(
                    Modifier.align(Alignment.TopStart).padding(8.dp),
                    color = Ink.copy(alpha = 0.88f),
                    shape = RoundedCornerShape(6.dp),
                ) {
                    Text(
                        manga.format.label,
                        color = TextMain,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                    )
                }
                if (manga.libraryStatus != dev.akkord.core.LibraryStatus.NONE) {
                    Surface(
                        Modifier.align(Alignment.BottomStart).padding(8.dp),
                        color = Ink.copy(alpha = 0.88f),
                        shape = RoundedCornerShape(6.dp),
                    ) {
                        Text(
                            manga.libraryStatus.label,
                            color = libraryStatusColor(manga.libraryStatus),
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        )
                    }
                }
                if (group.moreThanOne) {
                    Surface(
                        Modifier.align(Alignment.BottomEnd).padding(8.dp),
                        color = Ink.copy(alpha = 0.88f),
                        shape = RoundedCornerShape(6.dp),
                    ) {
                        Text(
                            "${group.members.size} " + pluralRu(group.members.size, "источник", "источника", "источников"),
                            color = Accent2,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    displayTitle(manga),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    minLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    manga.author ?: sourceName,
                    color = TextDim,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Pill(if (manga.kind == ContentKind.BOOK) "Книга" else "Комикс", color = Accent2)
                if (libraryMatch != null) Pill("В библиотеке", color = Success)
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                OutlinedButton(
                    onClick = onClick,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 7.dp, vertical = 7.dp),
                ) { Text("Подробнее") }
                Button(
                    onClick = onRead,
                    enabled = readEnabled,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 7.dp, vertical = 7.dp),
                ) { Text("Читать") }
            }

            TextButton(
                onClick = { expanded = !expanded },
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(vertical = 0.dp),
            ) {
                Text(if (expanded) "Скрыть сведения" else "Сведения об источнике и правах", color = TextDim, style = MaterialTheme.typography.labelSmall)
            }

            if (expanded) {
                androidx.compose.material3.HorizontalDivider(color = Border)
                Text("Источник: $sourceName", color = TextDim, style = MaterialTheme.typography.labelSmall)
                if (group.moreThanOne) {
                    Text("Этот же тайтл доступен здесь:", color = TextDim, style = MaterialTheme.typography.labelSmall)
                    group.members.forEach { member ->
                        val memberName = Sources.byId(
                            member.sourceId,
                            state.settings.customSources,
                            state.settings.suwayomiUrl,
                            state.settings.suwayomiSources,
                            state.settings.senkuroBearerToken,
                        )?.name ?: member.sourceId
                        TextButton(
                            onClick = { onReadSource(member) },
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(vertical = 0.dp),
                        ) {
                            Text("Открыть в $memberName", modifier = Modifier.fillMaxWidth(), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                if (libraryMatch != null && libraryMatch.id != manga.id) {
                    TextButton(onClick = onLink, contentPadding = PaddingValues(vertical = 0.dp)) {
                        Text("Связать с «${displayTitle(libraryMatch)}»", style = MaterialTheme.typography.labelSmall)
                    }
                }
                manga.formatNote?.takeIf { it.isNotBlank() }?.let {
                    Text(it, color = TextDim, style = MaterialTheme.typography.bodySmall)
                }
                Text("Права: ${manga.rightsStatus.label}", color = if (manga.rightsStatus == RightsStatus.UNKNOWN) Amber else Success, style = MaterialTheme.typography.labelSmall)
                Text(
                    manga.rightsNote ?: "Права для этого произведения не проверены. Это не означает, что оно нелицензированное.",
                    color = TextDim,
                    style = MaterialTheme.typography.bodySmall,
                )
                manga.officialUrl?.let { url ->
                    TextButton(onClick = { openExternal(url) }, contentPadding = PaddingValues(vertical = 0.dp)) { Text("Официальное издание ↗", style = MaterialTheme.typography.labelSmall) }
                }
                manga.rightsUrl?.let { url ->
                    TextButton(onClick = { openExternal(url) }, contentPadding = PaddingValues(vertical = 0.dp)) { Text("Условия лицензии ↗", style = MaterialTheme.typography.labelSmall) }
                }
            }
        }
    }
}

private fun openExternal(url: String) {
    runCatching {
        if (java.awt.Desktop.isDesktopSupported()) java.awt.Desktop.getDesktop().browse(java.net.URI(url))
    }
}
