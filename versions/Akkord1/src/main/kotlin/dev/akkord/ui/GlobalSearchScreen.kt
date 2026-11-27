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
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import dev.akkord.core.MangaFormat
import dev.akkord.core.RightsStatus
import dev.akkord.data.AppState
import dev.akkord.data.sources.Sources

private enum class RightsFilter { ALL, KNOWN, UNKNOWN }

@Composable
fun GlobalSearchScreen(vm: AppViewModel, state: AppState) {
    val results by vm.globalSearchResults.collectAsState()
    val stats by vm.globalSearchStats.collectAsState()
    val busy by vm.globalSearchBusy.collectAsState()
    val actionBusy by vm.busy.collectAsState()
    val sourceCount by vm.globalSearchSources.collectAsState()
    val page by vm.globalSearchPageNumber.collectAsState()
    var query by remember { mutableStateOf(vm.globalSearchQuery.value) }
    var kindFilter by remember { mutableStateOf<ContentKind?>(null) }
    var formatFilter by remember { mutableStateOf<MangaFormat?>(null) }
    var rightsFilter by remember { mutableStateOf(RightsFilter.ALL) }
    var sourceFilter by remember { mutableStateOf<String?>(null) }
    var filtersExpanded by remember { mutableStateOf(false) }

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
    val completedSources = stats.count { it.error == null }
    val hasIssues = stats.any { it.error != null }
    val hasActiveFilters = sourceFilter != null || kindFilter != null || formatFilter != null || rightsFilter != RightsFilter.ALL
    val runSearch = {
        sourceFilter = null
        kindFilter = null
        formatFilter = null
        rightsFilter = RightsFilter.ALL
        filtersExpanded = false
        vm.searchEverywhere(query)
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 26.dp, vertical = 22.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Поиск по всем сайтам", style = MaterialTheme.typography.displaySmall)
                Text(
                    "Параллельный поиск по каждому включённому источнику и локальной библиотеке.",
                    color = TextDim,
                )
            }
            if (hasIssues) {
                TextButton(onClick = { runSearch() }, enabled = !busy) { Text("Повторить поиск") }
            }
            TextButton(onClick = { vm.go(Screen.Browse) }) { Text("Источники") }
        }

        Spacer(Modifier.height(14.dp))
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
            Button(onClick = { runSearch() }, enabled = !busy && query.trim().length >= 2) {
                Text("Искать везде")
            }
            if (busy) CircularProgressIndicator(modifier = Modifier.width(24.dp), strokeWidth = 2.dp)
        }

        Row(
            Modifier.fillMaxWidth().padding(top = 5.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { filtersExpanded = !filtersExpanded }) {
                Text(if (filtersExpanded) "Скрыть фильтры" else "Фильтры и права")
            }
            Spacer(Modifier.weight(1f))
            if (hasActiveFilters) {
                TextButton(onClick = {
                    sourceFilter = null
                    kindFilter = null
                    formatFilter = null
                    rightsFilter = RightsFilter.ALL
                }) { Text("Сбросить") }
            }
        }
        if (filtersExpanded) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(selected = kindFilter == null, onClick = { kindFilter = null }, label = { Text("Всё") })
            FilterChip(
                selected = kindFilter == ContentKind.MANGA,
                onClick = { kindFilter = if (kindFilter == ContentKind.MANGA) null else ContentKind.MANGA },
                label = { Text("Манга и комиксы") },
            )
            FilterChip(
                selected = kindFilter == ContentKind.BOOK,
                onClick = { kindFilter = if (kindFilter == ContentKind.BOOK) null else ContentKind.BOOK },
                label = { Text("Книги и новеллы") },
            )
        }

        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(selected = formatFilter == null, onClick = { formatFilter = null }, label = { Text("Все форматы") })
            MangaFormat.values().forEach { format ->
                FilterChip(
                    selected = formatFilter == format,
                    onClick = { formatFilter = if (formatFilter == format) null else format },
                    label = { Text(if (format == MangaFormat.UNKNOWN) "Не определён" else format.label) },
                )
            }
        }

        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 8.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = rightsFilter == RightsFilter.ALL,
                onClick = { rightsFilter = RightsFilter.ALL },
                label = { Text("Любой статус прав") },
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

        if (sourceCount > 0) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Ответили: $completedSources из $sourceCount · показано: ${filtered.size} · всего: ${results.size}",
                    color = TextDim,
                    style = MaterialTheme.typography.labelLarge,
                )
                Spacer(Modifier.weight(1f))
                Text("Страница ${page + 1}", color = TextDim, style = MaterialTheme.typography.labelSmall)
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
                    val caption = if (stat.error == null) {
                        "${stat.sourceName}: ${stat.resultCount}"
                    } else {
                        "${stat.sourceName} — не удалось открыть"
                    }
                    FilterChip(
                        selected = sourceFilter == stat.sourceId,
                        onClick = {
                            kindFilter = null
                            formatFilter = null
                            rightsFilter = RightsFilter.ALL
                            filtersExpanded = false
                            sourceFilter = if (sourceFilter == stat.sourceId) null else stat.sourceId
                        },
                        enabled = stat.resultCount > 0 || stat.error != null,
                        label = { Text(caption) },
                    )
                }
            }
        }

        if (busy && results.isNotEmpty()) {
            Text("Поиск продолжается — уже найденные произведения доступны ниже.", color = TextDim,
                style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 5.dp))
        }

        Spacer(Modifier.height(10.dp))
        when {
            busy && results.isEmpty() -> Column(
                Modifier.weight(1f).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                CircularProgressIndicator()
                Spacer(Modifier.height(12.dp))
                Text("Идёт поиск по включённым источникам…", color = TextDim)
            }
            filtered.isEmpty() && results.isNotEmpty() -> Column(
                Modifier.weight(1f).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                val selectedStat = stats.firstOrNull { it.sourceId == sourceFilter }
                EmptyState(
                    if (selectedStat != null && selectedStat.resultCount > 0) "${selectedStat.sourceName}: найдено ${selectedStat.resultCount}"
                    else "Результаты найдены, но скрыты фильтрами",
                    if (selectedStat != null && selectedStat.resultCount > 0)
                        "Сайт ответил и вернул произведения. Возможно, они скрыты активными фильтрами."
                    else "Получено ${results.size} произведений. Измени фильтры или сбрось их.",
                )
                if (selectedStat != null && selectedStat.resultCount > 0) {
                    Button(onClick = {
                        kindFilter = null
                        formatFilter = null
                        rightsFilter = RightsFilter.ALL
                    }) { Text("Показать ${selectedStat.resultCount} результатов ${selectedStat.sourceName}") }
                } else if (hasActiveFilters) {
                    Button(onClick = {
                        sourceFilter = null
                        kindFilter = null
                        formatFilter = null
                        rightsFilter = RightsFilter.ALL
                    }) { Text("Сбросить фильтры") }
                }
            }
            filtered.isEmpty() -> EmptyState(
                "Пока нет результатов",
                when {
                    query.isBlank() -> "Введи название и нажми «Искать везде»."
                    hasIssues -> "Некоторые сайты не удалось открыть. Остальные источники проверены."
                    else -> "Попробуй другое название или проверь включённые источники."
                },
                Modifier.weight(1f).fillMaxWidth(),
            )
            else -> Column(Modifier.weight(1f).fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val selectedSourceName = stats.firstOrNull { it.sourceId == sourceFilter }?.sourceName ?: "Источник"
                    Text(
                        if (sourceFilter == null) "Найдено: ${filtered.size}" else "$selectedSourceName: ${filtered.size}",
                        color = TextDim,
                        style = MaterialTheme.typography.labelLarge,
                    )
                    if (sourceFilter != null) {
                        TextButton(onClick = { sourceFilter = null }) { Text("Показать все") }
                    }
                    Spacer(Modifier.weight(1f))
                }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(172.dp),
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
                    OutlinedButton(
                        onClick = { vm.searchEverywhere(query, append = true) },
                        enabled = !busy && query.trim().length >= 2,
                    ) {
                        Text(if (busy) "Загружаем…" else "Ещё результаты из всех источников")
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
            val note = manga.rightsNote
                ?: "Права для этого произведения не проверены. Это не означает, что оно нелицензированное."
            Text(note, color = TextDim, maxLines = 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
            manga.officialUrl?.let { url ->
                TextButton(onClick = { openExternal(url) }, contentPadding = PaddingValues(0.dp)) {
                    Text("Официальное издание ↗")
                }
            }
            manga.rightsUrl?.let { url ->
                TextButton(onClick = { openExternal(url) }, contentPadding = PaddingValues(0.dp)) {
                    Text("Условия лицензии ↗")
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
