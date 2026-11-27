package dev.akkord.data.sources

import dev.akkord.core.Chapter
import dev.akkord.core.ChapterNumbers
import dev.akkord.core.ChapterPayload
import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import dev.akkord.core.MangaFormat
import dev.akkord.core.MangaStatus
import dev.akkord.data.Http
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * Native Senkuro GraphQL fallback for cases where the Mihon WebView extension is unreliable.
 *
 * Формат здесь фильтруется локально после ответа GraphQL, поэтому источник не
 * считается format-aware: в общем пакете поиска он получает меньший вес, а
 * недостающие страницы добирает через [ContinueFormatSearchOnEmpty].
 */
class SenkuroSource(private val bearerToken: String = "") : Source, FormatMetadataSource, ContinueFormatSearchOnEmpty {
    override val id = "senkuro-direct"
    override val name = "Senkuro (RU)"
    override val lang = "ru"
    override val description = "Нативный GraphQL-поиск Senkuro с русскими локализованными названиями"
    override val kinds = setOf(ContentKind.MANGA)
    override val siteUrl = SITE_URL

    private val client = HttpClient.newBuilder()
        .version(HttpClient.Version.HTTP_2)
        .connectTimeout(Duration.ofSeconds(4))
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build()
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val detailsCache = ConcurrentHashMap<String, CachedDetails>()

    suspend fun popularByFormat(page: Int, format: MangaFormat): List<Manga> =
        withContext(Dispatchers.IO) { resolveFormatCandidates(popular(page), format) }

    suspend fun searchByFormat(query: String, page: Int, format: MangaFormat): List<Manga> =
        withContext(Dispatchers.IO) {
            val items = if (query.isBlank()) popular(page) else search(query, page)
            resolveFormatCandidates(items, format)
        }

    private suspend fun resolveFormatCandidates(items: List<Manga>, format: MangaFormat): List<Manga> = coroutineScope {
        val limiter = Semaphore(6)
        items.map { item ->
            async(Dispatchers.IO) {
                val resolved = if (item.format != MangaFormat.UNKNOWN) item else {
                    limiter.withPermit {
                        try {
                            details(item) ?: item
                        } catch (t: Throwable) {
                            if (t is CancellationException) throw t
                            item
                        }
                    }
                }
                resolved.takeIf { it.format == format }
            }
        }.awaitAll().filterNotNull().distinctBy { it.id }
    }

    override suspend fun search(query: String, page: Int): List<Manga> {
        val q = query.trim()
        if (q.length < 2 || page < 0) return emptyList()
        val pageSize = 40
        val requested = ((page + 1L) * pageSize).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val directResult = runCatching {
            val data = gql(
                "search",
                SEARCH_QUERY,
                buildJsonObject {
                    put("query", q)
                    put("first", requested)
                },
            )
            data["search"]?.obj()?.array("edges").orEmpty().mapNotNull(::mapSearchEdge)
        }
        val directPage = directResult.getOrDefault(emptyList()).drop(page * pageSize).take(pageSize)
        val fallbackResult = if (directPage.isEmpty()) {
            runCatching { searchOriginalNames(q, page) }
        } else {
            Result.success(emptyList())
        }
        val fallbackPage = fallbackResult.getOrDefault(emptyList())
        val combined = (directPage + fallbackPage).distinctBy {
            it.url.substringAfterLast('/').substringBefore('?').ifBlank { it.title.trim().lowercase() }
        }
        if (combined.isEmpty()) {
            val errors = listOfNotNull(
                directResult.exceptionOrNull()?.message,
                fallbackResult.exceptionOrNull()?.message,
            ).distinct()
            if (errors.isNotEmpty()) throw SourceUnavailable("Senkuro: поиск по локализованным и оригинальным названиям не сработал. ${errors.joinToString("; ")}")
        }
        return combined
    }

    private fun mapSearchEdge(edge: JsonElement): Manga? {
        val node = edge.obj().obj("node")
        val slug = node.string("slug")?.takeIf { it.isNotBlank() } ?: return null
        val title = title(node.array("titles"), node["originalName"])
            .ifBlank { slug.replace('-', ' ').replaceFirstChar { it.uppercase() } }
        val alternatives = node.array("alternativeNames").mapNotNull { it.obj().string("content") }
            .filter { it.isNotBlank() && !it.equals(title, true) }.distinct()
        return Manga(
            id = "$id:$slug",
            sourceId = id,
            url = slug,
            title = title,
            alternateTitles = alternatives,
            kind = ContentKind.MANGA,
            format = format(node.string("type")),
            coverUrl = cover(node["cover"]).ifBlank { null },
        )
    }

