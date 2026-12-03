package dev.akkord.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.akkord.core.ContentKind
import dev.akkord.data.AppState
import dev.akkord.data.sourceEnabled
import dev.akkord.data.sources.Source
import dev.akkord.data.sources.Sources

@Composable
fun BrowseScreen(vm: AppViewModel, state: AppState) {
    val sources = remember(state.settings) {
        Sources.all(
            state.settings.customSources,
            state.settings.suwayomiUrl,
            state.settings.suwayomiSources,
            state.settings.senkuroBearerToken,
        ).filter { state.settings.sourceEnabled(it.id) }
    }
    val network by vm.network.collectAsState()
    val health by vm.sourceHealth.collectAsState()
    var sourceQuery by remember { mutableStateOf("") }
    val visibleSources = remember(sources, sourceQuery) {
        if (sourceQuery.isBlank()) sources
        else sources.filter {
            it.name.contains(sourceQuery, true) ||
                it.description.contains(sourceQuery, true) ||
                it.lang.contains(sourceQuery, true)
        }
    }
    val localCount = sources.count { !it.online }
    val onlineCount = sources.size - localCount

    Column(
        Modifier.fillMaxSize().padding(horizontal = 26.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(15.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Источники", style = MaterialTheme.typography.displaySmall)
                Text("Выбирай площадку или ищи сразу по всем подключённым источникам.", color = TextDim, style = MaterialTheme.typography.bodySmall)
            }
            NetworkStatus(network)
        }

        Surface(
            color = Surface1,
            shape = RoundedCornerShape(13.dp),
            border = BorderStroke(1.dp, Border),
            modifier = Modifier.fillMaxWidth(),
        ) {
            BoxWithConstraints(Modifier.fillMaxWidth().padding(12.dp)) {
                val stacked = maxWidth < 620.dp
                if (stacked) {
                    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("Одна строка — все каталоги", style = MaterialTheme.typography.titleMedium)
                            Text("Общий поиск объединяет одинаковые произведения из разных источников.", color = TextDim, style = MaterialTheme.typography.bodySmall)
                        }
                        Button(
                            onClick = { vm.openGlobalSearch() },
                            shape = RoundedCornerShape(9.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Открыть поиск")
                        }
                    }
                } else {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("Одна строка — все каталоги", style = MaterialTheme.typography.titleMedium)
                            Text("Общий поиск объединяет одинаковые произведения из разных источников.", color = TextDim, style = MaterialTheme.typography.bodySmall)
                        }
                        Button(onClick = { vm.openGlobalSearch() }, shape = RoundedCornerShape(9.dp)) {
                            Text("Открыть поиск")
                        }
                    }
                }
            }
        }

        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val stacked = maxWidth < 650.dp
            if (stacked) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("Подключённые площадки", style = MaterialTheme.typography.headlineSmall)
                        Text("$onlineCount онлайн · $localCount локально", color = TextDim, style = MaterialTheme.typography.labelSmall)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { vm.checkAllSourceHealth(sources) },
                            shape = RoundedCornerShape(9.dp),
                            modifier = Modifier.weight(1f),
                        ) { Text("Проверить все") }
                        OutlinedButton(
                            onClick = { vm.go(Screen.Settings) },
                            shape = RoundedCornerShape(9.dp),
                            modifier = Modifier.weight(1f),
                        ) { Text("Управление") }
                    }
                }
            } else {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("Подключённые площадки", style = MaterialTheme.typography.headlineSmall)
                        Text("$onlineCount онлайн · $localCount локально", color = TextDim, style = MaterialTheme.typography.labelSmall)
                    }
                    OutlinedButton(onClick = { vm.checkAllSourceHealth(sources) }, shape = RoundedCornerShape(9.dp)) {
                        Text("Проверить все")
                    }
                    OutlinedButton(onClick = { vm.go(Screen.Settings) }, shape = RoundedCornerShape(9.dp)) {
                        Text("Управление")
                    }
                    OutlinedButton(onClick = { vm.checkNetwork() }, shape = RoundedCornerShape(9.dp)) {
                        Text("Проверить сеть")
                    }
                }
            }
        }

        OutlinedTextField(
            value = sourceQuery,
            onValueChange = { sourceQuery = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            shape = RoundedCornerShape(10.dp),
            placeholder = { Text("Найти источник по названию или языку") },
        )

        if (visibleSources.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                EmptyState("Источник не найден", "Проверь запрос или включи нужный каталог в настройках.")
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(265.dp),
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 18.dp, top = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(13.dp),
                verticalArrangement = Arrangement.spacedBy(13.dp),
            ) {
                items(visibleSources, key = { it.id }) { source ->
                    SourceCard(
                        source = source,
                        health = health[source.id] ?: SourceHealth(),
                        onPopular = { vm.openCatalog(source, CatalogMode.POPULAR) },
                        onSearch = { vm.openCatalog(source, CatalogMode.SEARCH) },
                        onFolder = { vm.openLibraryFolder() },
                        onSite = { vm.openSourceSite(source) },
                        onCheck = { vm.checkSourceHealth(source) },
                    )
                }
            }
        }
    }
}

