package dev.akkord.data.sources

import dev.akkord.core.Chapter
import dev.akkord.core.ChapterNumbers
import dev.akkord.core.ChapterPayload
import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import dev.akkord.core.MangaFormat
import dev.akkord.core.MangaStatus
import dev.akkord.core.detectMangaFormat
import dev.akkord.data.Http
import dev.akkord.data.HttpStatusException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jsoup.Jsoup
import java.io.EOFException
import java.net.ConnectException
import java.net.SocketException
import java.net.URI
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import javax.net.ssl.SSLException

/**
 * ReManga — русскоязычный каталог манги, манхвы и маньхуа.
 *
 * У API встречаются две формы обложек (img/cover), два формата branches
 * (массив/объект) и несколько версий одних и тех же read-only маршрутов.
 * Парсер принимает обе формы, сохраняя совместимость со старыми карточками.
 */
class RemangaSource : Source, FormatAwareSource, FormatMetadataSource, ContinueFormatSearchOnEmpty {

    companion object {
        const val CATALOG_PAGE_SIZE = 30
        const val CHAPTER_PAGE_SIZE = 100
        const val MAX_CHAPTER_PAGES = 100
        private const val MAX_API_RESPONSE_BYTES = 20 * 1024 * 1024

        private const val SITE_URL = "https://remanga.org"
        /** С версии API v2 старые маршруты `/api/...` отвечают 404. */
        private const val API_URL = "https://api.remanga.org/api/v2"
        private val CLIENT: HttpClient by lazy {
            HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_2)
                .connectTimeout(Duration.ofSeconds(6))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build()
        }
    }

    override val id = "remanga"
    override val name = "Remanga"
    override val lang = "ru"
    override val siteUrl = SITE_URL
    override val description =
        "Русскоязычная манга, манхва и маньхуа. Открытый API; главы читаются прямо в приложении."
    override val kinds = setOf(ContentKind.MANGA)

    private val api = API_URL
    private val json = Json { ignoreUnknownKeys = true }

    private val headers = mapOf(
        "Accept" to "application/json",
        "Origin" to SITE_URL,
        "Referer" to "$SITE_URL/",
        "Accept-Language" to "ru-RU,ru;q=0.9,en;q=0.7",
        "Accept-Encoding" to "identity",
        "Sec-Fetch-Dest" to "empty",
        "Sec-Fetch-Mode" to "cors",
        "Sec-Fetch-Site" to "same-site",
        "Cache-Control" to "no-cache",
    )

    override suspend fun popular(page: Int): List<Manga> = withContext(Dispatchers.IO) {
        catalog(page, null, "-views")
    }

    override suspend fun latest(page: Int): List<Manga> = withContext(Dispatchers.IO) {
        catalog(page, null, "-chapter_date")
    }

    override suspend fun search(query: String, page: Int): List<Manga> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext popular(page)
        val q = java.net.URLEncoder.encode(query.trim(), Charsets.UTF_8.name())
        val primary = "$api/search/?query=$q&field=titles&page=${page + 1}&count=$CATALOG_PAGE_SIZE"
        parseCatalog(fetch(primary))
    }

    override suspend fun popularByFormat(page: Int, format: MangaFormat): List<Manga> = withContext(Dispatchers.IO) {
        val type = remangaTypeId(format) ?: return@withContext popular(page).filter { it.format == format }
        catalog(page, type, "-views").map { it.copy(format = format) }
    }

    override suspend fun searchByFormat(query: String, page: Int, format: MangaFormat): List<Manga> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext popularByFormat(page, format)
        val candidates = search(query, page)
        coroutineScope {
            val limiter = Semaphore(6)
            candidates.map { manga ->
                async {
                    val resolved = if (manga.format != MangaFormat.UNKNOWN) manga else {
                        limiter.withPermit { runCatching { details(manga) }.getOrNull() ?: manga }
                    }
                    resolved.takeIf { it.format == format }
                }
            }.awaitAll().filterNotNull().distinctBy { it.id }
        }
    }

    private fun remangaTypeId(format: MangaFormat): Int? = when (format) {
        MangaFormat.MANGA -> 1
        MangaFormat.MANHWA -> 2
        MangaFormat.MANHUA -> 3
        else -> null
    }

    internal fun buildCatalogUrl(page: Int, typeId: Int?, ordering: String): String = buildString {
        append("$api/search/catalog/?page=").append(page + 1)
        append("&count=").append(CATALOG_PAGE_SIZE)
        append("&ordering=").append(java.net.URLEncoder.encode(ordering, Charsets.UTF_8.name()))
        append("&content=manga")
        typeId?.let { append("&types%5B%5D=").append(it) }
    }

    private fun catalog(page: Int, typeId: Int?, ordering: String): List<Manga> =
        parseCatalog(fetch(buildCatalogUrl(page, typeId, ordering)))

    override suspend fun chapters(manga: Manga): List<Chapter> = withContext(Dispatchers.IO) {
        val dir = encodeTitleDir(titleDir(manga))
        val info = parseObject(fetch("$api/titles/$dir/"))
        val branches = parseBranches(info).sortedByDescending(::branchChapterCount)
        if (branches.isEmpty()) throw SourceUnavailable("Remanga не вернула ветки перевода для этого тайтла")

        val errors = ArrayList<String>()
        var sawRawChapters = false
        for (branch in branches) {
            val branchId = branch.number("id")?.toLongOrNull() ?: continue
            val all = ArrayList<Chapter>()
            var page = 1
            while (page <= MAX_CHAPTER_PAGES) {
                val url = "$api/titles/chapters/?branch_id=$branchId&ordering=-index&page=$page&count=$CHAPTER_PAGE_SIZE&user_data=1"
                val root = try {
                    parseObject(fetch(url))
                } catch (t: Throwable) {
                    if (t is CancellationException) throw t
                    errors += "ветка $branchId, страница $page: ${t.message ?: "ошибка API"}"
                    break
                }
                val content = resultItems(root) ?: break
                if (content.isEmpty()) break
                sawRawChapters = true
                all += parseChapters(content.mapNotNull { it as? JsonObject }, manga)
                if (content.size < CHAPTER_PAGE_SIZE) break
                page++
            }
            val unique = all.distinctBy { it.id }
            if (unique.isNotEmpty()) {
                return@withContext unique.sortedWith(compareBy({ it.volume }, { it.number }, { it.name }))
            }
        }
        if (errors.isNotEmpty()) {
            throw SourceUnavailable("Remanga не смогла загрузить главы ни из одной ветки: ${errors.take(3).joinToString("; ")}")
        }
        if (sawRawChapters) {
            throw SourceUnavailable(
                "Все главы этого тайтла на Remanga платные или скрыты. " +
                    "Выбери другой тайтл или главу, доступную бесплатно.",
            )
        }
        emptyList()
    }

    override suspend fun load(chapter: Chapter): ChapterPayload = withContext(Dispatchers.IO) {
        val root = try {
            parseObject(fetch("$api/titles/chapters/${chapterId(chapter.url)}/"))
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            if (t is HttpStatusException && t.status == 401) {
                throw SourceUnavailable(
                    "Эта глава закрыта на Remanga: нужна подписка или покупка. Открой другую главу или сайт.",
                    t,
                )
            }
            throw SourceUnavailable("Remanga не отдала главу: ${t.message ?: t::class.simpleName}", t)
        }
        val content = (root["content"] as? JsonObject) ?: root
        val pages = parsePageLinks(content["pages"])
        if (pages.isEmpty()) throw SourceUnavailable("В главе нет картинок (возможно, она платная или недоступна)")
        ChapterPayload(ContentKind.MANGA, images = pages)
    }

    override suspend fun details(manga: Manga): Manga? = withContext(Dispatchers.IO) {
        val dir = encodeTitleDir(titleDir(manga))
        val content = runCatching {
            val root = parseObject(fetch("$api/titles/$dir/"))
            (root["content"] as? JsonObject) ?: root
        }.getOrNull() ?: return@withContext null
        val image = imageValue(content)
        manga.copy(
            title = content.text("rus_name") ?: content.text("main_name") ?: manga.title,
            author = creatorNames(content["creators"]).ifEmpty {
                listOfNotNull(content.text("secondary_name"))
            }.takeIf { it.isNotEmpty() }?.joinToString(", "),
            description = content.text("description")?.let { Jsoup.parse(it).text() },
            genres = (content["genres"]?.let(::namedItems).orEmpty() +
                content["categories"]?.let(::namedItems).orEmpty()).distinct(),
            alternateTitles = listOfNotNull(
                content.text("main_name"), content.text("en_name"), content.text("another_name"),
            ).filter { it.isNotBlank() && !it.equals(content.text("rus_name") ?: content.text("main_name"), true) }.distinct(),
            status = statusOf(content["status"]),
            format = formatFromType(typeName(content["type"])) ?: detectMangaFormat(
                listOfNotNull(typeName(content["type"]), content["genres"]?.let { namedItems(it).joinToString(" ") })
                    .joinToString(" "),
            ).takeIf { it != MangaFormat.UNKNOWN } ?: manga.format,
            coverUrl = coverUrl(image) ?: manga.coverUrl,
        )
    }

    /** ReManga открывает карточки по /titles/{dir}, а не по устаревшему /manga/{dir}. */
    override fun mangaUrl(manga: Manga): String {
        val dir = encodeTitleDir(titleDir(manga))
        return "$siteUrl/titles/$dir"
    }

    private fun titleDir(manga: Manga): String {
        val raw = manga.url.ifBlank { manga.id.removePrefix("remanga:") }.trim().trimEnd('/')
        val path = runCatching { URI(raw).path }.getOrNull()?.trimEnd('/') ?: raw
        val segment = path.substringAfterLast('/').ifBlank { raw.substringAfterLast('/') }
        return decodePathSegment(segment)
    }

    private fun decodePathSegment(value: String): String = runCatching {
        java.net.URLDecoder.decode(value, Charsets.UTF_8.name())
    }.getOrDefault(value)

    /** `dir` иногда содержит `<29.04.2026>`; такие символы обязательны в URL-кодировке. */
    private fun encodeTitleDir(dir: String): String =
        java.net.URLEncoder.encode(dir, Charsets.UTF_8.name()).replace("+", "%20")

    private fun chapterId(raw: String): String {
        val path = runCatching { URI(raw).path }.getOrNull() ?: raw
        return path.substringAfterLast('/').substringBefore('?').trim()
    }

    internal fun parseBranches(info: JsonObject): List<JsonObject> = when (val element = info["branches"]) {
        is JsonArray -> element.mapNotNull { it as? JsonObject }
        is JsonObject -> listOf(element)
        else -> emptyList()
    }

    internal fun parseCatalog(raw: String): List<Manga> {
        val element = runCatching { json.parseToJsonElement(raw) }.getOrNull() ?: return emptyList()
        val catalogItems = when (element) {
            is JsonArray -> element
            is JsonObject -> resultItems(element) ?: (element["content"] as? JsonArray)
            else -> null
        } ?: return emptyList()
        return catalogItems.mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val dir = item.text("dir") ?: return@mapNotNull null
            if (item.isTrue("is_forbidden")) return@mapNotNull null
            val title = item.text("rus_name") ?: item.text("main_name") ?: item.text("en_name") ?: dir
            val type = typeName(item["type"])
            val altTitles = listOfNotNull(
                item.text("main_name"), item.text("en_name"), item.text("rus_name"), item.text("another_name"),
            ).filter { it.isNotBlank() && !it.equals(title, true) }.distinct()
            Manga(
                id = "remanga:$dir",
                sourceId = id,
                url = dir,
                title = title,
                alternateTitles = altTitles,
                author = creatorNames(item["creators"]).ifEmpty {
                    listOfNotNull(item.text("secondary_name")?.takeIf { it != title })
                }.takeIf { it.isNotEmpty() }?.joinToString(", "),
                description = item.text("description")?.let { Jsoup.parse(it).text() }
                    ?: buildString {
                        type?.let { append(it) }
                        val year = item.number("issue_year")?.toIntOrNull()
                        if (year != null && year > 0) {
                            if (isNotEmpty()) append(" · ")
                            append(year)
                        }
                        val rating = item.text("avg_rating")
                        if (!rating.isNullOrBlank() && rating != "0.0") {
                            if (isNotEmpty()) append(" · ")
                            append("★ ").append(rating)
                        }
                    }.ifBlank { null },
                genres = (item["genres"]?.let(::namedItems).orEmpty() +
                    item["categories"]?.let(::namedItems).orEmpty()).distinct(),
                status = statusOf(item["status"]),
                kind = ContentKind.MANGA,
                format = formatFromType(type) ?: detectMangaFormat(
                    listOfNotNull(type, item["genres"]?.let { namedItems(it).joinToString(" ") }).joinToString(" "),
                ),
                coverUrl = coverUrl(imageValue(item)),
            )
        }
    }

    internal fun parseChapters(items: List<JsonObject>, manga: Manga): List<Chapter> = items.mapNotNull { item ->
        val idValue = item.number("id") ?: return@mapNotNull null
        if (item.isTrue("is_paid") || item.isTrue("is_hidden") || item.isTrue("is_deleted")) return@mapNotNull null
        val rawNumber = item.text("chapter")
        val index = item.number("index")?.toDoubleOrNull()
        val number = rawNumber?.let { ChapterNumbers.num(it) }?.takeIf { it >= 0 }
            ?: index ?: idValue.toDoubleOrNull() ?: return@mapNotNull null
        val volume = item.number("tome")?.toDoubleOrNull() ?: -1.0
        val title = item.text("name").orEmpty()
        val team = item["publishers"]?.let(::namedItems)?.firstOrNull()
        Chapter(
            id = "${manga.id}/$idValue",
            mangaId = manga.id,
            url = idValue,
            name = buildString {
                append("Глава ").append(trimNumber(number))
                if (title.isNotBlank()) append(" — ").append(title)
            },
            number = number,
            volume = volume,
            scanlator = team,
            dateUpload = parseDate(item.text("upload_date") ?: item.text("pub_date")),
            pageCount = 0,
        )
    }

    internal fun parsePages(raw: String): List<String> {
        val root = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return emptyList()
        val content = (root["content"] as? JsonObject) ?: root
        return parsePageLinks(content["pages"])
    }

    /** v2 отвечает `results`, старые ответы — `content`; принимаем обе формы. */
    private fun resultItems(root: JsonObject): JsonArray? =
        (root["results"] as? JsonArray) ?: (root["content"] as? JsonArray)

    internal fun parsePageLinks(element: JsonElement?): List<String> {
        val images = ArrayList<JsonObject>()
        fun collect(value: JsonElement?) {
            when (value) {
                is JsonObject -> {
                    val hasImageUrl = listOf("link", "url", "src").any { !value.text(it).isNullOrBlank() }
                    if (hasImageUrl) images += value
                    value.values.forEach(::collect)
                }
                is JsonArray -> value.forEach(::collect)
                else -> Unit
            }
        }
        collect(element)
        val ordered = images.withIndex()
            .sortedWith(compareBy({ it.value.number("id")?.toLongOrNull() ?: Long.MAX_VALUE }, { it.index }))
        val usable = ordered.filter { (_, image) ->
            image.number("height")?.toIntOrNull()?.let { it == 0 || it > 10 } ?: true
        }
        return (usable.ifEmpty { ordered })
            .mapNotNull { (_, image) ->
                (image.text("link") ?: image.text("url") ?: image.text("src"))?.let(::normalizeMediaUrl)
            }
            .distinct()
    }

    internal fun buildRequest(url: String): HttpRequest = HttpRequest.newBuilder(URI(url))
        .timeout(Duration.ofSeconds(20))
        .header("User-Agent", Http.UA)
        .header("Accept", "application/json")
        .header("Accept-Encoding", "identity")
        .header("Accept-Language", "ru-RU,ru;q=0.9,en;q=0.7")
        .header("Origin", siteUrl)
        .header("Referer", "$siteUrl/")
        .header("Sec-Fetch-Dest", "empty")
        .header("Sec-Fetch-Mode", "cors")
        .header("Sec-Fetch-Site", "same-site")
        .header("Cache-Control", "no-cache")
        .GET()
        .build()

    private fun fetch(url: String): String {
        val request = buildRequest(url)
        try {
            val response = CLIENT.send(request, HttpResponse.BodyHandlers.ofInputStream())
            val declaredLength = response.headers().firstValueAsLong("content-length").orElse(-1L)
            if (declaredLength > MAX_API_RESPONSE_BYTES) {
                response.body().close()
                throw SourceUnavailable("Ответ Remanga слишком большой: ${declaredLength / 1024 / 1024} МБ")
            }
            val body = response.body().use { input ->
                val bytes = input.readNBytes(MAX_API_RESPONSE_BYTES + 1)
                if (bytes.size > MAX_API_RESPONSE_BYTES) {
                    throw SourceUnavailable("Ответ Remanga превысил лимит 20 МБ")
                }
                String(bytes, Charsets.UTF_8)
            }
            if (response.statusCode() >= 400) {
                val snippet = body.replace(Regex("\\s+"), " ").take(180)
                val retry = response.headers().firstValue("retry-after").orElse(null)?.toLongOrNull()
                val error = HttpStatusException(response.statusCode(), url, snippet, retry)
                when (response.statusCode()) {
                    403 -> throw SourceUnavailable(
                        "Remanga запретила запрос (HTTP 403). Открой сайт в браузере и попробуй позже; " +
                            "Akkord не обходит защиту сайта.",
                        error,
                    )
                    429 -> throw SourceUnavailable(
                        "Remanga временно ограничила частоту запросов (HTTP 429). Повтори позже" +
                            (retry?.let { " — примерно через $it сек." } ?: "."),
                        error,
                    )
                    else -> throw error
                }
            }
            return validateApiBody(body)
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            if (t is HttpStatusException) throw t
            if (t is SourceUnavailable && !isTransient(t)) throw t
            if (!isTransient(t)) {
                val detail = when (t) {
                    is java.net.http.HttpTimeoutException, is java.net.SocketTimeoutException -> "таймаут API (10 секунд)"
                    is java.net.UnknownHostException -> "ошибка DNS"
                    else -> t.message ?: t::class.simpleName.orEmpty()
                }
                throw SourceUnavailable("Remanga: ошибка запроса: $detail", t)
            }

            // Повторяем только транспортные сбои и только один раз через общий
            // клиент. HTTP 403/429 не обходятся повторными запросами.
            return try {
                val fallback = Http.textWithMeta(url, headers, Duration.ofSeconds(8))
                validateApiBody(fallback.body)
            } catch (fallbackError: Throwable) {
                if (fallbackError is CancellationException) throw fallbackError
                val detail = fallbackError.message ?: fallbackError::class.simpleName.orEmpty()
                throw SourceUnavailable(
                    "Remanga: соединение оборвалось; повторный запрос тоже не удался: $detail",
                    fallbackError,
                )
            }
        }
    }

    private fun isTransient(t: Throwable): Boolean =
        t is SSLException || t is EOFException || t is SocketException ||
            t is ConnectException || t is java.net.http.HttpTimeoutException ||
            t is java.net.SocketTimeoutException ||
            (t.cause != null && t.cause !== t && isTransient(t.cause!!))

    private fun validateApiBody(body: String): String {
        if (body.isBlank()) throw SourceUnavailable("Remanga вернула пустой ответ API")
        if (body.trimStart().startsWith("<")) {
            throw SourceUnavailable("Remanga вернула HTML вместо JSON API. Возможно, сайт временно ограничил запросы.")
        }
        return body
    }

    private fun parseObject(raw: String): JsonObject =
        runCatching { json.parseToJsonElement(raw).jsonObject }
            .getOrElse { throw SourceUnavailable("Remanga вернула некорректный JSON: ${it.message}", it) }

    private fun branchChapterCount(branch: JsonObject): Int =
        listOf("count_chapters", "countChapters", "chapters_count", "chapters")
            .firstNotNullOfOrNull { key -> branch.number(key)?.toIntOrNull() } ?: 0

    private fun imageValue(item: JsonObject): String? {
        for (key in listOf("img", "cover", "image")) {
            val image = item[key] ?: continue
            val value = when (image) {
                is JsonObject -> listOf("high", "mid", "low", "url", "original")
                    .firstNotNullOfOrNull { field -> image.text(field) }
                is JsonPrimitive -> image.contentOrNull
                else -> null
            }
            if (!value.isNullOrBlank()) return value
        }
        return null
    }

    private fun creatorNames(element: JsonElement?): List<String> {
        val result = LinkedHashSet<String>()
        fun addCreator(value: JsonElement?) {
            when (value) {
                is JsonObject -> value.text("name")?.let(result::add)
                is JsonArray -> value.forEach(::addCreator)
                else -> Unit
            }
        }
        when (element) {
            is JsonObject -> element.values.forEach(::addCreator)
            is JsonArray -> element.forEach(::addCreator)
            else -> Unit
        }
        return result.filter { it.isNotBlank() }
    }

    private fun namedItems(element: JsonElement): List<String> = when (element) {
        is JsonArray -> element.mapNotNull { value ->
            when (value) {
                is JsonObject -> value.text("name")
                is JsonPrimitive -> value.contentOrNull
                else -> null
            }
        }.filter(String::isNotBlank).distinct()
        is JsonObject -> element.text("name")?.let(::listOf).orEmpty()
        is JsonPrimitive -> element.contentOrNull?.let(::listOf).orEmpty()
    }

    private fun JsonObject.text(key: String): String? = this[key]?.let { value ->
        when (value) {
            is JsonPrimitive -> value.contentOrNull?.trim()?.takeIf(String::isNotEmpty)
            else -> null
        }
    }

    private fun JsonObject.number(key: String): String? = this[key]?.let { value ->
        (value as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)
    }

    private fun JsonObject.isTrue(key: String): Boolean {
        val value = this[key] as? JsonPrimitive ?: return false
        return value.booleanOrNull == true || value.contentOrNull.equals("1") ||
            value.contentOrNull.equals("true", ignoreCase = true)
    }

    /** В v2 `type` — объект `{id, name}`, в старых ответах — строка или число. */
    private fun typeName(element: JsonElement?): String? = when (element) {
        is JsonObject -> element.text("name") ?: element.number("id")
        is JsonPrimitive -> element.contentOrNull
        else -> null
    }

    private fun formatFromType(type: String?): MangaFormat? = when (type?.trim()?.lowercase()) {
        "1", "manga", "манга" -> MangaFormat.MANGA
        "2", "manhwa", "манхва" -> MangaFormat.MANHWA
        "webtoon", "вебтун" -> MangaFormat.WEBTOON
        "3", "manhua", "маньхуа" -> MangaFormat.MANHUA
        "4", "5", "6", "7", "comic", "комикс" -> MangaFormat.COMIC
        else -> null
    }

    private fun statusOf(element: JsonElement?): MangaStatus {
        val obj = element as? JsonObject
        val name = obj?.text("name") ?: (element as? JsonPrimitive)?.contentOrNull.orEmpty()
        if (name.isNotBlank()) {
            when {
                name.contains("заверш", ignoreCase = true) -> return MangaStatus.COMPLETED
                name.contains("продолж", ignoreCase = true) -> return MangaStatus.ONGOING
                name.contains("заморож", ignoreCase = true) || name.contains("приостанов", ignoreCase = true) -> return MangaStatus.ON_HIATUS
                name.contains("прекращ", ignoreCase = true) || name.contains("отмен", ignoreCase = true) -> return MangaStatus.CANCELLED
            }
        }
        return when (obj?.number("id")?.toIntOrNull()) {
            1 -> MangaStatus.COMPLETED
            2 -> MangaStatus.ONGOING
            3, 4 -> MangaStatus.ON_HIATUS
            else -> MangaStatus.UNKNOWN
        }
    }

    private fun parseDate(raw: String?): Long {
        val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return 0L
        return runCatching { Instant.parse(value).toEpochMilli() }
            .recoverCatching { OffsetDateTime.parse(value).toInstant().toEpochMilli() }
            .recoverCatching { LocalDateTime.parse(value).toInstant(ZoneOffset.UTC).toEpochMilli() }
            .getOrDefault(0L)
    }

    private fun coverUrl(raw: String?): String? = normalizeMediaUrl(raw)

    private fun normalizeMediaUrl(raw: String?): String? {
        val value = raw?.trim()?.takeIf(String::isNotEmpty) ?: return null
        return when {
            value.startsWith("https://", true) -> value
            value.startsWith("http://", true) -> "https://${value.substringAfter("://")}"
            value.startsWith("//") -> "https:$value"
            value.startsWith("/") -> "$siteUrl$value"
            value.startsWith("media/", true) -> "$siteUrl/$value"
            else -> "$siteUrl/media/$value"
        }
    }

    private fun trimNumber(value: Double): String =
        if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()
}