    /** Fallback for titles indexed only by the site's original-name catalogue filter. */
    private fun searchOriginalNames(query: String, page: Int): List<Manga> {
        var cursor: String? = null
        var connection: JsonObject? = null
        repeat(page + 1) {
            val variables = buildJsonObject {
                put("first", 30)
                put("search", query)
                put("after", cursor?.let { kotlinx.serialization.json.JsonPrimitive(it) } ?: kotlinx.serialization.json.JsonNull)
                put("orderField", "POPULARITY_SCORE")
                put("orderDirection", "DESC")
            }
            connection = gql("fetchMangas", MANGAS_QUERY, variables)["mangas"]?.obj()
            val current = connection ?: return emptyList()
            val pageInfo = current.obj("pageInfo")
            if (it < page) {
                if (!pageInfo.bool("hasNextPage")) return emptyList()
                cursor = pageInfo.string("endCursor") ?: return emptyList()
            }
        }
        return connection?.array("edges").orEmpty().mapNotNull { edge ->
            val node = edge.obj().obj("node")
            val slug = node.string("slug")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val name = title(node.array("titles"), node["originalName"])
                .ifBlank { slug.replace('-', ' ').replaceFirstChar { it.uppercase() } }
                Manga(
                id = "$id:$slug",
                sourceId = id,
                url = slug,
                title = name,
                kind = ContentKind.MANGA,
                format = format(node.string("type")),
                coverUrl = cover(node["cover"]).ifBlank { null },
            )
        }
    }

    override suspend fun popular(page: Int): List<Manga> = catalog(page, "POPULARITY_SCORE")

    override suspend fun latest(page: Int): List<Manga> = catalog(page, "LAST_CHAPTER_AT")

    override suspend fun details(manga: Manga): Manga? {
        val data = mangaData(manga.url)
        val raw = data["manga"]?.obj() ?: return null
        return mapDetails(raw, manga.id)
    }

    override suspend fun chapters(manga: Manga): List<Chapter> {
        val raw = mangaData(manga.url)["manga"]?.obj() ?: return emptyList()
        val branches = raw.array("branches").sortedWith(
            compareByDescending<JsonElement> { it.obj().bool("primaryBranch") }
                .thenByDescending { it.obj().number("chapters") ?: 0.0 },
        )
        val result = ArrayList<Chapter>()
        val seen = HashSet<String>()

        for (branch in branches) {
            val branchObject = branch.obj()
            val branchId = branchObject.string("id") ?: continue
            val team = branchObject.array("primaryTeamActivities")
                .firstOrNull()?.obj()?.obj("team")?.string("name")
            var after: String? = null

            for (pageIndex in 0 until MAX_CHAPTER_PAGES) {
                val variables = buildJsonObject {
                    put("branchId", branchId)
                    if (after == null) put("after", kotlinx.serialization.json.JsonNull)
                    else put("after", after!!)
                    put("orderBy", buildJsonObject {
                        put("field", "NUMBER")
                        put("direction", "DESC")
                    })
                }
                val response = gql("fetchMangaChapters", CHAPTERS_QUERY, variables)
                val connection = response["mangaChapters"]?.obj() ?: break
                for (edge in connection.array("edges")) {
                    val node = edge.obj().obj("node")
                    val slug = node.string("slug") ?: node.string("id") ?: continue
                    if (!seen.add(slug)) continue
                    val number = node.number("number") ?: -1.0
                    val chapterName = node.string("name")?.takeIf { it.isNotBlank() }
                    val volume = node.number("volume") ?: -1.0
                    val label = if (number >= 0) ChapterNumbers.title(number, volume) else "Глава"
                    val name = buildString {
                        append(label)
                        if (chapterName != null) append(": ").append(chapterName)
                    }
                    result += Chapter(
                        id = "${manga.id}/$branchId/$slug",
                        mangaId = manga.id,
                        url = slug,
                        name = name,
                        number = number,
                        volume = volume,
                        scanlator = team,
                        dateUpload = node.string("createdAt")?.let(::parseDate) ?: 0L,
                    )
                }
                val pageInfo = connection.obj("pageInfo")
                if (!pageInfo.bool("hasNextPage")) break
                after = pageInfo.string("endCursor") ?: break
            }
        }
        return result.sortedByDescending { it.number }
    }

