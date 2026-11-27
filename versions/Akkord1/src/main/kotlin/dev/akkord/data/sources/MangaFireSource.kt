package dev.akkord.data.sources

import dev.akkord.core.Chapter
import dev.akkord.core.ChapterNumbers
import dev.akkord.core.ChapterPayload
import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import dev.akkord.core.MangaStatus
import dev.akkord.core.detectMangaFormat
import dev.akkord.data.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.net.URLEncoder

/** MangaFire: HTML-каталог, карточки тайтлов и страницы чтения. */
class MangaFireSource : Source {

    override val id = "mangafire"
    override val name = "MangaFire"
    override val lang = "multi"
    override val siteUrl = "https://mangafire.cc"
    override val description =
        "Каталог Manga, Manhwa и Manhua. Поиск запрашивает все три типа, а карточки читают тип с сайта."
    override val kinds = setOf(ContentKind.MANGA)

    override suspend fun popular(page: Int): List<Manga> = withContext(Dispatchers.IO) {
        val url = if (page == 0) siteUrl else "$siteUrl/updated?page=${page + 1}"
        parseMangaList(fetch(url)).take(24)
    }

    override suspend fun latest(page: Int): List<Manga> = withContext(Dispatchers.IO) {
        parseMangaList(fetch("$siteUrl/updated?page=${page + 1}")).take(24)
    }

