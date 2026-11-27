package dev.akkord.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.akkord.data.AppState
import dev.akkord.data.Media
import dev.akkord.data.sources.Sources
import dev.akkord.core.ReadingMode

@Composable
fun SettingsScreen(vm: AppViewModel, state: AppState) {
    val settings = state.settings
    val aiStatus by vm.aiStatus.collectAsState()
    val suwayomiStatus by vm.suwayomiStatus.collectAsState()
    val suwayomiExtensions by vm.suwayomiExtensions.collectAsState()
    val comXStatus by vm.comXStatus.collectAsState()
    val musicTracks by vm.musicTracks.collectAsState()
    val musicLibraryStatus by vm.musicLibraryStatus.collectAsState()
    var selectedGroup by remember { mutableStateOf("Внешний вид") }
    val groups = listOf("Внешний вид", "Чтение", "Музыка", "ИИ", "Библиотека", "Источники", "Данные")

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(start = 28.dp, end = 28.dp, top = 24.dp, bottom = 40.dp),
    ) {
        Text("Настройки", style = MaterialTheme.typography.displaySmall)
        Text("Настрой Akkord под свой способ чтения", color = TextDim)
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            groups.forEach { group ->
                FilterChip(
                    selected = selectedGroup == group,
                    onClick = { selectedGroup = group },
                    label = { Text(group) },
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text("Диагностика подключений", style = MaterialTheme.typography.titleMedium)
                Text("Ollama, Suwayomi и Com-X проверяются без блокировки окна", color = TextDim, style = MaterialTheme.typography.labelSmall)
            }
            OutlinedButton(onClick = { vm.checkAllServices() }) { Text("Проверить всё") }
        }
        Spacer(Modifier.height(18.dp))

        Section("Оформление", "Настрой внешний вид Akkord. Изменения сохраняются локально и применяются сразу.", visible = selectedGroup == "Внешний вид") {
            Text("Визуальный пресет", style = MaterialTheme.typography.titleSmall)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                    "MIDNIGHT" to "Midnight",
                    "AMOLED" to "AMOLED",
                    "GRAPHITE" to "Graphite",
                ).forEach { (value, label) ->
                    FilterChip(
                        selected = settings.appearancePreset == value,
                        onClick = { vm.setSettings(settings.copy(appearancePreset = value)) },
                        label = { Text(label) },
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
                    "MINT" to "Mint",
                    "ROSE" to "Rose",
                    "SKY" to "Sky",
                ).forEach { (value, label) ->
                    FilterChip(
                        selected = settings.accentPreset == value,
                        onClick = { vm.setSettings(settings.copy(accentPreset = value)) },
                        label = { Text(label) },
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Surface(color = Surface2, shape = RoundedCornerShape(13.dp), modifier = Modifier.fillMaxWidth()) {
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
                            showMiniPlayer = true,
                            reduceMotion = false,
                        ),
                    )
                },
            ) {
                Text("Сбросить оформление")
            }
            SwitchRow(
                title = "Компактная боковая панель",
                subtitle = "Оставить только значки навигации",
                checked = settings.compactSidebar,
                onChange = { vm.setSettings(settings.copy(compactSidebar = it)) },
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
        }

        Section("Музыка", "Атмосфера меняется вместе со сценами главы", visible = selectedGroup == "Музыка") {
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

        Section("Локальная музыка", "Личная папка · MP3/WAV/OGG/AIFF/AU", visible = selectedGroup == "Музыка") {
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
                                    track.genre,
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
                    }
                }
                if (musicTracks.size > 12) {
                    Text(
                        "Показаны первые 12 треков. Остальные тоже участвуют в подборе.",
                        color = TextDim,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "Треки декодируются потоково — длинные композиции не загружаются целиком в оперативную память. " +
                    "Подбор учитывает музыкальный профиль сцены: настроение, целевой BPM, жанр, ключевые слова " +
                    "и недавние повторы. Akkord читает ID3-теги MP3 и имена папок/файлов, но не переименовывает их. " +
                    "Жанр и BPM используются для более точного подбора, если эти теги есть в файле. " +
                    "Слова calm/спокойствие, dawn/рассвет, mystery/тайна, tension/напряжение, " +
                    "chase/погоня, sorrow/печаль помогают подобрать трек под сцену. " +
                    "Файлы без подсказки используются как общий запас. Всё воспроизводится локально.",
                color = TextDim,
                style = MaterialTheme.typography.labelSmall,
            )
        }

        Section("ИИ-анализ музыки", "Локальная нейросеть Ollama — текст главы не отправляется в облако", visible = selectedGroup == "ИИ") {
            SwitchRow(
                title = "Использовать ИИ для анализа глав",
                subtitle = "Книги анализируются по тексту, манга — по изображениям страниц",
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
            Text(
                "Пустое поле — Аккорд сам выберет установленную модель. Для текста книг подойдёт " +
                    "любая: ollama pull qwen2.5:3b. Для анализа страниц манги нужна мультимодальная: " +
                    "ollama pull qwen2.5vl:3b, llava или minicpm-v. После установки нажми «Сохранить и " +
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

        Section("Библиотека и новинки", "Единая карточка произведения и слежение за главами", visible = selectedGroup == "Библиотека") {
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

        Section("Читалка", null, visible = selectedGroup == "Чтение") {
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

        Section("Прямые источники", "Встроенные адаптеры работают без Suwayomi и не требуют установки расширений", visible = selectedGroup == "Источники") {
            SwitchRow("Remanga", "Русская манга, манхва и маньхуа · открытый API", settings.useRemanga) {
                vm.setSettings(settings.copy(useRemanga = it))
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

        Section("Локальная библиотека", "Раскладка как у Local source в Mihon", visible = selectedGroup == "Источники") {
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

        Section("Источники манги · Mihon", "Akkord использует настоящие расширения Mihon/Tachiyomi через локальный Suwayomi-Server.", visible = selectedGroup == "Источники") {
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

        Section("Источники книг", "Книжные каталоги работают независимо от расширений манги.", visible = selectedGroup == "Источники") {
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

        Section("Категории", "Как полки в Mihon", visible = selectedGroup == "Данные") {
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

        Section("Бэкап", "Свой JSON и импорт библиотеки Mihon", visible = selectedGroup == "Данные") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.exportBackup() }) { Text("Экспорт") }
                OutlinedButton(onClick = { vm.importBackup() }) { Text("Импорт") }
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

        Section("О приложении", null, visible = selectedGroup == "Данные") {
            Text(
                "Akkord 1.7 · ${state.mangas.size} тайтлов · ${state.chapters.size} глав",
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
            Surface(color = Surface2, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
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
        color = Surface1,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, Border),
        modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp),
    ) {
        Column(Modifier.padding(20.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            if (subtitle != null) {
                Spacer(Modifier.height(3.dp))
                Text(subtitle, color = TextDim, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(13.dp))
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
