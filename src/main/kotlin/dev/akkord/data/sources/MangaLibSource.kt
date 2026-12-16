package dev.akkord.data.sources

import dev.akkord.core.Chapter
import dev.akkord.core.ChapterPayload
import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import dev.akkord.core.MangaFormat
import dev.akkord.core.MangaStatus
import dev.akkord.core.RightsStatus
import dev.akkord.core.detectMangaFormatFromMetadata
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant

/** Native MangaLib adapter. It bypasses the broken Mihon WebView extension. */
class MangaLibSource : Source, FormatAwareSource {
    override val id = "mangalib-direct"
    override val name = "MangaLib (RU)"
    override val lang = "ru"
    override val siteUrl = "https://mangalib.me"
    override val description = "Нативный клиент JSON API MangaLib без WebView"
    override val kinds = setOf(ContentKind.MANGA)

    private val api = "https://api.cdnlibs.org/api"
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val client = HttpClient.newBuilder()
        .version(HttpClient.Version.HTTP_2)
        .connectTimeout(Duration.ofSeconds(4))
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build()

    @Volatile
    private var imageServer: String? = null

    override suspend fun search(query: String, page: Int): List<Manga> =
        loadCatalog(page, query.trim(), null)

    override suspend fun popular(page: Int): List<Manga> = loadCatalog(page, null, null)

    override suspend fun popularByFormat(page: Int, format: MangaFormat): List<Manga> =
        loadCatalog(page, null, format)

    override suspend fun searchByFormat(query: String, page: Int, format: MangaFormat): List<Manga> =
        loadCatalog(page, query.trim(), format)

    private suspend fun loadCatalog(page: Int, query: String?, format: MangaFormat?): List<Manga> {
        if (!query.isNullOrBlank() && query.length < 2) return emptyList()
        val url = buildCatalogUrl(page, query, format)
        val loaded = requestData(url).array().mapNotNull { it.objectOrNull()?.let(::mapManga) }
        val typeFilterApplied = format != null && formatTypeId(format) != null
        return loaded.mapNotNull { manga ->
            when {
                typeFilterApplied -> manga.copy(format = format!!)
                format == null || manga.format == format -> manga
                else -> null
            }
        }.distinctBy { it.url }
    }

    internal fun buildCatalogUrl(page: Int, query: String?, format: MangaFormat?): String {
        val params = mutableListOf("site_id%5B%5D=1", "page=${page + 1}", "limit=60")
        query?.takeIf { it.isNotBlank() }?.let { params += "q=${encode(it)}" }
        formatTypeId(format)?.let { params += "types%5B%5D=$it" }
        return "$api/manga?${params.joinToString("&")}"
    }

    internal fun formatTypeId(format: MangaFormat?): Int? = when (format) {
        MangaFormat.MANGA -> 1
        MangaFormat.MANHWA -> 5
        MangaFormat.MANHUA -> 6
        MangaFormat.COMIC -> 9
        else -> null
    }

    internal fun formatFromType(typeId: Int?): MangaFormat? = when (typeId) {
        1 -> MangaFormat.MANGA
        5 -> MangaFormat.MANHWA
        6 -> MangaFormat.MANHUA
        9 -> MangaFormat.COMIC
        else -> null
    }

    override suspend fun latest(page: Int): List<Manga> {
        val url = "$api/manga?site_id%5B%5D=1&page=${page + 1}&limit=60&sort_by=updated_at&sort_type=desc"
        return requestData(url).array().mapNotNull { it.objectOrNull()?.let(::mapManga) }
    }

    override suspend fun details(manga: Manga): Manga? = manga

    override suspend fun chapters(manga: Manga): List<Chapter> {
        val response = requestData("$api/manga/${encodePath(manga.url)}/chapters?site_id%5B%5D=1")
        return parseChaptersData(response, manga)
    }

    internal fun parseChaptersResponse(raw: String, manga: Manga): List<Chapter> =
        parseChaptersData(json.parseToJsonElement(raw), manga)

