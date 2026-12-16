package dev.akkord.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.akkord.core.ContentKind
import dev.akkord.core.LibraryStatus
import dev.akkord.core.Manga
import dev.akkord.data.AppState
import dev.akkord.data.ReadingProgress
import dev.akkord.data.groupLibrary
import dev.akkord.data.progressOf

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(vm: AppViewModel, state: AppState) {
    val library = remember(state.mangas, state.chapters, state.history, state.settings.crossSourceLibrary) {
        groupLibrary(
            mangas = state.mangas,
            chapters = state.chapters,
            history = state.history,
            enabled = state.settings.crossSourceLibrary,
        )
    }
    val titles = remember(library) { library.groups.map { it.primary } }
    val recent = remember(state.history, state.mangas, library) {
        state.history.mapNotNull { history ->
            state.mangas.firstOrNull { it.id == history.mangaId }
                ?.let { library.primaryFor(it.id) ?: it }
        }.distinctBy { it.id }.take(8)
    }
    val latest = remember(titles) { titles.sortedByDescending { it.addedAt }.take(12) }
    val resume = recent.firstOrNull() ?: latest.firstOrNull()
    val otherRecent = remember(recent, resume) { recent.filterNot { it.id == resume?.id }.take(6) }
    val chapterTotals = remember(state.chapters) {
        val unreadByManga = HashMap<String, Int>()
        val readByManga = HashMap<String, Int>()
        for (chapter in state.chapters) {
            if (chapter.read) readByManga[chapter.mangaId] = (readByManga[chapter.mangaId] ?: 0) + 1
            else unreadByManga[chapter.mangaId] = (unreadByManga[chapter.mangaId] ?: 0) + 1
        }
        ChapterTotals(unreadByManga, readByManga)
    }
    val unread = remember(library, chapterTotals) {
        library.works.sumOf { work ->
            work.sources.maxOfOrNull { source -> chapterTotals.unreadByManga[source.id] ?: 0 } ?: 0
        }
    }
    val read = remember(library, chapterTotals) {
        library.works.sumOf { work ->
            work.sources.maxOfOrNull { source -> chapterTotals.readByManga[source.id] ?: 0 } ?: 0
        }
    }
    val books = titles.count { it.kind == ContentKind.BOOK }
    val manga = titles.size - books
    val resumeProgress = resume?.let { progressOf(state, it.id) }

    val scrollState = rememberScrollState()
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(scrollState)
                .padding(start = 26.dp, end = 36.dp, top = 24.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
        // Шапка рабочего стола
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val stacked = maxWidth < 600.dp
            if (stacked) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("ЧИТАЛЬНЫЙ ЗАЛ", style = AkkordEyebrow, color = Accent)
                        Text("Обзор", style = MaterialTheme.typography.displaySmall)
                        Text(
                            "${titles.size} ${pluralRu(titles.size, "произведение", "произведения", "произведений")} · $unread непрочитанных глав",
                            color = TextDim,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { vm.pickLibraryFolder() },
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier.weight(1f),
                        ) { Text("Папка книг") }
                        Button(
                            onClick = { vm.openGlobalSearch() },
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier.weight(1f),
                        ) { Text("Каталоги") }
                    }
                }
            } else {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("ЧИТАЛЬНЫЙ ЗАЛ", style = AkkordEyebrow, color = Accent)
                        Text("Обзор", style = MaterialTheme.typography.displaySmall)
                        Text(
                            "${titles.size} ${pluralRu(titles.size, "произведение", "произведения", "произведений")} · $unread непрочитанных глав",
                            color = TextDim,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    OutlinedButton(
                        onClick = { vm.pickLibraryFolder() },
                        shape = RoundedCornerShape(6.dp),
                    ) {
                        AkkordIcon(Glyph.PLUS, Modifier.size(13.dp), TextDim)
                        Spacer(Modifier.width(6.dp))
                        Text("Папка книг")
                    }
                    Button(
                        onClick = { vm.openGlobalSearch() },
                        shape = RoundedCornerShape(6.dp),
                    ) {
                        AkkordIcon(Glyph.SEARCH, Modifier.size(13.dp), MaterialTheme.colorScheme.onPrimary)
                        Spacer(Modifier.width(6.dp))
                        Text("Найти в каталогах")
                    }
                }
            }
        }

        // Основной блок: текущая книга или быстрый старт для пустой базы
        if (resume != null) {
            ActiveReadingPanel(
                manga = resume,
                progress = resumeProgress,
                onResume = { vm.resume(resume) },
                onDetails = { vm.openManga(resume) },
            )
        } else {
            EmptyWorkspacePanel(
                onPickFolder = { vm.pickLibraryFolder() },
                onSearch = { vm.openGlobalSearch() },
                onSources = { vm.go(Screen.Browse) },
            )
        }

        // Компактная сводка
        SummaryBar(
            titles = titles.size,
            manga = manga,
            books = books,
            read = read,
            unread = unread,
        )

        if (otherRecent.isNotEmpty()) {
            SectionRowHeader(
                title = "Недавно открытые",
                action = "Вся история",
                onAction = { vm.go(Screen.History) },
            )
            LazyRow(
                contentPadding = PaddingValues(end = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(otherRecent, key = { it.id }) { item ->
                    RecentWorkCard(item, progressOf(state, item.id)) { vm.resume(item) }
                }
            }
        }

        if (latest.isNotEmpty()) {
            SectionRowHeader(
                title = "Недавно добавленные",
                action = "Вся библиотека",
                onAction = { vm.go(Screen.Library) },
            )
            LazyRow(
                contentPadding = PaddingValues(end = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(latest, key = { it.id }) { item ->
                    val unreadChapters = remember(state.chapters, item.id) {
                        state.chapters.count { it.mangaId == item.id && !it.read }
                    }
                    MangaCard(
                        manga = item,
                        unread = unreadChapters,
                        onClick = { vm.openManga(item) },
                        modifier = Modifier.width(142.dp),
                        progressLabel = progressOf(state, item.id).takeIf { it.hasProgress }?.short,
                    )
                }
            }
        }
    }
        AkkordScrollbar(
            scrollState,
            Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 10.dp, horizontal = 4.dp),
        )
    }
}

