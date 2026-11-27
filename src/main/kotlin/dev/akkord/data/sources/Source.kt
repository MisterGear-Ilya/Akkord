package dev.akkord.data.sources

import dev.akkord.core.Chapter
import dev.akkord.core.ChapterPayload
import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import dev.akkord.core.MangaFormat
import dev.akkord.data.web.WebImporter

/**
 * Источник контента. Набор методов повторяет то, что Mihon требует от
 * Mihon-совместимого источника: каталог (популярное/последнее/поиск), список
 * глав и загрузка главы. Сами веб-сайты подключаются расширениями через Suwayomi.
 */
interface Source {
    val id: String
    val name: String
    val lang: String
    val description: String
    val kinds: Set<ContentKind>

    /** Форматы, которых заведомо нет в каталоге этого источника. */
    val unsupportedFormats: Set<MangaFormat> get() = emptySet()

    /** Страница сайта, которую можно открыть в браузере. Для локальной папки — пусто. */
    val siteUrl: String get() = ""

    /** Локальные источники работают без интернета. */
    val online: Boolean get() = id != "local"

    suspend fun popular(page: Int = 0): List<Manga>
    suspend fun latest(page: Int = 0): List<Manga> = popular(page)
    suspend fun search(query: String, page: Int = 0): List<Manga>
    suspend fun chapters(manga: Manga): List<Chapter>
    suspend fun load(chapter: Chapter): ChapterPayload

    /** Догружает описание/обложку/статус, если каталог отдал не всё. */
    suspend fun details(manga: Manga): Manga? = null

    /** Ссылка на тайтл на сайте источника. */
    fun mangaUrl(manga: Manga): String? =
        siteUrl.takeIf { it.isNotBlank() }

    /** Ссылка на главу на сайте источника. */
    fun chapterUrl(chapter: Chapter): String? = null
}


/** Источник умеет применять фильтр формата на стороне собственного API. */
interface FormatAwareSource {
    suspend fun popularByFormat(page: Int, format: MangaFormat): List<Manga>
    suspend fun searchByFormat(query: String, page: Int, format: MangaFormat): List<Manga>
}

/** Источник не фильтрует формат на сервере, но надёжно возвращает его в метаданных. */
interface FormatMetadataSource

/**
 * SearchByFormat может отфильтровать обычную страницу поиска локально и вернуть
 * пустой список, хотя на следующих исходных страницах ещё есть совпадения.
 */
interface ContinueFormatSearchOnEmpty

