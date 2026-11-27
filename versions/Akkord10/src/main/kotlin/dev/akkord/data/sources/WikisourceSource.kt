package dev.akkord.data.sources

import dev.akkord.core.BlockType
import dev.akkord.core.Chapter
import dev.akkord.core.ChapterPayload
import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import dev.akkord.core.MangaFormat
import dev.akkord.core.TextBlock
import dev.akkord.data.Http
import dev.akkord.data.TextSplitter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * Wikisource — свободные тексты, стихи и проза на выбранном языке.
 *
 * Страница вики разбирается в главы по заголовкам h2/h3, а если заголовков нет —
 * делится на части тем же [TextSplitter], что и обычные TXT-книги.
 */
class WikisourceSource(private val language: String = "ru") : Source {

    override val id = if (language == "ru") "wikisource" else "wikisource-$language"
    override val name = if (language == "ru") "Викитека (RU)" else "Wikisource (EN)"
    override val lang = language
    override val siteUrl = "https://$language.wikisource.org"
    override val description = if (language == "ru") {
        "Русская классика и свободные тексты из Викитеки. Поиск по библиотеке, чтение по главам."
    } else {
        "Английская классика и свободные тексты из Wikisource. Поиск по библиотеке, чтение по главам."
    }
    override val kinds = setOf(ContentKind.BOOK)

    private val api = "$siteUrl/w/api.php"
    private val json = Json { ignoreUnknownKeys = true }
    private val cache = ConcurrentHashMap<String, List<TextSplitter.Part>>()

    override suspend fun popular(page: Int): List<Manga> = withContext(Dispatchers.IO) {
        search(if (language == "ru") "роман" else "novel", page)
    }

    override suspend fun latest(page: Int): List<Manga> = withContext(Dispatchers.IO) {
        search(if (language == "ru") "повесть" else "short story", page)
    }

    override suspend fun search(query: String, page: Int): List<Manga> = withContext(Dispatchers.IO) {
        val offset = page * 50
        val q = URLEncoder.encode(query, "UTF-8")
        val url = "$api?action=query&list=search&srsearch=$q&srlimit=50&sroffset=$offset" +
            "&srnamespace=0&format=json&formatversion=2"
        parseSearch(fetch(url))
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
        val page = chapter.url.substringBeforeLast('#')
        val manga = Manga(
            id = chapter.mangaId,
            sourceId = id,
            url = page,
            title = "",
            kind = ContentKind.BOOK,
                format = MangaFormat.BOOK,
        )
        val part = partsOf(manga).getOrNull(index)
            ?: throw SourceUnavailable("Страница Wikisource не содержит этой главы")
        ChapterPayload(ContentKind.BOOK, blocks = part.blocks)
    }

    override fun mangaUrl(manga: Manga): String {
        val encoded = URLEncoder.encode(manga.url, "UTF-8").replace("+", "%20")
        return "$siteUrl/wiki/$encoded"
    }

    // ------------------------------------------------------------ разбор API

    internal fun parseSearch(raw: String): List<Manga> {
        val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return emptyList()
        val items = root["query"]?.jsonObject?.get("search")?.jsonArray ?: return emptyList()
        return items.mapNotNull { el ->
            val o = el.jsonObject
            val title = o["title"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            if (title.startsWith("Автор:") || title.startsWith("Категория:")) return@mapNotNull null
            val size = o["size"]?.jsonPrimitive?.intOrNull ?: 0
            if (size in 1..199) return@mapNotNull null
            val snippet = o["snippet"]?.jsonPrimitive?.contentOrNull
                ?.let { Jsoup.parse(it).text() }
                ?.trim()
                ?.takeIf { it.isNotBlank() }
            Manga(
                id = "wikisource:$title",
                sourceId = id,
                url = title,
                title = title,
                description = snippet,
                kind = ContentKind.BOOK,
                format = MangaFormat.BOOK,
            )
        }
    }

    internal fun parseParts(html: String): List<TextSplitter.Part> {
        val doc = Jsoup.parse(html)
        doc.select(
            "style, script, sup.reference, .mw-editsection, .navbox, .infobox, " +
                ".ws-noexport, .licenseContainer, table, .mw-empty-elt",
        ).remove()
        val root = doc.selectFirst("div.mw-parser-output") ?: doc.body() ?: return emptyList()
        val elements = root.select("h2, h3, h4, p, blockquote")

        val parts = ArrayList<TextSplitter.Part>()
        var title: String? = null
        var blocks = ArrayList<TextBlock>()

        fun flush() {
            if (blocks.isEmpty()) return
            val name = title?.takeIf { it.isNotBlank() } ?: "Текст"
            parts += TextSplitter.Part(name, blocks.toList())
            blocks = ArrayList()
        }

        for (el in elements) {
            if (el.parents().any { it.hasClass("navbox") || it.hasClass("infobox") }) continue
            when (el.tagName()) {
                "h2", "h3", "h4" -> {
                    val heading = el.text().replace(Regex("\\[.*?]"), "").trim()
                    if (heading.isBlank()) continue
                    if (heading.lowercase() in skipHeadings) continue
                    flush()
                    title = heading.take(90)
                    blocks += TextBlock(BlockType.HEADING, heading)
                }

                "blockquote" -> {
                    val text = el.text().trim()
                    if (text.length >= 2) blocks += TextBlock(BlockType.QUOTE, text)
                }

                else -> {
                    val text = el.text().replace('\u00A0', ' ').replace(Regex("[ \\t]+"), " ").trim()
                    if (text.length < 2) continue
                    if (text.lowercase() in skipHeadings) continue
                    blocks += TextBlock(BlockType.PARAGRAPH, text)
                }
            }
        }
        flush()
        if (parts.isEmpty()) {
            val flat = root.text().trim()
            if (flat.isNotBlank()) return TextSplitter.split(flat)
        }
        return parts
    }

    // ------------------------------------------------------------- служебное

    private fun partsOf(manga: Manga): List<TextSplitter.Part> = cache.computeIfAbsent(manga.id) {
        val title = manga.url.ifBlank { manga.id.removePrefix("wikisource:") }
        val encoded = URLEncoder.encode(title, "UTF-8")
        val url = "$api?action=parse&page=$encoded&prop=text&format=json&formatversion=2" +
            "&disableeditsection=1&disabletoc=1"
        val root = runCatching { json.parseToJsonElement(fetch(url)).jsonObject }.getOrNull()
            ?: throw SourceUnavailable("Wikisource не отдал текст страницы")
        val html = root["parse"]?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull
            ?: throw SourceUnavailable("Wikisource не отдал текст страницы")
        val parts = parseParts(html)
        parts.ifEmpty { listOf(TextSplitter.Part("Текст", listOf(TextBlock(BlockType.PARAGRAPH, "Страница пуста")))) }
    }

    private fun fetch(url: String): String {
        val reply = Http.textWithMeta(url)
        if (reply.status == 429) {
            throw SourceUnavailable("Wikisource временно ограничил запросы (429). Попробуй позже.")
        }
        return reply.body
    }

    private val skipHeadings = setOf(
        "содержание", "примечания", "литература", "ссылки", "источники",
        "навигация", "библиография", "комментарии", "приложение", "оглавление",
    )
}
