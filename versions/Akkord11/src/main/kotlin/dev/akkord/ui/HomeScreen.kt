package dev.akkord.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
    val unread = library.works.sumOf { work ->
        work.sources.maxOfOrNull { source ->
            state.chapters.count { it.mangaId == source.id && !it.read }
        } ?: 0
    }
    val read = library.works.sumOf { work ->
        work.sources.maxOfOrNull { source ->
            state.chapters.count { it.mangaId == source.id && it.read }
        } ?: 0
    }
    val books = titles.count { it.kind == ContentKind.BOOK }
    val manga = titles.size - books

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("AKKORD  /  READING SPACE", color = Accent2, style = MaterialTheme.typography.labelLarge.copy(letterSpacing = 2.sp))
                Text("Твоя история начинается здесь", style = MaterialTheme.typography.displaySmall)
                Text("Книги, манхва и музыка в одном пространстве.", color = TextDim)
            }
            Surface(color = Surface1, shape = RoundedCornerShape(14.dp)) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), horizontalAlignment = Alignment.End) {
                    Text("LOCAL FIRST", color = Accent2, style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.3.sp))
                    Text("Данные на этом устройстве", color = TextDim, style = MaterialTheme.typography.labelSmall)
                }
            }
        }

        Box(
            Modifier.fillMaxWidth().height(258.dp).clip(RoundedCornerShape(28.dp))
                .background(Brush.linearGradient(listOf(AccentDim.copy(alpha = 0.58f), Surface2, Surface1.copy(alpha = 0.96f)))),
        ) {
            Box(
                Modifier.align(Alignment.CenterEnd).padding(end = 54.dp).size(225.dp).clip(CircleShape)
                    .background(Brush.radialGradient(listOf(Accent.copy(alpha = 0.30f), Accent.copy(alpha = 0.02f), Color.Transparent))),
            )
            Box(
                Modifier.align(Alignment.CenterEnd).padding(end = 98.dp).size(138.dp).clip(CircleShape)
                    .background(Brush.radialGradient(listOf(Accent2.copy(alpha = 0.22f), Color.Transparent))),
            )
            Column(
                Modifier.fillMaxSize().padding(start = 30.dp, top = 26.dp, bottom = 26.dp, end = 280.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill("YOUR STORY · YOUR ATMOSPHERE", color = Accent2)
                    Text("Читай.\nЧувствуй. Слушай.", fontSize = 36.sp, lineHeight = 41.sp, fontWeight = FontWeight.ExtraBold)
                    Text(
                        "Akkord подбирает атмосферу для каждой истории и помогает возвращаться к любимым главам.",
                        color = TextMain.copy(alpha = 0.84f),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { resume?.let(vm::resume) ?: vm.openGlobalSearch() }) {
                        Text(if (resume == null) "Найти историю" else "Продолжить чтение  →")
                    }
                    OutlinedButton(onClick = { vm.openGlobalSearch() }) { Text("Открыть каталог") }
                }
            }
            if (resume != null) {
                Column(
                    Modifier.align(Alignment.CenterEnd).width(184.dp).padding(end = 30.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Cover(resume, Modifier.fillMaxWidth().aspectRatio(0.70f), corner = 16.dp)
                    Spacer(Modifier.height(9.dp))
                    Text(resume.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                    Text("${resume.author ?: "Продолжить чтение"}", color = TextDim, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
            }
        }

        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = if (maxWidth < 840.dp) 2 else 4
            val spacing = 12.dp
            val itemWidth = (maxWidth - spacing * (columns - 1)) / columns
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing),
                verticalArrangement = Arrangement.spacedBy(spacing),
            ) {
                HomeStat("В библиотеке", titles.size.toString(), "всего произведений", Modifier.width(itemWidth))
                HomeStat("Манга и манхва", manga.toString(), "комиксы и вебтуны", Modifier.width(itemWidth))
                HomeStat("Книги", books.toString(), "книги и новеллы", Modifier.width(itemWidth))
                HomeStat("Прочитано", read.toString(), "$unread непрочитанных глав", Modifier.width(itemWidth))
            }
        }

        if (recent.isNotEmpty()) {
            HomeSectionTitle("Продолжить чтение", "Там, где ты остановился", "Вся библиотека") { vm.go(Screen.Library) }
            LazyRow(
                contentPadding = PaddingValues(end = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(recent, key = { it.id }) { item ->
                    HomeContinueCard(item) { vm.resume(item) }
                }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Surface(
                Modifier.weight(1.25f).height(164.dp).clickable { vm.go(Screen.Settings) },
                color = Surface1,
                shape = RoundedCornerShape(20.dp),
            ) {
                Column(Modifier.padding(19.dp), verticalArrangement = Arrangement.SpaceBetween) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("♫", color = Accent2, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(10.dp))
                        Text("МУЗЫКАЛЬНАЯ СЦЕНА", color = Accent2, style = MaterialTheme.typography.labelLarge.copy(letterSpacing = 1.sp))
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(musicLabel ?: "Твой саундтрек ждёт", style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(musicStatus, color = TextDim, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Text("Настроить музыку  →", color = Accent, style = MaterialTheme.typography.labelLarge)
                }
            }
            Surface(
                Modifier.weight(1f).height(164.dp).clickable { vm.openGlobalSearch() },
                color = Surface1,
                shape = RoundedCornerShape(20.dp),
            ) {
                Column(Modifier.padding(19.dp), verticalArrangement = Arrangement.SpaceBetween) {
                    Text("DISCOVER", color = Amber, style = MaterialTheme.typography.labelLarge.copy(letterSpacing = 1.4.sp))
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Найди следующую историю", style = MaterialTheme.typography.titleLarge)
                        Text("Манхва, манга, ранобэ и книги из подключённых каталогов.", color = TextDim, style = MaterialTheme.typography.bodySmall)
                    }
                    Text("Перейти к поиску  →", color = Accent, style = MaterialTheme.typography.labelLarge)
                }
            }
        }

        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = if (maxWidth < 840.dp) 2 else 4
            val spacing = 10.dp
            val itemWidth = (maxWidth - spacing * (columns - 1)) / columns
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing),
                verticalArrangement = Arrangement.spacedBy(spacing),
            ) {
                ServiceStatusCard(
                    "READER",
                    resume?.let { "Продолжить: ${it.title}" } ?: "Библиотека готова к чтению",
                    Modifier.width(itemWidth),
                )
                ServiceStatusCard(
                    "SOURCES",
                    if (state.settings.onlineEnabled) "Локальные и онлайн-каталоги" else "Работает локальная библиотека",
                    Modifier.width(itemWidth),
                )
                ServiceStatusCard(
                    "MUSIC",
                    when {
                        !state.settings.musicEnabled -> "Музыка выключена"
                        !musicLabel.isNullOrBlank() -> musicLabel.orEmpty()
                        else -> musicStatus
                    },
                    Modifier.width(itemWidth),
                )
                ServiceStatusCard(
                    "AI",
                    if (state.settings.aiEnabled) aiStatus else "ИИ выключен · чтение работает автономно",
                    Modifier.width(itemWidth),
                )
            }
        }

        if (latest.isNotEmpty()) {
            HomeSectionTitle("Недавно добавлено", "Твои последние произведения", "К библиотеке") { vm.go(Screen.Library) }
            LazyRow(
                contentPadding = PaddingValues(end = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                items(latest, key = { it.id }) { item ->
                    Column(Modifier.width(132.dp).clickable { vm.openManga(item) }) {
                        Cover(item, Modifier.fillMaxWidth().aspectRatio(0.68f), corner = 13.dp)
                        Spacer(Modifier.height(8.dp))
                        Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                        Text(item.format.label, color = TextDim, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeStat(title: String, value: String, hint: String, modifier: Modifier = Modifier) {
    Surface(modifier, color = Surface1, shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 13.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = TextDim, style = MaterialTheme.typography.labelSmall)
            Text(value, fontSize = 25.sp, fontWeight = FontWeight.Bold)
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
        Modifier.width(270.dp).clickable(onClick = onClick),
        color = Surface1,
        shape = RoundedCornerShape(17.dp),
    ) {
        Row(Modifier.padding(11.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(manga, Modifier.width(62.dp).height(86.dp), corner = 9.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(displayTitle(manga), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(manga.format.label, color = TextDim, style = MaterialTheme.typography.labelSmall)
                Text("Продолжить  →", color = Accent2, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun ServiceStatusCard(title: String, status: String, modifier: Modifier = Modifier) {
    Surface(modifier, color = Surface1, shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, color = TextDim, style = MaterialTheme.typography.labelSmall)
            Text(status, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
