package dev.akkord.data.sources

import dev.akkord.core.Chapter
import dev.akkord.core.ChapterPayload
import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import dev.akkord.core.MangaFormat
import dev.akkord.core.RightsStatus
import dev.akkord.data.Http
import dev.akkord.data.Media
import dev.akkord.data.TextSplitter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/** Книги из Project Gutenberg (общественное достояние) через открытый API gutendex. */
class GutenbergSource : Source {

    override val id = "gutenberg"
    override val name = "Project Gutenberg"
    override val lang = "en"
    override val siteUrl = "https://www.gutenberg.org"
    override val description =
        "Общественное достояние: десятки тысяч книг. Текст делится на главы, " +
            "и к каждой главе (и к любому абзацу) привязывается музыка."
    override val kinds = setOf(ContentKind.BOOK)

    private val json = Json { ignoreUnknownKeys = true }
    private val partsCache = ConcurrentHashMap<String, List<TextSplitter.Part>>()

    override suspend fun popular(page: Int): List<Manga> = withContext(Dispatchers.IO) {
        catalog("https://gutendex.com/books/?sort=popular&page=${page + 1}")
    }

    override suspend fun latest(page: Int): List<Manga> = withContext(Dispatchers.IO) {
        catalog("https://gutendex.com/books/?sort=descending&page=${page + 1}")
    }

    override suspend fun search(query: String, page: Int): List<Manga> = withContext(Dispatchers.IO) {
        val q = java.net.URLEncoder.encode(query, "UTF-8")
        catalog("https://gutendex.com/books/?search=$q&page=${page + 1}")
    }

    override suspend fun chapters(manga: Manga): List<Chapter> = withContext(Dispatchers.IO) {
        val parts = partsOf(manga)
        parts.mapIndexed { i, part ->
            Chapter(
                id = "${manga.id}/$i",
                mangaId = manga.id,
                url = "${manga.id}#$i",
                name = part.title,
                number = (i + 1).toDouble(),
                pageCount = part.blocks.size,
            )
        }
    }

    override suspend fun load(chapter: Chapter): ChapterPayload = withContext(Dispatchers.IO) {
        val bookId = chapter.url.substringBeforeLast('#')
        val index = chapter.url.substringAfterLast('#').toIntOrNull() ?: 0
        val parts = partsOf(Manga(id = bookId, sourceId = id, url = bookId.removePrefix("gutenberg:"), title = ""))
        ChapterPayload(ContentKind.BOOK, blocks = parts[index].blocks)
    }

    override fun mangaUrl(manga: Manga): String = "$siteUrl/ebooks/${manga.url}"

    // ------------------------------------------------------------- внутреннее

    private fun catalog(url: String): List<Manga> {
        var lastError: Throwable? = null
        var root: kotlinx.serialization.json.JsonObject? = null
        repeat(2) { attempt ->
            val result = runCatching {
                json.parseToJsonElement(
                    Http.text(url, mapOf("Referer" to "https://www.gutenberg.org/"))
                ).jsonObject
            }
            if (result.isSuccess) root = result.getOrNull()
            else {
                lastError = result.exceptionOrNull()
                if (attempt == 0) Thread.sleep(500)
            }
        }
        val response = root ?: throw SourceUnavailable(
            "Project Gutenberg не ответил после повторного запроса: ${lastError?.message ?: "неизвестная ошибка"}",
            lastError,
        )
        val results = response["results"]?.jsonArray ?: return emptyList()
        return results.mapNotNull { element ->
            val o = element.jsonObject
            val gid = o["id"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
            val title = o["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (title.isEmpty()) return@mapNotNull null
            val authors = o["authors"]?.jsonArray
                ?.mapNotNull { it.jsonObject["name"]?.jsonPrimitive?.contentOrNull }
                ?.filter { it.isNotBlank() }
                .orEmpty()
            val subjects = o["subjects"]?.jsonArray
                ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                .orEmpty()
            Manga(
                id = "gutenberg:$gid",
                sourceId = id,
                url = gid.toString(),
                title = title,
                author = authors.joinToString(", ").ifBlank { null },
                description = subjects.take(10).joinToString(" · ").ifBlank { null },
                kind = ContentKind.BOOK,
                format = MangaFormat.BOOK,
                rightsStatus = when (o["copyright"]?.jsonPrimitive?.booleanOrNull) {
                    false -> RightsStatus.PUBLIC_DOMAIN_US
                    true -> RightsStatus.COPYRIGHT_PERMISSION
                    else -> RightsStatus.UNKNOWN
                },
                rightsNote = when (o["copyright"]?.jsonPrimitive?.booleanOrNull) {
                    false -> "Каталог помечает книгу как не ограниченную авторским правом в США. Для Германии проверь срок охраны отдельно."
                    true -> "Project Gutenberg указывает, что книга размещена с разрешения правообладателя. Это не означает свободное право на перепубликацию."
                    else -> "Проверь copyright statement и лицензию внутри конкретной электронной книги."
                },
                rightsUrl = "$siteUrl/ebooks/$gid",
                coverUrl = "https://www.gutenberg.org/cache/epub/$gid/pg$gid.cover.medium.jpg",
            )
        }
    }

    private fun partsOf(manga: Manga): List<TextSplitter.Part> =
        partsCache.computeIfAbsent(manga.id) {
            TextSplitter.split(stripGutenberg(bookText(manga)))
        }

    private fun bookText(manga: Manga): String {
        val id = manga.url.ifBlank { manga.id.removePrefix("gutenberg:") }
        val cacheDir = Media.root.resolve("books")
        Files.createDirectories(cacheDir)
        val file: Path = cacheDir.resolve("gutenberg-$id.txt")
        if (Files.exists(file) && Files.size(file) > 1024) {
            return Files.readString(file, Charsets.UTF_8)
        }
        val candidates = listOf(
            "https://www.gutenberg.org/cache/epub/$id/pg$id.txt",
            "https://www.gutenberg.org/files/$id/$id-0.txt",
        )
        var lastError: Throwable? = null
        for (url in candidates) {
            try {
                val text = Http.text(url)
                if (text.length > 1024) {
                    Files.writeString(file, text, Charsets.UTF_8)
                    return text
                }
            } catch (t: Throwable) {
                lastError = t
            }
        }
        throw IllegalStateException("Не удалось скачать книгу $id", lastError)
    }

    private fun stripGutenberg(raw: String): String {
        val startMarker = "*** START OF"
        val endMarker = "*** END OF"
        val start = raw.indexOf(startMarker)
        val end = raw.lastIndexOf(endMarker)
        return when {
            start >= 0 && end > start -> {
                val after = raw.indexOf('\n', start)
                raw.substring(if (after > 0) after + 1 else start, end)
            }

            else -> raw
        }
    }
}
