package dev.akkord.data.sources

import dev.akkord.core.Chapter
import dev.akkord.core.ChapterPayload
import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import dev.akkord.core.MangaFormat
import dev.akkord.core.RightsStatus
import dev.akkord.data.Http
import dev.akkord.data.Media
import dev.akkord.data.epub.Epub
import dev.akkord.data.epub.EpubParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.parser.Parser
import java.net.URI
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap

/**
 * Standard Ebooks — аккуратно свёрстанные общественные книги на английском.
 *
 * Каталог и поиск — HTML, свежие поступления — Atom-фид. Книга скачивается
 * один раз в EPUB и дальше читается локально, поэтому интернет нужен только
 * при первом открытии тайтла.
 */
class StandardEbooksSource : Source {

    override val id = "standardebooks"
    override val name = "Standard Ebooks"
    override val lang = "en"
    override val siteUrl = "https://standardebooks.org"
    override val description =
        "Общественное достояние в современной вёрстке: обложки, предисловия, " +
            "аккуратные главы. EPUB скачивается один раз и читается локально."
    override val kinds = setOf(ContentKind.BOOK)

    private val cache = ConcurrentHashMap<String, List<Epub.Part>>()

    override suspend fun popular(page: Int): List<Manga> = withContext(Dispatchers.IO) {
        catalog("$siteUrl/ebooks?page=${page + 1}")
    }

    override suspend fun latest(page: Int): List<Manga> = withContext(Dispatchers.IO) {
        feed().drop(page * 50).take(50)
    }

