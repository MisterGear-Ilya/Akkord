package dev.akkord.data.sources

import dev.akkord.core.BlockType
import dev.akkord.core.Chapter
import dev.akkord.core.ChapterPayload
import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import dev.akkord.core.MangaFormat
import dev.akkord.core.RightsStatus
import dev.akkord.core.TextBlock
import dev.akkord.data.Http
import dev.akkord.data.Media
import dev.akkord.data.TextSplitter
import dev.akkord.data.epub.EpubParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URLEncoder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap

/** Открытые книги Internet Archive. Показываются только public domain и открытые лицензии. */
class InternetArchiveSource : Source {
    override val id = "internetarchive"
    override val name = "Internet Archive"
    override val lang = "multi"
    override val siteUrl = "https://archive.org"
    override val description =
        "Открытые книги и документы: поиск по каталогу, загрузка EPUB/TXT и чтение офлайн после скачивания."
    override val kinds = setOf(ContentKind.BOOK)

    private val json = Json { ignoreUnknownKeys = true }
    private val cache = ConcurrentHashMap<String, List<TextSplitter.Part>>()

    override suspend fun popular(page: Int): List<Manga> = withContext(Dispatchers.IO) {
        searchArchive("", page, "downloads desc")
    }

    override suspend fun latest(page: Int): List<Manga> = withContext(Dispatchers.IO) {
        searchArchive("", page, "publicdate desc")
    }

    override suspend fun search(query: String, page: Int): List<Manga> = withContext(Dispatchers.IO) {
        searchArchive(query, page, "downloads desc")
    }

    override suspend fun chapters(manga: Manga): List<Chapter> = withContext(Dispatchers.IO) {
        val parts = partsOf(manga)
        parts.mapIndexed { index, part ->
            Chapter(
                id = "${manga.id}/$index",
                mangaId = manga.id,
                url = "${manga.url}#$index",
                name = part.title,
                number = (index + 1).toDouble(),
                pageCount = part.blocks.size,
            )
        }
    }

    override suspend fun load(chapter: Chapter): ChapterPayload = withContext(Dispatchers.IO) {
        val identifier = chapter.url.substringBeforeLast('#')
        val index = chapter.url.substringAfterLast('#').toIntOrNull() ?: 0
        val manga = Manga(
            id = chapter.mangaId,
            sourceId = id,
            url = identifier,
            title = "",
            kind = ContentKind.BOOK,
        )
        val part = partsOf(manga).getOrNull(index)
            ?: throw SourceUnavailable("В Internet Archive такая глава не найдена")
        ChapterPayload(ContentKind.BOOK, blocks = part.blocks)
    }

    override fun mangaUrl(manga: Manga): String = "$siteUrl/details/${manga.url}"

    private fun searchArchive(query: String, page: Int, sort: String): List<Manga> {
        val words = buildString {
            append("mediatype:texts AND (licenseurl:http*creativecommons.org* OR licenseurl:http*publicdomain* OR licenseurl:http*gnu.org/licenses*)")
            if (query.isNotBlank()) {
                val safeQuery = query.replace(Regex("[\"(){}]"), " ").trim()
                if (safeQuery.isNotBlank()) append(" AND title:(").append(safeQuery).append(")")
            }
        }
        val encoded = URLEncoder.encode(words, "UTF-8")
        val url = "$siteUrl/advancedsearch.php?q=$encoded" +
            "&fl[]=identifier&fl[]=title&fl[]=creator&fl[]=description&fl[]=year&fl[]=licenseurl" +
            "&sort[]=${URLEncoder.encode(sort, "UTF-8")}&rows=72&page=${page + 1}&output=json"
        val root = runCatching { json.parseToJsonElement(Http.text(url)).jsonObject }
            .getOrElse { throw SourceUnavailable("Internet Archive не ответил: ${it.message}", it) }
        val docs = root["response"]?.jsonObject?.get("docs")?.jsonArray ?: return emptyList()
        return docs.mapNotNull { element ->
            val item = element.jsonObject
            val identifier = item.text("identifier") ?: return@mapNotNull null
            val title = item.text("title") ?: return@mapNotNull null
            val license = item.text("licenseurl").orEmpty().lowercase()
            if (!isOpenLicense(license)) return@mapNotNull null
            val author = item.text("creator")
            val year = item.text("year")
            val description = item.text("description")
            Manga(
                id = "internetarchive:$identifier",
                sourceId = id,
                url = identifier,
                title = title,
                author = author,
                description = listOfNotNull(year, description).joinToString(" · ").take(700).ifBlank { null },
                kind = ContentKind.BOOK,
                format = MangaFormat.BOOK,
                rightsStatus = if (license.contains("publicdomain")) RightsStatus.PUBLIC_DOMAIN_US else RightsStatus.OPEN_LICENSE,
                rightsUrl = item.text("licenseurl"),
                rightsNote = "Каталог Internet Archive указывает эту лицензию. Проверь её условия для своей страны и конкретного издания.",
                coverUrl = "$siteUrl/services/img/$identifier",
            )
        }.distinctBy { it.id }
    }

