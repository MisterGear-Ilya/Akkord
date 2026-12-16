package dev.akkord.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.akkord.data.AppState
import dev.akkord.data.Media
import dev.akkord.data.StorageDiagnostics
import dev.akkord.data.StorageUsage
import dev.akkord.data.sources.Sources
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import dev.akkord.core.ReadingMode
import dev.akkord.auth.Privilege
import dev.akkord.audio.ScoreProvider
import dev.akkord.audio.MusicTrack
import dev.akkord.data.AiBackend

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(vm: AppViewModel, state: AppState) {
    val settings = state.settings
    val aiStatus by vm.aiStatus.collectAsState()
    val suwayomiStatus by vm.suwayomiStatus.collectAsState()
    val suwayomiExtensions by vm.suwayomiExtensions.collectAsState()
    val comXStatus by vm.comXStatus.collectAsState()
    val remangaStatus by vm.remangaStatus.collectAsState()
    val musicTracks by vm.musicTracks.collectAsState()
    val musicLibraryStatus by vm.musicLibraryStatus.collectAsState()
    val audioPlayback by vm.audioPlaybackState.collectAsState()
    val scoreServerStatus by vm.scoreServerStatus.collectAsState()
    val opencodeStatus by vm.opencodeStatus.collectAsState()
    val opencodeCliStatus by vm.opencodeCliStatus.collectAsState()
    val mobileServerStatus by vm.mobileServerStatus.collectAsState()
    var selectedGroup by remember { mutableStateOf("Обзор") }
    var genreTrack by remember { mutableStateOf<MusicTrack?>(null) }
    var storageUsage by remember { mutableStateOf<StorageUsage?>(null) }
    var storageRefresh by remember { mutableStateOf(0) }
    val settingsScroll = rememberScrollState()
    val groups = listOf("Обзор", "Внешний вид", "Чтение", "Музыка", "ИИ", "Библиотека", "Источники", "Данные")
    fun show(group: String) = selectedGroup == "Обзор" || selectedGroup == group

    LaunchedEffect(selectedGroup, storageRefresh) {
        if (selectedGroup == "Обзор" || selectedGroup == "Данные") {
            storageUsage = withContext(Dispatchers.IO) { StorageDiagnostics.compute() }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val mobile = maxWidth < 660.dp
        val compactTiles = maxWidth < 900.dp
        Row(Modifier.fillMaxSize()) {
            if (!mobile) {
                SettingsRail(groups, selectedGroup) { selectedGroup = it }
            }
            Column(
                Modifier.weight(1f).fillMaxSize().verticalScroll(settingsScroll)
                    .padding(start = if (mobile) 18.dp else 24.dp, end = if (mobile) 18.dp else 28.dp, top = 20.dp, bottom = 40.dp),
            ) {
                if (mobile) {
                    FlowRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        groups.forEach { group ->
                            AkkordChip(
                                text = group,
                                selected = selectedGroup == group,
                                onClick = { selectedGroup = group },
                            )
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                }
                Text("Параметры", style = MaterialTheme.typography.displaySmall)
            Text(
                "Конфигурация интерфейса, локальной библиотеки, источников и звука",
                color = TextDim,
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(16.dp))
            FlowRow(
                Modifier.fillMaxWidth(),
                maxItemsInEachRow = if (compactTiles) 2 else 4,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SettingsStatusTile("Ollama", aiStatus, Accent2, Modifier.weight(1f))
                SettingsStatusTile("Suwayomi", suwayomiStatus, Accent, Modifier.weight(1f))
                SettingsStatusTile("Remanga", remangaStatus, Amber, Modifier.weight(1f))
                SettingsStatusTile("Com-X", comXStatus, Success, Modifier.weight(1f))
            }
            Spacer(Modifier.height(14.dp))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Диагностика подключений", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Проверка идёт в фоне и не блокирует окно",
                        color = TextDim,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                OutlinedButton(onClick = { vm.checkAllServices() }) { Text("Проверить всё") }
            }
            Spacer(Modifier.height(18.dp))

        Section("Оформление", "Настрой внешний вид Akkord. Изменения сохраняются локально и применяются сразу.", visible = show("Внешний вид")) {
            Text("Визуальный пресет", style = MaterialTheme.typography.titleSmall)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                    "MIDNIGHT" to "Midnight",
                    "ATELIER" to "Atelier",
                    "SAKURA" to "Sakura",
                    "SHONEN" to "Shonen",
                    "SEINEN" to "Seinen",
                    "AMOLED" to "AMOLED",
                    "GRAPHITE" to "Graphite",
                ).forEach { (value, label) ->
                    AkkordChip(
                        text = label,
                        selected = settings.appearancePreset == value,
                        onClick = { vm.setSettings(settings.copy(appearancePreset = value)) },
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text("Акцентный цвет", style = MaterialTheme.typography.titleSmall)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                    "LAVENDER" to "Lavender",
                    "BRASS" to "Brass",
                    "SAKURA" to "Sakura",
                    "CYAN" to "Cyan",
                    "MINT" to "Mint",
                    "ROSE" to "Rose",
                    "SKY" to "Sky",
                ).forEach { (value, label) ->
                    AkkordChip(
                        text = label,
                        selected = settings.accentPreset == value,
                        onClick = { vm.setSettings(settings.copy(accentPreset = value)) },
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Surface(color = Surface2, shape = RoundedCornerShape(6.dp), modifier = Modifier.fillMaxWidth()) {
                Row(
                    Modifier.padding(horizontal = 13.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Pill("AKKORD", color = Accent)
                    Text("Так выглядит выбранный акцент", color = TextDim, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.weight(1f))
                    Text("●", color = Accent, style = MaterialTheme.typography.titleLarge)
                    Text("●", color = Accent2, style = MaterialTheme.typography.titleLarge)
                }
            }
            Spacer(Modifier.height(6.dp))
            OutlinedButton(
                onClick = {
                    vm.setSettings(
                        settings.copy(
                            appearancePreset = "MIDNIGHT",
                            accentPreset = "LAVENDER",
                            compactSidebar = false,
                            libraryColumns = 0,
                            libraryContinueVisible = true,
                            showMiniPlayer = true,
                            reduceMotion = false,
                        ),
                    )
                },
            ) {
                Text("Сбросить оформление")
            }
            Spacer(Modifier.height(10.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = Accent.copy(alpha = 0.07f),
                shape = RoundedCornerShape(6.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, Accent.copy(alpha = 0.28f)),
            ) {
                Row(
                    Modifier.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        Modifier.size(38.dp).clip(RoundedCornerShape(10.dp))
                            .background(Brush.linearGradient(listOf(Accent, Accent2))),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("A", color = Ink, fontWeight = FontWeight.Bold)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text("Аниме-стиль", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Сакура, сёнэн и сэйнэн: палитры, свет и музыкальные акценты.",
                            color = TextDim,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                    Button(
                        onClick = {
                            vm.setSettings(
                                settings.copy(
                                    appearancePreset = "SAKURA",
                                    accentPreset = "SAKURA",
                                ),
                            )
                        },
                        shape = RoundedCornerShape(6.dp),
                    ) { Text("Включить") }
                }
            }
            SwitchRow(
                title = "Компактная боковая панель",
                subtitle = "Оставить только значки навигации",
                checked = settings.compactSidebar,
                onChange = { vm.setSettings(settings.copy(compactSidebar = it)) },
            )
            Spacer(Modifier.height(8.dp))
            Text("Обложек в строке", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(5.dp))
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                listOf(0 to "Авто", 2 to "2", 3 to "3", 4 to "4", 5 to "5", 6 to "6", 7 to "7", 8 to "8", 9 to "9", 10 to "10").forEach { (value, label) ->
                    AkkordChip(
                        text = label,
                        selected = settings.libraryColumns == value,
                        onClick = { vm.setSettings(settings.copy(libraryColumns = value)) },
                    )
                }
            }
            Text(
                "Авто подстраивается под ширину окна. На телефоне лучше 2.",
                color = TextDim,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(top = 4.dp),
            )
            SwitchRow(
                title = "Блок «Продолжить» в библиотеке",
                subtitle = "Показывать карусель последних произведений сверху",
                checked = settings.libraryContinueVisible,
                onChange = { vm.setSettings(settings.copy(libraryContinueVisible = it)) },
            )
            SwitchRow(
                title = "Мини-плеер внизу окна",
                subtitle = "Показывать текущую композицию на остальных экранах",
                checked = settings.showMiniPlayer,
                onChange = { vm.setSettings(settings.copy(showMiniPlayer = it)) },
            )
            SwitchRow(
                title = "Уменьшить анимации",
                subtitle = "Отключить декоративные переходы и анимированную прокрутку",
                checked = settings.reduceMotion,
                onChange = { vm.setSettings(settings.copy(reduceMotion = it)) },
            )
            Spacer(Modifier.height(10.dp))
            Surface(
                color = Surface1,
                shape = RoundedCornerShape(6.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, Border.copy(alpha = 0.65f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AkkordIcon(Glyph.SPARK, Modifier.size(14.dp), Accent)
                        Text("Горячие клавиши", style = MaterialTheme.typography.titleSmall)
                    }
                    listOf(
                        "Ctrl K" to "командная палитра",
                        "Ctrl B" to "свернуть / развернуть меню",
                        "F11" to "полноэкранный режим",
                        "Esc" to "закрыть окно или палитру",
                    ).forEach { (keys, meaning) ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            KeyCap(keys)
                            Spacer(Modifier.width(9.dp))
                            Text(meaning, color = TextDim, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }

        Section("Музыка", "Атмосфера меняется вместе со сценами главы", visible = show("Музыка")) {
            SwitchRow(
                title = "Музыка при чтении",
                subtitle = "Локальный трек по сцене или встроенная синтезированная мелодия",
                checked = settings.musicEnabled,
                onChange = { vm.setMusicEnabled(it) },
            )
            SliderRow(
                title = "Громкость",
                value = settings.volume,
                range = 0f..1f,
                format = { "${(it * 100).toInt()}%" },
                onChange = { vm.setVolume(it) },
            )
            SliderRow(
                title = "Переход между треками",
                value = settings.musicCrossfadeMs.toFloat(),
                range = 0f..5_000f,
                format = { if (it < 100f) "Выкл." else "${(it / 1000f * 10).toInt() / 10f}с" },
                onChange = { vm.setMusicCrossfadeMs(it.toInt()) },
            )
            Text(
                "Партитура каждой главы редактируется в читалке кнопкой «Партитура». " +
                    "Фрагмент можно разрезать, сменить настроение или подставить свой файл.",
                color = TextDim,
                style = MaterialTheme.typography.labelSmall,
            )
            OutlinedButton(onClick = { vm.generateMusicForCurrentScene() }) {
                Text("Создать музыку для текущей сцены · MusicGen")
            }
            Text(
                "Требуется запущенный локальный MusicGen bridge на http://127.0.0.1:7861. " +
                    "Генерация выполняется на этом компьютере; созданный WAV назначается текущему фрагменту.",
                color = TextDim,
                style = MaterialTheme.typography.labelSmall,
            )
            OutlinedButton(onClick = { vm.openSpotifySearch() }) {
                Text("Найти музыку в Spotify ↗")
            }
            Text(
                "Spotify открывает поиск по настроению текущего фрагмента. Воспроизведение " +
                    "остаётся в Spotify; Akkord не скачивает и не встраивает защищённые записи.",
                color = TextDim,
                style = MaterialTheme.typography.labelSmall,
            )
        }

        Section("Локальная музыка", "Личная папка · MP3/WAV/OGG/AIFF/AU", visible = show("Музыка")) {
            SwitchRow(
                title = "Использовать локальные треки",
                subtitle = "Учитываются ID3-теги, жанр, BPM, название папки и файла",
                checked = settings.useLocalMusic,
                onChange = { vm.setUseLocalMusic(it) },
            )
            Text(
                settings.musicLibraryRoot.ifBlank { "Папка с музыкой не выбрана" },
                color = TextDim,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.pickMusicLibraryFolder() }) { Text("Выбрать папку") }
                OutlinedButton(onClick = { vm.rescanMusicLibrary() }) { Text("Пересканировать") }
                TextButton(onClick = { vm.clearMusicLibrary() }) { Text("Очистить") }
            }
            Text(musicLibraryStatus, color = Accent2, style = MaterialTheme.typography.labelMedium)
            val audioStatusText = when {
                audioPlayback.error != null -> audioPlayback.error.orEmpty()
                audioPlayback.currentTitle != null -> listOfNotNull(
                    audioPlayback.currentTitle,
                    audioPlayback.source,
                    audioPlayback.detail,
                ).joinToString(" · ")
                else -> "Аудиовыход ещё не запускался"
            }
            Text(
                "Аудио: $audioStatusText",
                color = if (audioPlayback.error != null) Danger else TextDim,
                style = MaterialTheme.typography.labelSmall,
            )
            if (musicTracks.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "Найдено треков: ${musicTracks.size}. Нажми «♪», чтобы проверить звук.",
                    style = MaterialTheme.typography.titleSmall,
                )
                musicTracks.take(12).forEach { track ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                track.title,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                listOfNotNull(
                                    track.artist,
                                    track.album,
                                    track.genre?.let { genre ->
                                        when {
                                            track.genreSource == "ID3" -> "$genre · ID3"
                                            track.genreSource.startsWith("ИИ") -> "$genre" +
                                                (track.genreSubgenre.takeIf { it.isNotBlank() }?.let { " / $it" } ?: "") +
                                                " · ИИ ${(track.genreConfidence * 100).toInt()}%" +
                                                (track.id3Genre?.takeIf { it != genre }?.let { " · тег: $it" } ?: "")
                                            else -> genre
                                        }
                                    },
                                    track.mood?.title ?: "настроение не задано",
                                    track.bpm?.let { "$it BPM" },
                                    track.durationMs?.let { "${it / 60_000}:${((it % 60_000) / 1_000).toString().padStart(2, '0')}" },
                                ).joinToString(" · "),
                                color = TextDim,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TextButton(onClick = { vm.previewTrack(track) }) { Text("♪") }
                        TextButton(onClick = { genreTrack = track }) { Text("Жанр") }
                    }
                }
                if (musicTracks.size > 12) {
                    Text(
                        "Показаны первые 12 треков. Остальные тоже участвуют в подборе.",
                        color = TextDim,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                genreTrack?.let { track ->
                    MusicGenreDialog(
                        track = track,
                        onSave = { genre, subgenre ->
                            vm.setTrackGenre(track, genre, subgenre)
                            genreTrack = null
                        },
                        onDismiss = { genreTrack = null },
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "Сохрани скачанную музыку в выбранную папку — Akkord заметит новый файл автоматически. " +
                    "При включённой Ollama анализируются все новые или изменённые треки, даже если у них уже есть ID3-жанр. " +
                    "Локально извлекаются спектр, частотные полосы и ритмические признаки из первых 45 секунд, " +
                    "а Ollama выбирает жанр и поджанр. Сам аудиофайл не отправляется в сеть и не изменяется: " +
                    "результат хранится в базе Akkord. Если ИИ недоступен, остаётся исходный ID3-жанр. " +
                    "Подбор музыки учитывает жанр, настроение главы, BPM и недавние повторы.",
                color = TextDim,
                style = MaterialTheme.typography.labelSmall,
            )
        }

        Section("Композитор партитуры", "Akkord отвечает мгновенно; Ollama — точнее, но дольше", visible = show("ИИ")) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                ScoreProvider.entries.forEach { provider ->
                    FilterChip(
                        selected = settings.scoreProvider == provider,
                        onClick = { vm.setSettings(settings.copy(scoreProvider = provider)) },
                        label = { Text(provider.label) },
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Surface(
                color = if (settings.scoreProvider == ScoreProvider.PRESENTER) {
                    Accent.copy(alpha = 0.10f)
                } else {
                    Surface2
                },
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(
                    1.dp,
                    if (settings.scoreProvider == ScoreProvider.PRESENTER) Accent.copy(alpha = 0.35f) else Border,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(settings.scoreProvider.label, style = MaterialTheme.typography.titleSmall)
                    Text(settings.scoreProvider.description, color = TextDim, style = MaterialTheme.typography.labelSmall)
                    if (settings.scoreProvider == ScoreProvider.PRESENTER) {
                        Text(
                            "Akkord: открой главу и нажми «Akkord» в панели читалки. " +
                                "Партитура появится сразу, без ожидания Ollama.",
                            color = Accent,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
        }

        Section("Аккаунт и серверные партитуры", "Вход открывает серверный ИИ; локальный анализ работает всегда", visible = show("ИИ")) {
            val account = state.account
            val canRemote = account?.has(Privilege.REMOTE_SCORE) == true
            Surface(
                color = Surface2,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, if (account?.signedIn == true) Accent.copy(alpha = 0.30f) else Border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    Modifier.padding(13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        Modifier.size(38.dp).clip(CircleShape).background(if (account?.signedIn == true) Accent else Surface1),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            account?.initials ?: "A",
                            color = if (account?.signedIn == true) Ink else TextDim,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            if (account?.signedIn == true) account.title else "Гость",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            if (account?.signedIn == true) {
                                "${account.email} · ${account.activeTier.label}"
                            } else {
                                "Локальная библиотека и Ollama доступны без входа"
                            },
                            color = TextDim,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                        )
                    }
                    Button(onClick = { vm.openAccountDialog() }) {
                        Text(if (account?.signedIn == true) "Управлять" else "Войти")
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            var scoreUrl by remember(settings.scoreServerUrl) { mutableStateOf(settings.scoreServerUrl) }
            if (canRemote) {
                SwitchRow(
                    title = "Серверные партитуры",
                    subtitle = "Сервер присылает структуру, Akkord сам синтезирует и играет. По умолчанию выключено",
                    checked = settings.scoreServerEnabled,
                    onChange = { vm.setSettings(settings.copy(scoreServerEnabled = it)) },
                )
                OutlinedTextField(
                    value = scoreUrl,
                    onValueChange = { scoreUrl = it },
                    label = { Text("Адрес сервера партитур") },
                    placeholder = { Text("http://127.0.0.1:8787") },
                    singleLine = true,
                    enabled = settings.scoreServerEnabled,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "Сервер получает текст главы (или количество страниц манги) и возвращает фрагменты, " +
                        "настроения и громкость. Изображения и музыка остаются у тебя. " +
                        "Если сервер недоступен, Akkord автоматически переходит на локальный анализ.",
                    color = TextDim,
                    style = MaterialTheme.typography.labelSmall,
                )
            } else {
                Text(
                    "Серверные партитуры доступны на тарифах Plus и Pro. Сейчас: " +
                        (account?.activeTier?.label ?: "Гость") + ". Локальный ИИ и правила работают без аккаунта.",
                    color = TextDim,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            Spacer(Modifier.height(8.dp))
            var accountUrl by remember(settings.accountServerUrl) { mutableStateOf(settings.accountServerUrl) }
            OutlinedTextField(
                value = accountUrl,
                onValueChange = { accountUrl = it },
                label = { Text("Сервер аккаунтов (необязательно)") },
                placeholder = { Text("Пусто — локальный демо-вход") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = {
                    vm.setSettings(
                        settings.copy(
                            scoreServerUrl = scoreUrl.trim(),
                            accountServerUrl = accountUrl.trim(),
                        ),
                    )
                    vm.notify("Серверные адреса сохранены")
                }) { Text("Сохранить адреса") }
                if (canRemote) {
                    OutlinedButton(
                        onClick = { vm.checkScoreServer() },
                        enabled = scoreUrl.isNotBlank(),
                    ) { Text("Проверить сервер") }
                }
                Text(
                    "Демо: plus@akkord.local / plus",
                    color = TextDim,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            scoreServerStatus?.takeIf { it.isNotBlank() }?.let {
                Spacer(Modifier.height(6.dp))
                Text(it, color = TextDim, style = MaterialTheme.typography.labelSmall)
            }
        }

        Section("AI-бэкенд", "Ollama локально или OpenCode через OpenAI-совместимый endpoint", visible = show("ИИ")) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                AiBackend.entries.forEach { backend ->
                    FilterChip(
                        selected = settings.aiBackend == backend,
                        onClick = { vm.setSettings(settings.copy(aiBackend = backend)) },
                        label = { Text(backend.label) },
                    )
                }
            }
            Text(settings.aiBackend.description, color = TextDim, style = MaterialTheme.typography.labelSmall)
            if (settings.aiBackend == AiBackend.OPENCODE_CLI) {
                Spacer(Modifier.height(8.dp))
                var cliPath by remember(settings.opencodeCliPath) { mutableStateOf(settings.opencodeCliPath) }
                OutlinedTextField(
                    value = cliPath,
                    onValueChange = { cliPath = it },
                    label = { Text("Путь к opencode-cli.exe") },
                    placeholder = { Text("Пусто — найти автоматически") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = {
                        vm.setSettings(settings.copy(opencodeCliPath = cliPath.trim()))
                        vm.checkOpenCodeCli()
                    }) { Text("Найти и проверить") }
                    OutlinedButton(onClick = { vm.checkOpenCodeCli() }) { Text("Проверить CLI") }
                    Text(
                        opencodeCliStatus ?: "OpenCode CLI ищется автоматически",
                        color = TextDim,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.weight(1f),
                    )
                }
                Text(
                    "Akkord запускает установленный OpenCode без API-ключа. " +
                        "Если CLI не найден, помощник автоматически вернётся к Ollama.",
                    color = TextDim,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            if (settings.aiBackend == AiBackend.OPENCODE) {
                Spacer(Modifier.height(8.dp))
                var endpoint by remember(settings.opencodeEndpoint) { mutableStateOf(settings.opencodeEndpoint) }
                var model by remember(settings.opencodeModel) { mutableStateOf(settings.opencodeModel) }
                var key by remember(settings.opencodeApiKey) { mutableStateOf(settings.opencodeApiKey) }
                OutlinedTextField(
                    value = endpoint,
                    onValueChange = { endpoint = it },
                    label = { Text("OpenCode endpoint") },
                    placeholder = { Text("http://127.0.0.1:4096/v1") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = model,
                    onValueChange = { model = it },
                    label = { Text("Модель OpenCode") },
                    placeholder = { Text("например, opencode/default") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it },
                    label = { Text("API key (необязательно)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = {
                        vm.setSettings(
                            settings.copy(
                                opencodeEndpoint = endpoint.trim(),
                                opencodeModel = model.trim(),
                                opencodeApiKey = key.trim(),
                            ),
                        )
                        vm.checkOpenCode()
                    }) { Text("Сохранить и проверить") }
                    OutlinedButton(onClick = { vm.checkOpenCode() }) { Text("Проверить OpenCode") }
                    Text(
                        opencodeStatus ?: "OpenCode используется помощником, OCR и партитурой",
                        color = TextDim,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.weight(1f),
                    )
                }
                Text(
                    "Endpoint должен поддерживать POST /v1/chat/completions. " +
                        "Тогда OpenCode отвечает как ИИ: вопросы по книге, OCR страниц манги и текстовая партитура.",
                    color = TextDim,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }

        Section("Телефон", "Встроенный сервер для APK Akkord Mobile", visible = show("Данные")) {
            SwitchRow(
                title = "Сервер для телефона",
                subtitle = "Работает без Python и без API. Нужен только Wi-Fi",
                checked = settings.mobileServerEnabled,
                onChange = { vm.setSettings(settings.copy(mobileServerEnabled = it)) },
            )
            Surface(
                color = Surface2,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, Border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("Адрес для телефона", color = TextDim, style = MaterialTheme.typography.labelSmall)
                    Text(
                        mobileServerStatus,
                        color = if (mobileServerStatus.startsWith("http")) Accent else Amber,
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        "Установи APK, подключи телефон к той же Wi-Fi сети и открой этот адрес. " +
                            "Поиск и главы загружаются с компьютера на лету — скачивать главы заранее не нужно.",
                        color = TextDim,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { vm.restartMobileServer() }) { Text("Перезапустить сервер") }
                Text(
                    "APK: phone/AkkordMobile-5.2.apk",
                    color = TextDim,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }

        Section("Анализ настроения", "Локальная Ollama-модель или объяснимый алгоритм правил — без облачной отправки", visible = show("ИИ")) {
            SwitchRow(
                title = "Использовать нейросеть Ollama",
                subtitle = "Книги — по тексту, манга — по изображениям страниц. При сбое включается алгоритм правил",
                checked = settings.aiEnabled,
                onChange = { vm.setSettings(settings.copy(aiEnabled = it)) },
            )
            var endpoint by remember(settings.aiEndpoint) { mutableStateOf(settings.aiEndpoint) }
            var model by remember(settings.aiModel) { mutableStateOf(settings.aiModel) }
            val installed by vm.aiModels.collectAsState()
            OutlinedTextField(
                value = endpoint,
                onValueChange = { endpoint = it },
                label = { Text("Адрес Ollama") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = model,
                onValueChange = { model = it },
                label = { Text("Название модели") },
                placeholder = { Text("Авто — первая подходящая") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (installed.isNotEmpty()) {
                Text(
                    "Установлены на этом компьютере:",
                    color = TextDim,
                    style = MaterialTheme.typography.labelSmall,
                )
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    installed.forEach { name ->
                        FilterChip(
                            selected = model.equals(name, ignoreCase = true),
                            onClick = {
                                model = name
                                vm.setSettings(settings.copy(aiModel = name))
                                vm.checkAi()
                            },
                            label = { Text(name) },
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = {
                    vm.setSettings(settings.copy(aiEndpoint = endpoint.trim(), aiModel = model.trim()))
                    vm.checkAi()
                }) { Text("Сохранить и проверить") }
                Text(
                    aiStatus,
                    color = TextDim,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(6.dp))
            OutlinedButton(
                onClick = {
                    vm.setSettings(settings.copy(aiEndpoint = endpoint.trim()))
                    vm.installVisionModel()
                },
                enabled = settings.aiEnabled,
            ) {
                Text("Установить модель для анализа страниц")
            }
            Text(
                "Загрузит qwen2.5vl:3b в локальную Ollama. Это отдельная vision-модель; обычная qwen2.5:3b не умеет анализировать изображения. Само скачивание запускается только после нажатия.",
                color = TextDim,
                style = MaterialTheme.typography.labelSmall,
            )
            Surface(color = Surface2, shape = RoundedCornerShape(6.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text("Как отличить нейросеть от обычного алгоритма", style = MaterialTheme.typography.titleSmall)
                    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        Pill("OLLAMA", color = Accent)
                        Text("Это настоящая локальная нейросеть. В партитуре будет указано точное имя модели, например qwen3.5:4b.", color = TextDim, style = MaterialTheme.typography.bodySmall)
                    }
                    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        Pill("RULES", color = Amber)
                        Text("Это не ИИ: набор правил, словарей и признаков текста. Akkord использует его, когда нейросеть выключена или недоступна.", color = TextDim, style = MaterialTheme.typography.bodySmall)
                    }
                    Text("Помощник читателя устроен отдельно: базовая сводка и поиск персонажей работают по локальным правилам; Story Intelligence и ответы на вопросы использует Ollama, если она включена и доступна.", color = TextDim, style = MaterialTheme.typography.labelSmall)
                    Text("После анализа партитуры открой «Партитуру главы»: там будет показано, какой метод действительно сработал.", color = TextMain, style = MaterialTheme.typography.labelSmall)
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Пустое поле — Akkord сам выберет установленную модель. Для текста книг подойдёт " +
                    "обычная модель, например qwen2.5:3b. Для страниц манги нужна мультимодальная модель: " +
                    "qwen3.5:4b или qwen2.5vl:3b (также llava/minicpm-v). Обычная qwen2.5:3b изображения не анализирует. " +
                    "После установки нажми «Сохранить и " +
                    "проверить» — модели появятся здесь для быстрого выбора.",
                color = TextDim,
                style = MaterialTheme.typography.labelSmall,
            )
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "Сохранённых Story Intelligence: ${state.storyAnalyses.size}",
                    color = TextDim,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { vm.repo.clearStoryAnalyses() }, enabled = state.storyAnalyses.isNotEmpty()) {
                    Text("Очистить AI-память")
                }
            }
        }

        Section("Библиотека и новинки", "Единая карточка произведения и слежение за главами", visible = show("Библиотека")) {
            SwitchRow(
                title = "Единая библиотека",
                subtitle = "Один тайтл с разных источников показывается одной карточкой",
                checked = settings.crossSourceLibrary,
                onChange = { vm.setSettings(settings.copy(crossSourceLibrary = it)) },
            )
            SwitchRow(
                title = "Защита от спойлеров",
                subtitle = "Помощник использует только прочитанные главы и страницы до текущей включительно",
                checked = settings.spoilerProtection,
                onChange = { vm.setSettings(settings.copy(spoilerProtection = it)) },
            )
            Spacer(Modifier.height(6.dp))
            SwitchRow(
                title = "Следить за новыми главами",
                subtitle = "Периодическая проверка отслеживаемых тайтлов",
                checked = settings.trackingEnabled,
                onChange = { vm.setSettings(settings.copy(trackingEnabled = it)) },
            )
            SwitchRow(
                title = "Уведомлять о новых главах",
                subtitle = "Сообщение внутри Akkord и системное уведомление",
                checked = settings.trackingNotify,
                onChange = { vm.setSettings(settings.copy(trackingNotify = it)) },
            )
            Spacer(Modifier.height(6.dp))
            Text("Частота проверки", style = MaterialTheme.typography.titleSmall)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(1, 3, 6, 12, 24, 48).forEach { hours ->
                    FilterChip(
                        selected = settings.trackingIntervalHours == hours,
                        onClick = { vm.setSettings(settings.copy(trackingIntervalHours = hours)) },
                        label = { Text(if (hours < 24) "$hours ч" else "${hours / 24} дн") },
                    )
                }
            }
            Text(
                "Проверка идёт последовательно, с паузой между источниками, чтобы не создавать " +
                    "лишнюю нагрузку на сайты. Отслеживание включается на карточке тайтла.",
                color = TextDim,
                style = MaterialTheme.typography.labelSmall,
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { vm.refreshTracked(force = true) }) { Text("Проверить новинки сейчас") }
                TextButton(onClick = { vm.openNewChapters() }) { Text("Открыть «Новинки»") }
            }
        }

        Section("Читалка", null, visible = show("Чтение")) {
            SliderRow(
                title = "Размер шрифта",
                value = settings.readerFontSize,
                range = 14f..26f,
                format = { "${it.toInt()} pt" },
                onChange = { vm.setSettings(settings.copy(readerFontSize = it)) },
            )
            SliderRow(
                title = "Межстрочный интервал",
                value = settings.lineHeight,
                range = 1.2f..2.2f,
                format = { String.format("%.1f", it) },
                onChange = { vm.setSettings(settings.copy(lineHeight = it)) },
            )
            Spacer(Modifier.height(8.dp))
            Text("Ширина текста", style = MaterialTheme.typography.titleSmall)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                listOf(640 to "Узкая", 780 to "Средняя", 980 to "Широкая", 1120 to "На весь экран").forEach { (width, label) ->
                    AkkordChip(
                        text = label,
                        selected = settings.readerTextWidth == width,
                        onClick = { vm.setSettings(settings.copy(readerTextWidth = width)) },
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text("Режим чтения манги по умолчанию", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                ReadingMode.entries.forEach { mode ->
                    FilterChip(
                        selected = settings.readingMode == mode,
                        onClick = { vm.setSettings(settings.copy(readingMode = mode)) },
                        label = { Text(mode.label) },
                    )
                }
            }
            Text(settings.readingMode.hint, color = TextDim, style = MaterialTheme.typography.labelSmall)
            Text(
                "Компьютерный — одна страница на экран, стрелки и пробел листают. " +
                    "Телефонный — непрерывная лента, как в мобильном приложении. " +
                    "Режим можно поменять и в самой читалке; для отдельного тайтла он запоминается отдельно.",
                color = TextDim,
                style = MaterialTheme.typography.labelSmall,
            )
        }

        Section("Прямые источники", "Встроенные адаптеры работают без Suwayomi и не требуют установки расширений", visible = show("Источники")) {
            SwitchRow("Remanga", "Русская манга, манхва и маньхуа · открытый API v2", settings.useRemanga) {
                vm.setSettings(settings.copy(useRemanga = it))
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.checkRemanga() }) { Text("Проверить Remanga") }
                Text(
                    remangaStatus,
                    color = Accent2,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.weight(1f),
                )
            }
            SwitchRow("MangaPill", "Англоязычная манга · прямые страницы", settings.useMangaPill) {
                vm.setSettings(settings.copy(useMangaPill = it))
            }
            SwitchRow("MangaFire", "Каталог манги, манхвы и маньхуа", settings.useMangaFire) {
                vm.setSettings(settings.copy(useMangaFire = it))
            }
            SwitchRow("MangaDex", "Крупный открытый каталог · может быть недоступен из вашей сети", settings.useMangaDex) {
                vm.setSettings(settings.copy(useMangaDex = it))
            }
            SwitchRow("MangaLib (RU)", "Прямой адаптер · сайт может требовать авторизацию", settings.useMangaLib) {
                vm.setSettings(settings.copy(useMangaLib = it))
            }
            SwitchRow("Senkuro (RU)", "Прямой GraphQL-поиск · токен необязателен", settings.useSenkuro) {
                vm.setSettings(settings.copy(useSenkuro = it))
            }
            SwitchRow(
                "Com-X (RU)",
                "Прямой адаптер com-x.life · PoW-проверка автоматически; Turnstile — через браузер",
                settings.useComX,
            ) {
                vm.setSettings(settings.copy(useComX = it))
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.checkComX() }) { Text("Проверить Com-X") }
                Text(comXStatus, color = Accent2, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
            }
            Text(
                "Com-X в Suwayomi может падать: расширению для проверки сайта нужен Android WebView. " +
                    "Akkord использует собственный адаптер и автоматически решает обычную PoW-проверку. " +
                    "Если сайт потребует интерактивный Turnstile или JS-рендеринг, открой его в браузере.",
                color = TextDim,
                style = MaterialTheme.typography.labelSmall,
            )
            Text(
                "Эти источники уже включены в общий поиск и каталог. Если сайт не отвечает, " +
                    "остальные источники продолжат работать — ошибка показывается только у проблемного сайта.",
                color = TextDim,
                style = MaterialTheme.typography.labelSmall,
            )
        }

        Section("Локальная библиотека", "Раскладка как у Local source в Mihon", visible = show("Источники")) {
            Text(
                Sources.local.root.toString(),
                color = TextDim,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.pickLibraryFolder() }) { Text("Выбрать папку") }
                OutlinedButton(onClick = { vm.openLibraryFolder() }) { Text("Открыть в проводнике") }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Манга: папка с тайтлом → главы в CBZ/ZIP или папках с картинками. " +
                    "Книги: EPUB, TXT, MD — каждая часть становится главой.",
                color = TextDim,
                style = MaterialTheme.typography.labelSmall,
            )
        }

        Section("Источники манги · Mihon", "Akkord использует настоящие расширения Mihon/Tachiyomi через локальный Suwayomi-Server.", visible = show("Источники")) {
            SwitchRow(
                title = "Разрешить интернет-источники",
                subtitle = "Выключи, чтобы оставить только локальные файлы",
                checked = settings.onlineEnabled,
                onChange = { vm.setSettings(settings.copy(onlineEnabled = it)) },
            )
            SwitchRow(
                title = "Использовать расширения Mihon",
                subtitle = "Поиск, каталоги, главы и страницы из установленных расширений",
                checked = settings.suwayomiEnabled,
                onChange = { vm.setSettings(settings.copy(suwayomiEnabled = it)) },
            )
            var suwayomiUrl by remember(settings.suwayomiUrl) { mutableStateOf(settings.suwayomiUrl) }
            OutlinedTextField(
                value = suwayomiUrl,
                onValueChange = { suwayomiUrl = it },
                label = { Text("Адрес локального Suwayomi-Server") },
                placeholder = { Text("http://127.0.0.1:4567") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = {
                    vm.setSettings(settings.copy(suwayomiUrl = suwayomiUrl.trim().trimEnd('/')))
                    vm.checkSuwayomi()
                }) { Text("Сохранить и проверить") }
                OutlinedButton(onClick = {
                    vm.setSettings(settings.copy(suwayomiUrl = suwayomiUrl.trim().trimEnd('/')))
                    vm.addKeiyoushiRepository()
                }) { Text("Добавить Keiyoushi") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { vm.refreshSuwayomiSources() }) { Text("Обновить каталог") }
                TextButton(onClick = { vm.openSuwayomiManager() }) { Text("Открыть Suwayomi ↗") }
            }
            Text(suwayomiStatus, color = Accent2, style = MaterialTheme.typography.labelMedium)
            Text(
                "Сначала запусти Suwayomi-Server. По умолчанию он доступен по адресу http://127.0.0.1:4567. " +
                    "Кнопка «Добавить Keiyoushi» подключает официальный community-каталог. Затем устанавливай расширения прямо в списке ниже.",
                color = TextDim,
                style = MaterialTheme.typography.labelSmall,
            )
            var senkuroToken by remember(settings.senkuroBearerToken) { mutableStateOf(settings.senkuroBearerToken) }
            OutlinedTextField(
                value = senkuroToken,
                onValueChange = { senkuroToken = it },
                label = { Text("Senkuro Bearer token (необязательно)") },
                placeholder = { Text("Вставь access_token из своей сессии") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = {
                    vm.setSettings(settings.copy(senkuroBearerToken = senkuroToken.trim()))
                    vm.refreshSuwayomiSources()
                }) { Text("Сохранить токен") }
                TextButton(onClick = {
                    senkuroToken = ""
                    vm.setSettings(settings.copy(senkuroBearerToken = ""))
                }) { Text("Очистить") }
            }
            Text(
                "Нужен только если Senkuro требует авторизацию. Вставляй сам access_token без слова Bearer. " +
                    "Токен хранится локально в db.json; не передавай его другим людям.",
                color = TextDim,
                style = MaterialTheme.typography.labelSmall,
            )
            MihonExtensionCatalog(vm, suwayomiExtensions)
            if (settings.suwayomiSources.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Text("Установленные сайты", style = MaterialTheme.typography.titleMedium)
                settings.suwayomiSources.sortedBy { it.name.lowercase() }.forEach { source ->
                    SwitchRow(
                        title = source.name,
                        subtitle = "${source.lang.uppercase()} · ${source.homeUrl}",
                        checked = source.enabled,
                        onChange = { vm.setSuwayomiSourceEnabled(source.id, it) },
                    )
                }
            }
        }

        Section("Источники книг", "Книжные каталоги работают независимо от расширений манги.", visible = show("Источники")) {
            SwitchRow("Project Gutenberg", "Книги в общественном достоянии", settings.useGutenberg) {
                vm.setSettings(settings.copy(useGutenberg = it))
            }
            SwitchRow("Standard Ebooks", "Открытые EPUB-книги", settings.useStandardEbooks) {
                vm.setSettings(settings.copy(useStandardEbooks = it))
            }
            SwitchRow("Викитека RU", "Русские свободные тексты", settings.useWikisource) {
                vm.setSettings(settings.copy(useWikisource = it))
            }
            SwitchRow("Wikisource EN", "Английские свободные тексты", settings.useWikisourceEn) {
                vm.setSettings(settings.copy(useWikisourceEn = it))
            }
            SwitchRow("Internet Archive", "Книги с открытыми лицензиями и public domain", settings.useInternetArchive) {
                vm.setSettings(settings.copy(useInternetArchive = it))
            }
        }

        Section("Категории", "Как полки в Mihon", visible = show("Данные")) {
            var name by remember { mutableStateOf("") }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    placeholder = { Text("Новая категория") },
                    singleLine = true,
                    modifier = Modifier.width(260.dp),
                )
                Spacer(Modifier.width(10.dp))
                Button(
                    onClick = {
                        val clean = name.trim()
                        if (clean.isNotEmpty()) {
                            vm.repo.addCategory(clean)
                            name = ""
                        }
                    },
                ) { Text("Добавить") }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                state.categories.sortedBy { it.order }.joinToString(" · ") { it.name },
                color = TextDim,
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        Section("Бэкап", "Свой JSON и импорт библиотеки Mihon", visible = show("Данные")) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.exportBackup() }) { Text("Экспорт") }
                OutlinedButton(onClick = { vm.importBackup() }) { Text("Импорт") }
                OutlinedButton(onClick = {
                    runCatching {
                        if (java.awt.Desktop.isDesktopSupported()) {
                            java.awt.Desktop.getDesktop().open(Media.root.toFile())
                        }
                    }
                }) { Text("Открыть папку данных") }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Экспорт сохраняет библиотеку, прогресс, категории и партитуры. " +
                    "Импорт понимает как бэкап «Аккорда», так и JSON-бэкап Tachiyomi/Mihon.",
                color = TextDim,
                style = MaterialTheme.typography.labelSmall,
            )
            Text(
                "Автоматическая копия предыдущей базы: ${Media.root.resolve("db.json.bak")}. " +
                    "При повреждении db.json приложение попробует восстановиться из неё.",
                color = TextDim,
                style = MaterialTheme.typography.labelSmall,
            )
        }

        Section("Хранилище", null, visible = show("Данные")) {
            val usage = storageUsage
            if (usage == null) {
                Text("Считаю размер данных…", color = TextDim, style = MaterialTheme.typography.bodySmall)
            } else {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            "Всего в папке данных: ${StorageDiagnostics.formatBytes(usage.totalBytes)}",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            "База db.json: ${StorageDiagnostics.formatBytes(usage.databaseBytes)} · " +
                                "резервная копия: ${StorageDiagnostics.formatBytes(usage.backupBytes)}",
                            color = TextDim,
                            style = MaterialTheme.typography.labelSmall,
                        )
                        Text(
                            "Офлайн-главы: ${StorageDiagnostics.formatBytes(usage.offlineBytes)} · " +
                                "кэш изображений: ${StorageDiagnostics.formatBytes(usage.imageCacheBytes)}",
                            color = TextDim,
                            style = MaterialTheme.typography.labelSmall,
                        )
                        Text(
                            "Книги: ${StorageDiagnostics.formatBytes(usage.booksBytes)} · " +
                                "экспорты: ${StorageDiagnostics.formatBytes(usage.exportsBytes)} · " +
                                "музыка: ${StorageDiagnostics.formatBytes(usage.musicBytes)}",
                            color = TextDim,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                    OutlinedButton(onClick = { storageRefresh += 1 }) { Text("Обновить") }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Размер считается по папке ${Media.root}. Личная папка музыки, выбранная вне неё, " +
                        "в этот подсчёт не входит.",
                    color = TextDim,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }

        Section("О приложении", null, visible = show("Данные")) {
            Text(
                "Akkord 6.8 · ${state.mangas.size} тайтлов · ${state.chapters.size} глав",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "База: ${Media.root.resolve("db.json")}",
                color = TextDim,
                style = MaterialTheme.typography.labelSmall,
            )
            Text(
                "Модель тайтла, главы и источника повторяет Mihon: источник + URL внутри " +
                    "источника дают стабильный id. Поэтому библиотеку можно переносить, " +
                    "а новые сайты добавляются одним классом-источником.",
                color = TextDim,
                style = MaterialTheme.typography.labelSmall,
            )
        }
        }
        AkkordScrollbar(
            settingsScroll,
            Modifier.width(10.dp).fillMaxHeight().padding(vertical = 12.dp, horizontal = 2.dp),
        )
    }
    }
}

@Composable
private fun SettingsRail(
    groups: List<String>,
    selected: String,
    onSelect: (String) -> Unit,
) {
    Column(
        Modifier.width(196.dp).fillMaxHeight()
            .background(Surface0.copy(alpha = 0.72f))
            .padding(horizontal = 8.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            "РАЗДЕЛЫ",
            color = TextDim,
            style = AkkordEyebrow,
            modifier = Modifier.padding(start = 10.dp, bottom = 8.dp, top = 2.dp),
        )
        groups.forEach { group ->
            val active = selected == group
            val glyph = when (group) {
                "Внешний вид" -> Glyph.MOON
                "Чтение" -> Glyph.BOOK
                "Музыка" -> Glyph.MUSIC
                "ИИ" -> Glyph.SPARK
                "Библиотека" -> Glyph.LIBRARY
                "Источники" -> Glyph.COMPASS
                "Данные" -> Glyph.MONITOR
                else -> Glyph.SETTINGS
            }
            Row(
                Modifier.fillMaxWidth().height(35.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        if (active) Accent.copy(alpha = 0.12f)
                        else androidx.compose.ui.graphics.Color.Transparent,
                    )
                    .clickable { onSelect(group) }
                    .semantics { contentDescription = "Раздел настроек: $group" }
                    .padding(horizontal = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                Box(
                    Modifier.width(3.dp).height(if (active) 17.dp else 0.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(if (active) Accent else androidx.compose.ui.graphics.Color.Transparent),
                )
                AkkordIcon(glyph, Modifier.size(15.dp), if (active) Accent else TextDim)
                Text(
                    group,
                    color = if (active) TextMain else TextDim,
                    fontSize = 12.5.sp,
                    fontWeight = if (active) androidx.compose.ui.text.font.FontWeight.SemiBold
                    else androidx.compose.ui.text.font.FontWeight.Normal,
                )
            }
        }
        Spacer(Modifier.weight(1f))
        Surface(
            color = Surface1.copy(alpha = 0.7f),
            shape = RoundedCornerShape(12.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, Border.copy(alpha = 0.7f)),
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        ) {
            Column(Modifier.padding(9.dp)) {
                Text("Локально", color = Accent2, style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.height(2.dp))
                Text(
                    "Настройки и библиотека остаются на этом устройстве.",
                    color = TextDim,
                    fontSize = 10.5.sp,
                    lineHeight = 14.sp,
                )
            }
        }
    }
}

@Composable
private fun SettingsStatusTile(
    title: String,
    status: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val ok = listOf("готов", "работает", "подключено", "готово", "готов")
        .any { status.lowercase().contains(it) }
    Surface(
        color = Surface1.copy(alpha = 0.78f),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, Border.copy(alpha = 0.72f)),
        modifier = modifier,
    ) {
        Column(Modifier.padding(horizontal = 13.dp, vertical = 11.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Box(
                    Modifier.size(7.dp).clip(CircleShape)
                        .background(if (ok) Success else accent.copy(alpha = 0.85f)),
                )
                Text(title, style = MaterialTheme.typography.titleSmall)
            }
            Spacer(Modifier.height(4.dp))
            Text(
                status,
                color = TextDim,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun MihonExtensionCatalog(
    vm: AppViewModel,
    extensions: List<dev.akkord.data.sources.SuwayomiExtensionInfo>,
) {
    var query by remember { mutableStateOf("") }
    var installedOnly by remember { mutableStateOf(false) }
    val filtered = remember(extensions, query, installedOnly) {
        extensions.filter {
            (!installedOnly || it.isInstalled) &&
                (query.isBlank() || it.name.contains(query, true) || it.lang.contains(query, true) || it.pkgName.contains(query, true))
        }.take(100)
    }

    Spacer(Modifier.height(8.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Расширения (${extensions.size})", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        TextButton(onClick = { installedOnly = !installedOnly }) {
            Text(if (installedOnly) "Показать все" else "Установленные")
        }
    }
    OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        label = { Text("Найти расширение по названию или языку") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    if (extensions.isEmpty()) {
        Text("Каталог пока не загружен. Запусти Suwayomi и нажми «Добавить Keiyoushi» или «Обновить каталог».", color = TextDim, style = MaterialTheme.typography.bodySmall)
    } else if (filtered.isEmpty()) {
        Text("Ничего не найдено.", color = TextDim, style = MaterialTheme.typography.bodySmall)
    } else {
        filtered.forEach { extension ->
            Surface(color = Surface2, shape = RoundedCornerShape(6.dp), modifier = Modifier.fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(extension.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "${extension.lang.uppercase()} · ${extension.versionName}" +
                                if (extension.isObsolete) " · устарело" else if (extension.hasUpdate) " · есть обновление" else "",
                            color = TextDim,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                    when {
                        extension.isObsolete -> Text("Недоступно", color = Danger, style = MaterialTheme.typography.labelSmall)
                        extension.isInstalled && extension.hasUpdate -> Button(onClick = { vm.setSuwayomiExtension(extension.pkgName, "update") }) { Text("Обновить") }
                        extension.isInstalled -> OutlinedButton(onClick = { vm.setSuwayomiExtension(extension.pkgName, "uninstall") }) { Text("Удалить") }
                        else -> Button(onClick = { vm.setSuwayomiExtension(extension.pkgName, "install") }) { Text("Установить") }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
        }
        if (extensions.size > filtered.size && !installedOnly && query.isBlank()) {
            Text("Показаны первые ${filtered.size} расширений. Уточни поиск, чтобы найти нужный сайт.", color = TextDim, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun Section(
    title: String,
    subtitle: String?,
    visible: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!visible) return
    Surface(
        color = Surface1.copy(alpha = 0.82f),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, Border.copy(alpha = 0.72f)),
        modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp),
    ) {
        Column(Modifier.padding(22.dp)) {
            Text(title, style = MaterialTheme.typography.headlineSmall)
            if (subtitle != null) {
                Spacer(Modifier.height(4.dp))
                Text(subtitle, color = TextDim, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(14.dp))
            content()
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, color = TextDim, style = MaterialTheme.typography.labelSmall)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun SliderRow(
    title: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    format: (Float) -> String,
    onChange: (Float) -> Unit,
) {
    var draft by remember(value) { mutableStateOf(value) }

    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.width(190.dp))
        Slider(
            value = draft,
            onValueChange = { draft = it },
            onValueChangeFinished = { onChange(draft) },
            valueRange = range,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            format(draft),
            color = TextDim,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.width(52.dp),
        )
    }
}







