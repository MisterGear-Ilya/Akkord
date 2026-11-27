package dev.akkord.data.web

import dev.akkord.core.BlockType
import dev.akkord.core.Chapter
import dev.akkord.core.ChapterPayload
import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import dev.akkord.core.MangaFormat
import dev.akkord.core.MangaStatus
import dev.akkord.core.TextBlock
import dev.akkord.data.Http
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URI

/** Краткое описание того, что удалось достать из ссылки. */
data class LinkPreview(
    val url: String,
    val title: String,
    val author: String?,
    val kind: ContentKind,
    val coverUrl: String?,
    val chapters: List<LinkChapter>,
    val summary: String,
    val candidates: List<LinkCandidate> = emptyList(),
)

data class LinkCandidate(
    val title: String,
    val url: String,
    val coverUrl: String?,
    val kind: ContentKind?,
)

data class LinkChapter(
    val title: String,
    val url: String,
)

/**
 * Универсальный импорт по ссылке.
 *
 * Пользователь вставляет URL, а Akkord сам решает, что перед ним:
 * глава книги, страница манги или каталог глав. Текст и изображения
 * извлекаются эвристиками, без ручных селекторов.
 */
object WebImporter {
    private val chapterWords = Regex(
        "(глава|chapter|том|volume|часть|part|читать|read|next|следующ|предыдущ)",
        RegexOption.IGNORE_CASE,
    )
    private val chapterUrl = Regex("/(chapter|ch|read|view)/?[0-9]+", RegexOption.IGNORE_CASE)
    private val workUrl = Regex("/(manga|book|title|series|comic|ranobe|novel|library|work)/", RegexOption.IGNORE_CASE)
    private val imageUrl = Regex("\\.(png|jpe?g|webp|gif|avif)(\\?|#|$)", RegexOption.IGNORE_CASE)
    private val boilerplate = Regex(
        "(cookie|подпис|войти|вход|регистрац|реклам|коммент|поделит|share|subscribe|login|sign in|" +
            "copyright|все права|навигац|меню|поиск)",
        RegexOption.IGNORE_CASE,
    )
    private val badImage = Regex(
        "(logo|avatar|icon|sprite|banner|ads?|emoji|placeholder|pixel|spacer|button|badge)",
        RegexOption.IGNORE_CASE,
    )

    fun preview(rawUrl: String): LinkPreview {
        val url = normalizeUrl(rawUrl)
        val doc = fetch(url)
        val title = titleOf(doc).ifBlank { "Импорт по ссылке" }
        val author = authorOf(doc)
        val cover = coverOf(doc, url)
        val chapterLinks = extractChapters(doc, url)
        val candidates = discoverCandidates(doc, url)
        val textLength = readableText(doc).sumOf { it.length }
        val images = imageRefs(doc, url)
        val kind = when {
            chapterLinks.size >= 2 && textLength < 1500 -> if (images.size >= 3) ContentKind.MANGA else ContentKind.BOOK
            textLength >= 500 -> ContentKind.BOOK
            images.size >= 2 -> ContentKind.MANGA
            else -> ContentKind.BOOK
        }
        val chapters = if (chapterLinks.size >= 2) {
            chapterLinks
        } else {
            listOf(LinkChapter(title, url))
        }
        val summary = buildString {
            append(if (kind == ContentKind.BOOK) "Найдена книга" else "Найдена манга/комикс")
            if (chapters.size > 1) append(" · ${chapters.size} глав")
            if (candidates.isNotEmpty()) append(" · произведений на странице: ${candidates.size}")
            if (images.isNotEmpty()) append(" · изображений: ${images.size}")
            if (textLength > 0) append(" · текста: $textLength символов")
        }
        return LinkPreview(
            url = url,
            title = title.take(180),
            author = author?.take(120),
            kind = kind,
            coverUrl = cover,
            chapters = chapters,
            summary = summary,
            candidates = candidates,
        )
    }