    private fun parseChaptersData(response: JsonElement, manga: Manga): List<Chapter> {
        val chapterItems = when (response) {
            is JsonArray -> response.toList()
            is JsonObject -> sequenceOf("chapters", "content", "items", "data")
                .mapNotNull { key -> response[key] as? JsonArray }
                .firstOrNull()?.toList().orEmpty()
            else -> emptyList()
        }
        val seen = HashSet<String>()
        return chapterItems.flatMap { rawChapter ->
            val item = rawChapter.objectOrNull() ?: return@flatMap emptyList()
            val id = item.string("id") ?: item.string("chapter_id") ?: ""
            val numberText = item.string("number") ?: item.string("item_number") ?: item.string("chapter") ?: ""
            val volumeText = item.string("volume") ?: item.string("tome") ?: ""
            val number = numberText.toDoubleOrNull() ?: -1.0
            val volume = volumeText.toDoubleOrNull() ?: -1.0
            val title = item.string("name")?.takeIf { it.isNotBlank() }
            val rawBranches = item["branches"]
            val branches = when (rawBranches) {
                is JsonArray -> rawBranches.toList()
                is JsonObject -> listOf(rawBranches)
                else -> if (item.string("branch_id") != null || item.string("id") != null) listOf(rawChapter) else emptyList()
            }
            branches.mapNotNull { rawBranch ->
                val branch = rawBranch.objectOrNull() ?: return@mapNotNull null
                val branchId = branch.string("branch_id") ?: branch.string("id") ?: return@mapNotNull null
                val chapterKey = id.ifBlank { item.string("id") ?: numberText }
                val key = "$chapterKey:$branchId:$numberText:$volumeText"
                if (!seen.add(key)) return@mapNotNull null
                val teamsElement = branch["teams"] ?: branch["publishers"]
                val teams = when (teamsElement) {
                    is JsonArray -> teamsElement.mapNotNull { it.objectOrNull()?.string("name") ?: it.stringValue() }
                    is JsonObject -> listOfNotNull(teamsElement.string("name"))
                    else -> emptyList()
                }
                val chapterName = buildString {
                    append(if (number >= 0) "Глава ${formatNumber(number)}" else "Глава")
                    if (title != null) append(" — ").append(title)
                }
                Chapter(
                    id = "${manga.id}/$chapterKey-$branchId",
                    mangaId = manga.id,
                    url = listOf(manga.url, branchId, numberText, volumeText).joinToString("|"),
                    name = chapterName,
                    number = number,
                    volume = volume,
                    scanlator = teams.joinToString(", ").ifBlank { null },
                    dateUpload = branch.string("created_at")?.let(::parseDate) ?: 0L,
                )
            }
        }.sortedWith(compareBy({ it.volume }, { it.number }, { it.scanlator.orEmpty() }))
    }

    override suspend fun load(chapter: Chapter): ChapterPayload {
        val parts = chapter.url.split('|')
        if (parts.size < 4) throw SourceUnavailable("MangaLib: некорректная ссылка главы")
        val slug = parts[0]
        val branchId = parts[1]
        val number = parts[2]
        val volume = parts[3]
        val volumeQuery = if (volume.isBlank()) "" else "&volume=${encode(volume)}"
        val url = "$api/manga/${encodePath(slug)}/chapter?branch_id=${encode(branchId)}" +
            "&number=${encode(number)}$volumeQuery&site_id%5B%5D=1"
        val data = requestData(url).objectOrNull() ?: throw SourceUnavailable("MangaLib не вернул данные главы")
        val pages = data.array("pages").mapNotNull { page ->
            val pageUrl = page.objectOrNull()?.string("url") ?: return@mapNotNull null
            resolveImage(pageUrl)
        }
        if (pages.isEmpty()) {
            val bundle = data["bundle"] as? JsonObject
            val isOpen = bundle?.boolean("is_open")
            val priceKopecks = bundle?.string("price")?.toLongOrNull()
            if (bundle != null && isOpen == false) {
                val price = priceKopecks?.takeIf { it > 0 }?.let { " (${it / 100} ₽)" }.orEmpty()
                throw SourceUnavailable(
                    "Глава «${chapter.name}» платная на MangaLib$price. " +
                        "Открой бесплатную главу или сайт источника.",
                )
            }
            throw SourceUnavailable("MangaLib не вернул страницы главы «${chapter.name}»")
        }
        return ChapterPayload(ContentKind.MANGA, images = pages)
    }

