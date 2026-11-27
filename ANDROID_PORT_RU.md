# Akkord → Android/APK: план портирования

Коротко: **сейчас Akkord 3.0 — это Compose Desktop (JVM), а не Android-приложение.**
Собрать из текущего `build.gradle.kts` APK нельзя: здесь нет Android Gradle Plugin
и Android-модуля. Ниже — честная карта блокеров и пошаговый путь к `.apk`
без переписывания продукта с нуля.

## 1. Что уже готово к мобильному виду

Эти изменения сделаны в 3.0 и переносятся в Android почти без правок:

- адаптивная оболочка: sidebar → compact rail → bottom bar;
- нижняя навигация на 5 пунктов и экранные состояния;
- собственные иконки `ui/Icons.kt` (без Material Icons и юникода);
- токены темы и типографики `ui/Theme.kt`;
- редакционная главная, ledger, карточки, прогресс;
- командная палитра (на Android откроется по кнопке поиска);
- библиотека и настройки, которые складываются в колонку на 430 pt;
- хроника чтения, закладки, новинки и карточка произведения с мобильной
  раскладкой;
- `reduceMotion`, `contentDescription`, touch-цели.

Проверка мобильной оболочки уже есть в тестах:
`DesignPreviewTest.rendersMobileShellAtPhoneWidth` (430×900) собирает
`build/design-preview/05..09-mobile-*.png`.

## 2. Почему нельзя просто «нажать Build APK»

| Блокер | Где | Что делать |
|---|---|---|
| Нет Android-модуля | `settings.gradle.kts`, `build.gradle.kts` | Добавить `:androidApp` с AGP и `com.android.application`. |
| Нет Compose Multiplatform | весь проект | Перейти с `kotlin("jvm")` на `kotlin("multiplatform")`, UI — в `commonMain`. |
| `java.awt.*` | `Main.kt`, `WindowPlacement.kt`, `SystemFonts.kt` | Оконные функции — только в `desktopMain`; подбор шрифтов — `expect/actual`, на Android `FontFamily.SansSerif/Serif`. |
| `javax.swing.JFileChooser` | `AppViewModel`, `LocalSource` | `expect fun pickFolder()`: desktop — JFileChooser, Android — SAF `OpenDocumentTree`. |
| `java.io.File` / `Paths` | `Store`, `Media`, `OfflineMediaStore`, `Backup` | Общий интерфейс `LibraryStore`; desktop — файлы, Android — `filesDir` + `okio`/`kotlinx-io`. |
| `java.net.HttpURLConnection` | `data/Http.kt` | Ktor Client (OkHttp/Darwin/CIO) в `commonMain`. |
| `org.jetbrains.skia.Image` | `Widgets.kt`, `MangaImageValidator`, `LocalAiMoodAnalyzer` | Coil 3 / BitmapFactory в `androidMain`; валидация изображений — общий интерфейс. |
| `javax.sound.sampled` | `audio/AudioEngine`, `AudioFileStream`, `MelodySynth` | Android: Media3/ExoPlayer для файлов, `AudioTrack` для синтеза; общий `AudioController`. |
| PowerShell TTS | `audio/CodeNarrator` | Android `TextToSpeech`; общий интерфейс `Narrator`. |
| `Desktop.browse` | `AppViewModel.openSite` | Android `Intent(ACTION_VIEW)`. |
| `ContextMenuArea` / `TooltipArea` | `Widgets.kt`, `LibraryScreen.kt`, `App.kt` | `expect`-обёртка `AkkordContextMenu`; на Android — long press / BottomSheet. |
| `Dispatchers.Swing` | `AppViewModel` | `Dispatchers.Main` в common/Android, `Swing` только desktop. |
| `Window`, `F11`, `WindowPlacement` | `Main.kt` | Только `desktopMain`; на Android — `MainActivity`, edge-to-edge, back handling. |

## 3. Целевая структура

```text
akkord/
  settings.gradle.kts
  build.gradle.kts                 # общие плагины
  shared/                          # KMP
    src/commonMain/kotlin/dev/akkord/
      core/        модели, формат, номера глав
      data/        репозиторий, прогресс, кросс-источник, правила поиска
      data/sources/ адаптеры (Ktor, без java.io)
      audio/       Mood, Score, профили (чистая логика)
      ui/          Theme, Icons, экраны, координаторы
    src/commonTest/
    src/desktopMain/  файлы, Swing, Java Sound, окно
    src/androidMain/  MainActivity, SAF, Media3, TTS, Coil
  androidApp/                      # com.android.application, собирает APK
  desktopApp/                      # текущий desktop-модуль (Main.kt, окно, Swing)
```

