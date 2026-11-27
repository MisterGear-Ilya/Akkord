package dev.akkord.data

import dev.akkord.audio.ChapterScore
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
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

@Serializable
data class Settings(
    val musicEnabled: Boolean = true,
    val volume: Float = 0.75f,
    /** Папка с личными треками. Пусто — используется синтез. */
    val musicLibraryRoot: String = "",
    /** Подставлять локальные треки вместо синтезированных мелодий. */
    val useLocalMusic: Boolean = true,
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
    val readerFontSize: Float = 19f,
    val lineHeight: Float = 1.6f,
    /** Режим чтения манги по умолчанию. */
    val readingMode: ReadingMode = ReadingMode.WEBTOON,
    /** Автосканирование локальной папки уже выполнялось. */
    val autoScanDone: Boolean = false,
    val customSources: List<CustomApiConfig> = emptyList(),
)

/** Включён ли источник в настройках. */
fun Settings.sourceEnabled(sourceId: String): Boolean = when (sourceId) {
    "local" -> true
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
    else -> if (sourceId.startsWith("suwayomi:")) onlineEnabled && suwayomiEnabled && suwayomiSources.any { "suwayomi:${it.id}" == sourceId && it.enabled }
        else onlineEnabled && customSources.firstOrNull { "custom-${it.id}" == sourceId }?.enabled == true
}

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
    val settings: Settings = Settings(),
)

class Store(private val dir: Path = Media.root) {

    private val file: Path = dir.resolve("db.json")

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
        allowSpecialFloatingPointValues = true
    }

    @Synchronized
    fun load(): AppState = runCatching {
        if (!Files.exists(file)) AppState()
        else json.decodeFromString(AppState.serializer(), Files.readString(file, Charsets.UTF_8))
    }.getOrElse { AppState() }

    @Synchronized
    fun save(state: AppState) {
        runCatching {
            Files.createDirectories(dir)
            val tmp = dir.resolve("db.json.tmp")
            Files.writeString(tmp, json.encodeToString(AppState.serializer(), state), Charsets.UTF_8)
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    fun path(): Path = file
}
