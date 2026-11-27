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
import java.time.Duration

/**
 * MangaPill — англоязычная манга с прямыми страницами в JPEG.
 *
 * У сайта нет API, зато стабильная HTML-разметка. Парсеры вынесены в
 * internal-функции: их можно проверять на сохранённых страницах без сети.
 */
class MangaPillSource : Source, FormatMetadataSource {

    override val id = "mangapill"
    override val name = "MangaPill"
    override val lang = "en"
    override val siteUrl = "https://mangapill.com"
    override val description =
        "Англоязычный каталог манги. Сайт объявил, что больше не поддерживает манхву, " +
            "поэтому манхву нужно искать в MangaDex, Remanga и MangaFire."
    override val kinds = setOf(ContentKind.MANGA)
    override val unsupportedFormats = setOf(dev.akkord.core.MangaFormat.MANHWA)

    override suspend fun popular(page: Int): List<Manga> = withContext(Dispatchers.IO) {
        val doc = fetch("$siteUrl/search?q=&type=manga&page=${page + 1}")
        parseMangaList(doc, siteUrl)
    }

    override suspend fun latest(page: Int): List<Manga> = withContext(Dispatchers.IO) {
        val doc = fetch("$siteUrl/chapters?page=${page + 1}")
        parseMangaList(doc, siteUrl)
    }

