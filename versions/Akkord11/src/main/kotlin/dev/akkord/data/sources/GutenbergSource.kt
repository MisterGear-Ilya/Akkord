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
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.HttpTimeoutException
import java.time.Duration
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
    private val catalogCache = ConcurrentHashMap<String, CachedCatalog>()
    private val catalogClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(4))
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build()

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
        val now = System.currentTimeMillis()
        catalogCache[url]?.takeIf { now - it.createdAt < CATALOG_CACHE_TTL }?.let { return it.items }

        val response = requestCatalog(url)
        val results = response["results"]?.jsonArray ?: return emptyList()
        val items = results.mapNotNull { element ->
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
        catalogCache[url] = CachedCatalog(System.currentTimeMillis(), items)
        if (catalogCache.size > MAX_CATALOG_CACHE_ENTRIES) {
            val cutoff = System.currentTimeMillis() - CATALOG_CACHE_TTL
            catalogCache.entries.removeIf { it.value.createdAt < cutoff }
        }
        return items
    }

    /**
     * Gutendex может медленно отвечать на холодные поисковые запросы.
     * Используем отдельный таймаут и не повторяем именно timeout: повтор того же
     * запроса немедленно создавал второй долгий запрос и только увеличивал задержку.
     */
    private fun requestCatalog(url: String): kotlinx.serialization.json.JsonObject {
        var attempt = 0
        while (attempt < CATALOG_MAX_ATTEMPTS) {
            val request = HttpRequest.newBuilder(URI(url))
                .timeout(Duration.ofSeconds(CATALOG_REQUEST_TIMEOUT_SECONDS))
                .header("User-Agent", "Akkord/1.0 (Project Gutenberg catalog reader)")
                .header("Accept", "application/json")
                .header("Referer", "$siteUrl/")
                .GET()
                .build()
            try {
                val response = catalogClient.send(request, HttpResponse.BodyHandlers.ofString(Charsets.UTF_8))
                val status = response.statusCode()
                if (status in 200..299) {
                    return runCatching { json.parseToJsonElement(response.body()).jsonObject }
                        .getOrElse { throw SourceUnavailable("Project Gutenberg вернул некорректный JSON каталога", it) }
                }

                val retryable = status == 429 || status in 500..599
                if (retryable && attempt + 1 < CATALOG_MAX_ATTEMPTS) {
                    val retryAfter = response.headers().firstValue("Retry-After").orElse(null)?.toLongOrNull()
                    val waitSeconds = (retryAfter ?: 2L).coerceIn(1L, 5L)
                    Thread.sleep(waitSeconds * 1000L)
                    attempt++
                    continue
                }
                throw SourceUnavailable(
                    when (status) {
                        429 -> "Project Gutenberg ограничил частоту запросов (HTTP 429). Попробуй позже."
                        in 500..599 -> "Gutendex временно недоступен (HTTP $status). Попробуй позже."
                        else -> "Project Gutenberg вернул HTTP $status: ${response.body().replace(Regex("\\s+"), " ").take(180)}"
                    },
                )
            } catch (t: HttpTimeoutException) {
                throw SourceUnavailable(
                    "Project Gutenberg: Gutendex не ответил за $CATALOG_REQUEST_TIMEOUT_SECONDS секунд. " +
                        "Этот запрос не повторялся, чтобы не создавать второй долгий запрос.",
                    t,
                )
            } catch (t: InterruptedException) {
                Thread.currentThread().interrupt()
                throw SourceUnavailable("Загрузка каталога Project Gutenberg была прервана", t)
            } catch (t: IOException) {
                if (attempt + 1 >= CATALOG_MAX_ATTEMPTS) {
                    throw SourceUnavailable("Project Gutenberg: ошибка сети при загрузке каталога: ${t.message}", t)
                }
                Thread.sleep(800L)
                attempt++
            }
        }
        throw SourceUnavailable("Project Gutenberg: каталог временно недоступен")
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
    private data class CachedCatalog(val createdAt: Long, val items: List<Manga>)

    private companion object {
        const val CATALOG_REQUEST_TIMEOUT_SECONDS = 7L
        const val CATALOG_MAX_ATTEMPTS = 1
        const val CATALOG_CACHE_TTL = 180_000L
        const val MAX_CATALOG_CACHE_ENTRIES = 128
    }

}