@Composable
private fun NetworkStatus(network: NetworkState?) {
    val (label, tint) = when (network) {
        NetworkState.CHECKING -> "Проверка" to Accent
        NetworkState.ONLINE -> "Есть соединение" to Success
        NetworkState.OFFLINE -> "Нет сети" to Danger
        null -> "Не проверено" to TextDim
    }
    Surface(
        color = Surface1,
        shape = RoundedCornerShape(9.dp),
        border = BorderStroke(1.dp, Border),
    ) {
        Row(
            Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Box(Modifier.size(7.dp).clip(RoundedCornerShape(50)).background(tint))
            Text(label, color = TextDim, style = MaterialTheme.typography.labelSmall)
            if (network == NetworkState.CHECKING) CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.5.dp)
        }
    }
}

@Composable
private fun SourceCard(
    source: Source,
    health: SourceHealth,
    onPopular: () -> Unit,
    onSearch: () -> Unit,
    onFolder: () -> Unit,
    onSite: () -> Unit,
    onCheck: () -> Unit,
) {
    val local = !source.online
    val healthColor = when (health.status) {
        SourceHealthStatus.OK -> Success
        SourceHealthStatus.DEGRADED -> Amber
        SourceHealthStatus.EMPTY -> Amber
        SourceHealthStatus.ERROR -> MaterialTheme.colorScheme.error
        SourceHealthStatus.CHECKING -> Accent2
        SourceHealthStatus.UNKNOWN -> TextDim
    }
    val healthLabel = when (health.status) {
        SourceHealthStatus.OK -> "работает"
        SourceHealthStatus.DEGRADED -> "частично"
        SourceHealthStatus.EMPTY -> "пусто"
        SourceHealthStatus.ERROR -> "ошибка"
        SourceHealthStatus.CHECKING -> "проверка"
        SourceHealthStatus.UNKNOWN -> "не проверен"
    }
    Surface(
        color = Surface1,
        shape = RoundedCornerShape(13.dp),
        border = BorderStroke(1.dp, Border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(42.dp).clip(RoundedCornerShape(9.dp))
                        .background(if (local) Accent.copy(alpha = 0.16f) else Surface2),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        initialsOf(source.name),
                        color = if (local) Accent else Accent2,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Spacer(Modifier.width(11.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(source.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (local) "ФАЙЛЫ НА УСТРОЙСТВЕ" else "ОНЛАЙН-КАТАЛОГ", color = if (local) Accent else TextDim, style = MaterialTheme.typography.labelSmall)
                }
                Pill(source.lang.uppercase(), color = TextDim)
            }

            Text(
                source.description,
                color = TextDim,
                style = MaterialTheme.typography.bodySmall,
                minLines = 2,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )

            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Pill(healthLabel, color = healthColor)
                Text(
                    health.message,
                    color = healthColor.copy(alpha = 0.86f),
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                source.kinds.forEach { kind ->
                    Pill(if (kind == ContentKind.BOOK) "Книги" else "Комиксы", color = if (kind == ContentKind.BOOK) Amber else Accent2)
                }
                if (local) Pill("Офлайн", color = Success)
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = onPopular,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(9.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 9.dp),
                ) {
                    Text("Открыть каталог", maxLines = 1)
                }
                OutlinedButton(
                    onClick = onSearch,
                    shape = RoundedCornerShape(9.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp),
                ) { Text("Поиск") }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                when {
                    local -> TextButton(onClick = onFolder, contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp)) {
                        Text("Выбрать папку", color = TextDim, style = MaterialTheme.typography.labelSmall)
                    }
                    source.siteUrl.isNotBlank() -> TextButton(onClick = onSite, contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp)) {
                        Text("Сайт ↗", color = TextDim, style = MaterialTheme.typography.labelSmall)
                    }
                }
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = onCheck,
                    enabled = !health.busy,
                    contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp),
                ) {
                    Text(if (health.busy) "Проверяю…" else "Проверить", color = Accent2, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
private fun CatalogSkeleton() {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(190.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp, end = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        userScrollEnabled = false,
        modifier = Modifier.fillMaxSize(),
    ) {
        items(8) {
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Box(
                    Modifier.fillMaxWidth().height(246.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Surface2),
                )
                Box(Modifier.fillMaxWidth(0.78f).height(13.dp).clip(RoundedCornerShape(4.dp)).background(Surface2))
                Box(Modifier.fillMaxWidth(0.48f).height(10.dp).clip(RoundedCornerShape(4.dp)).background(Surface2.copy(alpha = 0.7f)))
            }
        }
    }
}

@Composable
fun CatalogScreen(vm: AppViewModel, sourceId: String, state: AppState) {
    val source = Sources.byId(sourceId, state.settings.customSources, state.settings.suwayomiUrl, state.settings.suwayomiSources, state.settings.senkuroBearerToken)
    val catalog by vm.catalog.collectAsState()
    val busy by vm.catalogBusy.collectAsState()
    val error by vm.catalogError.collectAsState()
    val health by vm.sourceHealth.collectAsState()
    val mode by vm.catalogMode.collectAsState()
    val page by vm.catalogPage.collectAsState()
    var query by remember { mutableStateOf("") }
    val catalogGridState = rememberLazyGridState()
    val libraryIds = remember(state.mangas) { state.mangas.mapTo(HashSet()) { it.id } }

    if (source == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            EmptyState("Источник не найден", "Возможно, он отключён в настройках.")
        }
        return
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { vm.go(Screen.Browse) }) { Text("← Источники") }
            Column(Modifier.weight(1f)) {
                Text(source.name, style = MaterialTheme.typography.headlineMedium)
                Text(source.description, color = TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val sourceHealth = health[source.id]
                if (sourceHealth != null && sourceHealth.status != SourceHealthStatus.UNKNOWN) {
                    Text(
                        sourceHealth.message,
                        color = when (sourceHealth.status) {
                            SourceHealthStatus.OK -> Success
                            SourceHealthStatus.DEGRADED -> Amber
                            SourceHealthStatus.EMPTY -> Amber
                            SourceHealthStatus.ERROR -> MaterialTheme.colorScheme.error
                            else -> TextDim
                        },
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (source.online && source.siteUrl.isNotBlank()) TextButton(onClick = { vm.openSourceSite(source) }) { Text("Сайт ↗") }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = mode == CatalogMode.POPULAR, onClick = { vm.loadCatalog(source, CatalogMode.POPULAR, "") }, label = { Text("Популярное") })
            FilterChip(selected = mode == CatalogMode.LATEST, onClick = { vm.loadCatalog(source, CatalogMode.LATEST, "") }, label = { Text("Новое") })
            Spacer(Modifier.width(4.dp))
            OutlinedTextField(value = query, onValueChange = { query = it }, placeholder = { Text("Название") }, singleLine = true, modifier = Modifier.weight(1f))
            Button(onClick = { vm.loadCatalog(source, CatalogMode.SEARCH, query) }, enabled = query.isNotBlank()) { Text("Найти") }
            if (busy) CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
        }

        if (!error.isNullOrBlank() && !error!!.startsWith("Ничего не нашлось")) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(error!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                TextButton(onClick = { vm.loadCatalog(source, mode, query, page) }, enabled = !busy) { Text("Повторить") }
            }
        }

        when {
            catalog.isEmpty() && busy -> CatalogSkeleton()
            catalog.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                EmptyState(if (error?.startsWith("Ничего не нашлось") == true) "Ничего не найдено" else "Каталог пока пуст", error ?: "Попробуй другой запрос.")
            }
            else -> Column(Modifier.weight(1f)) {
                Text("Произведения · ${catalog.size}", color = TextDim, style = MaterialTheme.typography.labelMedium)
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(190.dp),
                        state = catalogGridState,
                        contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp, end = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(catalog, key = { it.id }) { manga ->
                            val inLibrary = manga.id in libraryIds
                            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                MangaCard(manga, 0, onClick = { vm.openManga(manga) })
                                if (inLibrary) Text("Уже в библиотеке", color = Success, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    AkkordScrollbar(
                        catalogGridState,
                        Modifier.align(Alignment.CenterEnd)
                            .fillMaxHeight()
                            .padding(vertical = 8.dp, horizontal = 2.dp),
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = { vm.loadCatalog(source, mode, query, page - 1) }, enabled = page > 0 && !busy) { Text("← Назад") }
                    Text("${page + 1}", color = TextDim, modifier = Modifier.padding(horizontal = 16.dp))
                    Button(onClick = { vm.loadCatalog(source, mode, query, page + 1) }, enabled = catalog.size >= 24 && !busy) { Text("Далее →") }
                }
            }
        }
    }
}
