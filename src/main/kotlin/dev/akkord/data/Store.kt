package dev.akkord.data

import dev.akkord.audio.ChapterScore
import dev.akkord.audio.ScoreProvider
import dev.akkord.auth.Account
import dev.akkord.core.Category
import dev.akkord.core.Chapter
import dev.akkord.core.HistoryItem
import dev.akkord.core.Manga
import dev.akkord.core.ChapterPayload
import dev.akkord.core.ReadingMode
import dev.akkord.data.sources.CustomApiConfig
import dev.akkord.data.sources.SuwayomiSourceInfo
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

@Serializable
data class Settings(
    val musicEnabled: Boolean = true,
    val volume: Float = 0.75f,
    /** Папка с личными треками. Пусто — используется синтез. */
    val musicLibraryRoot: String = "",
    /** Подставлять локальные треки вместо синтезированных мелодий. */
    val useLocalMusic: Boolean = true,
    /** Длительность перекрёстного перехода между треками, миллисекунды. */
    val musicCrossfadeMs: Int = 1500,
    val libraryRoot: String = "",
    /** Глобальный выключатель сетевых источников. Локальная папка работает всегда. */
    val onlineEnabled: Boolean = true,
    val useRemanga: Boolean = true,
    val useMangaPill: Boolean = true,
    val useMangaFire: Boolean = true,
    val useMangaDex: Boolean = true,
    /** Нативные адаптеры, не требующие Suwayomi. */
    val useMangaLib: Boolean = true,
    val useSenkuro: Boolean = true,
    /** Прямой адаптер com-x.life, не зависящий от расширения Suwayomi. */
    val useComX: Boolean = true,
    val useGutenberg: Boolean = true,
    val useStandardEbooks: Boolean = true,
    val useWikisource: Boolean = true,
    val useWikisourceEn: Boolean = true,
    val useInternetArchive: Boolean = true,
    val suwayomiEnabled: Boolean = true,
    val suwayomiUrl: String = "http://127.0.0.1:4567",
    val suwayomiSources: List<SuwayomiSourceInfo> = emptyList(),
    /** Optional Senkuro access token from the user's own session. */
    val senkuroBearerToken: String = "",
    val aiEnabled: Boolean = true,
    val aiEndpoint: String = "http://127.0.0.1:11434",
    /** Пустая строка — автоматически выбрать подходящую установленную модель. */
    val aiModel: String = "",
    /** OLLAMA, OPENCODE_CLI или OPENCODE. */
    val aiBackend: AiBackend = AiBackend.OPENCODE_CLI,
    /** Автовыбор бэкенда уже выполнен; ручной выбор не перезаписываем. */
    val aiBackendAutoPicked: Boolean = false,
    /** Путь к opencode-cli.exe. Пусто — найти автоматически. */
    val opencodeCliPath: String = "",
    /** OpenAI-совместимый endpoint OpenCode. */
    val opencodeEndpoint: String = "http://127.0.0.1:4096/v1",
    val opencodeModel: String = "",
    val opencodeApiKey: String = "",
    /** Кто выбирает партитуру: AUTO, PRESENTER, LOCAL, OLLAMA или SERVER. */
    val scoreProvider: ScoreProvider = ScoreProvider.AUTO,
    /** Сервер, который возвращает готовую партитуру главы. */
    val scoreServerUrl: String = "",
    /** Включить серверные партитуры вместо локального анализа. По умолчанию выключено. */
    val scoreServerEnabled: Boolean = false,
    /** Сервер аккаунтов. Пусто — локальный демо-вход. */
    val accountServerUrl: String = "",
    /** Режим ИИ и озвучки, выбранный отдельно для каждого тайтла. */
    val titleNarrationModes: Map<String, String> = emptyMap(),
    val readerFontSize: Float = 19f,
    val lineHeight: Float = 1.6f,
    /** Ширина текстовой колонки в читалке, dp. */
    val readerTextWidth: Int = 780,
    /** Режим чтения манги по умолчанию. */
    val readingMode: ReadingMode = ReadingMode.WEBTOON,
    /** Автосканирование локальной папки уже выполнялось. */
    val autoScanDone: Boolean = false,
    val customSources: List<CustomApiConfig> = emptyList(),
    /** Единая библиотека: один тайтл с нескольких источников показывается одной карточкой. */
    val crossSourceLibrary: Boolean = true,
    /** Следить за новыми главами отслеживаемых тайтлов. */
    val trackingEnabled: Boolean = true,
    /** Как часто проверять новые главы, часы. */
    val trackingIntervalHours: Int = 6,
    /** Показывать системное уведомление о новых главах. */
    val trackingNotify: Boolean = true,
    /** Разрешать помощнику только информацию из уже прочитанных глав. */
    val spoilerProtection: Boolean = true,
    /** Визуальный пресет: MIDNIGHT, AMOLED или GRAPHITE. */
    val appearancePreset: String = "MIDNIGHT",
    /** Акцентная палитра: LAVENDER, BRASS, MINT, ROSE или SKY. */
    val accentPreset: String = "LAVENDER",
    /** Всегда показывать компактную боковую панель. */
    val compactSidebar: Boolean = false,
    /** Сколько обложек показывать в строке библиотеки. 0 — автоматически. */
    val libraryColumns: Int = 0,
    /** Показывать блок «Продолжить» в библиотеке. */
    val libraryContinueVisible: Boolean = true,
    /** Показывать мини-плеер в нижней части приложения. */
    val showMiniPlayer: Boolean = true,
    /** Встроенный сервер для телефона. */
    val mobileServerEnabled: Boolean = true,
    val mobileServerPort: Int = 8787,
    /** Уменьшить анимации и визуальные переходы. */
    val reduceMotion: Boolean = false,
)

