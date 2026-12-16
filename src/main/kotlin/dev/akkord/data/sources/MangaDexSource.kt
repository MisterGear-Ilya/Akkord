package dev.akkord.data.sources

import dev.akkord.core.Chapter
import dev.akkord.core.ChapterPayload
import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import dev.akkord.core.MangaFormat
import dev.akkord.core.MangaStatus
import dev.akkord.core.detectMangaFormatFromMetadata
import dev.akkord.data.Http
import dev.akkord.data.HttpStatusException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URLEncoder
import java.time.Instant

/** Нативный клиент MangaDex API v5. */
class MangaDexSource : Source, FormatAwareSource {

    override val id = "mangadex"
    override val name = "MangaDex"
    override val lang = "multi"
    override val siteUrl = "https://mangadex.org"
    override val description = "Многоязычный каталог манги, манхвы и маньхуа через официальный MangaDex API"
    override val kinds = setOf(ContentKind.MANGA)

    private val api = "https://api.mangadex.org"
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun popular(page: Int): List<Manga> = withContext(Dispatchers.IO) {
        if (page !in 0..MAX_MANGA_PAGE) return@withContext emptyList()
        catalog(buildListUrl(page, null, "followedCount"))
    }

    override suspend fun latest(page: Int): List<Manga> = withContext(Dispatchers.IO) {
        if (page !in 0..MAX_MANGA_PAGE) return@withContext emptyList()
        catalog(buildListUrl(page, null, "latestUploadedChapter"))
    }