private data class ChapterTotals(
    val unreadByManga: Map<String, Int>,
    val readByManga: Map<String, Int>,
)

@Composable
private fun ActiveReadingPanel(
    manga: Manga,
    progress: ReadingProgress?,
    onResume: () -> Unit,
    onDetails: () -> Unit,
) {
    val shape = RoundedCornerShape(20.dp)
    Box(
        Modifier.fillMaxWidth()
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(Surface2, Surface1.copy(alpha = 0.96f), Ink.copy(alpha = 0.72f)),
                ),
            )
            .border(1.dp, Border.copy(alpha = 0.72f), shape),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(18.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Cover(
                manga,
                Modifier.width(104.dp).height(150.dp).clickable(onClick = onDetails),
                corner = 12.dp,
            )
            Column(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Pill(
                        manga.format.label.takeUnless { manga.format == dev.akkord.core.MangaFormat.UNKNOWN }
                            ?: if (manga.kind == ContentKind.BOOK) "Книга" else "Манга",
                        color = Accent,
                    )
                    if (manga.libraryStatus != LibraryStatus.NONE) {
                        Pill(manga.libraryStatus.label, color = libraryStatusColor(manga.libraryStatus))
                    }
                    if (progress != null && progress.hasProgress) {
                        Text(
                            progress.chapterLabel,
                            color = TextDim,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("ПРОДОЛЖИТЬ ЧТЕНИЕ", style = AkkordEyebrow, color = Accent)
                    Text(
                        displayTitle(manga),
                        style = MaterialTheme.typography.headlineLarge,
                        color = TextMain,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    manga.author?.takeIf { it.isNotBlank() }?.let { author ->
                        Text(author, color = TextDim, style = MaterialTheme.typography.bodySmall)
                    }
                }

                if (progress != null && progress.hasProgress) {
                    Column(
                        Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        AkkordProgress(
                            value = (progress.chapterPercent / 100f).coerceIn(0f, 1f),
                            height = 4.dp,
                            color = Accent2,
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                "${progress.chapterLabel} · ${progress.positionLabel}",
                                color = TextDim,
                                fontFamily = MonoFont,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                progress.percentLabel,
                                color = Accent2,
                                fontFamily = MonoFont,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Button(
                        onClick = onResume,
                        shape = ControlShape,
                        contentPadding = PaddingValues(horizontal = 15.dp, vertical = 8.dp),
                    ) {
                        AkkordIcon(Glyph.PLAY, Modifier.size(12.dp), MaterialTheme.colorScheme.onPrimary)
                        Spacer(Modifier.width(6.dp))
                        Text("Продолжить")
                    }
                    OutlinedButton(
                        onClick = onDetails,
                        shape = ControlShape,
                        contentPadding = PaddingValues(horizontal = 15.dp, vertical = 8.dp),
                    ) {
                        Text("К главам")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmptyWorkspacePanel(
    onPickFolder: () -> Unit,
    onSearch: () -> Unit,
    onSources: () -> Unit,
) {
    Surface(
        Modifier.fillMaxWidth(),
        color = Surface1.copy(alpha = 0.78f),
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, Border.copy(alpha = 0.72f)),
    ) {
        Column(
            Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("Библиотека пуста", style = MaterialTheme.typography.headlineMedium)
                Text(
                    "Добавь локальную папку с файлами (EPUB, TXT, CBZ, ZIP) или открой онлайн-каталоги.",
                    color = TextDim,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val stacked = maxWidth < 620.dp
                if (stacked) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        QuickStartTile(
                            glyph = Glyph.LIBRARY,
                            title = "Локальная папка",
                            subtitle = "EPUB, TXT, MD, CBZ и папки со страницами",
                            action = "Выбрать папку",
                            onClick = onPickFolder,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        QuickStartTile(
                            glyph = Glyph.SEARCH,
                            title = "Поиск по каталогам",
                            subtitle = "Remanga, MangaLib, Senkuro, MangaDex, Gutenberg",
                            action = "Найти тайтл",
                            onClick = onSearch,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        QuickStartTile(
                            glyph = Glyph.COMPASS,
                            title = "Источники",
                            subtitle = "Список подключённых площадок и проверка сети",
                            action = "Открыть источники",
                            onClick = onSources,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                } else {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        QuickStartTile(
                            glyph = Glyph.LIBRARY,
                            title = "Локальная папка",
                            subtitle = "EPUB, TXT, MD, CBZ и папки со страницами",
                            action = "Выбрать папку",
                            onClick = onPickFolder,
                            modifier = Modifier.weight(1f),
                        )
                        QuickStartTile(
                            glyph = Glyph.SEARCH,
                            title = "Поиск по каталогам",
                            subtitle = "Remanga, MangaLib, Senkuro, MangaDex, Gutenberg",
                            action = "Найти тайтл",
                            onClick = onSearch,
                            modifier = Modifier.weight(1f),
                        )
                        QuickStartTile(
                            glyph = Glyph.COMPASS,
                            title = "Источники",
                            subtitle = "Список подключённых площадок и проверка сети",
                            action = "Открыть источники",
                            onClick = onSources,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickStartTile(
    glyph: Glyph,
    title: String,
    subtitle: String,
    action: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Surface(
        modifier = modifier.clickable(onClick = onClick).hoverable(interaction),
        color = if (hovered) Surface2 else Surface0.copy(alpha = 0.6f),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, if (hovered) Accent.copy(alpha = 0.45f) else Border.copy(alpha = 0.65f)),
    ) {
        Column(
            Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    Modifier.size(28.dp).clip(RoundedCornerShape(9.dp)).background(Accent.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center,
                ) {
                    AkkordIcon(glyph, Modifier.size(14.dp), Accent)
                }
                Text(title, style = MaterialTheme.typography.titleMedium)
            }
            Text(
                subtitle,
                color = TextDim,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "$action →",
                color = Accent,
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SummaryBar(titles: Int, manga: Int, books: Int, read: Int, unread: Int) {
    Column(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Border.copy(alpha = 0.75f)))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth > 620.dp
            if (wide) {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SummaryMetric("Всего в базе", titles.toString(), "тайтлов", Modifier.weight(1f))
                    SummaryDivider()
                    SummaryMetric("Манга и комиксы", manga.toString(), "тайтлов", Modifier.weight(1f))
                    SummaryDivider()
                    SummaryMetric("Книги и ранобэ", books.toString(), "тайтлов", Modifier.weight(1f))
                    SummaryDivider()
                    SummaryMetric("Прочитано глав", read.toString(), "в очереди: $unread", Modifier.weight(1f))
                }
            } else {
                val cellWidth = (maxWidth - 28.dp) / 2
                FlowRow(
                    Modifier.fillMaxWidth().padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SummaryMetric("Всего в базе", titles.toString(), "тайтлов", Modifier.width(cellWidth))
                    SummaryMetric("Манга и комиксы", manga.toString(), "тайтлов", Modifier.width(cellWidth))
                    SummaryMetric("Книги и ранобэ", books.toString(), "тайтлов", Modifier.width(cellWidth))
                    SummaryMetric("Прочитано глав", read.toString(), "в очереди: $unread", Modifier.width(cellWidth))
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Border.copy(alpha = 0.75f)))
    }
}

@Composable
private fun SummaryDivider() {
    Box(Modifier.width(1.dp).height(34.dp).background(Border.copy(alpha = 0.65f)))
}

@Composable
private fun SummaryMetric(label: String, value: String, hint: String, modifier: Modifier = Modifier) {
    Column(modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label.uppercase(), color = TextDim, style = AkkordEyebrow)
        Row(
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                value,
                fontFamily = DisplayFont,
                fontSize = 28.sp,
                lineHeight = 28.sp,
                color = TextMain,
            )
            Text(
                hint,
                color = TextDim,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                modifier = Modifier.padding(bottom = 3.dp),
            )
        }
    }
}

@Composable
private fun SectionRowHeader(
    title: String,
    action: String?,
    onAction: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(18.dp).height(1.dp).background(Accent.copy(alpha = 0.7f)))
        Spacer(Modifier.width(10.dp))
        Text(
            title,
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.weight(1f),
        )
        if (action != null) {
            TextButton(onClick = onAction) {
                Text(action, style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.width(4.dp))
                AkkordIcon(Glyph.CHEVRON_RIGHT, Modifier.size(11.dp), Accent)
            }
        }
    }
}

@Composable
private fun RecentWorkCard(manga: Manga, progress: ReadingProgress, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Surface(
        Modifier.width(248.dp).clickable(onClick = onClick).hoverable(interaction),
        color = if (hovered) Surface2 else Surface1,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, if (hovered) Accent.copy(alpha = 0.55f) else Border),
    ) {
        Row(Modifier.padding(9.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(manga, Modifier.width(46.dp).height(64.dp), corner = 4.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    displayTitle(manga),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (progress.hasProgress) "${progress.chapterLabel} · ${progress.percentLabel}" else manga.format.label,
                    color = TextDim,
                    fontFamily = MonoFont,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                AkkordProgress(
                    value = if (progress.hasProgress) (progress.chapterPercent / 100f).coerceIn(0f, 1f) else 0f,
                    color = Accent2,
                    height = 3.dp,
                )
            }
        }
    }
}