    override suspend fun search(query: String, page: Int): List<Manga> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext popular(page)
        val q = java.net.URLEncoder.encode(query, "UTF-8")
        val doc = fetch("$siteUrl/search?q=$q&type=manga&page=${page + 1}")
        parseMangaList(doc, siteUrl)
    }

    override suspend fun chapters(manga: Manga): List<Chapter> = withContext(Dispatchers.IO) {
        val doc = fetch("$siteUrl${manga.url}")
        parseChapters(doc, manga)
    }

    override suspend fun load(chapter: Chapter): ChapterPayload = withContext(Dispatchers.IO) {
        val doc = fetch("$siteUrl${chapter.url}")
        val images = parsePages(doc)
        if (images.isEmpty()) throw SourceUnavailable("MangaPill не отдал страницы главы")
        ChapterPayload(ContentKind.MANGA, images = images)
    }

    override suspend fun details(manga: Manga): Manga? = withContext(Dispatchers.IO) {
        runCatching {
            val doc = fetch("$siteUrl${manga.url}")
            parseDetails(doc, manga)
        }.getOrNull()
    }

    override fun mangaUrl(manga: Manga): String = "$siteUrl${manga.url}"
    override fun chapterUrl(chapter: Chapter): String = "$siteUrl${chapter.url}"

    // ------------------------------------------------------------ HTML-парсеры

    internal fun parseMangaList(doc: Document, base: String): List<Manga> {
        val seen = LinkedHashMap<String, Manga>()
        for (anchor in doc.select("a[href^=/manga/]")) {
            val href = anchor.attr("href").substringBefore('?').substringBefore('#')
            if (href.isBlank() || href.count { it == '/' } < 2) continue
            val id = "mangapill:$href"
            if (id in seen) continue
            val container = anchor.parent() ?: anchor
            val img = anchor.selectFirst("img") ?: container.selectFirst("img")
            val title = container.selectFirst("div.font-black, div.font-bold, div.line-clamp-2")
                ?.text()?.trim()?.takeIf { it.isNotBlank() }
                ?: img?.attr("alt")?.trim()?.takeIf { it.isNotBlank() }
                ?: anchor.attr("title").trim().takeIf { it.isNotBlank() }
                ?: anchor.text().trim().takeIf { it.isNotBlank() }
                ?: titleFromSlug(href)
            val cover = img?.let { imageUrl(it) }
            val badges = container.select("div.text-xs.leading-5").map { it.text().lowercase() }
            val status = when {
                "finished" in badges || "completed" in badges -> MangaStatus.COMPLETED
                "publishing" in badges || "ongoing" in badges -> MangaStatus.ONGOING
                "hiatus" in badges -> MangaStatus.ON_HIATUS
                "cancelled" in badges -> MangaStatus.CANCELLED
                else -> MangaStatus.UNKNOWN
            }
            val genres = container.select("div.text-xs.leading-5.bg-card").map { it.text().trim() }
                .filter { it.isNotBlank() && it.length < 32 }
                .distinct()
                .take(8)
            seen[id] = Manga(
                id = id,
                sourceId = this.id,
                url = href,
                title = title,
                genres = genres,
                status = status,
                kind = ContentKind.MANGA,
                format = detectMangaFormat(genres.joinToString(" ")).takeIf {
                    it != dev.akkord.core.MangaFormat.UNKNOWN
                } ?: dev.akkord.core.MangaFormat.MANGA,
                coverUrl = cover,
            )
        }
        return seen.values.toList()
    }

    internal fun parseDetails(doc: Document, manga: Manga): Manga {
        val title = doc.selectFirst("h1")?.text()?.trim()?.takeIf { it.isNotBlank() } ?: manga.title
        val description = doc.selectFirst("p.text--secondary")?.text()?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: doc.selectFirst("meta[name=description]")?.attr("content")?.trim()?.takeIf { it.isNotBlank() }
        val statusText = labelValue(doc, "Status")
        val status = when {
            statusText == null -> manga.status
            statusText.contains("finished", true) || statusText.contains("completed", true) -> MangaStatus.COMPLETED
            statusText.contains("publishing", true) || statusText.contains("ongoing", true) -> MangaStatus.ONGOING
            statusText.contains("hiatus", true) -> MangaStatus.ON_HIATUS
            statusText.contains("cancelled", true) -> MangaStatus.CANCELLED
            else -> manga.status
        }
        val genres = doc.select("a[href^=/search?genre=]").map { it.text().trim() }
            .filter { it.isNotBlank() }
            .distinct()
        val cover = doc.selectFirst("img")?.let { imageUrl(it) } ?: manga.coverUrl
        return manga.copy(
            title = title,
            description = description,
            genres = genres.ifEmpty { manga.genres },
            status = status,
            coverUrl = cover,
            format = detectMangaFormat(doc.select(".info, .meta, .type").text() + " " + genres.joinToString(" "))
                .takeIf { it != dev.akkord.core.MangaFormat.UNKNOWN } ?: manga.format,
        )
    }

    internal fun parseChapters(doc: Document, manga: Manga): List<Chapter> {
        val out = ArrayList<Chapter>()
        val seen = HashSet<String>()
        for (a in doc.select("div[data-filter-list] a[href^=/chapters/], a[href^=/chapters/]")) {
            val href = a.attr("href").substringBefore('?').substringBefore('#')
            if (href.isBlank() || !seen.add(href)) continue
            val title = a.attr("title").trim().ifBlank { a.text().trim() }
            val parsed = ChapterNumbers.parse(title)
            val number = parsed.chapter.takeIf { it >= 0 } ?: (out.size + 1).toDouble()
            out += Chapter(
                id = "mangapill:${manga.url}#${href.substringAfterLast('/')}",
                mangaId = manga.id,
                url = href,
                name = title.ifBlank { ChapterNumbers.title(number, parsed.volume) },
                number = number,
                volume = parsed.volume,
                scanlator = null,
                pageCount = 0,
            )
        }
        return out.sortedWith(compareBy({ it.volume }, { it.number }, { it.name }))
    }

    internal fun parsePages(doc: Document): List<String> =
        doc.select("picture img, chapter-page img, .js-page img, img.js-page, img[data-src]")
            .mapNotNull { img -> imageUrl(img) }
            .filter { it.startsWith("http://") || it.startsWith("https://") }
            .distinct()

    // ------------------------------------------------------------- служебное

    private fun fetch(url: String): Document {
        val reply = try {
            Http.textWithMeta(url, timeout = Duration.ofSeconds(7))
        } catch (t: Exception) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            if (t is InterruptedException) Thread.currentThread().interrupt()
            throw SourceUnavailable("MangaPill не ответил за 7 секунд: ${t.message ?: "ошибка сети"}", t)
        }
        if (reply.contentType.contains("json", true)) {
            throw SourceUnavailable("MangaPill вернул JSON вместо страницы — сайт изменился")
        }
        return Jsoup.parse(reply.body, url)
    }

    private fun imageUrl(img: org.jsoup.nodes.Element): String? {
        val raw = img.absUrl("data-src").ifBlank { img.attr("data-src") }
            .ifBlank { img.absUrl("src").ifBlank { img.attr("src") } }
            .trim()
        if (raw.isBlank()) return null
        return when {
            raw.startsWith("http") -> raw
            raw.startsWith("//") -> "https:$raw"
            raw.startsWith("/") -> "$siteUrl$raw"
            else -> raw
        }
    }

    private fun labelValue(doc: Document, label: String): String? =
        doc.select("label").firstOrNull { it.text().equals(label, ignoreCase = true) }
            ?.parent()
            ?.selectFirst("div")
            ?.text()
            ?.trim()
            ?.takeIf { it.isNotBlank() }

    private fun titleFromSlug(href: String): String =
        href.trimEnd('/').substringAfterLast('/')
            .split('-', '_')
            .joinToString(" ") { part ->
                if (part.length <= 2 && part.lowercase() in setOf("of", "to", "in", "no", "on")) part
                else part.replaceFirstChar { it.uppercase() }
            }
            .ifBlank { "MangaPill" }
}