    override suspend fun load(chapter: Chapter): ChapterPayload {
        val slug = chapter.url.substringAfterLast('/').substringBefore('?').trim()
        if (slug.isBlank()) throw SourceUnavailable("Senkuro: у главы отсутствует slug")
        val data = gql(
            "fetchMangaChapter",
            CHAPTER_QUERY,
            buildJsonObject {
                put("slug", slug)
                put("cdnQuality", "auto")
            },
        )
        val pages = data["mangaChapter"]?.obj()?.array("pages").orEmpty()
            .sortedBy { it.obj().number("number") ?: 0.0 }
            .mapNotNull { page ->
                val image = page.obj().obj("image")
                image.obj("compress").string("url")
                    ?: image.obj("original").string("url")
            }
            .filter { it.startsWith("https://") || it.startsWith("http://") }
        if (pages.isEmpty()) throw SourceUnavailable("Senkuro не вернул страницы главы «${chapter.name}»")
        return ChapterPayload(ContentKind.MANGA, images = pages)
    }

    override fun mangaUrl(manga: Manga): String = "$SITE_URL/manga/${normalizeMangaSlug(manga.url)}/chapters"

    override fun chapterUrl(chapter: Chapter): String =
        "$SITE_URL/manga/${chapter.mangaId.substringAfterLast(':')}/chapters"

    private fun catalog(page: Int, orderField: String): List<Manga> {
        var cursor: String? = null
        var connection: JsonObject? = null
        repeat(page + 1) { index ->
            val variables = buildJsonObject {
                put("first", 30)
                if (cursor == null) put("after", kotlinx.serialization.json.JsonNull) else put("after", cursor!!)
                put("orderField", orderField)
                put("orderDirection", "DESC")
            }
            connection = gql("fetchMangas", MANGAS_QUERY, variables)["mangas"]?.obj()
            val current = connection ?: return emptyList()
            if (index < page) {
                val info = current.obj("pageInfo")
                if (!info.bool("hasNextPage")) return emptyList()
                cursor = info.string("endCursor") ?: return emptyList()
            }
        }
        return connection?.array("edges").orEmpty().mapNotNull { edge ->
            val node = edge.obj().obj("node")
            val slug = node.string("slug") ?: return@mapNotNull null
            val title = title(node.array("titles"), node["originalName"])
            if (title.isBlank()) return@mapNotNull null
            Manga(
                id = "$id:$slug",
                sourceId = id,
                url = slug,
                title = title,
                kind = ContentKind.MANGA,
                format = format(node.string("type")),
                coverUrl = cover(node["cover"]).ifBlank { null },
            )
        }
    }

    private fun mangaData(value: String): JsonObject {
        val slug = normalizeMangaSlug(value)
        require(slug.isNotBlank()) { "У произведения Senkuro отсутствует slug" }
        val cached = detailsCache[slug]
        if (cached != null && System.currentTimeMillis() - cached.createdAt < CACHE_TTL) return cached.data
        val data = gql(
            "fetchManga",
            MANGA_QUERY,
            buildJsonObject { put("slug", slug) },
        )
        data["manga"]?.obj() ?: throw SourceUnavailable("Senkuro не нашёл произведение '$slug'")
        detailsCache[slug] = CachedDetails(System.currentTimeMillis(), data)
        return data
    }

    private fun normalizeMangaSlug(value: String): String {
        val path = runCatching {
            val uri = URI(value)
            if (uri.isAbsolute) uri.path.orEmpty() else value
        }.getOrDefault(value)
        return path.substringAfter("/manga/", path)
            .substringBefore('/')
            .substringBefore('?')
            .trim('/')
    }

    private fun mapDetails(raw: JsonObject, id: String): Manga {
        val slug = raw.string("slug") ?: error("Senkuro вернул произведение без slug")
        val labels = raw.array("labels").mapNotNull { label -> title(label.obj().array("titles"), null).ifBlank { null } }
        val staff = raw.array("mainStaff").mapNotNull { it.obj().obj("person").string("name") }
        val localizations = raw.array("localizations")
        val preferred = localizations.firstOrNull { it.obj().string("lang") == "RU" }
            ?: localizations.firstOrNull { it.obj().string("lang") == "EN" }
        val description = flattenText(preferred?.obj()?.get("description"))
        val alternatives = raw.array("alternativeNames").mapNotNull { it.obj().string("content") }.filter { it.isNotBlank() }
        val fullDescription = buildString {
            if (alternatives.isNotEmpty()) append("Альтернативные названия: ").append(alternatives.joinToString(" / "))
            if (description.isNotBlank()) {
                if (isNotEmpty()) append("\n\n")
                append(description)
            }
        }
        return Manga(
            id = id,
            sourceId = this.id,
            url = slug,
            title = title(raw.array("titles"), raw["originalName"]).ifBlank { slug },
            alternateTitles = alternatives.distinct(),
            author = staff.joinToString(", ").ifBlank { null },
            description = fullDescription.ifBlank { null },
            genres = labels,
            status = status(raw.string("status")),
            kind = ContentKind.MANGA,
            format = format(raw.string("type")),
            coverUrl = cover(raw["cover"]).ifBlank { null },
        )
    }