    override suspend fun search(query: String, page: Int): List<Manga> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext popular(page)
        val q = java.net.URLEncoder.encode(query, "UTF-8")
        catalog("$siteUrl/ebooks?query=$q&page=${page + 1}")
    }

    override suspend fun chapters(manga: Manga): List<Chapter> = withContext(Dispatchers.IO) {
        val parts = partsOf(manga)
        parts.mapIndexed { i, part ->
            Chapter(
                id = "${manga.id}/$i",
                mangaId = manga.id,
                url = "${manga.url}#$i",
                name = part.title,
                number = (i + 1).toDouble(),
                pageCount = part.blocks.size,
            )
        }
    }

    override suspend fun load(chapter: Chapter): ChapterPayload = withContext(Dispatchers.IO) {
        val index = chapter.url.substringAfterLast('#').toIntOrNull() ?: 0
        val path = chapter.url.substringBeforeLast('#')
        val manga = Manga(
            id = chapter.mangaId,
            sourceId = id,
            url = path,
            title = "",
            kind = ContentKind.BOOK,
                format = MangaFormat.BOOK,
        )
        val parts = partsOf(manga)
        val part = parts.getOrNull(index) ?: throw SourceUnavailable("Глава не найдена в книге")
        ChapterPayload(ContentKind.BOOK, blocks = part.blocks)
    }

    override suspend fun details(manga: Manga): Manga? = withContext(Dispatchers.IO) {
        runCatching {
            val url = "$siteUrl${manga.url}"
            val doc = Jsoup.parse(Http.text(url), url)
            val title = doc.selectFirst("h1")?.text()?.trim()?.takeIf { it.isNotBlank() } ?: manga.title
            val author = doc.selectFirst("p.author")?.text()?.trim()?.takeIf { it.isNotBlank() }
            val description = doc.selectFirst("meta[name=description]")?.attr("content")
                ?.trim()?.takeIf { it.isNotBlank() }
            val cover = doc.selectFirst("img")?.let { img ->
                img.absUrl("src").ifBlank { img.attr("src") }
            }?.takeIf { it.startsWith("http") }
            manga.copy(
                title = title,
                author = author ?: manga.author,
                description = description ?: manga.description,
                coverUrl = cover ?: manga.coverUrl,
            )
        }.getOrNull()
    }

    override fun mangaUrl(manga: Manga): String = "$siteUrl${manga.url}"

    // ------------------------------------------------------------- каталог

    private fun catalog(url: String): List<Manga> {
        val doc = Jsoup.parse(Http.text(url), url)
        return doc.select("ol.ebooks-list li, li[typeof=schema:Book]").mapNotNull { li ->
            val path = li.attr("about").ifBlank {
                li.selectFirst("a[property=schema:url]")?.attr("href").orEmpty()
            }.substringBefore('?').substringBefore('#')
            if (path.isBlank()) return@mapNotNull null
            val title = li.selectFirst("p:not(.author) span[property=schema:name]")?.text()?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: li.selectFirst("span[property=schema:name]")?.text()?.trim()
                ?: return@mapNotNull null
            val author = li.selectFirst("p.author span[property=schema:name]")?.text()?.trim()
                ?.takeIf { it.isNotBlank() }
            val img = li.selectFirst("img")
            val cover = img?.let {
                it.absUrl("src").ifBlank { it.attr("src") }
                    .ifBlank { it.absUrl("data-src").ifBlank { it.attr("data-src") } }
            }?.takeIf { it.startsWith("http") }
            Manga(
                id = "standardebooks:$path",
                sourceId = id,
                url = path,
                title = title,
                author = author,
                kind = ContentKind.BOOK,
                format = MangaFormat.BOOK,
                rightsStatus = RightsStatus.PUBLIC_DOMAIN_US,
                rightsNote = "Standard Ebooks подготавливает произведения, считающиеся общественным достоянием в США. Проверь срок охраны в своей стране.",
                rightsUrl = "$siteUrl$path",
                coverUrl = cover,
            )
        }.distinctBy { it.id }
    }

    private fun feed(): List<Manga> {
        val xml = Http.text("$siteUrl/feeds/atom/new-releases")
        val doc = Jsoup.parse(xml, siteUrl, Parser.xmlParser())
        return doc.select("entry").mapNotNull { entry ->
            val idUrl = entry.selectFirst("id")?.text()?.trim().orEmpty()
            val path = runCatching { URI(idUrl).path }.getOrNull()
                ?.takeIf { it.startsWith("/ebooks/") }
                ?: return@mapNotNull null
            val title = entry.selectFirst("title")?.text()?.trim()?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            val author = entry.selectFirst("author > name")?.text()?.trim()?.takeIf { it.isNotBlank() }
            val summary = entry.selectFirst("summary")?.text()?.trim()?.takeIf { it.isNotBlank() }
            val cover = entry.getElementsByTag("media:thumbnail").firstOrNull()
                ?.attr("url")?.takeIf { it.startsWith("http") }
            Manga(
                id = "standardebooks:$path",
                sourceId = id,
                url = path,
                title = title,
                author = author,
                description = summary,
                kind = ContentKind.BOOK,
                format = MangaFormat.BOOK,
                rightsStatus = RightsStatus.PUBLIC_DOMAIN_US,
                rightsNote = "Standard Ebooks подготавливает произведения, считающиеся общественным достоянием в США. Проверь срок охраны в своей стране.",
                rightsUrl = "$siteUrl$path",
                coverUrl = cover,
            )
        }.distinctBy { it.id }
    }

    // --------------------------------------------------------------- книга

    private fun partsOf(manga: Manga): List<Epub.Part> = cache.computeIfAbsent(manga.id) {
        val path = manga.url.ifBlank { manga.id.removePrefix("standardebooks:") }
        val dir = Media.root.resolve("books")
        Files.createDirectories(dir)
        val file = dir.resolve("standardebooks-${Media.sha1(path)}.epub")
        if (!isEpubFile(file)) {
            val pageUrl = "$siteUrl$path"
            val doc = Jsoup.parse(Http.text(pageUrl), pageUrl)
            val epubUrl = doc.select("a[href*=downloads][href$=.epub]")
                .map { it.absUrl("href").ifBlank { it.attr("href") } }
                .firstOrNull { it.startsWith("http") && !it.contains("advanced") && !it.contains("kepub") }
                ?: throw SourceUnavailable("Standard Ebooks не предложил EPUB для этой книги")
            // Без source=download сайт отдаёт HTML-страницу «Загрузка началась».
            val bytes = Http.bytes(withDownloadSource(epubUrl))
            if (!isEpubBytes(bytes)) {
                throw SourceUnavailable(
                    "Standard Ebooks вернул веб-страницу вместо EPUB. Попробуй открыть книгу позже.",
                )
            }
            val tmp = dir.resolve(file.fileName.toString() + ".tmp")
            Files.write(tmp, bytes)
            Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        }
        EpubParser.parse(file).parts
    }

    internal fun withDownloadSource(url: String): String =
        if (url.contains("source=download")) url
        else url + (if (url.contains("?")) "&" else "?") + "source=download"

    private fun isEpubFile(file: java.nio.file.Path): Boolean = runCatching {
        if (Files.size(file) < 1024) return@runCatching false
        Files.newInputStream(file).use { input ->
            val magic = ByteArray(4)
            input.read(magic) == 4 && isEpubBytes(magic)
        }
    }.getOrDefault(false)

    internal fun isEpubBytes(bytes: ByteArray): Boolean =
        bytes.size >= 4 &&
            bytes[0] == 0x50.toByte() &&
            bytes[1] == 0x4B.toByte() &&
            bytes[2] == 0x03.toByte() &&
            bytes[3] == 0x04.toByte()
}
