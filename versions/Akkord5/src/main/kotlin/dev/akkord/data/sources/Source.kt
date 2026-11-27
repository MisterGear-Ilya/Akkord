package dev.akkord.data.sources

import dev.akkord.core.Chapter
import dev.akkord.core.ChapterPayload
import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import dev.akkord.core.MangaFormat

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

/** Понятная пользователю причина, почему источник не ответил. */
class SourceUnavailable(message: String, cause: Throwable? = null) : Exception(message, cause)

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
        add(local)
        add(remanga)
        add(mangaPill)
        add(mangaFire)
        add(mangaDex)
        add(mangaLib)
        add(SenkuroSource(senkuroBearerToken))
        add(gutenberg)
        add(standardEbooks)
        add(wikisource)
        add(wikisourceEn)
        add(internetArchive)
        if (!hasComXExtension) add(ComXSource())
        addAll(customConfigs.map { CustomApiSource(it) })
        addAll(
            suwayomiSources.map { info ->
                // Расширение Com-X не умеет решать защиту сайта в Suwayomi.
                // Подменяем его прямым адаптером, сохраняя id источника,
                // чтобы уже добавленные в библиотеку тайтлы открывались.
                if (ComXSource.matches(info)) ComXSource(info.id)
                else SuwayomiSource(info, suwayomiBaseUrl, senkuroBearerToken)
            },
        )
    }

    /** Старые записи библиотеки должны открываться, даже если источник скрыт из каталога. */
    fun byId(
        id: String,
        customConfigs: List<CustomApiConfig> = emptyList(),
        suwayomiBaseUrl: String = "http://127.0.0.1:4567",
        suwayomiSources: List<SuwayomiSourceInfo> = emptyList(),
        senkuroBearerToken: String = "",
    ): Source? = all(customConfigs, suwayomiBaseUrl, suwayomiSources, senkuroBearerToken).firstOrNull { it.id == id }
        ?: customConfigs.firstOrNull { "custom-${it.id}" == id }?.let { CustomApiSource(it) }
}