    private fun isOpenLicense(license: String): Boolean =
        license.contains("publicdomain") ||
            license.contains("creativecommons.org/licenses/by/") ||
            license.contains("creativecommons.org/licenses/by-sa/") ||
            license.contains("creativecommons.org/publicdomain/zero/") ||
            license.contains("creativecommons.org/publicdomain/mark/") ||
            license.contains("gnu.org/licenses")

    private fun partsOf(manga: Manga): List<TextSplitter.Part> = cache.computeIfAbsent(manga.id) {
        val identifier = manga.url.ifBlank { manga.id.removePrefix("internetarchive:") }
        val metadataUrl = "$siteUrl/metadata/$identifier"
        val root = runCatching { json.parseToJsonElement(Http.text(metadataUrl)).jsonObject }
            .getOrElse { throw SourceUnavailable("Не удалось получить файлы книги из Internet Archive", it) }
        val files = root["files"]?.jsonArray.orEmpty().mapNotNull { runCatching { it.jsonObject }.getOrNull() }
        val epub = files.firstOrNull { file -> file.text("name")?.endsWith(".epub", true) == true }
        val txt = files.firstOrNull { file ->
            val name = file.text("name")?.lowercase().orEmpty()
            name.endsWith(".txt") && !name.endsWith("_djvu.txt")
        }
        val selected = epub ?: txt ?: throw SourceUnavailable(
            "У этой книги нет свободного EPUB или TXT. Открой страницу Internet Archive в браузере.",
        )
        val fileName = selected.text("name") ?: throw SourceUnavailable("Internet Archive вернул файл без имени")
        val books = Media.root.resolve("books")
        Files.createDirectories(books)
        val suffix = if (epub != null) "epub" else "txt"
        val cacheFile = books.resolve("archive-${Media.sha1(identifier)}.$suffix")
        if (!Files.exists(cacheFile) || Files.size(cacheFile) < 1024) {
            val downloadUrl = "$siteUrl/download/$identifier/${encodePath(fileName)}"
            val bytes = Http.bytes(downloadUrl)
            if (bytes.size < 256) throw SourceUnavailable("Скачанный файл Internet Archive пустой")
            val temp = cacheFile.resolveSibling(cacheFile.fileName.toString() + ".tmp")
            Files.write(temp, bytes)
            Files.move(temp, cacheFile, StandardCopyOption.REPLACE_EXISTING)
        }
        if (epub != null) {
            EpubParser.parse(cacheFile).parts.map { TextSplitter.Part(it.title, it.blocks) }
        } else {
            TextSplitter.split(Files.readString(cacheFile, Charsets.UTF_8))
        }
    }

    private fun JsonObject.text(key: String): String? {
        val value = this[key] ?: return null
        val primitive = runCatching { value.jsonPrimitive }.getOrNull()
        if (primitive != null) {
            return primitive.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
                ?: primitive.intOrNull?.toString()
        }
        return runCatching {
            value.jsonArray.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.takeIf(String::isNotBlank) }
                .joinToString(", ").takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    private fun encodePath(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