На практике `shared` и `desktopApp` можно получить из текущего модуля
постепенным переносом, не теряя рабочую desktop-сборку.

## 4. Порядок работ

### Этап 0. Зафиксировать поведение (1–2 дня)

- Зелёный `gradlew test` на desktop.
- Скриншоты `build/design-preview` как эталон.
- Никаких изменений `db.json` на этом этапе.

### Этап 1. Каркас KMP (2–4 дня)

- `kotlin("multiplatform")`, `androidTarget()`, `jvm("desktop")`.
- `commonMain` пустой, `desktopMain` содержит текущий `Main.kt`.
- `androidApp` с пустым `MainActivity` и темой.
- Критерий: desktop запускается как раньше, Android-приложение открывает пустой
  экран Akkord.

### Этап 2. Модели и чистая логика (3–5 дней)

- Перенести `core/Models.kt`, `ChapterNumbers`, `Work`, `TextSplitter`,
  нормализацию `CrossSource`, `SearchRules`, `ReadingIntelligence` (правила).
- Убрать `java.*` из этих файлов.
- Критерий: общие unit-тесты проходят на JVM и Android.

### Этап 3. Хранилище и сеть (1–2 недели)

- `LibraryStore` + `SettingsStore` как интерфейсы.
- Desktop: текущий JSON + атомарная запись + backup.
- Android: `filesDir/db.json` (быстрый путь) или Room (долгий, но надёжный).
- `Http` → Ktor; сохранить User-Agent, таймауты и ограничения размеров.
- Критерий: библиотека открывается на Android, прогресс сохраняется между
  запусками.

### Этап 4. Изображения и чтение (1–2 недели)

- Coil 3 для обложек и страниц; единый `Cover` API.
- `ContentScale`, жесты, пинч-зум, тапы по зонам.
- Читалка: paged/webtoon, сохранение позиции, закладки.
- Критерий: манга и книга читаются на телефоне без сетевых зависаний.

### Этап 5. Звук и озвучка (1–2 недели)

- Media3/ExoPlayer для локальных MP3/OGG.
- `AudioTrack` для синтезированных мелодий.
- Android TTS; desktop SAPI/PowerShell оставить в `desktopMain`.
- Критерий: музыка меняется по фрагментам, не блокирует чтение, есть fallback.

### Этап 6. Полировка и APK (1 неделя)

- Edge-to-edge, safe insets, back gesture, поворот, тёмная тема.
- `minSdk 26`, `targetSdk 35`, `compileSdk 35`.
- Подпись release-ключа, `./gradlew :androidApp:assembleRelease`.
- Проверка на реальном устройстве: установка, чтение, сворачивание,
  поворот, отсутствие сети, память.

## 5. Что можно сделать прямо сейчас без KMP

- Не добавлять новые `java.awt`/Swing зависимости в UI-код.
- Держать бизнес-логику отдельно от `Modifier`/`Window`.
- Новые экраны писать адаптивно (как Home/Library/Settings в 3.0).
- Хранить дизайн-токены в одном файле, а не в литералах по экранам.
- Не привязывать меню к desktop-контекстному меню: оборачивать в
  `AkkordContextMenu`.

## 6. Оценка

| Этап | Оценка |
|---|---|
| Каркас KMP + Android-модуль | 3–5 дней |
| Модели и логика | 3–5 дней |
| Хранилище + сеть | 7–10 дней |
| Изображения + читалка | 7–10 дней |
| Звук + TTS | 7–10 дней |
| Полировка + подпись APK | 3–5 дней |
| **Итого** | **~5–7 недель** при одном разработчике |

Это не «переписать всё»: 60–70 % экранов и моделей уже отделены от оконных
API. Главная цена — файлы, сеть, изображения и звук.

## 7. Критерии готовности APK

- [ ] `./gradlew :androidApp:assembleRelease` собирается без ошибок.
- [ ] APK устанавливается на Android 8+.
- [ ] Главная, библиотека, источники, настройки открываются за < 2 с.
- [ ] Локальная книга и манга читаются офлайн.
- [ ] Прогресс и закладки сохраняются после убийства процесса.
- [ ] Музыка не блокирует перелистывание; есть отключение.
- [ ] Нет `java.awt`/Swing в `commonMain`/`androidMain`.
- [ ] Все тексты и кнопки не обрезаются на 360 pt.
- [ ] Back gesture возвращает на предыдущий экран, а не закрывает приложение.
