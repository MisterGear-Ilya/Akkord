package dev.akkord.data.epub

import dev.akkord.core.BlockType
import dev.akkord.core.TextBlock
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.w3c.dom.Document
import org.w3c.dom.Element as XmlElement
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.nio.file.Path
import javax.xml.XMLConstants
import java.util.LinkedHashMap
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Разбор EPUB без сторонних библиотек: container.xml → OPF → spine.
 *
 * Каждый документ spine становится «частью» книги — это ровно та единица, к
 * которой привязывается музыка. Внутри части текст режется на абзацы
 * ([TextBlock]), и музыка уже может переключаться на любом абзаце.
 */
class Epub(
    val path: Path,
    val title: String,
    val author: String?,
    val description: String?,
    val coverRef: String?,
    val parts: List<Part>,
) {
    data class Part(val href: String, val title: String, val blocks: List<TextBlock>)
}

object EpubParser {

    private val cache = object : LinkedHashMap<String, Epub>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Epub>?): Boolean =
            size > MAX_CACHED_BOOKS
    }

    fun parse(path: Path): Epub {
        val abs = path.toAbsolutePath()
        val key = abs.toString() + ":" + runCatching {
            "${Files.getLastModifiedTime(abs).toMillis()}:${Files.size(abs)}"
        }.getOrDefault("0:0")
        synchronized(cache) {
            cache[key]?.let { return it }
            cache.keys.filter { it.startsWith(abs.toString() + ":") && it != key }.forEach(cache::remove)
        }
        val parsed = read(abs)
        synchronized(cache) {
            cache[key]?.let { return it }
            cache[key] = parsed
        }
        return parsed
    }

    // ------------------------------------------------------------------ чтение

    private fun read(path: Path): Epub = ZipFile(path.toFile()).use { zip ->
        require(Files.size(path) <= MAX_ARCHIVE_BYTES) { "EPUB превышает допустимый размер $MAX_ARCHIVE_BYTES байт" }
        val entries = zip.entries()
        var entryCount = 0
        while (entries.hasMoreElements()) {
            entries.nextElement()
            entryCount++
            require(entryCount <= MAX_ENTRIES) { "В EPUB слишком много файлов" }
        }

        val containerEntry = zip.getEntry("META-INF/container.xml")
            ?: error("Это не EPUB: нет META-INF/container.xml")
        val container = parseXml(readEntry(zip, containerEntry, MAX_XML_BYTES))
        val rootfile = container.byName("rootfile").firstOrNull()
            ?: error("В container.xml нет rootfile")
        val opfPath = rootfile.getAttribute("full-path")
        val opfDir = opfPath.substringBeforeLast('/', "")
        val opfEntry = zip.getEntry(opfPath) ?: error("Нет OPF: $opfPath")
        val opf = parseXml(readEntry(zip, opfEntry, MAX_XML_BYTES))

        val title = opf.byName("title").firstOrNull()?.textContent?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: path.fileName.toString().removeSuffix(".epub")
        val author = opf.byName("creator").joinToString(", ") { it.textContent.trim() }
            .trim().takeIf { it.isNotEmpty() }
        val description = opf.byName("description").firstOrNull()?.textContent
            ?.let { Jsoup.parse(it).text() }?.trim()?.takeIf { it.isNotEmpty() }

        // --- манифест
        data class Item(val id: String, val href: String, val media: String, val props: String)

        val items = opf.byName("item").mapNotNull { el ->
            val id = el.getAttribute("id")
            val href = el.getAttribute("href").substringBefore('#')
            if (id.isEmpty() || href.isEmpty()) null
            else Item(id, href, el.getAttribute("media-type"), el.getAttribute("properties"))
        }.associateBy { it.id }

        val coverId = opf.byName("meta")
            .firstOrNull { it.getAttribute("name").equals("cover", true) }
            ?.getAttribute("content")
            .orEmpty()

        val coverItem = items.values.firstOrNull { "cover-image" in it.props }
            ?: items[coverId]
            ?: items.values.firstOrNull {
                it.media.startsWith("image/") && it.id.contains("cover", true)
            }

        val coverRef = coverItem?.let { "zip:$path!${join(opfDir, it.href)}" }

        // --- spine
        val spineIds = opf.byName("itemref").map { it.getAttribute("idref") }
        val ordered = if (spineIds.isEmpty()) {
            items.values.filter { it.media.contains("html") }
        } else {
            spineIds.mapNotNull { items[it] }
        }

        var n = 0
        val parts = ordered.mapNotNull { item ->
            val entryPath = join(opfDir, item.href)
            val entry = zip.getEntry(entryPath) ?: return@mapNotNull null
            if (!item.media.contains("html") && !item.media.contains("xml")) {
                return@mapNotNull null
            }
            val html = readEntry(zip, entry, MAX_DOCUMENT_BYTES)
            val doc = Jsoup.parse(html.toString(Charsets.UTF_8))
            val blocks = blocksOf(doc.body(), entryPath, path)
            if (blocks.none { it.type != BlockType.IMAGE }) return@mapNotNull null
            n += 1
            val firstHeading = blocks.firstOrNull { it.type == BlockType.HEADING }
                ?.text?.replace('\n', ' ')?.trim()
            val partTitle = firstHeading?.take(90)?.takeIf { it.isNotEmpty() } ?: "Часть $n"
            Epub.Part(entryPath, partTitle, blocks)
        }

        Epub(path, title, author, description, coverRef, parts.ifEmpty {
            listOf(Epub.Part("", "Текст", listOf(TextBlock(BlockType.PARAGRAPH, "Книга пуста"))))
        })
    }

    // ---------------------------------------------------------------- разбор HTML

    private fun blocksOf(body: Element, entryPath: String, archive: Path): List<TextBlock> {
        val out = mutableListOf<TextBlock>()
        val baseDir = entryPath.substringBeforeLast('/', "")
        val nodes = body.select("h1, h2, h3, h4, h5, h6, p, pre, blockquote, li, img")
        for (el in nodes) {
            when (el.tagName()) {
                "img" -> {
                    val src = el.attr("src").ifBlank { el.attr("data-src") }
                    if (src.isNotBlank()) {
                        out += TextBlock(
                            BlockType.IMAGE,
                            imageRef = "zip:$archive!${join(baseDir, src)}",
                        )
                    }
                }

                "li" -> if (el.select("p").isEmpty()) {
                    addText(out, BlockType.PARAGRAPH, el.text(), "• ")
                }

                "h1", "h2", "h3", "h4", "h5", "h6" ->
                    addText(out, BlockType.HEADING, el.text(), "")

                "blockquote" -> if (el.select("p").isEmpty()) {
                    addText(out, BlockType.QUOTE, el.text(), "")
                }

                else -> addText(out, BlockType.PARAGRAPH, el.text(), "")
            }
        }
        return mergeSmall(out)
    }

    private fun addText(out: MutableList<TextBlock>, type: BlockType, raw: String, prefix: String) {
        val text = raw.replace('\u00A0', ' ').replace(Regex("[ \\t]+"), " ").trim()
        if (text.isEmpty()) return
        out += TextBlock(type, prefix + text)
    }

    /** Склеиваем абзацы короче 3 символов и убираем дубли подряд. */
    private fun mergeSmall(blocks: List<TextBlock>): List<TextBlock> {
        val out = mutableListOf<TextBlock>()
        for (b in blocks) {
            if (b.type != BlockType.IMAGE && b.text.length < 3) continue
            if (out.isNotEmpty() && out.last() == b) continue
            out += b
        }
        return out
    }

    // ---------------------------------------------------------------- служебное

    private fun join(base: String, href: String): String {
        val clean = href.substringBefore('?').substringBefore('#')
        val parts = buildList {
            if (base.isNotEmpty()) addAll(base.split('/'))
            addAll(clean.split('/'))
        }
        val out = ArrayDeque<String>()
        for (p in parts) {
            when (p) {
                "", "." -> Unit
                ".." -> if (out.isNotEmpty()) out.removeLast()
                else -> out.add(p)
            }
        }
        return out.joinToString("/")
    }

    private fun readEntry(zip: ZipFile, entry: java.util.zip.ZipEntry, maxBytes: Int): ByteArray {
        require(entry.size < 0 || entry.size <= maxBytes) {
            "Файл ${entry.name} внутри EPUB превышает допустимый размер $maxBytes байт"
        }
        zip.getInputStream(entry).use { input ->
            val output = java.io.ByteArrayOutputStream(minOf(maxBytes, 64 * 1024))
            val buffer = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                require(total <= maxBytes) {
                    "Распакованный файл ${entry.name} превышает допустимый размер $maxBytes байт"
                }
                output.write(buffer, 0, count)
            }
            return output.toByteArray()
        }
    }

    private fun parseXml(bytes: ByteArray): Document {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = false
        factory.isXIncludeAware = false
        factory.isExpandEntityReferences = false
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false)
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "")
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
        val builder = factory.newDocumentBuilder()
        builder.setEntityResolver { _, _ -> throw org.xml.sax.SAXException("Внешние XML-сущности запрещены") }
        return builder.parse(ByteArrayInputStream(bytes))
    }

    private const val MAX_CACHED_BOOKS = 8
    private const val MAX_ARCHIVE_BYTES = 512L * 1024 * 1024
    private const val MAX_ENTRIES = 50_000
    private const val MAX_XML_BYTES = 8 * 1024 * 1024
    private const val MAX_DOCUMENT_BYTES = 32 * 1024 * 1024

    private fun Document.byName(name: String): List<XmlElement> {
        val all = getElementsByTagName("*")
        val out = ArrayList<XmlElement>()
        for (i in 0 until all.length) {
            val el = all.item(i) as? XmlElement ?: continue
            val local = el.nodeName.substringAfter(':').lowercase()
            if (local == name.lowercase()) out += el
        }
        return out
    }
}