/** Понятная пользователю причина, почему источник не ответил. */
class SourceUnavailable(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Виртуальный источник для произведений, добавленных по ссылке.
 * Каталога у него нет: главы уже лежат в библиотеке, а содержимое
 * загружается с исходной страницы.
 */
object WebLinkSource : Source {
    override val id: String = WebImporter.WEB_SOURCE_ID
    override val name: String = "Ссылка"
    override val lang: String = "*"
    override val description: String = "Книги и манга, добавленные по URL"
    override val kinds: Set<ContentKind> = setOf(ContentKind.BOOK, ContentKind.MANGA)
    override val online: Boolean = true

    override suspend fun popular(page: Int): List<Manga> = emptyList()
    override suspend fun search(query: String, page: Int): List<Manga> = emptyList()
    override suspend fun chapters(manga: Manga): List<Chapter> = emptyList()
    override suspend fun load(chapter: Chapter): ChapterPayload = WebImporter.load(chapter.url)
    override fun mangaUrl(manga: Manga): String? = manga.url.takeIf { it.isNotBlank() }
    override fun chapterUrl(chapter: Chapter): String? = chapter.url.takeIf { it.isNotBlank() }
}

object Sources {
    val local = LocalSource()
    val remanga = RemangaSource()
    val mangaPill = MangaPillSource()
    val mangaFire = MangaFireSource()
    val mangaDex = MangaDexSource()
    val mangaLib = MangaLibSource()
    val gutenberg = GutenbergSource()
    val standardEbooks = StandardEbooksSource()
    val wikisource = WikisourceSource("ru")
    val wikisourceEn = WikisourceSource("en")
    val internetArchive = InternetArchiveSource()
    val webLink = WebLinkSource

    /**
     * Каталог источников для экрана «Источники», поиска и обложек.
     * Сначала локальные файлы, затем встроенные адаптеры сайтов, затем книги и
     * расширения Mihon. Пользовательские API тоже попадают сюда.
     */
    fun all(
        customConfigs: List<CustomApiConfig> = emptyList(),
        suwayomiBaseUrl: String = "http://127.0.0.1:4567",
        suwayomiSources: List<SuwayomiSourceInfo> = emptyList(),
        senkuroBearerToken: String = "",
    ): List<Source> = buildList {
        val hasComXExtension = suwayomiSources.any(ComXSource::matches)
        val hasMangaFireExtension = suwayomiSources.any { info ->
            info.enabled && listOf(info.id, info.name, info.homeUrl).any {
                it.contains("mangafire", ignoreCase = true) ||
                    it.contains("manga-fire", ignoreCase = true)
            }
        }
        fun isMangaLibExtension(info: SuwayomiSourceInfo): Boolean =
            info.name.contains("mangalib", ignoreCase = true) ||
                info.homeUrl.contains("mangalib", ignoreCase = true) ||
                info.homeUrl.contains("cdnlibs.org", ignoreCase = true)
        fun isSenkuroExtension(info: SuwayomiSourceInfo): Boolean =
            info.name.contains("senkuro", ignoreCase = true) ||
                info.homeUrl.contains("senkuro.com", ignoreCase = true) ||
                info.homeUrl.contains("senkuro.me", ignoreCase = true)
        fun isCoveredByDirectAdapter(info: SuwayomiSourceInfo): Boolean {
            val identity = "${info.name} ${info.homeUrl}".lowercase().replace(Regex("[^a-z0-9а-я]+"), "")
            return ComXSource.matches(info) || isMangaLibExtension(info) || isSenkuroExtension(info) ||
                listOf("mangadex", "mangapill", "remanga").any { identity.contains(it) }
        }
        add(local)
        add(remanga)
        add(mangaPill)
        if (!hasMangaFireExtension) add(mangaFire)
        add(mangaDex)
        add(mangaLib)
        add(SenkuroSource(senkuroBearerToken))
        add(gutenberg)
        add(standardEbooks)
        add(wikisource)
        add(wikisourceEn)
        add(internetArchive)
        if (hasComXExtension) {
            suwayomiSources.firstOrNull(ComXSource::matches)?.let { add(ComXSource(it.id)) }
        } else {
            add(ComXSource())
        }
        addAll(customConfigs.map { CustomApiSource(it) })
        addAll(
            suwayomiSources.filterNot(::isCoveredByDirectAdapter)
                .map { info -> SuwayomiSource(info, suwayomiBaseUrl, senkuroBearerToken) },
        )
    }.distinctBy { it.id }

    /** Старые записи библиотеки должны открываться, даже если источник скрыт из каталога. */
    fun byId(
        id: String,
        customConfigs: List<CustomApiConfig> = emptyList(),
        suwayomiBaseUrl: String = "http://127.0.0.1:4567",
        suwayomiSources: List<SuwayomiSourceInfo> = emptyList(),
        senkuroBearerToken: String = "",
    ): Source? = all(customConfigs, suwayomiBaseUrl, suwayomiSources, senkuroBearerToken).firstOrNull { it.id == id }
        ?: suwayomiSources.firstOrNull { "suwayomi:${it.id}" == id }
            ?.let { SuwayomiSource(it, suwayomiBaseUrl, senkuroBearerToken) }
        ?: customConfigs.firstOrNull { "custom-${it.id}" == id }?.let { CustomApiSource(it) }
        ?: WebLinkSource.takeIf { id == WebLinkSource.id }
        ?: ComXSource().takeIf { id == ComXSource.DIRECT_ID }
        ?: MangaFireSource().takeIf { id == MangaFireSource().id }
}