    override suspend fun search(query: String, page: Int): List<Manga> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.length < 2 || page !in 0..MAX_MANGA_PAGE) return@withContext emptyList()
        catalog(buildListUrl(page, clean, "relevance"))
    }

    override suspend fun popularByFormat(page: Int, format: MangaFormat): List<Manga> = withContext(Dispatchers.IO) {
        if (page !in 0..MAX_MANGA_PAGE) return@withContext emptyList()
        catalog(buildListUrl(page, null, "followedCount", format))
    }

    override suspend fun searchByFormat(query: String, page: Int, format: MangaFormat): List<Manga> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.length < 2 || page !in 0..MAX_MANGA_PAGE) return@withContext emptyList()
        catalog(buildListUrl(page, clean, "relevance", format))
    }

    override suspend fun details(manga: Manga): Manga? = withContext(Dispatchers.IO) {
        val id = encode(manga.url)
        val url = "$api/manga/$id?includes%5B%5D=cover_art&includes%5B%5D=author&includes%5B%5D=artist"
        val root = parseObject(apiText(url), "карточка произведения")
        val data = root["data"]?.objectOrNull() ?: return@withContext manga
        mapManga(data, root["included"]?.arrayOrNull().orEmpty()) ?: manga
    }

    override suspend fun chapters(manga: Manga): List<Chapter> = withContext(Dispatchers.IO) {
        var firstFailure: Throwable? = null
        val preferred = try {
            loadChapterFeed(manga, listOf("ru", "en"))
        } catch (error: Exception) {
            firstFailure = error
            emptyList()
        }
        if (preferred.isNotEmpty()) return@withContext preferred

        val all = try {
            loadChapterFeed(manga, null)
        } catch (error: Exception) {
            if (firstFailure == null) firstFailure = error
            emptyList()
        }
        if (all.isNotEmpty()) return@withContext all

        val failure = firstFailure?.message
        if (failure != null) throw SourceUnavailable("MangaDex: не удалось загрузить список глав: $failure")
        throw SourceUnavailable(
            "MangaDex: у этого тайтла нет глав, доступных для чтения внутри Akkord. " +
                "Часть глав ведёт на официальные сайты и не содержит страниц.",
        )
    }

    private fun loadChapterFeed(manga: Manga, languages: List<String>?): List<Chapter> {
        val found = LinkedHashMap<String, Chapter>()
        val mangaId = encode(manga.url)
        val maxOffset = MAX_CHAPTER_OFFSET
        for (offset in 0..maxOffset step CHAPTER_PAGE_SIZE) {
            val params = buildList {
                add("limit=$CHAPTER_PAGE_SIZE")
                add("offset=$offset")
                add("includes%5B%5D=scanlation_group")
                add("contentRating%5B%5D=safe")
                add("contentRating%5B%5D=suggestive")
                add("order%5Bvolume%5D=asc")
                add("order%5Bchapter%5D=asc")
                languages?.forEach { add("translatedLanguage%5B%5D=${encode(it)}") }
            }
            val root = parseObject(apiText("$api/manga/$mangaId/feed?${params.joinToString("&")}"), "список глав")
            val data = root["data"]?.arrayOrNull() ?: break
            if (data.isEmpty()) break
            val included = root["included"]?.arrayOrNull().orEmpty().associateBy { it.objectOrNull()?.string("id") }
            data.mapNotNull { element -> mapChapter(element, manga, included) }
                .forEach { found.putIfAbsent(it.url, it) }
            if (data.size < CHAPTER_PAGE_SIZE) break
        }
        return found.values.sortedWith(compareBy({ it.volume }, { it.number }, { it.dateUpload }))
    }

    internal fun mapChapter(element: JsonElement, manga: Manga, included: Map<String?, JsonElement>): Chapter? {
        val item = element.objectOrNull() ?: return null
        val id = item.string("id") ?: return null
        val attributes = item["attributes"]?.objectOrNull() ?: return null
        // Главы-ссылки на официальные сайты не содержат страниц и не могут
        // открыться внутри Akkord. Не показываем их как обычные главы.
        if (!attributes.string("externalUrl").isNullOrBlank()) return null
        val pages = attributes.string("pages")?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        val number = attributes.string("chapter")?.toDoubleOrNull() ?: -1.0
        val volume = attributes.string("volume")?.toDoubleOrNull() ?: -1.0
        val title = attributes.string("title").orEmpty()
        val relationships = item["relationships"]?.arrayOrNull().orEmpty()
        val groupRelationship = relationships.firstOrNull {
            it.objectOrNull()?.string("type") == "scanlation_group"
        }?.objectOrNull()
        val groupId = groupRelationship?.string("id")
        val groupAttributes = groupRelationship?.get("attributes")?.objectOrNull()
            ?: included[groupId]?.objectOrNull()?.get("attributes")?.objectOrNull()
        val groupName = groupAttributes?.string("name")
        val date = attributes.string("publishAt") ?: attributes.string("createdAt")
        val uploadTime = date?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0L
        val name = buildString {
            append(if (number >= 0) "Глава ${trimNumber(number)}" else "Глава")
            if (title.isNotBlank()) append(" — ").append(title)
        }
        return Chapter(
            id = "${manga.id}/$id",
            mangaId = manga.id,
            url = id,
            name = name,
            number = number,
            volume = volume,
            scanlator = groupName,
            dateUpload = uploadTime,
            pageCount = pages,
        )
    }

    override suspend fun load(chapter: Chapter): ChapterPayload = withContext(Dispatchers.IO) {
        val root = parseObject(apiText("$api/at-home/server/${encode(chapter.url)}"), "данные главы")
        val base = root.string("baseUrl") ?: throw SourceUnavailable("MangaDex не вернул адрес сервера изображений")
        val chapterData = root["chapter"]?.objectOrNull()
            ?: throw SourceUnavailable("MangaDex не вернул данные главы")
        val hash = chapterData.string("hash")
            ?: throw SourceUnavailable("MangaDex не вернул хэш изображений главы")
        val files = chapterData["data"]?.arrayOrNull()?.mapNotNull { it.stringValue() }.orEmpty()
        if (files.isEmpty()) throw SourceUnavailable("В этой главе MangaDex нет доступных страниц")
        ChapterPayload(ContentKind.MANGA, images = files.map { "$base/data/$hash/$it" })
    }

    private fun catalog(url: String): List<Manga> = parseCatalogResponse(apiText(url))

    internal fun parseCatalogResponse(raw: String): List<Manga> {
        val root = parseObject(raw, "каталог")
        val included = root["included"]?.arrayOrNull().orEmpty()
        return root["data"]?.arrayOrNull().orEmpty().mapNotNull { mapManga(it, included) }
    }

    private fun mapManga(element: JsonElement, included: List<JsonElement>): Manga? {
        val item = element.objectOrNull() ?: return null
        val id = item.string("id") ?: return null
        val attributes = item["attributes"]?.objectOrNull() ?: return null
        val title = localized(attributes["title"]) ?: return null
        val relationships = item["relationships"]?.arrayOrNull().orEmpty()
        val includedById = included.mapNotNull { entry ->
            val obj = entry.objectOrNull() ?: return@mapNotNull null
            val relatedId = obj.string("id") ?: return@mapNotNull null
            relatedId to obj
        }.toMap()

        fun relationAttributes(type: String): JsonObject? {
            val relation = relationships.firstOrNull { it.objectOrNull()?.string("type") == type }?.objectOrNull()
                ?: return null
            return relation["attributes"]?.objectOrNull()
                ?: includedById[relation.string("id")]?.get("attributes")?.objectOrNull()
        }

        val author = relationshipNames(relationships, includedById, "author").joinToString(", ").ifBlank { null }
        val coverName = relationAttributes("cover_art")?.string("fileName")
        val tags = attributes["tags"]?.arrayOrNull().orEmpty().mapNotNull { tag ->
            val tagAttributes = tag.objectOrNull()?.get("attributes")?.objectOrNull()
            localized(tagAttributes?.get("name"))
        }
        val originalLanguage = attributes.string("originalLanguage")
        val detected = when (originalLanguage?.lowercase()) {
            "ko" -> MangaFormat.MANHWA
            "zh", "zh-hk", "zh-tw" -> MangaFormat.MANHUA
            "ja" -> MangaFormat.MANGA
            else -> detectMangaFormatFromMetadata(tags.joinToString(" "), originalLanguage)
        }
        val officialLink = attributes["links"]?.objectOrNull()?.string("engtl")
        val alternateTitles = attributes["altTitles"]?.arrayOrNull().orEmpty()
            .flatMap { element -> element.objectOrNull()?.values.orEmpty() }
            .mapNotNull { it.stringValue()?.trim()?.takeIf(String::isNotBlank) }
            .distinct()
        return Manga(
            id = "mangadex:$id",
            sourceId = this.id,
            url = id,
            title = title,
            author = author,
            description = localized(attributes["description"]),
            genres = tags,
            status = when (attributes.string("status")) {
                "ongoing" -> MangaStatus.ONGOING
                "completed" -> MangaStatus.COMPLETED
                "hiatus" -> MangaStatus.ON_HIATUS
                "cancelled" -> MangaStatus.CANCELLED
                else -> MangaStatus.UNKNOWN
            },
            kind = ContentKind.MANGA,
            format = detected,
            formatNote = if (detected == MangaFormat.UNKNOWN && originalLanguage in setOf("ko", "zh", "zh-hk", "zh-tw", "ja")) {
                "Тип не удалось уверенно определить по меткам; язык оригинала: $originalLanguage."
            } else null,
            officialUrl = officialLink,
            alternateTitles = alternateTitles,
            rightsNote = if (officialLink != null) {
                "Указана ссылка MangaDex на официальный английский релиз. Это не подтверждает права на другие загруженные главы."
            } else null,
            coverUrl = coverName?.let { "https://uploads.mangadex.org/covers/$id/$it" },
        )
    }

    private fun relationshipNames(
        relationships: List<JsonElement>,
        included: Map<String, JsonObject>,
        type: String,
    ): List<String> = relationships.mapNotNull { entry ->
        val relation = entry.objectOrNull() ?: return@mapNotNull null
        if (relation.string("type") != type) return@mapNotNull null
        val attributes = relation["attributes"]?.objectOrNull()
            ?: included[relation.string("id")]?.get("attributes")?.objectOrNull()
        attributes?.string("name")
    }.distinct()

    internal fun buildListUrl(page: Int, query: String?, order: String, format: MangaFormat? = null): String {
        val safePage = page.coerceIn(0, MAX_MANGA_PAGE)
        val params = buildList {
            add("limit=$MANGA_PAGE_SIZE")
            add("offset=${safePage * MANGA_PAGE_SIZE}")
            add("includes%5B%5D=cover_art")
            add("includes%5B%5D=author")
            add("contentRating%5B%5D=safe")
            add("contentRating%5B%5D=suggestive")
            when (format) {
                MangaFormat.MANHWA -> add("originalLanguage%5B%5D=ko")
                MangaFormat.MANHUA -> {
                    add("originalLanguage%5B%5D=zh")
                    add("originalLanguage%5B%5D=zh-hk")
                    add("originalLanguage%5B%5D=zh-tw")
                }
                MangaFormat.MANGA -> add("originalLanguage%5B%5D=ja")
                else -> Unit
            }
            add("order%5B${order}%5D=desc")
            if (!query.isNullOrBlank()) add("title=${encode(query)}")
        }
        return "$api/manga?${params.joinToString("&")}"
    }

    private fun parseObject(raw: String, label: String): JsonObject = try {
        json.parseToJsonElement(raw).jsonObject
    } catch (t: Throwable) {
        throw SourceUnavailable("MangaDex вернул некорректный JSON для раздела «$label»: ${t.message}", t)
    }

    private fun apiText(url: String): String {
        var attempt = 0
        while (true) {
            paceRequests()
            try {
                val reply = Http.textWithMeta(
                    url,
                    mapOf(
                        "Accept" to "application/json",
                        "User-Agent" to USER_AGENT,
                    ),
                    timeout = java.time.Duration.ofSeconds(7),
                )
                val body = reply.body.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
                val isJson = reply.contentType.contains("json", ignoreCase = true) ||
                    body.startsWith("{") || body.startsWith("[")
                if (!isJson || body.startsWith("<")) {
                    throw SourceUnavailable(
                        "MangaDex API вместо JSON вернул HTML или страницу проверки доступа. " +
                            "Проверь DNS, VPN, прокси или блокировку провайдера.",
                    )
                }
                return reply.body
            } catch (t: HttpStatusException) {
                if (t.status == 429 && attempt < 1) {
                    val waitSeconds = (t.retryAfterSeconds ?: 1L).coerceIn(1L, 2L)
                    Thread.sleep(waitSeconds * 1000L)
                    attempt++
                    continue
                }
                val message = when (t.status) {
                    403 -> "MangaDex API вернул HTTP 403. Возможна региональная блокировка или временное ограничение IP."
                    404 -> "MangaDex не нашёл запрошенный объект (HTTP 404)."
                    429 -> "MangaDex ограничил частоту запросов (HTTP 429). Подожди немного и повтори поиск."
                    in 500..599 -> "MangaDex API временно недоступен (HTTP ${t.status})."
                    else -> "MangaDex API вернул HTTP ${t.status}: ${t.responseSnippet}"
                }
                throw SourceUnavailable(message, t)
            } catch (t: SourceUnavailable) {
                throw t
            } catch (t: Exception) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (t is InterruptedException) Thread.currentThread().interrupt()
                val message = when (t) {
                    is java.net.UnknownHostException -> "не удалось разрешить api.mangadex.org через DNS"
                    is java.net.SocketTimeoutException, is java.net.http.HttpTimeoutException -> "таймаут соединения с API"
                    else -> t.message ?: t::class.simpleName ?: "ошибка сети"
                }
                throw SourceUnavailable("MangaDex API недоступен: $message", t)
            }
        }
    }

    private fun paceRequests() {
        synchronized(RATE_LIMIT_LOCK) {
            val now = System.currentTimeMillis()
            val wait = (lastRequestAt + MIN_REQUEST_INTERVAL_MS - now).coerceAtLeast(0L)
            if (wait > 0) Thread.sleep(wait)
            lastRequestAt = System.currentTimeMillis()
        }
    }

    private fun localized(element: JsonElement?): String? {
        val values = element.objectOrNull() ?: return element?.stringValue()?.takeIf { it.isNotBlank() }
        for (key in listOf("ru", "en", "ja-ro", "ja", "ko", "zh")) {
            values[key]?.stringValue()?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return values.values.firstNotNullOfOrNull { it.stringValue()?.takeIf(String::isNotBlank) }
    }

    private fun encode(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())

    private fun trimNumber(value: Double): String =
        if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()

    override fun mangaUrl(manga: Manga): String = "$siteUrl/title/${manga.url}"
    override fun chapterUrl(chapter: Chapter): String = "$siteUrl/chapter/${chapter.url}"

    private fun JsonElement?.objectOrNull(): JsonObject? = this as? JsonObject
    private fun JsonElement?.arrayOrNull(): JsonArray? = this as? JsonArray
    private fun JsonElement?.stringValue(): String? = runCatching { this?.jsonPrimitive?.contentOrNull }.getOrNull()
    private fun JsonObject.string(key: String): String? = this[key].stringValue()

    companion object {
        const val MANGA_PAGE_SIZE = 100
        const val CHAPTER_PAGE_SIZE = 500
        const val MAX_MANGA_OFFSET = 9_900
        const val MAX_MANGA_PAGE = MAX_MANGA_OFFSET / MANGA_PAGE_SIZE
        const val MAX_CHAPTER_OFFSET = 9_500
        const val USER_AGENT = "Akkord/1.0 (Kotlin Desktop Reader)"
        const val MIN_REQUEST_INTERVAL_MS = 250L
        private val RATE_LIMIT_LOCK = Any()
        @Volatile private var lastRequestAt = 0L
    }
}