    fun load(rawUrl: String): ChapterPayload {
        val url = normalizeUrl(rawUrl)
        val doc = fetch(url)
        val images = imageRefs(doc, url)
        val paragraphs = readableText(doc)
        val textLength = paragraphs.sumOf { it.length }
        return when {
            textLength >= 400 -> {
                val blocks = buildList {
                    titleOf(doc).takeIf { it.isNotBlank() }?.let { add(TextBlock(BlockType.HEADING, it)) }
                    paragraphs.forEach { add(TextBlock(BlockType.PARAGRAPH, it)) }
                }
                ChapterPayload(kind = ContentKind.BOOK, blocks = blocks)
            }
            images.size >= 2 -> ChapterPayload(kind = ContentKind.MANGA, images = images)
            textLength > 0 -> ChapterPayload(
                kind = ContentKind.BOOK,
                blocks = paragraphs.map { TextBlock(BlockType.PARAGRAPH, it) },
            )
            else -> throw IllegalArgumentException("На странице не найден текст или страницы для чтения")
        }
    }

    fun toLibrary(preview: LinkPreview): Pair<Manga, List<Chapter>> {
        val id = stableId(preview.url)
        val manga = Manga(
            id = id,
            sourceId = WEB_SOURCE_ID,
            url = preview.url,
            title = preview.title,
            author = preview.author,
            description = preview.summary,
            status = MangaStatus.UNKNOWN,
            kind = preview.kind,
            format = if (preview.kind == ContentKind.BOOK) MangaFormat.BOOK else MangaFormat.MANGA,
            coverUrl = preview.coverUrl,
        )
        val chapters = preview.chapters.mapIndexed { index, chapter ->
            Chapter(
                id = "$id-ch-${index + 1}",
                mangaId = id,
                url = chapter.url,
                name = chapter.title,
                number = (index + 1).toDouble(),
                sourceId = WEB_SOURCE_ID,
                pageCount = 0,
            )
        }
        return manga to chapters
    }

    const val WEB_SOURCE_ID = "web-link"

    private fun fetch(url: String): Document {
        val response = Http.textWithMeta(
            url,
            headers = mapOf(
                "Accept" to "text/html,application/xhtml+xml",
                "Accept-Language" to "ru,en;q=0.8",
            ),
        )
        require(response.contentType.contains("html", ignoreCase = true) || response.contentType.isBlank()) {
            "Ссылка ведёт не на HTML-страницу (${response.contentType.ifBlank { "неизвестный тип" }})"
        }
        return Jsoup.parse(response.body, url)
    }

    private fun normalizeUrl(raw: String): String {
        val clean = raw.trim()
        require(clean.isNotBlank()) { "Вставь ссылку" }
        val withScheme = if (clean.startsWith("http://", true) || clean.startsWith("https://", true)) {
            clean
        } else {
            "https://$clean"
        }
        require(withScheme.startsWith("http", true)) { "Нужна ссылка http:// или https://" }
        return withScheme
    }

    private fun stableId(url: String): String {
        val clean = url.substringBefore('#').trimEnd('/')
        return "web-${clean.hashCode().toUInt().toString(16)}"
    }

    private fun titleOf(doc: Document): String {
        val candidates = listOf(
            doc.selectFirst("meta[property=og:title]")?.attr("content"),
            doc.selectFirst("meta[name=twitter:title]")?.attr("content"),
            doc.selectFirst("h1")?.text(),
            doc.title(),
        )
        return candidates.firstOrNull { !it.isNullOrBlank() }
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            ?.substringBefore(" | ")
            ?.substringBefore(" — ")
            ?.take(180)
            .orEmpty()
    }

    private fun authorOf(doc: Document): String? = listOf(
        doc.selectFirst("meta[name=author]")?.attr("content"),
        doc.selectFirst("meta[property=book:author]")?.attr("content"),
        doc.selectFirst("[rel=author]")?.text(),
        doc.selectFirst(".author")?.text(),
    ).firstOrNull { !it.isNullOrBlank() }?.replace(Regex("\\s+"), " ")?.trim()?.take(120)

    private fun coverOf(doc: Document, baseUrl: String): String? = listOf(
        doc.selectFirst("meta[property=og:image]")?.attr("content"),
        doc.selectFirst("meta[name=twitter:image]")?.attr("content"),
        doc.selectFirst("img[itemprop=image]")?.attr("src"),
    ).firstOrNull { !it.isNullOrBlank() }?.let { absolute(baseUrl, it) }