    override fun mangaUrl(manga: Manga): String = "$siteUrl/ru/manga/${manga.url}"

    override fun chapterUrl(chapter: Chapter): String? {
        val parts = chapter.url.split('|')
        if (parts.size < 4) return mangaUrlFromChapter(chapter)
        val volume = parts[3].ifBlank { "0" }
        return "$siteUrl/ru/${parts[0]}/read/v${encode(volume)}/c${encode(parts[2])}"
    }

    private fun mangaUrlFromChapter(chapter: Chapter): String {
        val slug = chapter.mangaId.substringAfterLast(':')
        return if (slug.isBlank()) "$siteUrl/ru/manga" else "$siteUrl/ru/manga/$slug"
    }

    private fun mapManga(item: JsonObject): Manga? {
        val slug = item.string("slug_url") ?: return null
        val title = item.string("rus_name")?.takeIf { it.isNotBlank() }
            ?: item.string("name")?.takeIf { it.isNotBlank() }
            ?: return null
        val type = item.obj("type")
        val typeLabel = type.string("label")
        val typeId = type.string("id")?.toIntOrNull()
        val statusLabel = item.obj("status").string("label")
        val cover = item.obj("cover").string("thumbnail")
            ?: item.obj("cover").string("default")
            ?: item.obj("cover").string("md")
        val licensed = item.boolean("is_licensed")
        val link = "$siteUrl/ru/manga/$slug"
        val tags = item.array("genres").mapNotNull { it.objectOrNull()?.string("name") ?: it.stringValue() }
        return Manga(
            id = "$id:$slug",
            sourceId = id,
            url = slug,
            title = title,
            alternateTitles = listOfNotNull(
                item.string("name"), item.string("rus_name"), item.string("eng_name"), item.string("other_name"),
            ).filter { it.isNotBlank() && !it.equals(title, true) }.distinct(),
            author = item.array("authors").mapNotNull { author ->
                author.objectOrNull()?.string("name") ?: author.stringValue()
            }.joinToString(", ").ifBlank { null },
            description = item.string("summary") ?: item.string("description"),
            genres = tags,
            status = when (statusLabel?.lowercase()) {
                "онгоинг", "ongoing", "выходит" -> MangaStatus.ONGOING
                "завершён", "завершен", "completed", "finished" -> MangaStatus.COMPLETED
                "приостановлен", "пауза", "hiatus" -> MangaStatus.ON_HIATUS
                "отменён", "отменен", "cancelled", "canceled" -> MangaStatus.CANCELLED
                else -> MangaStatus.UNKNOWN
            },
            kind = ContentKind.MANGA,
            format = formatFromType(typeId) ?: detectMangaFormatFromMetadata(typeLabel),
            rightsStatus = if (licensed == true) RightsStatus.PLATFORM_LICENSED else RightsStatus.UNKNOWN,
            rightsUrl = link,
            rightsNote = when (licensed) {
                true -> "MangaLib помечает произведение как лицензированное на платформе."
                false -> "MangaLib не помечает произведение как лицензированное. Это не является самостоятельным юридическим заключением."
                null -> "Статус лицензии не предоставлен API MangaLib."
            },
            officialUrl = link,
            coverUrl = cover?.let(::resolveImage),
        )
    }

