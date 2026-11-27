package dev.akkord.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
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
import dev.akkord.core.ContentKind
import dev.akkord.data.AppState
import dev.akkord.data.sourceEnabled
import dev.akkord.data.sources.Source
import dev.akkord.data.sources.Sources

@Composable
fun BrowseScreen(vm: AppViewModel, state: AppState) {
    val sources = Sources.all(state.settings.customSources, state.settings.suwayomiUrl, state.settings.suwayomiSources, state.settings.senkuroBearerToken).filter { state.settings.sourceEnabled(it.id) }
    val network by vm.network.collectAsState()

    Column(Modifier.fillMaxSize().padding(horizontal = 28.dp, vertical = 24.dp)) {
        Text("Источники", style = MaterialTheme.typography.displaySmall)
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Локальная папка и интернет-каталоги. Каждый сайт можно открыть отдельно.",
                color = TextDim,
                modifier = Modifier.weight(1f),
            )
            Text(
                when (network) {
                    NetworkState.CHECKING -> "Проверка…"
                    NetworkState.ONLINE -> "В сети"
                    NetworkState.OFFLINE -> "Нет сети"
                    null -> ""
                },
                color = when (network) {
                    NetworkState.ONLINE -> Success
                    NetworkState.OFFLINE -> Danger
                    else -> TextDim
                },
                style = MaterialTheme.typography.labelSmall,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { vm.openGlobalSearch() }) { Text("Поиск по всем сайтам") }
            TextButton(onClick = { vm.go(Screen.Settings) }) { Text("Управление расширениями") }
            TextButton(onClick = { vm.checkNetwork() }) { Text("Проверить интернет") }
        }
        Spacer(Modifier.height(12.dp))
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(sources, key = { it.id }) { source ->
                SourceCard(
                    source = source,
                    onPopular = { vm.openCatalog(source, CatalogMode.POPULAR) },
                    onSearch = { vm.openCatalog(source, CatalogMode.SEARCH) },
                    onFolder = { vm.openLibraryFolder() },
                    onSite = { vm.openSourceSite(source) },
                )
            }
        }
    }
}

@Composable
private fun SourceCard(
    source: Source,
    onPopular: () -> Unit,
    onSearch: () -> Unit,
    onFolder: () -> Unit,
    onSite: () -> Unit,
) {
    Surface(
        color = Surface1,
        shape = RoundedCornerShape(15.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(18.dp), verticalAlignment = Alignment.Top) {
            Box(
                Modifier.size(46.dp).clip(RoundedCornerShape(11.dp))
                    .background(Surface2),
                contentAlignment = Alignment.Center,
            ) {
                Text(initialsOf(source.name), color = Accent2, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(source.name, style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.width(8.dp))
                    Pill(source.lang.uppercase())
                    Spacer(Modifier.width(6.dp))
                    Pill(
                        source.kinds.joinToString(" · ") {
                            if (it == ContentKind.BOOK) "книги" else "манга"
                        },
                        color = Amber,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(source.description, color = TextDim, style = MaterialTheme.typography.bodyMedium)
            }
            Spacer(Modifier.width(12.dp))
            Column(horizontalAlignment = Alignment.End) {
                Button(onClick = onPopular) { Text("Популярное") }
                Spacer(Modifier.height(6.dp))
                TextButton(onClick = onSearch) { Text("Поиск") }
                if (source.online && source.siteUrl.isNotBlank()) {
                    TextButton(onClick = onSite) { Text("Открыть сайт ↗") }
                }
                if (source.id == "local") {
                    TextButton(onClick = onFolder) { Text("Открыть папку") }
                }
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
    val errorMessage = error
    val mode by vm.catalogMode.collectAsState()
    val page by vm.catalogPage.collectAsState()
    var query by remember { mutableStateOf("") }

    if (source == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            EmptyState("Источник не найден", "Возможно, он отключён в настройках.")
        }
        return
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { vm.go(Screen.Browse) }) { Text("← Источники") }
            Column(Modifier.weight(1f)) {
                Text(source.name, style = MaterialTheme.typography.headlineMedium)
                Text(source.description, color = TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (source.online && source.siteUrl.isNotBlank()) {
                TextButton(onClick = { vm.openSourceSite(source) }) { Text("Сайт ↗") }
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = mode == CatalogMode.POPULAR,
                onClick = { vm.loadCatalog(source, CatalogMode.POPULAR, "") },
                label = { Text("Популярное") },
            )
            FilterChip(
                selected = mode == CatalogMode.LATEST,
                onClick = { vm.loadCatalog(source, CatalogMode.LATEST, "") },
                label = { Text("Новое") },
            )
            Spacer(Modifier.width(6.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Название") },
                singleLine = true,
                modifier = Modifier.width(250.dp),
            )
            Button(onClick = { vm.loadCatalog(source, CatalogMode.SEARCH, query) }) {
                Text("Найти")
            }
            if (busy) {
                CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
            }
        }

        if (errorMessage != null && errorMessage.isNotBlank() && !errorMessage.startsWith("Ничего не нашлось")) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("${source.name}: $errorMessage", color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f))
                TextButton(onClick = { vm.loadCatalog(source, mode, query, page) }, enabled = !busy) {
                    Text("Повторить")
                }
            }
        }

        when {
            catalog.isEmpty() && !busy -> Box(
                Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                EmptyState(
                    if (error?.startsWith("Ничего не нашлось") == true) "Ничего не найдено" else "Пока пусто",
                    error ?: "Попробуй другой запрос или выбери другой источник.",
                )
            }

            else -> Column(Modifier.weight(1f)) {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(168.dp),
                    contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 10.dp, bottom = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                ) {
                    items(catalog, key = { it.id }) { manga ->
                        val inLibrary = state.mangas.any { it.id == manga.id }
                        Column {
                            MangaCard(manga, 0, onClick = { vm.openManga(manga) })
                            if (inLibrary) {
                                Text("в библиотеке", color = Accent, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    OutlinedButton(
                        onClick = { vm.loadCatalog(source, mode, query, page - 1) },
                        enabled = page > 0 && !busy,
                    ) { Text("← Назад") }
                    Text("Страница ${page + 1}", color = TextDim, modifier = Modifier.padding(horizontal = 16.dp))
                    Button(
                        onClick = { vm.loadCatalog(source, mode, query, page + 1) },
                        enabled = catalog.size >= 24 && !busy,
                    ) { Text("Далее →") }
                }
            }
        }
    }
}
