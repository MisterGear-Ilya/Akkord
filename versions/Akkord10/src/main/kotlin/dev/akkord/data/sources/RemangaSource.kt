package dev.akkord.data.sources

import dev.akkord.core.Chapter
import dev.akkord.core.ChapterNumbers
import dev.akkord.core.ChapterPayload
import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import dev.akkord.core.MangaStatus
import dev.akkord.core.detectMangaFormat
import dev.akkord.data.Http
import dev.akkord.data.HttpStatusException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jsoup.Jsoup
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/**
 * Remanga — крупный русскоязычный каталог манги, манхвы и маньхуа.
 *
 * API открытый, но у тайтла бывает несколько «веток» (команд перевода).
 * Берём ветку с наибольшим числом глав, чтобы список был максимально полным.
 */
class RemangaSource : Source, FormatAwareSource, FormatMetadataSource, ContinueFormatSearchOnEmpty {

    companion object {
        const val CATALOG_PAGE_SIZE = 30
        const val CHAPTER_PAGE_SIZE = 30
        const val MAX_CHAPTER_PAGES = 100
    }

    override val id = "remanga"
    override val name = "Remanga"
    override val lang = "ru"
    override val siteUrl = "https://remanga.org"
    override val description =
        "Русскоязычная манга, манхва и маньхуа. Открытый API, без регистрации; " +
            "главы читаются прямо в приложении."
    override val kinds = setOf(ContentKind.MANGA)

    private val api = "https://api.remanga.org"
    private val json = Json { ignoreUnknownKeys = true }

    private val headers = mapOf(
        "Accept" to "application/json",
        "Referer" to "$siteUrl/",
    )

    private fun newRemangaClient(): HttpClient = HttpClient.newBuilder()
        .version(HttpClient.Version.HTTP_1_1)
        .connectTimeout(Duration.ofSeconds(4))
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build()

    override suspend fun popular(page: Int): List<Manga> = withContext(Dispatchers.IO) {
        catalog(page, null, "-rating")
    }

    override suspend fun latest(page: Int): List<Manga> = withContext(Dispatchers.IO) {
        catalog(page, null, "-chapter_date")
    }