/** Включён ли источник в настройках. */
fun Settings.sourceEnabled(sourceId: String): Boolean = when (sourceId) {
    "local" -> true
    "web-link" -> true
    "remanga" -> onlineEnabled && useRemanga
    "mangapill" -> onlineEnabled && useMangaPill
    "mangafire" -> onlineEnabled && useMangaFire
    "mangadex" -> onlineEnabled && useMangaDex
    "mangalib-direct" -> onlineEnabled && useMangaLib
    "senkuro-direct" -> onlineEnabled && useSenkuro
    "com-x-direct" -> onlineEnabled && useComX
    "gutenberg" -> onlineEnabled && useGutenberg
    "standardebooks" -> onlineEnabled && useStandardEbooks
    "wikisource" -> onlineEnabled && useWikisource
    "wikisource-en" -> onlineEnabled && useWikisourceEn
    "internetarchive" -> onlineEnabled && useInternetArchive
    else -> {
        val suwayomi = suwayomiSources.firstOrNull { "suwayomi:${it.id}" == sourceId }
        if (suwayomi != null) {
            // У Com-X в Suwayomi есть отдельный выключатель: расширение есть,
            // но сайт обслуживает встроенный адаптер.
            val isComX = listOf(suwayomi.name, suwayomi.homeUrl).any {
                it.contains("com-x", ignoreCase = true) || it.contains("comx", ignoreCase = true)
            }
            onlineEnabled && suwayomiEnabled && suwayomi.enabled && (!isComX || useComX)
        } else {
            onlineEnabled && customSources.firstOrNull { "custom-${it.id}" == sourceId }?.enabled == true
        }
    }
}

@Serializable
data class MusicGenreRecord(
    val fingerprint: String,
    val genre: String,
    val subgenre: String = "",
    val confidence: Float = 0f,
    val model: String = "",
    val analyzedAt: Long = System.currentTimeMillis(),
)

/** Всё состояние приложения в одном JSON — так его видно, легко бэкапить и переносить. */
@Serializable
data class AppState(
    val version: Int = 1,
    val mangas: List<Manga> = emptyList(),
    val chapters: List<Chapter> = emptyList(),
    val categories: List<Category> = listOf(
        Category(1, "Читаю", 0),
        Category(2, "В планах", 1),
        Category(3, "Завершено", 2),
    ),
    val scores: Map<String, ChapterScore> = emptyMap(),
    val history: List<HistoryItem> = emptyList(),
    val offlineChapters: Map<String, ChapterPayload> = emptyMap(),
    /** Версионированные результаты Story Intelligence, индексированные по fingerprint. */
    val storyAnalyses: Map<String, StoryAnalysisCache> = emptyMap(),
    /** Локальные AI-жанры музыки, ключ — абсолютный путь файла. */
    val musicGenres: Map<String, MusicGenreRecord> = emptyMap(),
    val settings: Settings = Settings(),
    /** Локальная копия профиля Akkord ID. null — гость. */
    val account: Account? = null,
)

/**
 * Локальное хранилище с атомарной записью и одной предыдущей рабочей копией.
 * Повреждённый JSON не затирается пустой базой: он сохраняется отдельно,
 * после чего приложение пытается восстановить db.json.bak.
 */
class Store(private val dir: Path = Media.root) {

    private companion object {
        const val BACKUP_INTERVAL_MILLIS = 5 * 60 * 1000L
    }