    private fun requestData(url: String): JsonElement {
        val request = HttpRequest.newBuilder(URI(url))
            .timeout(Duration.ofSeconds(7))
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json, text/plain, */*")
            .header("Accept-Language", "ru-RU,ru;q=0.9,en;q=0.8")
            .header("Referer", "$siteUrl/")
            .header("Origin", siteUrl)
            .header("Site-Id", "1")
            .GET()
            .build()
        val response = try {
            client.send(request, HttpResponse.BodyHandlers.ofString(Charsets.UTF_8))
        } catch (t: Exception) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            if (t is InterruptedException) Thread.currentThread().interrupt()
            throw SourceUnavailable("MangaLib API недоступен: ${t.message ?: t::class.simpleName}", t)
        }
        if (response.statusCode() == 403) throw SourceUnavailable("MangaLib API запретил запрос (HTTP 403). Возможна блокировка сети или региона.")
        if (response.statusCode() == 429) throw SourceUnavailable("MangaLib ограничил частоту запросов (HTTP 429). Повтори позже.")
        if (response.statusCode() !in 200..299) {
            throw SourceUnavailable("MangaLib API: HTTP ${response.statusCode()} — ${response.body().take(180)}")
        }
        val root = runCatching { json.parseToJsonElement(response.body()).objectOrNull() }
            .getOrElse { throw SourceUnavailable("MangaLib вернул некорректный JSON", it) }
            ?: throw SourceUnavailable("MangaLib вернул пустой JSON")
        root.string("message")?.takeIf { root["data"] == null }?.let { throw SourceUnavailable("MangaLib: $it") }
        return root["data"] ?: throw SourceUnavailable("MangaLib: в ответе отсутствует data")
    }

    private fun resolveImage(path: String): String {
        if (path.startsWith("https://") || path.startsWith("http://")) return path
        if (path.startsWith("//")) {
            val host = path.removePrefix("//").substringBefore('/')
            if (host.contains('.')) return "https:$path"
        }
        val base = imageServer ?: loadImageServer().also { imageServer = it }
        val cleanPath = path.trimStart('/').removePrefix("manga/")
        return base.trimEnd('/') + "/manga/" + cleanPath
    }

    private fun loadImageServer(): String {
        val request = HttpRequest.newBuilder(URI("$api/constants?fields%5B%5D=imageServers"))
            .timeout(Duration.ofSeconds(7))
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .header("Referer", "$siteUrl/")
            .header("Site-Id", "1")
            .GET().build()
        val result = runCatching { client.send(request, HttpResponse.BodyHandlers.ofString(Charsets.UTF_8)) }
            .getOrNull()
        val root = result?.takeIf { it.statusCode() in 200..299 }
            ?.let { runCatching { json.parseToJsonElement(it.body()).objectOrNull() }.getOrNull() }
        val servers = root?.objectOrNull("data")?.array("imageServers").orEmpty()
        fun siteServers(id: String) = servers.filter { server ->
            val item = server.objectOrNull() ?: return@filter false
            item.string("id") == id && item.array("site_ids").any { it.stringValue() == "1" } &&
                !item.string("url").isNullOrBlank()
        }.mapNotNull { it.objectOrNull()?.string("url") }
        // main (img2.imglib.info) часто отдаёт 403, а compress/download работают.
        return siteServers("compress").firstOrNull()
            ?: siteServers("download").firstOrNull()
            ?: siteServers("main").firstOrNull()
            ?: siteServers("secondary").firstOrNull()
            ?: servers.firstOrNull { server -> server.objectOrNull()?.array("site_ids")?.any { it.stringValue() == "1" } == true }
                ?.objectOrNull()?.string("url")
            ?: "https://img3.cdnlibs.org"
    }

    private fun formatNumber(value: Double): String = if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()
    private fun parseDate(value: String): Long = runCatching { Instant.parse(value).toEpochMilli() }.getOrDefault(0L)
    private fun encode(value: String): String = URLEncoder.encode(value, Charsets.UTF_8)
    private fun encodePath(value: String): String = value.split('/').joinToString("/") { encode(it) }

    private fun JsonElement?.objectOrNull(): JsonObject? = this as? JsonObject
    private fun JsonElement?.array(): List<JsonElement> = (this as? JsonArray)?.toList().orEmpty()
    private fun JsonObject.objectOrNull(key: String): JsonObject? = this[key] as? JsonObject
    private fun JsonObject.obj(key: String): JsonObject = objectOrNull(key) ?: JsonObject(emptyMap())
    private fun JsonObject.array(key: String): List<JsonElement> = this[key].array()
    private fun JsonObject.string(key: String): String? = this[key]?.let { it.stringValue() }
    private fun JsonObject.boolean(key: String): Boolean? = this[key]?.jsonPrimitive?.booleanOrNull
    private fun JsonElement.stringValue(): String? = runCatching { jsonPrimitive.contentOrNull }.getOrNull()

    companion object {
        private const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36"
    }
}