    private fun gql(operation: String, query: String, variables: JsonObject): JsonObject {
        val body = buildJsonObject {
            put("operationName", operation)
            put("query", query)
            put("variables", variables)
        }
        val requestBuilder = HttpRequest.newBuilder(URI(API_URL))
            .timeout(Duration.ofSeconds(7))
            .header("Content-Type", "application/json")
            .header("Accept", "application/graphql-response+json, application/json, */*")
            .header("Accept-Language", "ru-RU,ru;q=0.9,en;q=0.7")
            .header("Origin", SITE_URL)
            .header("Referer", "$SITE_URL/")
            .header("User-Agent", Http.UA)
        val token = bearerToken.trim().removePrefix("Bearer ").removePrefix("bearer ").trim()
        if (token.isNotBlank()) requestBuilder.header("Authorization", "Bearer $token")
        val request = requestBuilder
            .POST(HttpRequest.BodyPublishers.ofString(body.toString(), Charsets.UTF_8))
            .build()
        val response = try {
            client.send(request, HttpResponse.BodyHandlers.ofString(Charsets.UTF_8))
        } catch (t: Exception) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            if (t is InterruptedException) Thread.currentThread().interrupt()
            throw SourceUnavailable("Senkuro: не удалось связаться с GraphQL API: ${t.message ?: t::class.simpleName}", t)
        }
        if (response.statusCode() == 403) {
            throw SourceUnavailable("Senkuro вернул HTTP 403. Возможна региональная блокировка или требование сессии.")
        }
        if (response.statusCode() == 429) throw SourceUnavailable("Senkuro ограничил частоту запросов (HTTP 429). Повтори позже.")
        if (response.statusCode() !in 200..299) {
            throw SourceUnavailable("Senkuro GraphQL: HTTP ${response.statusCode()} — ${response.body().take(180)}")
        }
        val root = runCatching { json.parseToJsonElement(response.body()).obj() }
            .getOrElse { throw SourceUnavailable("Senkuro вернул некорректный JSON", it) }
        val error = root.array("errors").firstOrNull()?.obj()?.string("message")
        if (!error.isNullOrBlank()) throw SourceUnavailable("Senkuro GraphQL: $error")
        return root.obj("data")
    }

    private fun title(titles: JsonArray, originalName: JsonElement?): String {
        val items = titles.map { it.obj() }
        val ru = items.firstOrNull { it.string("lang")?.equals("RU", true) == true }?.string("content")
        val en = items.firstOrNull { it.string("lang")?.equals("EN", true) == true }?.string("content")
        val any = items.firstOrNull()?.string("content")
        val original = when (originalName) {
            is JsonObject -> originalName.string("content")
            else -> originalName?.jsonPrimitive?.contentOrNull
        }
        return sequenceOf(ru, en, any, original).firstOrNull { !it.isNullOrBlank() }.orEmpty()
    }

    private fun cover(element: JsonElement?): String =
        element.obj().obj("main").string("url").orEmpty()

    private fun flattenText(element: JsonElement?): String {
        if (element == null) return ""
        if (element is JsonArray) return element.mapNotNull { flattenText(it).takeIf(String::isNotBlank) }.joinToString("\n")
        val obj = element as? JsonObject ?: return ""
        val text = obj.string("text")
        if (!text.isNullOrBlank()) return text
        return obj.array("content").mapNotNull { flattenText(it).takeIf(String::isNotBlank) }.joinToString("\n")
    }

    private fun format(value: String?): MangaFormat = when (value?.uppercase()) {
        "MANGA", "OEL_MANGA" -> MangaFormat.MANGA
        "MANHWA" -> MangaFormat.MANHWA
        "MANHUA" -> MangaFormat.MANHUA
        "COMICS", "COMIC" -> MangaFormat.COMIC
        "WEBTOON" -> MangaFormat.WEBTOON
        "LIGHT_NOVEL", "LIGHTNOVEL" -> MangaFormat.LIGHT_NOVEL
        "NOVEL" -> MangaFormat.NOVEL
        else -> MangaFormat.UNKNOWN
    }

    private fun status(value: String?): MangaStatus = when (value?.uppercase()) {
        "ONGOING" -> MangaStatus.ONGOING
        "FINISHED" -> MangaStatus.COMPLETED
        "FROZEN" -> MangaStatus.ON_HIATUS
        "DROPPED" -> MangaStatus.CANCELLED
        else -> MangaStatus.UNKNOWN
    }

    private fun parseDate(value: String): Long = runCatching { Instant.parse(value).toEpochMilli() }.getOrDefault(0L)

    private fun JsonElement?.obj(): JsonObject = this as? JsonObject ?: JsonObject(emptyMap())
    private fun JsonObject.obj(key: String): JsonObject = this[key].obj()
    private fun JsonObject.array(key: String): JsonArray = this[key] as? JsonArray ?: JsonArray(emptyList())
    private fun JsonObject.string(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull
    private fun JsonObject.number(key: String): Double? = this[key]?.jsonPrimitive?.doubleOrNull
    private fun JsonObject.bool(key: String): Boolean = this[key]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false

    private data class CachedDetails(val createdAt: Long, val data: JsonObject)

    companion object {
        private const val SITE_URL = "https://senkuro.me"
        private const val API_URL = "https://api.senkuro.com/graphql"
        private const val CACHE_TTL = 90_000L
        private const val MAX_CHAPTER_PAGES = 50

        internal val SEARCH_QUERY = """
            query search(${'$'}query: String!, ${'$'}first: Int = 30) {
              search(query: ${'$'}query, type: MANGA, first: ${'$'}first) {
                edges { node { __typename ... on SearchManga {
                  id slug type status
                  originalName { lang content }
                  titles { lang content }
                  cover { id main: resize(width: 300, height: 420, format: WEBP) { url } }
                } } }
              }
            }
        """.trimIndent()

        internal val MANGAS_QUERY = """
            query fetchMangas(${'$'}first: Int = 30, ${'$'}after: String, ${'$'}search: String, ${'$'}orderField: MangaOrderField = POPULARITY_SCORE, ${'$'}orderDirection: OrderDirection = DESC) {
              mangas(first: ${'$'}first, after: ${'$'}after, search: ${'$'}search, orderBy: {field: ${'$'}orderField, direction: ${'$'}orderDirection}) {
                edges { node { id slug type titles { lang content } originalName { lang content } cover { main: resize(width: 300, height: 420, format: WEBP) { url } } } }
                pageInfo { hasNextPage endCursor }
              }
            }
        """.trimIndent()

        internal val MANGA_QUERY = """
            query fetchManga(${'$'}slug: String!) {
              manga(slug: ${'$'}slug) {
                id slug type status rating
                originalName { lang content }
                titles { lang content }
                alternativeNames { lang content }
                localizations {
                  lang
                  description {
                    __typename
                    ... on TiptapNodeText { text }
                    ... on TiptapNodeNestedBlock { content { __typename ... on TiptapNodeText { text } } }
                    ... on TiptapNodeHeading { content { __typename ... on TiptapNodeText { text } } }
                  }
                }
                labels { id slug titles { lang content } }
                mainStaff { roles person { name } }
                cover { main: resize(width: 600, height: 850, format: WEBP) { url } }
                branches { id lang chapters primaryBranch primaryTeamActivities { team { id name } } }
              }
            }
        """.trimIndent()

        private val CHAPTERS_QUERY = """
            query fetchMangaChapters(${'$'}branchId: ID!, ${'$'}after: String, ${'$'}orderBy: MangaChapterOrder!) {
              mangaChapters(first: 100, branchId: ${'$'}branchId, after: ${'$'}after, orderBy: ${'$'}orderBy) {
                edges { node { id slug name number volume createdAt } }
                pageInfo { hasNextPage endCursor }
              }
            }
        """.trimIndent()

        private val CHAPTER_QUERY = """
            query fetchMangaChapter(${'$'}slug: String!, ${'$'}cdnQuality: String) {
              mangaChapter(slug: ${'$'}slug) {
                id slug name number volume
                pages(cdnQuality: ${'$'}cdnQuality) {
                  number
                  image { original { url width height } compress: resize(width: 1200, quality: 80, format: WEBP) { url } }
                }
              }
            }
        """.trimIndent()
    }
}
