package dev.akkord.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
import dev.akkord.core.Manga
import dev.akkord.data.AppState
import dev.akkord.data.groupLibrary

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(vm: AppViewModel, state: AppState) {
    val musicLabel by vm.musicLabel.collectAsState()
    val musicStatus by vm.musicLibraryStatus.collectAsState()
    val aiStatus by vm.aiStatus.collectAsState()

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
    val latest = remember(titles) { titles.sortedByDescending { it.addedAt }.take(10) }
    val resume = recent.firstOrNull() ?: latest.firstOrNull()
    val otherRecent = remember(recent, resume) { recent.filterNot { it.id == resume?.id }.take(6) }
    val unread = library.works.sumOf { work ->
        work.sources.maxOfOrNull { source -> state.chapters.count { it.mangaId == source.id && !it.read } } ?: 0
    }
    val read = library.works.sumOf { work ->
        work.sources.maxOfOrNull { source -> state.chapters.count { it.mangaId == source.id && it.read } } ?: 0
    }
    val books = titles.count { it.kind == ContentKind.BOOK }
    val manga = titles.size - books

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 28.dp, vertical = 22.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    "AKKORD  /  READING SPACE",
                    color = Accent2,
                    style = MaterialTheme.typography.labelLarge.copy(letterSpacing = 1.6.sp),
                )
                Text("Твоё пространство для историй", style = MaterialTheme.typography.displaySmall)
                Text("Читай в своём темпе. Слушай атмосферу каждой главы.", color = TextDim)
            }
            Surface(
                color = Surface1,
                shape = RoundedCornerShape(13.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, Border),
            ) {
                Row(
                    Modifier.padding(horizontal = 13.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(Success))
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text("LOCAL FIRST", color = Accent2, style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.sp))
                        Text("Данные на устройстве", color = TextDim, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }

        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val showCover = resume != null && maxWidth >= 560.dp
            val compact = maxWidth < 760.dp
            val coverWidth = if (compact) 112.dp else 154.dp
            val heroHeight = if (compact) 238.dp else 252.dp
            val textEndPadding = if (showCover) coverWidth + 44.dp else 24.dp

            Box(
                Modifier.fillMaxWidth().height(heroHeight)
                    .clip(RoundedCornerShape(22.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(Surface2, Surface1, Surface0),
                        ),
                    ),
            ) {
                Box(
                    Modifier.align(Alignment.CenterEnd).padding(end = 30.dp).size(210.dp)
                        .clip(CircleShape)
                        .background(Brush.radialGradient(listOf(Accent.copy(alpha = 0.13f), Color.Transparent))),
                )
                Box(
                    Modifier.align(Alignment.BottomEnd).padding(end = 112.dp, bottom = 14.dp).size(104.dp)
                        .clip(CircleShape)
                        .background(Brush.radialGradient(listOf(Accent2.copy(alpha = 0.10f), Color.Transparent))),
                )
                Column(
                    Modifier.fillMaxSize().padding(start = 26.dp, top = 24.dp, bottom = 22.dp, end = textEndPadding),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Pill(if (resume == null) "YOUR NEXT STORY" else "PICK UP WHERE YOU LEFT OFF", color = Accent2)
                        Text(
                            if (resume == null) "Найди свою\nследующую историю" else "История ждёт\nпродолжения.",
                            style = MaterialTheme.typography.headlineLarge.copy(
                                fontSize = if (compact) 27.sp else 31.sp,
                                lineHeight = if (compact) 33.sp else 37.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            if (resume == null) "Открой каталог и добавь первую книгу или манхву в библиотеку."
                            else "${displayTitle(resume)} · ${resume.author ?: resume.format.label}",
                            color = TextDim,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        Button(onClick = { resume?.let(vm::resume) ?: vm.openGlobalSearch() }) {
                            Text(if (resume == null) "Найти историю" else "Продолжить  →")
                        }
                        OutlinedButton(onClick = { vm.openGlobalSearch() }) { Text("Каталог") }
                    }
                }
                if (showCover && resume != null) {
                    Column(
                        Modifier.align(Alignment.CenterEnd).width(coverWidth).padding(end = 25.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Cover(resume, Modifier.fillMaxWidth().aspectRatio(0.70f), corner = 12.dp)
                        Text(
                            displayTitle(resume),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
        }

        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = if (maxWidth < 760.dp) 2 else 4
            val gap = 10.dp
            val itemWidth = (maxWidth - gap * (columns - 1)) / columns
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(gap),
                verticalArrangement = Arrangement.spacedBy(gap),
            ) {
                HomeStat("В библиотеке", titles.size.toString(), "произведений", Modifier.width(itemWidth))
                HomeStat("Манга и манхва", manga.toString(), "комиксов и вебтунов", Modifier.width(itemWidth))
                HomeStat("Книги", books.toString(), "книг и новелл", Modifier.width(itemWidth))
                HomeStat("Прочитано", read.toString(), "$unread непрочитанных глав", Modifier.width(itemWidth))
            }
        }

        if (otherRecent.isNotEmpty()) {
            HomeSectionTitle("Недавно открыто", "Продолжи с того места, где остановился", "История") {
                vm.go(Screen.History)
            }
            LazyRow(
                contentPadding = PaddingValues(end = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(11.dp),
            ) {
                items(otherRecent, key = { it.id }) { item ->
                    HomeContinueCard(item) { vm.resume(item) }
                }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            HomeFeatureCard(
                modifier = Modifier.weight(1.1f).height(152.dp),
                eyebrow = "MUSIC ENGINE",
                title = musicLabel ?: "Музыка твоей истории",
                subtitle = musicStatus,
                action = "Настроить музыку  →",
                tint = Accent2,
                onClick = { vm.go(Screen.Settings) },
            )
            HomeFeatureCard(
                modifier = Modifier.weight(1f).height(152.dp),
                eyebrow = "DISCOVER",
                title = "Найди следующую историю",
                subtitle = "Манхва, манга, ранобэ и книги из подключённых каталогов.",
                action = "Открыть поиск  →",
                tint = Amber,
                onClick = { vm.openGlobalSearch() },
            )
        }

        if (latest.isNotEmpty()) {
            HomeSectionTitle("Недавно добавлено", "Новые произведения в библиотеке", "Вся библиотека") {
                vm.go(Screen.Library)
            }
            LazyRow(
                contentPadding = PaddingValues(end = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                items(latest, key = { it.id }) { item ->
                    Column(Modifier.width(126.dp).clickable { vm.openManga(item) }) {
                        Cover(item, Modifier.fillMaxWidth().aspectRatio(0.69f), corner = 11.dp)
                        Spacer(Modifier.height(8.dp))
                        Text(displayTitle(item), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                        Text(item.format.label, color = TextDim, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }

        Surface(
            Modifier.fillMaxWidth(),
            color = Surface1,
            shape = RoundedCornerShape(16.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, Border),
        ) {
            Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Состояние Akkord", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Text("LOCAL FIRST", color = Accent2, style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.sp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ServiceStatus("Reader", "${titles.size} произведений", Accent, Modifier.weight(1f))
                    ServiceStatus("Sources", if (state.settings.onlineEnabled) "Онлайн включён" else "Только локально", Accent2, Modifier.weight(1f))
                    ServiceStatus("AI", if (state.settings.aiEnabled) aiStatus else "Выключен", Amber, Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun HomeStat(title: String, value: String, hint: String, modifier: Modifier = Modifier) {
    Surface(
        modifier,
        color = Surface1,
        shape = RoundedCornerShape(14.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Border),
    ) {
        Column(Modifier.padding(horizontal = 15.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = TextDim, style = MaterialTheme.typography.labelSmall)
            Text(value, style = MaterialTheme.typography.headlineSmall)
            Text(hint, color = TextDim, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun HomeSectionTitle(title: String, subtitle: String, action: String, onAction: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.headlineSmall)
            Text(subtitle, color = TextDim, style = MaterialTheme.typography.bodySmall)
        }
        androidx.compose.material3.TextButton(onClick = onAction) { Text(action) }
    }
}

@Composable
private fun HomeContinueCard(manga: Manga, onClick: () -> Unit) {
    Surface(
        Modifier.width(248.dp).clickable(onClick = onClick),
        color = Surface1,
        shape = RoundedCornerShape(14.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Border),
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(manga, Modifier.width(56.dp).height(78.dp), corner = 8.dp)
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(displayTitle(manga), style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(manga.format.label, color = TextDim, style = MaterialTheme.typography.labelSmall)
                Text("Продолжить  →", color = Accent2, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun HomeFeatureCard(
    modifier: Modifier,
    eyebrow: String,
    title: String,
    subtitle: String,
    action: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Surface(
        modifier.clickable(onClick = onClick),
        color = Surface1,
        shape = RoundedCornerShape(15.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Border),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Text(eyebrow, color = tint, style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.1.sp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, color = TextDim, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text(action, color = Accent, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun ServiceStatus(title: String, status: String, tint: Color, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(tint))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title, style = MaterialTheme.typography.labelSmall, color = TextDim)
            Text(status, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
