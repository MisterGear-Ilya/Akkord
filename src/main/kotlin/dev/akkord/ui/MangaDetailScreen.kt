package dev.akkord.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.combine
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.akkord.core.Chapter
import dev.akkord.core.ContentKind
import dev.akkord.core.LibraryStatus
import dev.akkord.core.Manga
import dev.akkord.core.ReadingMode
import dev.akkord.data.AppState
import dev.akkord.data.groupLibrary
import dev.akkord.data.progressOf

/**
 * Карточка тайтла и список глав.
 *
 * Вся страница — один LazyColumn: заголовок с обложкой и список глав
 * прокручиваются вместе. Раньше список глав лежал в отдельном LazyColumn
 * с weight(1f) под высоким заголовком. На небольшом окне или при длинном
 * описании у него оставалось слишком мало высоты, и главы нельзя было
 * нормально просматривать и прокручивать.
 */
@Composable
fun MangaDetailScreen(vm: AppViewModel, manga: Manga, state: AppState) {
    val chapters by vm.chapters.collectAsState()
    val chaptersError by vm.chaptersError.collectAsState()
    val busy by remember(vm.busy, vm.readerBusy, vm.libraryBusy) {
        combine(vm.busy, vm.readerBusy, vm.libraryBusy) { loading, reading, library -> loading || reading || library }
    }.collectAsState(false)
    val current = state.mangas.firstOrNull { it.id == manga.id } ?: manga
    val inLibrary = state.mangas.any { it.id == manga.id }
    val progress = progressOf(state, manga.id)
    val hasHistory = state.history.any { it.mangaId == manga.id } || progress.hasProgress

    // Автоматически подводим список к главе, на которой пользователь остановился.
    // Без этого после открытия карточки приходилось вручную мотать сотни глав.
    val listState = rememberLazyListState()
    val currentChapterIndex = remember(chapters, progress.chapterId) {
        chapters.indexOfFirst { it.id == progress.chapterId }
    }
    LaunchedEffect(manga.id, chapters.size, progress.chapterId) {
        if (currentChapterIndex > 0) {
            // Даём первому layout завершиться: scrollToItem до measure
            // может уронить Compose на некоторых версиях.
            androidx.compose.runtime.withFrameNanos { }
            // Два первых элемента — карточка тайтла и заголовок «Главы».
            listState.scrollToItem((currentChapterIndex + 2).coerceAtMost(chapters.size + 1))
        }
    }

    Column(Modifier.fillMaxSize()) {
        if (busy) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
                Text("Загрузка глав…", color = TextDim, style = MaterialTheme.typography.labelSmall)
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().testTag("manga-detail-list"),
                contentPadding = PaddingValues(bottom = 28.dp),
            ) {
            item(key = "details") {
                DetailHeader(
                    vm = vm,
                    manga = manga,
                    current = current,
                    state = state,
                    inLibrary = inLibrary,
                    progress = progress,
                    hasHistory = hasHistory,
                )
            }

            item(key = "chapters-heading") {
                Spacer(Modifier.height(18.dp))
                HorizontalDivider(color = Surface2)
                Row(Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 10.dp)) {
                    Text("Главы · ${chapters.size}", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.weight(1f))
                    val readCount = chapters.count { it.read }
                    Text(
                        "прочитано $readCount из ${chapters.size}",
                        color = if (readCount == chapters.size && chapters.isNotEmpty()) Accent else TextDim,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }

            if (!chaptersError.isNullOrBlank() && chapters.isNotEmpty()) {
                item(key = "chapters-source-notice") {
                    Surface(
                        Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 8.dp),
                        color = Surface1,
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text(
                            chaptersError.orEmpty(),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            color = TextDim,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }

            if (chapters.isEmpty()) {
                item(key = "chapters-empty") {
                    Box(
                        Modifier.fillMaxWidth().height(220.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        when {
                            busy -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                CircularProgressIndicator()
                                Spacer(Modifier.height(10.dp))
                                Text("Загружаем главы и проверяем альтернативные источники…", color = TextDim)
                            }
                            else -> Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                EmptyState(
                                    "Главы пока не найдены",
                                    chaptersError ?: "Источник не вернул список глав. Попробуй повторить загрузку или другой источник.",
                                )
                                OutlinedButton(onClick = { vm.loadChapters(manga) }) {
                                    Text("Повторить загрузку глав")
                                }
                                TextButton(onClick = { vm.go(Screen.Browse) }) {
                                    Text("Проверить источники")
                                }
                            }
                        }
                    }
                }
            } else {
                items(chapters, key = { it.id }) { chapter ->
                    val offline = manga.sourceId == "local" || chapter.sourceId == "local" || chapter.id in state.offlineChapters
                    ChapterRow(
                        chapter = chapter,
                        offline = offline,
                        sourceLabel = vm.chapterSourceLabel(chapter, manga),
                        onClick = { vm.openChapter(manga, chapter) },
                        onDownload = { vm.downloadChapterOffline(manga, chapter) },
                        onToggleRead = { vm.toggleChapterRead(chapter) },
                    )
                    HorizontalDivider(color = Surface2.copy(alpha = 0.55f))
                }
            }
        }
            AkkordScrollbar(
                listState,
                Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 10.dp, horizontal = 4.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailHeader(
    vm: AppViewModel,
    manga: Manga,
    current: Manga,
    state: AppState,
    inLibrary: Boolean,
    progress: dev.akkord.data.ReadingProgress,
    hasHistory: Boolean,
) {
    var showRemoveDialog by remember(current.id) { mutableStateOf(false) }
    val group = remember(state.mangas, state.chapters, state.history, state.settings.crossSourceLibrary, current.id) {
        groupLibrary(
            mangas = state.mangas,
            chapters = state.chapters,
            history = state.history,
            enabled = state.settings.crossSourceLibrary,
        ).groupFor(current.id)
    }
    val otherSources = group?.members?.filter { it.id != current.id }.orEmpty()
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 28.dp)) {
        val narrow = maxWidth < 620.dp
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
        ) {
            Cover(
                manga,
                if (narrow) Modifier.width(108.dp).height(156.dp) else Modifier.width(188.dp).height(272.dp),
            )
            Spacer(Modifier.width(if (narrow) 14.dp else 24.dp))
            Column(Modifier.weight(1f)) {
            Text(displayTitle(manga), style = MaterialTheme.typography.displaySmall)
            Spacer(Modifier.height(6.dp))
            manga.author?.let {
                Text(it, color = TextDim, style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.height(8.dp))
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Pill(
                    manga.format.label.takeUnless { manga.format == dev.akkord.core.MangaFormat.UNKNOWN }
                        ?: if (manga.kind == ContentKind.BOOK) "книга" else "манга",
                    color = Amber,
                )
                Pill(manga.status.label)
                if (current.libraryStatus != LibraryStatus.NONE) {
                    Pill(current.libraryStatus.label, color = libraryStatusColor(current.libraryStatus))
                }
                manga.genres.take(4).forEach { Pill(it) }
            }
            if (inLibrary) {
                Spacer(Modifier.height(12.dp))
                Text("Статус чтения", style = MaterialTheme.typography.titleSmall)
                FlowRow(
                    Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    LibraryStatus.entries.filter { it != LibraryStatus.NONE }.forEach { entry ->
                        FilterChip(
                            selected = current.libraryStatus == entry,
                            onClick = { vm.setLibraryStatus(current.id, entry) },
                            label = { Text(entry.label) },
                        )
                    }
                }
            }
            if (manga.kind == ContentKind.MANGA) {
                Spacer(Modifier.height(8.dp))
                Text("Режим чтения", style = MaterialTheme.typography.titleSmall)
                FlowRow(
                    Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ReadingMode.entries.forEach { mode ->
                        FilterChip(
                            selected = (current.readingMode ?: state.settings.readingMode) == mode,
                            onClick = { vm.setReadingMode(mode, current) },
                            label = { Text("${mode.label} · ${if (mode == ReadingMode.PAGED) "1 стр." else "лента"}") },
                        )
                    }
                }
                Text(
                    (current.readingMode ?: state.settings.readingMode).hint,
                    color = TextDim,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            Spacer(Modifier.height(8.dp))
            Text("Способ чтения", style = MaterialTheme.typography.titleSmall)
            val chosenMode = vm.titleReadingMode(current.id) ?: TitleReadingMode.PLAIN
            FlowRow(
                Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                TitleReadingMode.entries.forEach { mode ->
                    AkkordChip(
                        text = mode.title,
                        selected = chosenMode == mode,
                        onClick = { vm.setTitleReadingMode(current.id, mode) },
                        tint = if (mode.usesAi) Accent else Accent2,
                    )
                }
            }
            Text(
                chosenMode.description,
                color = TextDim,
                style = MaterialTheme.typography.labelSmall,
            )
            if (inLibrary) {
                Spacer(Modifier.height(10.dp))
                FlowRow(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    FilterChip(
                        selected = current.tracked,
                        onClick = { vm.toggleTracked(current) },
                        label = { Text(if (current.tracked) "Слежу за новыми главами" else "Следить за новыми главами") },
                    )
                    if (current.tracked) {
                        Text(
                            when {
                                current.lastCheckedAt <= 0 -> "ещё не проверялось"
                                else -> "проверено " + relativeTime(current.lastCheckedAt)
                            },
                            color = TextDim,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
            manga.description?.let {
                Spacer(Modifier.height(12.dp))
                Text(
                    it,
                    color = TextDim,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 7,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            manga.formatNote?.let {
                Spacer(Modifier.height(6.dp))
                Text(it, color = TextDim, style = MaterialTheme.typography.labelSmall)
            }
            Spacer(Modifier.height(10.dp))
            Surface(color = Surface1, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("Авторские права", style = MaterialTheme.typography.labelLarge, color = TextMain)
                    Text(
                        manga.rightsStatus.label,
                        color = if (manga.rightsStatus == dev.akkord.core.RightsStatus.UNKNOWN) TextDim else Success,
                    )
                    Text(
                        manga.rightsNote ?: "Статус прав для этого произведения не проверен. Это не означает, что оно нелицензионное.",
                        color = TextDim,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        manga.officialUrl?.let { url ->
                            TextButton(onClick = { vm.openSite(url, "Официальное издание") }) {
                                Text("Официальное издание ↗")
                            }
                        }
                        manga.rightsUrl?.let { url ->
                            TextButton(onClick = { vm.openSite(url, "Условия лицензии") }) {
                                Text("Условия лицензии ↗")
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            if (hasHistory) {
                Surface(
                    color = Surface2,
                    shape = RoundedCornerShape(12.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Accent.copy(alpha = 0.22f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            AkkordIcon(Glyph.HISTORY, Modifier.size(12.dp), Accent)
                            Spacer(Modifier.width(6.dp))
                            Text("Место сохранено", color = Accent, style = MaterialTheme.typography.labelLarge)
                            Spacer(Modifier.weight(1f))
                            Text(progress.percentLabel, color = Accent2, style = MaterialTheme.typography.labelSmall)
                        }
                        Spacer(Modifier.height(2.dp))
                        AkkordProgress(
                            value = (progress.chapterPercent / 100f).coerceIn(0f, 1f),
                            color = Accent2,
                            height = 4.dp,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(progress.summary, color = TextDim, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            if (otherSources.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Text("Источники произведения", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(4.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    otherSources.forEach { source ->
                        Surface(
                            color = Surface1,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(vm.sourceName(source.sourceId), style = MaterialTheme.typography.labelLarge)
                                    Text(
                                        source.title,
                                        color = TextDim,
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                TextButton(onClick = { vm.openManga(source) }) { Text("Открыть") }
                                val explicitLink = current.links.any { it.mangaId == source.id } ||
                                    source.links.any { it.mangaId == current.id }
                                TextButton(onClick = { vm.unlinkSource(current, source.id) }) {
                                    Text(if (explicitLink) "Отвязать" else "Разделить")
                                }
                            }
                        }
                    }
                }
                Text(
                    "Главы каждого источника остаются отдельными. Связать ещё один можно через глобальный поиск.",
                    color = TextDim,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            Spacer(Modifier.height(16.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(onClick = { vm.resume(manga) }, shape = ControlShape) {
                        Text(if (hasHistory) "Продолжить чтение" else "Читать")
                    }
                    if (inLibrary) {
                        OutlinedButton(
                            onClick = {
                                if (otherSources.isNotEmpty()) showRemoveDialog = true
                                else vm.removeFromLibrary(current)
                            },
                            shape = ControlShape,
                            colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(
                                contentColor = Danger,
                            ),
                            border = androidx.compose.foundation.BorderStroke(1.dp, Danger.copy(alpha = 0.45f)),
                        ) {
                            Text("Убрать из библиотеки")
                        }
                    } else {
                        OutlinedButton(
                            onClick = { vm.addToLibrary(manga) },
                            shape = ControlShape,
                        ) { Text("В библиотеку") }
                    }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(onClick = { vm.loadChapters(manga) }) { Text("Обновить главы") }
                    OutlinedButton(onClick = { vm.openMangaSite(manga) }) { Text("Открыть сайт ↗") }
                }
            }
        }
        }
    }

    if (showRemoveDialog) {
        AlertDialog(
            onDismissRequest = { showRemoveDialog = false },
            title = { Text("Убрать произведение?") },
            text = {
                Text(
                    "В библиотеке связано ${otherSources.size + 1} источника для «${current.title}». " +
                        "Можно удалить только текущий источник или всё произведение со всеми вариантами.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showRemoveDialog = false
                        vm.removeFromLibrary(current)
                    },
                ) { Text("Удалить всё произведение") }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = {
                            showRemoveDialog = false
                            vm.removeSourceFromLibrary(current.id)
                        },
                    ) { Text("Только этот источник") }
                    TextButton(onClick = { showRemoveDialog = false }) { Text("Отмена") }
                }
            },
        )
    }
}

@Composable
private fun ChapterRow(
    chapter: Chapter,
    offline: Boolean,
    sourceLabel: String?,
    onClick: () -> Unit,
    onDownload: () -> Unit,
    onToggleRead: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick)
            .padding(horizontal = 28.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                chapter.name,
                style = MaterialTheme.typography.titleMedium,
                color = if (chapter.read) TextDim else TextMain,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                chapter.scanlator?.let { Pill(it, color = Amber) }
                sourceLabel?.let { Pill("Источник: $it", color = Accent2) }
                Text(
                    when {
                        chapter.read -> "прочитано"
                        chapter.lastPageRead > 0 && chapter.pageCount > 0 ->
                            "${chapter.lastPageRead + 1} / ${chapter.pageCount} · ${(100.0 * (chapter.lastPageRead + 1) / chapter.pageCount).toInt()}%"
                        chapter.lastPageRead > 0 -> "позиция ${chapter.lastPageRead + 1}"
                        else -> "не прочитано"
                    },
                    color = if (chapter.lastPageRead > 0 || chapter.read) Accent else TextDim,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
        if (offline) {
            Pill("ОФЛАЙН", color = Success)
        } else {
            TextButton(onClick = onDownload) { Text("Скачать") }
        }
        Spacer(Modifier.width(8.dp))
        Text("♪", color = Amber, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.width(6.dp))
        // Кружок/галочка не просто индикатор, а переключатель «прочитано».
        // Иначе снять ошибочную отметку можно было только правкой состояния.
        TextButton(
            onClick = onToggleRead,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
            modifier = Modifier.height(32.dp).testTag("chapter-read-${chapter.id}"),
        ) {
            Text(
                if (chapter.read) "✓" else "○",
                color = if (chapter.read) Accent else TextDim,
                style = MaterialTheme.typography.titleMedium,
            )
        }
    }
}
