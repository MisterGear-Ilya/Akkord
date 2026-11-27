package dev.akkord.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

@Composable
fun App(vm: AppViewModel) {
    val state by vm.repo.state.collectAsState()
    val screen by vm.screen.collectAsState()
    val detail by vm.detail.collectAsState()
    val message by vm.message.collectAsState()

    AkkordTheme {
        Box(
            Modifier.fillMaxSize().background(
                Brush.linearGradient(listOf(Color(0xFF080C16), Color(0xFF101729), Color(0xFF17132A))),
            ),
        ) {
            Row(Modifier.fillMaxSize().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                NavigationSidebar(vm, screen)
                Surface(
                    modifier = Modifier.fillMaxSize().weight(1f),
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.background.copy(alpha = 0.88f),
                ) {
                    Box(Modifier.fillMaxSize()) {
                        when (val current = screen) {
                            Screen.Home -> HomeScreen(vm, state)
                            Screen.Library -> LibraryScreen(vm, state)
                            Screen.Browse -> BrowseScreen(vm, state)
                            Screen.History -> HistoryScreen(vm, state)
                            Screen.Bookmarks -> BookmarksScreen(vm, state)
                            Screen.NewChapters -> NewChaptersScreen(vm, state)
                            Screen.Settings -> SettingsScreen(vm, state)
                            Screen.Reader -> ReaderScreen(vm)
                            is Screen.MangaDetail -> if (detail != null) MangaDetailScreen(vm, detail!!, state) else LibraryScreen(vm, state)
                            is Screen.SourceCatalog -> CatalogScreen(vm, current.sourceId, state)
                            Screen.GlobalSearch -> GlobalSearchScreen(vm, state)
                        }
                    }
                }
            }

            if (!message.isNullOrBlank()) {
                LaunchedEffect(message) {
                    delay(4200)
                    vm.clearMessage()
                }
                Surface(
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 26.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = Surface3,
                    contentColor = TextMain,
                    shadowElevation = 12.dp,
                ) {
                    Text(message!!, modifier = Modifier.padding(horizontal = 20.dp, vertical = 13.dp))
                }
            }
        }
    }
}

@Composable
private fun NavigationSidebar(vm: AppViewModel, screen: Screen) {
    Column(
        Modifier.width(218.dp).fillMaxHeight()
            .clip(RoundedCornerShape(22.dp))
            .background(Brush.verticalGradient(listOf(Color(0xFF171D31), Color(0xFF111827), Color(0xFF171326))))
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(15.dp))
                    .background(Brush.linearGradient(listOf(Accent, Accent2))),
                contentAlignment = Alignment.Center,
            ) {
                Text("A", fontSize = 26.sp, color = Color(0xFF101321), fontWeight = FontWeight.Black)
            }
            Column {
                Text("AKKORD", fontWeight = FontWeight.ExtraBold, letterSpacing = 1.5.sp, fontSize = 15.sp)
                Text("READ · FEEL · LISTEN", color = TextDim, fontSize = 9.sp, letterSpacing = 1.sp)
            }
        }
        Spacer(Modifier.height(28.dp))
        Text("ПРОСТРАНСТВО", color = TextDim, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp, modifier = Modifier.padding(start = 12.dp, bottom = 8.dp))
        SidebarItem("⌂", "Главная", screen is Screen.Home) { vm.go(Screen.Home) }
        SidebarItem("Б", "Моя библиотека", screen is Screen.Library || screen is Screen.Reader || screen is Screen.MangaDetail) { vm.go(Screen.Library) }
        SidebarItem("И", "Источники", screen is Screen.Browse || screen is Screen.SourceCatalog) { vm.go(Screen.Browse) }
        SidebarItem("П", "Глобальный поиск", screen is Screen.GlobalSearch) { vm.openGlobalSearch() }
        SidebarItem("Ч", "История чтения", screen is Screen.History) { vm.go(Screen.History) }
        SidebarItem("★", "Закладки", screen is Screen.Bookmarks) { vm.go(Screen.Bookmarks) }
        SidebarItem(
            glyph = "Н",
            label = "Новинки",
            selected = screen is Screen.NewChapters,
            badge = vm.newChaptersCount(),
            onClick = { vm.openNewChapters() },
        )
        Spacer(Modifier.weight(1f))
        Surface(color = Color.White.copy(alpha = 0.055f), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Text("LOCAL FIRST", color = Accent2, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                Spacer(Modifier.height(4.dp))
                Text("Книги, главы и настройки хранятся на этом устройстве.", color = TextDim, fontSize = 11.sp, lineHeight = 16.sp)
            }
        }
        Spacer(Modifier.height(10.dp))
        SidebarItem("Н", "Настройки", screen is Screen.Settings) { vm.go(Screen.Settings) }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun SidebarItem(
    glyph: String,
    label: String,
    selected: Boolean,
    badge: Int = 0,
    onClick: () -> Unit,
) {
    val background = if (selected) Accent.copy(alpha = 0.16f) else Color.Transparent
    val foreground = if (selected) Accent else TextDim
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(12.dp))
            .background(background).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        Box(
            Modifier.size(26.dp).clip(RoundedCornerShape(8.dp))
                .background(if (selected) Accent.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.05f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(glyph, color = foreground, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        Text(label, color = if (selected) TextMain else TextDim, fontSize = 13.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
        if (badge > 0) {
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.clip(RoundedCornerShape(50)).background(Accent).padding(horizontal = 7.dp, vertical = 1.dp),
            ) {
                Text("$badge", color = Color(0xFF101321), fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
        } else if (selected) {
            Spacer(Modifier.weight(1f))
            Box(Modifier.size(5.dp).clip(RoundedCornerShape(50)).background(Accent))
        }
    }
}