    override suspend fun search(query: String, page: Int): List<Manga> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext popular(page)
        val encoded = URLEncoder.encode(query, "UTF-8")
        val allFormats = "type%5B%5D=manga&type%5B%5D=manhwa&type%5B%5D=manhua"
        val requests = listOf(
            "$siteUrl/filter?keyword=$encoded&$allFormats&page=${page + 1}" to false,
            "$siteUrl/search?keyword=$encoded&$allFormats&page=${page + 1}" to false,
            "$siteUrl/search?q=$encoded&$allFormats&page=${page + 1}" to false,
            "$siteUrl/filter?keyword=$encoded&page=${page + 1}" to false,
            "$siteUrl/search?keyword=$encoded&page=${page + 1}" to false,
            "$siteUrl/filter?keyword=$encoded&$allFormats" to true,
            "$siteUrl/filter?keyword=$encoded" to true,
        )
        var lastError: Throwable? = null
        for ((url, needsLocalPaging) in requests) {
            val result = runCatching { parseMangaList(fetch(url)) }
            if (result.isSuccess && result.getOrDefault(emptyList()).isNotEmpty()) {
                val items = result.getOrThrow()
                return@withContext if (needsLocalPaging) items.drop(page * 24).take(24) else items.take(24)
            }
            lastError = result.exceptionOrNull() ?: lastError
        }
        if (lastError != null) throw SourceUnavailable("MangaFire не смог выполнить поиск: ${lastError.message}", lastError)
        emptyList()
    }

    override suspend fun chapters(manga: Manga): List<Chapter> = withContext(Dispatchers.IO) {
        parseChapters(fetch(mangaUrl(manga)), manga)
    }

    override suspend fun load(chapter: Chapter): ChapterPayload = withContext(Dispatchers.IO) {
        val images = parsePages(fetch(chapterUrl(chapter) ?: "$siteUrl${chapter.url}"))
        if (images.isEmpty()) throw SourceUnavailable("MangaFire не отдал изображения главы")
        ChapterPayload(ContentKind.MANGA, images = images)
    }

    override suspend fun details(manga: Manga): Manga? = withContext(Dispatchers.IO) {
        runCatching { parseDetails(fetch(mangaUrl(manga)), manga) }.getOrNull()
    }

    override fun mangaUrl(manga: Manga): String = "$siteUrl${manga.url}"

    override fun chapterUrl(chapter: Chapter): String = "$siteUrl${chapter.url}"

    internal fun parseMangaList(doc: Document): List<Manga> {
        val found = LinkedHashMap<String, Manga>()
        for (a in doc.select("a[href*=/manga/]") ) {
            val rawHref = a.attr("href").substringBefore('?').substringBefore('#')
            val path = runCatching { java.net.URI(rawHref).path }.getOrNull()
                ?.takeIf { it.contains("/manga/") }
                ?: rawHref.takeIf { it.startsWith("/manga/") }
                ?: continue
            val cleanPath = path.trimEnd('/')
            if (cleanPath.count { it == '/' } != 2) continue
            val image = a.selectFirst("img")
            val container = a.parents().firstOrNull { parent ->
                parent.select("a[href*=/manga/]").size in 1..2 && parent.text().length < 900
            } ?: a.parent() ?: a
            val title = a.text().trim().ifBlank {
                image?.attr("alt")?.removePrefix("Image:")?.trim().orEmpty()
            }.ifBlank {
                image?.attr("title")?.trim().orEmpty()
            }.ifBlank {
                path.substringAfterLast('-').replace('-', ' ').replaceFirstChar { it.uppercase() }
            }
            val cover = image?.let { img ->
                img.absUrl("data-src").ifBlank { img.absUrl("src") }
                    .ifBlank { img.attr("data-src").ifBlank { img.attr("src") } }
            }?.takeIf { it.startsWith("http") }
            val statusText = container.text().lowercase()
            found.putIfAbsent(
                cleanPath,
                Manga(
                    id = "mangafire:$cleanPath",
                    sourceId = id,
                    url = cleanPath,
                    title = title,
                    status = statusOf(statusText),
                    kind = ContentKind.MANGA,
                    format = detectMangaFormat(statusText),
                    coverUrl = cover,
                ),
            )
        }
        return found.values.toList()
    }

    internal fun parseDetails(doc: Document, manga: Manga): Manga {
        val title = doc.selectFirst("h1")?.text()?.trim()?.takeIf { it.isNotBlank() } ?: manga.title
        val description = doc.selectFirst("meta[name=description]")?.attr("content")
            ?.trim()?.takeIf { it.isNotBlank() }
            ?: doc.selectFirst("#synopsis, .description, .content")?.text()?.trim()?.takeIf { it.isNotBlank() }
        val author = doc.select("a[href*=/author/]").firstOrNull()?.text()?.trim()
            ?.takeIf { it.isNotBlank() }
        val cover = doc.select("img").firstOrNull { img ->
            val src = img.absUrl("src").ifBlank { img.attr("src") }
            src.contains("brzimg", true)
        }?.let { img -> img.absUrl("src").ifBlank { img.attr("src") } }
        val text = doc.text().lowercase()
        val genres = doc.select("a[href*=/genre/]").map { it.text().trim() }
            .filter { it.isNotBlank() }.distinct().take(12)
        val typeText = doc.select("*").firstOrNull { it.ownText().trim().startsWith("Type:", true) }
            ?.ownText().orEmpty()
        return manga.copy(
            title = title,
            author = author ?: manga.author,
            description = description ?: manga.description,
            genres = genres.ifEmpty { manga.genres },
            status = statusOf(text).takeUnless { it == MangaStatus.UNKNOWN } ?: manga.status,
            format = detectMangaFormat(
                typeText + " " + genres.joinToString(" "),
            ).takeIf { it != dev.akkord.core.MangaFormat.UNKNOWN } ?: manga.format,
            coverUrl = cover?.takeIf { it.startsWith("http") } ?: manga.coverUrl,
        )
    }

    internal fun parseChapters(doc: Document, manga: Manga): List<Chapter> {
        val links = doc.select("a[href^=/read/]").toList()
            .filter { it.attr("href").contains("/en/") }
            .ifEmpty { doc.select("a[href^=/read/]") }
        val seen = HashSet<String>()
        val chapters = links.mapNotNull { a ->
            val path = a.attr("href").substringBefore('?').substringBefore('#')
            if (path.isBlank() || !seen.add(path)) return@mapNotNull null
            val name = a.text().trim().ifBlank { a.attr("title").trim() }
            if (name.isBlank()) return@mapNotNull null
            val parsed = ChapterNumbers.parse(name)
            val number = parsed.chapter.takeIf { it >= 0 } ?: (seen.size).toDouble()
            Chapter(
                id = "${manga.id}:$path",
                mangaId = manga.id,
                url = path,
                name = name,
                number = number,
                volume = parsed.volume,
            )
        }
        return chapters.distinctBy { it.id }.sortedWith(compareBy({ it.volume }, { it.number }, { it.name }))
    }

    internal fun parsePages(doc: Document): List<String> = doc.select("img")
        .mapNotNull { img ->
            val url = img.absUrl("data-src").ifBlank { img.absUrl("data-lazy-src") }
                .ifBlank { img.absUrl("src") }
                .ifBlank { img.attr("data-src").ifBlank { img.attr("data-lazy-src").ifBlank { img.attr("src") } } }
                .trim()
            val alt = img.attr("alt").lowercase()
            url.takeIf { it.startsWith("http") && (it.contains("brzimg", true) || alt.contains("chapter")) }
        }
        .distinct()

    private fun fetch(url: String): Document {
        val response = try {
            Http.textWithMeta(url)
        } catch (t: Throwable) {
            throw SourceUnavailable("MangaFire не ответил: ${t.message ?: "ошибка сети"}", t)
        }
        if (!response.contentType.contains("html", true) && !response.body.trimStart().startsWith("<")) {
            throw SourceUnavailable("MangaFire вернул неожиданный формат страницы")
        }
        return Jsoup.parse(response.body, url)
    }

    private fun statusOf(value: String): MangaStatus = when {
        value.contains("completed") || value.contains("finished") -> MangaStatus.COMPLETED
        value.contains("ongoing") || value.contains("publishing") -> MangaStatus.ONGOING
        value.contains("hiatus") -> MangaStatus.ON_HIATUS
        value.contains("cancelled") || value.contains("canceled") -> MangaStatus.CANCELLED
        else -> MangaStatus.UNKNOWN
    }
}