    private fun discoverCandidates(doc: Document, baseUrl: String): List<LinkCandidate> {
        val host = runCatching { URI(baseUrl).host }.getOrNull()
        return doc.select("a[href]").mapNotNull { anchor ->
            val href = absolute(baseUrl, anchor.attr("href")) ?: return@mapNotNull null
            if (host != null) {
                val linkHost = runCatching { URI(href).host }.getOrNull()
                if (linkHost != null && linkHost != host) return@mapNotNull null
            }
            if (chapterUrl.containsMatchIn(href)) return@mapNotNull null
            val image = anchor.selectFirst("img")
            val rawTitle = anchor.text().replace(Regex("\\s+"), " ").trim()
                .ifBlank { anchor.attr("title") }
                .ifBlank { image?.attr("alt").orEmpty() }
                .replace(Regex("\\s+"), " ").trim()
            if (rawTitle.length !in 2..160) return@mapNotNull null
            if (boilerplate.containsMatchIn(rawTitle)) return@mapNotNull null
            if (chapterWords.containsMatchIn(rawTitle)) return@mapNotNull null
            val looksLikeWork = workUrl.containsMatchIn(href) || image != null
            if (!looksLikeWork) return@mapNotNull null
            val cover = image?.let { img ->
                listOf("data-src", "data-original", "data-lazy-src", "src")
                    .firstNotNullOfOrNull { attr -> img.attr(attr).takeIf { it.isNotBlank() } }
                    ?.let { absolute(baseUrl, it) }
            }
            val kind = when {
                Regex("(book|novel|ranobe|lib)/", RegexOption.IGNORE_CASE).containsMatchIn(href) -> ContentKind.BOOK
                Regex("(manga|comic|manhwa|manhua)/", RegexOption.IGNORE_CASE).containsMatchIn(href) -> ContentKind.MANGA
                else -> null
            }
            LinkCandidate(rawTitle, href, cover, kind)
        }.distinctBy { it.url }.take(60)
    }

    private fun extractChapters(doc: Document, baseUrl: String): List<LinkChapter> {
        val host = runCatching { URI(baseUrl).host }.getOrNull()
        return doc.select("a[href]").mapNotNull { anchor ->
            val href = absolute(baseUrl, anchor.attr("href")) ?: return@mapNotNull null
            if (host != null) {
                val linkHost = runCatching { URI(href).host }.getOrNull()
                if (linkHost != null && linkHost != host) return@mapNotNull null
            }
            val text = anchor.text().replace(Regex("\\s+"), " ").trim()
            val hay = "$text $href"
            val looksLikeChapter = chapterWords.containsMatchIn(hay) || chapterUrl.containsMatchIn(href)
            if (!looksLikeChapter || text.length > 140) return@mapNotNull null
            LinkChapter(text.ifBlank { "Глава" }, href)
        }.distinctBy { it.url }.take(200)
    }

    private fun readableText(doc: Document): List<String> {
        val selectors = listOf(
            "article p", "main p", ".chapter-content p", ".read-content p",
            ".entry-content p", ".prose p", "#content p", ".content p", "body p",
        )
        val parts = selectors
            .map { selector -> doc.select(selector) }
            .filter { it.isNotEmpty() }
            .maxByOrNull { elements -> elements.sumOf { it.text().length } }
            ?.map { it.text().replace(Regex("\\s+"), " ").trim() }
            .orEmpty()
            .filter { it.length >= 20 && !boilerplate.containsMatchIn(it) }
            .distinct()
        if (parts.size >= 2) return parts
        // Фолбэк: чистый текст страницы по строкам.
        return doc.body()?.wholeText()
            ?.split('\n')
            ?.map { it.replace(Regex("\\s+"), " ").trim() }
            ?.filter { it.length >= 40 && !boilerplate.containsMatchIn(it) }
            ?.distinct()
            .orEmpty()
    }

    private fun imageRefs(doc: Document, baseUrl: String): List<String> {
        return doc.select("img").mapNotNull { img ->
            val raw = listOf("data-src", "data-original", "data-lazy-src", "src")
                .firstNotNullOfOrNull { attr -> img.attr(attr).takeIf { it.isNotBlank() } }
                ?: return@mapNotNull null
            val absolute = absolute(baseUrl, raw) ?: return@mapNotNull null
            if (!imageUrl.containsMatchIn(absolute) && !absolute.contains("image", true)) return@mapNotNull null
            if (badImage.containsMatchIn(absolute)) return@mapNotNull null
            absolute
        }.distinct()
    }

    private fun absolute(baseUrl: String, value: String): String? {
        val clean = value.trim()
        if (clean.isBlank() || clean.startsWith("data:") || clean.startsWith("javascript:")) return null
        return runCatching { URI(baseUrl).resolve(clean).toString() }
            .getOrNull()
            ?.takeIf { it.startsWith("http", ignoreCase = true) }
    }
}