    override suspend fun search(query: String, page: Int): List<Manga> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext popular(page)
        val q = java.net.URLEncoder.encode(query.trim(), Charsets.UTF_8.name())
        parseCatalog(fetch("$api/api/search/?query=$q&field=titles&page=${page + 1}&count=$CATALOG_PAGE_SIZE"))
    }

    override suspend fun popularByFormat(page: Int, format: dev.akkord.core.MangaFormat): List<Manga> = withContext(Dispatchers.IO) {
        val type = remangaTypeId(format) ?: return@withContext popular(page).filter { it.format == format }
        catalog(page, type, "-rating").map { it.copy(format = format) }
    }

    override suspend fun searchByFormat(query: String, page: Int, format: dev.akkord.core.MangaFormat): List<Manga> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext popularByFormat(page, format)
        search(query, page).filter { it.format == format }
    }

    private fun remangaTypeId(format: dev.akkord.core.MangaFormat): Int? = when (format) {
        dev.akkord.core.MangaFormat.MANGA -> 1
        dev.akkord.core.MangaFormat.MANHWA -> 2
        dev.akkord.core.MangaFormat.MANHUA -> 3
        else -> null
    }

    internal fun buildCatalogUrl(page: Int, typeId: Int?, ordering: String): String = buildString {
        append("$api/api/search/catalog/?page=").append(page + 1)
        append("&count=").append(CATALOG_PAGE_SIZE)
        append("&ordering=").append(java.net.URLEncoder.encode(ordering, Charsets.UTF_8.name()))
        append("&content=manga")
        typeId?.let { append("&types%5B%5D=").append(it) }
    }

    private fun catalog(page: Int, typeId: Int?, ordering: String): List<Manga> =
        parseCatalog(fetch(buildCatalogUrl(page, typeId, ordering)))

    override suspend fun chapters(manga: Manga): List<Chapter> = withContext(Dispatchers.IO) {
        val dir = manga.url.ifBlank { manga.id.removePrefix("remanga:") }
        val info = runCatching { json.parseToJsonElement(fetch("$api/api/titles/$dir/")).jsonObject }
            .getOrElse { throw SourceUnavailable("Remanga не отдала карточку тайтла: ${it.message}", it) }
            .get("content")?.jsonObject
            ?: throw SourceUnavailable("Remanga вернула карточку без данных о ветках перевода")
        val branches = parseBranches(info).sortedByDescending { branch ->
            listOf("count_chapters", "countChapters", "chapters_count", "chapters")
                .firstNotNullOfOrNull { key -> branch[key]?.jsonPrimitive?.contentOrNull?.toIntOrNull() } ?: 0
        }
        if (branches.isEmpty()) throw SourceUnavailable("Remanga не вернула ветки перевода для этого тайтла")

        val errors = ArrayList<String>()
        for (branch in branches) {
            val branchId = branch["id"]?.jsonPrimitive?.contentOrNull
                ?.toIntOrNull() ?: continue
            val all = ArrayList<Chapter>()
            var page = 1
            while (page <= MAX_CHAPTER_PAGES) {
                val root = try {
                    json.parseToJsonElement(
                        fetch("$api/api/titles/chapters/?branch_id=$branchId&ordering=-index&page=$page&count=$CHAPTER_PAGE_SIZE"),
                    ).jsonObject
                } catch (t: Throwable) {
                    errors += "ветка $branchId, страница $page: ${t.message ?: "ошибка API"}"
                    break
                }
                val content = root["content"]?.jsonArray ?: break
                if (content.isEmpty()) break
                all += parseChapters(content.mapNotNull { it as? JsonObject }, manga)
                if (content.size < CHAPTER_PAGE_SIZE) break
                page++
            }
            val unique = all.distinctBy { it.id }
            if (unique.isNotEmpty()) return@withContext unique.sortedWith(compareBy({ it.volume }, { it.number }, { it.name }))
        }
        if (errors.isNotEmpty()) {
            throw SourceUnavailable("Remanga не смогла загрузить главы ни из одной ветки: ${errors.take(3).joinToString("; ")}")
        }
        emptyList()
    }

    override suspend fun load(chapter: Chapter): ChapterPayload = withContext(Dispatchers.IO) {
        val root = runCatching {
            json.parseToJsonElement(fetch("$api/api/titles/chapters/${chapter.url}/")).jsonObject
        }.getOrElse {
            val message = it.message.orEmpty()
            if (message.contains("401")) {
                throw SourceUnavailable(
                    "Эта глава закрыта на Remanga: нужна подписка или покупка. Открой другую главу или сайт.",
                    it,
                )
            }
            throw SourceUnavailable("Remanga не отдала главу: ${it.message}", it)
        }
        val content = root["content"]?.jsonObject
            ?: throw SourceUnavailable("Remanga вернула пустую главу")
        val pages = content["pages"]?.jsonArray
            ?.flatMap { row -> row.jsonArray }
            ?.mapNotNull { page ->
                val o = page.jsonObject
                val link = o["link"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val height = o["height"]?.jsonPrimitive?.intOrNull ?: 0
                link to height
            }
            .orEmpty()
        // В конце страниц Remanga иногда кладёт разделитель высотой 1–5 px.
        val real = pages.filter { it.second == 0 || it.second > 10 }.map { it.first }
        val images = real.ifEmpty { pages.map { it.first } }
        if (images.isEmpty()) throw SourceUnavailable("В главе нет картинок (возможно, она платная)")
        ChapterPayload(ContentKind.MANGA, images = images)
    }

    override suspend fun details(manga: Manga): Manga? = withContext(Dispatchers.IO) {
        val dir = manga.url.ifBlank { manga.id.removePrefix("remanga:") }
        val content = runCatching {
            json.parseToJsonElement(fetch("$api/api/titles/$dir/")).jsonObject["content"]?.jsonObject
        }.getOrNull() ?: return@withContext null
        manga.copy(
            title = content.text("rus_name")
                ?: content.text("main_name")
                ?: manga.title,
            author = content.text("secondary_name")?.takeIf { it != manga.title },
            description = content.text("description")?.let { Jsoup.parse(it).text() },
            genres = content["genres"]?.jsonArray?.mapNotNull { it.jsonObject.text("name") }.orEmpty(),
            status = statusOf(content["status"]?.jsonObject?.text("name")),
            format = detectMangaFormat(
                listOfNotNull(content.text("type"), content["genres"]?.jsonArray?.joinToString(" ") { it.jsonObject.text("name").orEmpty() })
                    .joinToString(" "),
            ).takeIf { it != dev.akkord.core.MangaFormat.UNKNOWN } ?: manga.format,
            coverUrl = coverUrl(content["cover"]?.jsonObject?.text("mid")) ?: manga.coverUrl,
        )
    }

    override fun mangaUrl(manga: Manga): String {
        val dir = manga.url.ifBlank { manga.id.removePrefix("remanga:") }
        return "$siteUrl/manga/$dir"
    }

    // ------------------------------------------------------------- разбор JSON

    /** branches приходит и массивом, и объектом; оба варианта — валидный ответ. */
    internal fun parseBranches(info: JsonObject): List<JsonObject> {
        val element = info["branches"]
        return when (element) {
            is JsonArray -> element.mapNotNull { it as? JsonObject }
            is JsonObject -> listOf(element)
            else -> emptyList()
        }
    }

    internal fun parseCatalog(raw: String): List<Manga> {
        val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return emptyList()
        val content = root["content"]?.jsonArray ?: return emptyList()
        return content.mapNotNull { el ->
            val o = el.jsonObject
            val dir = o.text("dir") ?: return@mapNotNull null
            val title = o.text("rus_name") ?: o.text("main_name") ?: o.text("en_name") ?: dir
            if (o["is_forbidden"]?.jsonPrimitive?.booleanOrNull == true) return@mapNotNull null
            Manga(
                id = "remanga:$dir",
                sourceId = id,
                url = dir,
                title = title,
                alternateTitles = listOfNotNull(o.text("main_name"), o.text("en_name"), o.text("rus_name"))
                    .filter { it.isNotBlank() && !it.equals(title, true) }.distinct(),
                author = o.text("secondary_name")?.takeIf { it != title && it.isNotBlank() },
                description = buildString {
                    o.text("type")?.let { append(it) }
                    val year = o["issue_year"]?.jsonPrimitive?.intOrNull
                    if (year != null && year > 0) {
                        if (isNotEmpty()) append(" · ")
                        append(year)
                    }
                    val rating = o["avg_rating"]?.jsonPrimitive?.contentOrNull
                    if (!rating.isNullOrBlank() && rating != "0.0") {
                        if (isNotEmpty()) append(" · ")
                        append("★ ").append(rating)
                    }
                }.ifBlank { null },
                genres = o["genres"]?.jsonArray?.mapNotNull { it.jsonObject.text("name") }.orEmpty(),
                status = statusOf(o["status"]?.jsonObject?.text("name")),
                kind = ContentKind.MANGA,
                format = formatFromType(o.text("type")) ?: detectMangaFormat(
                    listOfNotNull(o.text("type"), o["genres"]?.jsonArray?.joinToString(" ") { it.jsonObject.text("name").orEmpty() })
                        .joinToString(" "),
                ),
                coverUrl = coverUrl(o["cover"]?.jsonObject?.text("mid")),
            )
        }
    }

    internal fun parseChapters(items: List<JsonObject>, manga: Manga): List<Chapter> = items.mapNotNull { o ->
        val cid = o["id"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
        val rawNumber = o.text("chapter")
        val index = o["index"]?.jsonPrimitive?.intOrNull ?: cid
        val number = rawNumber?.let { ChapterNumbers.num(it) }?.takeIf { it >= 0 }
            ?: index.toDouble()
        val volume = o["tome"]?.jsonPrimitive?.intOrNull?.toDouble() ?: -1.0
        val title = o.text("name").orEmpty()
        val team = o["publishers"]?.jsonArray?.firstOrNull()?.jsonObject?.text("name")
        Chapter(
            id = "${manga.id}/$cid",
            mangaId = manga.id,
            url = cid.toString(),
            name = buildString {
                append("Глава ").append(trimNumber(number))
                if (title.isNotBlank()) append(" — ").append(title)
            },
            number = number,
            volume = volume,
            scanlator = team,
            dateUpload = 0L,
            pageCount = 0,
        )
    }

    internal fun parsePages(raw: String): List<String> {
        val content = runCatching {
            json.parseToJsonElement(raw).jsonObject["content"]?.jsonObject
        }.getOrNull() ?: return emptyList()
        val pages = content["pages"]?.jsonArray
            ?.flatMap { row -> row.jsonArray }
            ?.mapNotNull { page ->
                val o = page.jsonObject
                val link = o["link"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val height = o["height"]?.jsonPrimitive?.intOrNull ?: 0
                link to height
            }
            .orEmpty()
        return pages.filter { it.second == 0 || it.second > 10 }.map { it.first }
            .ifEmpty { pages.map { it.first } }
    }

    // ------------------------------------------------------------- служебное

    internal fun buildRequest(url: String): HttpRequest = HttpRequest.newBuilder(URI(url))
        .timeout(Duration.ofSeconds(8))
        .header("User-Agent", Http.UA)
        .header("Accept", "application/json")
        .header("Accept-Encoding", "identity")
        .header("Accept-Language", "ru-RU,ru;q=0.9,en;q=0.7")
        .header("Referer", "$siteUrl/")
        .GET()
        .build()

    private fun fetch(url: String): String {
        val request = buildRequest(url)
        try {
            val response = newRemangaClient().send(request, HttpResponse.BodyHandlers.ofString(Charsets.UTF_8))
            if (response.statusCode() >= 400) {
                val body = response.body().replace(Regex("\\s+"), " ").take(180)
                throw HttpStatusException(response.statusCode(), url, body)
            }
            val body = response.body()
            if (body.isBlank() || body.trimStart().startsWith("<")) {
                throw SourceUnavailable("Remanga вернула пустую HTML-страницу вместо данных API")
            }
            return body
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            if (t is SourceUnavailable || t is HttpStatusException) throw t
            val transientTlsError = t.message.orEmpty().contains("BUFFER_UNDERFLOW", true) ||
                t.message.orEmpty().contains("EOF", true) || t is javax.net.ssl.SSLException || t is java.io.EOFException
            if (!transientTlsError) {
                val detail = when (t) {
                    is java.net.http.HttpTimeoutException, is java.net.SocketTimeoutException -> "таймаут API (8 секунд)"
                    is java.net.UnknownHostException -> "ошибка DNS"
                    else -> t.message ?: t::class.simpleName.orEmpty()
                }
                throw SourceUnavailable("Remanga: ошибка запроса: $detail", t)
            }
            return try {
                val fallbackHeaders = headers + ("Accept-Encoding" to "identity")
                val fallback = Http.textWithMeta(url, fallbackHeaders, Duration.ofSeconds(4)).body
                if (fallback.isBlank() || fallback.trimStart().startsWith("<")) {
                    throw SourceUnavailable("Remanga вернула HTML вместо JSON API")
                }
                fallback
            } catch (fallbackError: Throwable) {
                if (fallbackError is SourceUnavailable) throw fallbackError
                throw SourceUnavailable(
                    "Remanga: TLS-соединение оборвалось (BUFFER_UNDERFLOW/EOF); повторное подключение тоже не удалось: ${fallbackError.message ?: fallbackError::class.simpleName}",
                    fallbackError,
                )
            }
        }
    }

    private fun JsonObject.text(key: String): String? =
        this[key]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    private fun formatFromType(type: String?): dev.akkord.core.MangaFormat? = when (type?.trim()) {
        "1" -> dev.akkord.core.MangaFormat.MANGA
        "2" -> dev.akkord.core.MangaFormat.MANHWA
        "3" -> dev.akkord.core.MangaFormat.MANHUA
        "4", "5", "6", "7" -> dev.akkord.core.MangaFormat.COMIC
        else -> null
    }

    private fun statusOf(name: String?): MangaStatus = when {
        name == null -> MangaStatus.UNKNOWN
        name.contains("заверш", ignoreCase = true) -> MangaStatus.COMPLETED
        name.contains("продолж", ignoreCase = true) -> MangaStatus.ONGOING
        name.contains("заморож", ignoreCase = true) -> MangaStatus.ON_HIATUS
        name.contains("приостанов", ignoreCase = true) -> MangaStatus.ON_HIATUS
        name.contains("прекращ", ignoreCase = true) -> MangaStatus.CANCELLED
        else -> MangaStatus.UNKNOWN
    }

    private fun coverUrl(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        return when {
            raw.startsWith("http") -> raw
            raw.startsWith("/media/") -> "$siteUrl$raw"
            raw.startsWith("/") -> "$siteUrl/media$raw"
            else -> "$siteUrl/media/$raw"
        }
    }

    private fun trimNumber(value: Double): String =
        if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()
}