    private val file: Path = dir.resolve("db.json")
    private val backupFile: Path = dir.resolve("db.json.bak")

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
        allowSpecialFloatingPointValues = true
    }

    @Volatile
    var loadWarning: String? = null
        private set

    @Synchronized
    fun load(): AppState {
        loadWarning = null
        if (!Files.exists(file)) {
            if (!Files.exists(backupFile)) return AppState()
            return readBackup("Основной файл базы отсутствовал")
        }

        return try {
            decode(file)
        } catch (primaryError: Exception) {
            val quarantined = preserveDamagedFile(file)
            val restored = runCatching { decode(backupFile) }.getOrNull()
            if (restored != null) {
                val restoreMessage = runCatching {
                    restorePrimaryFromBackup()
                    "Резервная копия восстановлена"
                }.getOrElse { "резервная копия загружена, но не удалось восстановить основной файл: ${it.message}" }
                loadWarning = buildString {
                    append("db.json повреждён. ")
                    append(restoreMessage)
                    if (quarantined != null) append(". Повреждённый файл сохранён как ${quarantined.fileName}")
                }
                restored
            } else {
                val corruptBackup = if (Files.exists(backupFile)) preserveDamagedFile(backupFile) else null
                loadWarning = buildString {
                    append("База db.json повреждена или не читается: ${primaryError.message ?: "неизвестная ошибка"}. ")
                    if (quarantined != null) {
                        append("Создана пустая база; исходный файл сохранён как ${quarantined.fileName}.")
                    } else {
                        append("Создана пустая база, но сохранить повреждённый файл отдельно не удалось.")
                    }
                    if (corruptBackup != null) append(" Повреждённая резервная копия: ${corruptBackup.fileName}.")
                }
                AppState()
            }
        }
    }

    @Synchronized
    fun save(state: AppState) {
        val temp = dir.resolve("db.json.tmp")
        val backupTemp = dir.resolve("db.json.bak.tmp")

        try {
            Files.createDirectories(dir)
            val encoded = json.encodeToString(AppState.serializer(), state)
            writeDurably(temp, encoded)

            // Резервная копия обновляется не чаще раза в пять минут, чтобы
            // не копировать большую офлайн-библиотеку при каждом перелистывании.
            // Повреждённый основной файл или backup не становятся новой копией.
            if (Files.exists(file) && shouldRefreshBackup() && runCatching { decode(file) }.isSuccess) {
                Files.copy(file, backupTemp, StandardCopyOption.REPLACE_EXISTING)
                moveReplacing(backupTemp, backupFile)
            }

            moveReplacing(temp, file)
            loadWarning = null
        } catch (t: Exception) {
            throw IOException("Не удалось сохранить базу Akkord в $file: ${t.message ?: t::class.simpleName}", t)
        } finally {
            runCatching { Files.deleteIfExists(temp) }
            runCatching { Files.deleteIfExists(backupTemp) }
        }
    }

    fun path(): Path = file

    fun backupPath(): Path = backupFile

    private fun shouldRefreshBackup(): Boolean {
        if (!Files.exists(backupFile)) return true
        val backupTime = runCatching { Files.getLastModifiedTime(backupFile).toMillis() }.getOrDefault(0L)
        return System.currentTimeMillis() - backupTime >= BACKUP_INTERVAL_MILLIS
    }

    private fun decode(path: Path): AppState {
        require(Files.exists(path)) { "Файл не найден: $path" }
        return json.decodeFromString(AppState.serializer(), Files.readString(path, Charsets.UTF_8))
    }

    private fun readBackup(reason: String): AppState {
        return try {
            val state = decode(backupFile)
            val restoreError = runCatching { restorePrimaryFromBackup() }.exceptionOrNull()
            loadWarning = if (restoreError == null) {
                "$reason. База восстановлена из db.json.bak. Проверь резервную копию в настройках."
            } else {
                "$reason. Данные загружены из db.json.bak, но основной файл не удалось восстановить: ${restoreError.message}"
            }
            state
        } catch (t: Exception) {
            val damaged = preserveDamagedFile(backupFile)
            loadWarning = "$reason; резервная копия тоже повреждена: ${t.message ?: "ошибка чтения"}."
            if (damaged != null) loadWarning += " Файл сохранён как ${damaged.fileName}."
            AppState()
        }
    }

    private fun restorePrimaryFromBackup() {
        val temp = dir.resolve("db.json.restore.tmp")
        try {
            Files.copy(backupFile, temp, StandardCopyOption.REPLACE_EXISTING)
            moveReplacing(temp, file)
        } finally {
            runCatching { Files.deleteIfExists(temp) }
        }
    }

    private fun preserveDamagedFile(source: Path): Path? {
        if (!Files.exists(source)) return null
        val target = dir.resolve("${source.fileName}.corrupt-${System.currentTimeMillis()}")
        return runCatching {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING)
            target
        }.recoverCatching {
            Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING)
            target
        }.getOrNull()
    }

    private fun writeDurably(path: Path, value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        FileChannel.open(
            path,
            StandardOpenOption.CREATE,
            StandardOpenOption.TRUNCATE_EXISTING,
            StandardOpenOption.WRITE,
        ).use { channel ->
            val buffer = ByteBuffer.wrap(bytes)
            while (buffer.hasRemaining()) channel.write(buffer)
            channel.force(true)
        }
    }

    private fun moveReplacing(source: Path, target: Path) {
        try {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
