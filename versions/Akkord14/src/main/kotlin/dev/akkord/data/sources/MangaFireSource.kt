package dev.akkord.data.sources

import dev.akkord.core.Chapter
import dev.akkord.core.ChapterNumbers
import dev.akkord.core.ChapterPayload
import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import dev.akkord.core.MangaStatus
import dev.akkord.core.MangaFormat
import dev.akkord.core.detectMangaFormat
import dev.akkord.data.Http
import dev.akkord.data.HttpStatusException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.net.URLEncoder
import java.time.Duration
import java.util.Base64

/** MangaFire: каталог и главы через JSON API, HTML оставлен для совместимости со старыми URL. */
class MangaFireSource : Source, FormatAwareSource {

    override val id = "mangafire"
    override val name = "MangaFire"
    override val lang = "multi"
    override val siteUrl = "https://mangafire.to"
    override val description =
        "Каталог Manga, Manhwa и Manhua. Если сайт требует динамическую Cloudflare-сессию, используй расширение Suwayomi."
    override val kinds = setOf(ContentKind.MANGA)

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    override suspend fun popular(page: Int): List<Manga> = withContext(Dispatchers.IO) {
        catalog(buildCatalogUrl(page, null, null, "views_7d"))
    }

    override suspend fun latest(page: Int): List<Manga> = withContext(Dispatchers.IO) {
        catalog(buildCatalogUrl(page, null, null, "chapter_updated_at"))
    }

    override suspend fun search(query: String, page: Int): List<Manga> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isBlank()) return@withContext popular(page)
        catalog(buildCatalogUrl(page, clean, null, "relevance"))
    }

    override suspend fun popularByFormat(page: Int, format: MangaFormat): List<Manga> = withContext(Dispatchers.IO) {
        val type = formatQueryValue(format) ?: return@withContext popular(page).filter { it.format == format }
        catalog(buildCatalogUrl(page, null, type, "views_7d"), format)
    }

    override suspend fun searchByFormat(query: String, page: Int, format: MangaFormat): List<Manga> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isBlank()) return@withContext popularByFormat(page, format)
        val type = formatQueryValue(format) ?: return@withContext search(clean, page).filter { it.format == format }
        catalog(buildCatalogUrl(page, clean, type, "relevance"), format)
    }

    internal fun buildCatalogUrl(page: Int, query: String?, type: String?, order: String): String {
        val params = mutableListOf(
            "limit=$CATALOG_PAGE_SIZE",
            "page=${page + 1}",
        )
        if (order != "relevance") params += "order%5B$order%5D=${if (order == "title") "asc" else "desc"}"
        query?.takeIf { it.isNotBlank() }?.let { params += "keyword=${URLEncoder.encode(it, Charsets.UTF_8.name())}" }
        type?.let { params += "type%5B%5D=${URLEncoder.encode(it, Charsets.UTF_8.name())}" }
        if (type == null && query != null) {
            params += "type%5B%5D=manga"
            params += "type%5B%5D=manhwa"
            params += "type%5B%5D=manhua"
        }
        return "$siteUrl/api/titles?${params.joinToString("&")}"
    }

    private fun catalog(url: String, forcedFormat: MangaFormat? = null): List<Manga> =
        parseCatalogResponse(fetchApi(url), forcedFormat)

    internal fun parseCatalogResponse(raw: String, forcedFormat: MangaFormat? = null): List<Manga> {
        val root = parseApiObject(raw, "каталог")
        val items = root.array("items") ?: root.obj("data")?.array("items") ?: return emptyList()
        return items.mapNotNull { entry ->
            val item = entry.obj() ?: return@mapNotNull null
            val title = item.string("title")?.trim()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val hid = item.string("hid") ?: item.string("id")
            val rawUrl = item.string("url") ?: hid?.let { "/title/$it" } ?: return@mapNotNull null
            val path = normalizePath(rawUrl)
            if (path.isBlank()) return@mapNotNull null
            val poster = item.obj("poster")
            val cover = poster?.string("medium") ?: poster?.string("large") ?: poster?.string("small")
            val typeLabel = item.string("type") ?: item.string("format") ?: item.array("types")
                ?.joinToString(" ") { it.stringValue().orEmpty() }.orEmpty()
            Manga(
                id = "mangafire:${hid ?: path}",
                sourceId = id,
                url = path,
                title = title,
                alternateTitles = listOfNotNull(
                    item.string("altTitle"), item.string("englishTitle"), item.string("alternativeTitle"),
                    item.string("name"),
                ).filter { it.isNotBlank() && !it.equals(title, true) }.distinct(),
                status = statusOf(item.string("status").orEmpty()),
                kind = ContentKind.MANGA,
                format = forcedFormat ?: detectMangaFormat(typeLabel),
                coverUrl = cover?.let(::absoluteUrl),
            )
        }.distinctBy { it.url }
    }

    internal fun buildChaptersUrl(mangaId: String, page: Int): String =
        "$siteUrl/api/titles/$mangaId/chapters?sort=number&order=desc&limit=$CHAPTER_PAGE_SIZE&page=${page + 1}"

    private fun formatQueryValue(format: MangaFormat): String? = when (format) {
        MangaFormat.MANGA -> "manga"
        MangaFormat.MANHWA -> "manhwa"
        MangaFormat.MANHUA -> "manhua"
        else -> null
    }

    override suspend fun chapters(manga: Manga): List<Chapter> = withContext(Dispatchers.IO) {
        val mangaId = mangaApiId(manga) ?: throw SourceUnavailable("MangaFire: не удалось определить ID произведения")
        val result = ArrayList<Chapter>()
        val seen = HashSet<String>()
        for (page in 0 until MAX_CHAPTER_PAGES) {
            val root = parseApiObject(fetchApi(buildChaptersUrl(mangaId, page)), "список глав")
            val items = root.array("items") ?: root.obj("data")?.array("items") ?: break
            if (items.isEmpty()) break
            for (entry in items) {
                val item = entry.obj() ?: continue
                val chapterId = item.string("id") ?: continue
                if (!seen.add(chapterId)) continue
                val numberText = item.string("number").orEmpty()
                val name = item.string("name").orEmpty()
                val parsed = ChapterNumbers.parse(numberText)
                val number = numberText.toDoubleOrNull() ?: parsed.chapter.takeIf { it >= 0 } ?: -1.0
                val createdRaw = item.string("createdAt")
                val createdAt = createdRaw?.toLongOrNull()
                val timestamp = when {
                    createdAt == null -> createdRaw?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0L
                    createdAt in 1L..9_999_999_999L -> createdAt * 1000L
                    else -> createdAt
                }
                result += Chapter(
                    id = "${manga.id}:$chapterId",
                    mangaId = manga.id,
                    url = chapterId,
                    name = buildString {
                        append(if (number >= 0) "Глава ${formatNumber(number)}" else "Глава")
                        if (name.isNotBlank()) append(" — ").append(name)
                    },
                    number = number,
                    volume = parsed.volume,
                    scanlator = if (item.string("type") == "official") "official" else null,
                    dateUpload = timestamp,
                )
            }
            val hasNext = root.obj("meta")?.bool("hasNext")
            if (hasNext == false || items.size < CHAPTER_PAGE_SIZE) break
        }
        result.sortedWith(compareBy({ it.volume }, { it.number }, { it.dateUpload }))
    }

    override suspend fun load(chapter: Chapter): ChapterPayload = withContext(Dispatchers.IO) {
        val chapterId = chapter.url.substringAfterLast('/').substringAfterLast(':')
        val root = parseApiObject(fetchApi("$siteUrl/api/chapters/${URLEncoder.encode(chapterId, Charsets.UTF_8.name())}"), "страницы главы")
        val data = root.obj("data") ?: root
        val pages = data.array("pages").orEmpty().mapNotNull { entry ->
            val pageUrl = entry.obj()?.string("url") ?: entry.stringValue()
            pageUrl?.takeIf { it.isNotBlank() }?.let(::absoluteUrl)
        }.distinct()
        if (pages.isEmpty()) throw SourceUnavailable("MangaFire не вернул страницы главы «${chapter.name}»")
        ChapterPayload(ContentKind.MANGA, images = pages)
    }

    override suspend fun details(manga: Manga): Manga? = withContext(Dispatchers.IO) {
        val mangaId = mangaApiId(manga) ?: return@withContext manga
        val root = parseApiObject(fetchApi("$siteUrl/api/titles/$mangaId"), "карточка произведения")
        parseDetailsResponse(root.obj("data") ?: root, manga)
    }

    override fun mangaUrl(manga: Manga): String = absoluteUrl(manga.url)

    override fun chapterUrl(chapter: Chapter): String {
        val stored = chapter.mangaId.substringAfter(':')
        val path = if (stored.startsWith('/')) stored else "/title/$stored"
        return absoluteUrl(path)
    }

    private fun fetchApi(url: String): String {
        try {
            val response = Http.textWithMeta(
                signedApiUrl(url),
                headers = mapOf(
                    "Accept" to "application/json",
                    "Referer" to "$siteUrl/",
                    "Origin" to siteUrl,
                ),
                timeout = Duration.ofSeconds(7),
            )
            val body = response.body.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
            if (!response.contentType.contains("json", true) && !body.startsWith("{") && !body.startsWith("[")) {
                throw SourceUnavailable("MangaFire вернул HTML вместо JSON API. Проверь доступность сайта или его API.")
            }
            return response.body
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            if (t is InterruptedException) Thread.currentThread().interrupt()
            if (t is SourceUnavailable) throw t
            if (t is HttpStatusException && t.status == 403) {
                throw SourceUnavailable(
                    "MangaFire API вернул HTTP 403: сервер отклонил VRF-токен/браузерную сессию. " +
                        "Прямой API сейчас недоступен. Обнови расширение MangaFire в Suwayomi и используй его; " +
                        "повторные запросы не исправят эту блокировку.",
                    t,
                )
            }
            val detail = when (t) {
                is java.net.UnknownHostException -> "ошибка DNS"
                is java.net.http.HttpTimeoutException, is java.net.SocketTimeoutException -> "таймаут после 7 секунд"
                else -> t.message ?: t::class.simpleName.orEmpty()
            }
            throw SourceUnavailable("MangaFire API: $detail", t)
        }
    }

    /** MangaFire подписывает каждый /api URL параметром vrf. */
    internal fun signedApiUrl(rawUrl: String): String {
        val uri = java.net.URI(rawUrl)
        val queryParts = uri.rawQuery.orEmpty().split('&').filter { it.isNotBlank() }
        val sortedQuery = queryParts.withIndex()
            .sortedWith(compareBy<IndexedValue<String>>(
                { runCatching { java.net.URLDecoder.decode(it.value.substringBefore('='), Charsets.UTF_8) }.getOrDefault(it.value.substringBefore('=')) },
                { it.index },
            ))
            .joinToString("&") { it.value }
        val apiPath = uri.rawPath.removePrefix("/api")
        val signedInput = buildString {
            append(if (apiPath.isBlank()) "/" else apiPath)
            if (sortedQuery.isNotBlank()) append('?').append(sortedQuery)
        }.toByteArray(Charsets.UTF_8)

        var data = signedInput
        vrfStages.forEach { stage ->
            val output = ByteArray(data.size)
            var previous = stage.iv
            for (index in data.indices) {
                val input = (data[index].toInt() and 0xFF) xor
                    (stage.key[index % stage.key.size].toInt() and 0xFF) xor previous
                previous = stage.table[input].toInt() and 0xFF
                output[index] = previous.toByte()
            }
            data = output
        }

        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(data)
        return "$rawUrl${if (uri.rawQuery.isNullOrBlank()) "?" else "&"}vrf=$token"
    }

    private data class VrfStage(val table: ByteArray, val key: ByteArray, val iv: Int)

    private fun decodeStage(table: String, key: String, iv: Int) = VrfStage(
        Base64.getDecoder().decode(table),
        Base64.getDecoder().decode(key),
        iv,
    )

    private val vrfStages by lazy {
        listOf(
            decodeStage(
                "yINlmUNho8VYJT+ibTIP+9ESiULpVEtMOoD6U6lRE0R/xwXo/Xp9NrUgC4cw/" +
                    "Lmo33vUyjUE40kUoEWIr/fxfNNcq2s79ShQ5NhNrFnJ4hXPwOu/SuXzIbuTQKG" +
                    "Fvfm08E9jvCfqAtoDqvQq3dVWPQFmJjgvkISBeXY3BgANR+yVnjGbcxZ47d6k" +
                    "LNfZPIayTq3/YGySb1KuVZodWp/WGNAO5pfMcpaK53Hhs0allBszaMaxuouOwd" +
                    "xbwgxIw6YunSsXjI05Yi0j9j4eHKfSXR8Ifo/Od+8iamRfCXTyvm7NGRGYdcQ" +
                    "0ywcK/u6RXhrbcCm4t2eCtrDgQVecJGkQ+A==",
                "0Ec58JOY3uBzJK9m3zqIOpdlF7UFiax9DmA=",
                0x5A,
            ),
            decodeStage(
                "IUFltCxD3Oc2cwCgkJffthaOg9cgPUb0LgW6H/VtfcF0kc5F25t+aWj6JH9V" +
                    "OhOaY0rAFdUxlDnl5BLNvwEJvQtP5qcw7vdb/K+chnbwnspSHT8mz5lqwz41T" +
                    "ezG0hkO06FTjJZhsyNuFLDpD2ZZxQj/QIRcF90zpmQ7Byu483WsQqUE0C342H" +
                    "L+JXngRB6fRzxRyVTaKu83h7UYTJ0QMt6ixFh6S3F8gqkKwrGTL3jHNBsD45U" +
                    "nifK8+RGtishQV2K3rujLKEkiZxpr2dYcudFW4oFsDKhad3CLBvuyTqsCo4B7m" +
                    "L5IKQ1vXo/MOOvq1I1d8ar9X6Ttu5KF4fZgiA==",
                "AAdjb1iPY8CiDmq9H34tKTBF8a3oDQ==",
                0x35,
            ),
            decodeStage(
                "NQHlu1/wVO5EmkwQymF810qqY2xG1k2obcas4Z9mCsPEIFl9pRIjFxbJ7ybM" +
                    "HbBckT5Ton85E0FOeHezbh/mjlEYpmpnlXOS8dgrqeq2KfxImTh1YK9y0PeMN" +
                    "hzA1OQzSY9brYOJq/l2QnE/hwOeZIhPixVSKIUlDb5vLcH6RWKxkIEMuP0bDw" +
                    "IqQ71AJJaEaMJL7A6YtyIwoRT+L5v4aZzodN/0+3nOGsfblFjgxSfPzVDjNFe" +
                    "Nl5P26+kEC/8AHgdrpAbt3hHz3HrRN1Y6e+JHgF7ncFWnoF0y3THL1S71WgWG" +
                    "Ca6KtSzTCCG58n68nTyj2T3Sshk7utqCtMi/ZQ==",
                "DELOJgPsVaCcblDtTGMdHzM=",
                0xBA,
            ),
        )
    }

    private fun parseApiObject(raw: String, label: String): JsonObject = try {
        json.parseToJsonElement(raw) as? JsonObject
            ?: throw IllegalArgumentException("ожидался JSON-объект")
    } catch (t: Throwable) {
        throw SourceUnavailable("MangaFire вернул некорректный JSON для раздела «$label»: ${t.message}", t)
    }

    private fun parseDetailsResponse(data: JsonObject, manga: Manga): Manga {
        val synopsis = data.string("synopsisHtml")?.let { Jsoup.parse(it).text() }
        val authors = data.array("authors").orEmpty().mapNotNull { it.obj()?.string("title") }.distinct()
        val artists = data.array("artists").orEmpty().mapNotNull { it.obj()?.string("title") }.distinct()
        val genres = data.array("genres").orEmpty().mapNotNull { it.obj()?.string("title") }.distinct()
        val poster = data.obj("poster")
        val type = data.string("type") ?: data.array("types")?.joinToString(" ") { it.stringValue().orEmpty() }.orEmpty()
        return manga.copy(
            title = data.string("title")?.takeIf { it.isNotBlank() } ?: manga.title,
            author = (authors + artists).distinct().joinToString(", ").ifBlank { manga.author },
            description = synopsis?.takeIf { it.isNotBlank() } ?: manga.description,
            genres = genres.ifEmpty { manga.genres },
            status = statusOf(data.string("status").orEmpty()).takeUnless { it == MangaStatus.UNKNOWN } ?: manga.status,
            format = detectMangaFormat(type).takeIf { it != MangaFormat.UNKNOWN } ?: manga.format,
            coverUrl = poster?.string("large")?.let(::absoluteUrl) ?: poster?.string("medium")?.let(::absoluteUrl) ?: manga.coverUrl,
        )
    }

    private fun mangaApiId(manga: Manga): String? {
        val storedId = manga.id.removePrefix("mangafire:")
        if (storedId.isNotBlank() && !storedId.startsWith('/') && !storedId.startsWith("http", true)) {
            return storedId
        }
        val path = manga.url.substringBefore('?').substringBefore('#')
        val segment = path.substringAfterLast('/')
        val hid = segment.substringBefore('-').substringBefore('.')
        return hid.takeIf { it.isNotBlank() && it.all(Char::isLetterOrDigit) }
            ?: Regex("\\.(\\d+)$").find(segment)?.groupValues?.get(1)
    }

    private fun normalizePath(raw: String): String {
        val path = if (raw.startsWith("http://") || raw.startsWith("https://")) {
            runCatching { java.net.URI(raw).rawPath }.getOrNull().orEmpty()
        } else raw.substringBefore('?').substringBefore('#')
        return path.takeIf { it.isNotBlank() }?.let { if (it.startsWith('/')) it else "/$it" }.orEmpty()
    }

    private fun absoluteUrl(raw: String): String = when {
        raw.startsWith("https://") || raw.startsWith("http://") -> raw
        raw.startsWith("//") -> "https:$raw"
        raw.startsWith("/") -> siteUrl + raw
        else -> "$siteUrl/$raw"
    }

    private fun formatNumber(value: Double): String =
        if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()

    private fun JsonElement?.obj(): JsonObject? = this as? JsonObject
    private fun JsonElement?.array(): JsonArray? = this as? JsonArray
    private fun JsonObject.obj(key: String): JsonObject? = this[key].obj()
    private fun JsonObject.array(key: String): JsonArray? = this[key].array()
    private fun JsonObject.string(key: String): String? = this[key].stringValue()
    private fun JsonObject.bool(key: String): Boolean? = this[key]?.jsonPrimitive?.booleanOrNull
    private fun JsonElement?.stringValue(): String? = runCatching { this?.jsonPrimitive?.contentOrNull }.getOrNull()

    companion object {
        const val CATALOG_PAGE_SIZE = 100
        const val CHAPTER_PAGE_SIZE = 200
        const val MAX_CHAPTER_PAGES = 50
    }

    internal fun parseMangaList(doc: Document): List<Manga> {
        val found = LinkedHashMap<String, Manga>()
        for (a in doc.select("a[href*=/manga/]") ) {
            val rawHref = a.attr("href").substringBefore('?').substringBefore('#')
            val path = runCatching { java.net.URI(rawHref).path }.getOrNull()
                ?.takeIf { it.contains("/manga/") }
                ?: rawHref.takeIf { it.startsWith("/manga/") }
                ?: continue
            val cleanPath = path.trimEnd('/')
            if (cleanPath.count { it == '/' } != 2) continue
            val image = a.selectFirst("img")
            val container = a.parents().firstOrNull { parent ->
                parent.select("a[href*=/manga/]").size in 1..2 && parent.text().length < 900
            } ?: a.parent() ?: a
            val title = a.text().trim().ifBlank {
                image?.attr("alt")?.removePrefix("Image:")?.trim().orEmpty()
            }.ifBlank {
                image?.attr("title")?.trim().orEmpty()
            }.ifBlank {
                path.substringAfterLast('-').replace('-', ' ').replaceFirstChar { it.uppercase() }
            }
            val cover = image?.let { img ->
                img.absUrl("data-src").ifBlank { img.absUrl("src") }
                    .ifBlank { img.attr("data-src").ifBlank { img.attr("src") } }
            }?.takeIf { it.startsWith("http") }
            val statusText = container.text().lowercase()
            found.putIfAbsent(
                cleanPath,
                Manga(
                    id = "mangafire:$cleanPath",
                    sourceId = id,
                    url = cleanPath,
                    title = title,
                    status = statusOf(statusText),
                    kind = ContentKind.MANGA,
                    format = detectMangaFormat(statusText),
                    coverUrl = cover,
                ),
            )
        }
        return found.values.toList()
    }

    internal fun parseDetails(doc: Document, manga: Manga): Manga {
        val title = doc.selectFirst("h1")?.text()?.trim()?.takeIf { it.isNotBlank() } ?: manga.title
        val description = doc.selectFirst("meta[name=description]")?.attr("content")
            ?.trim()?.takeIf { it.isNotBlank() }
            ?: doc.selectFirst("#synopsis, .description, .content")?.text()?.trim()?.takeIf { it.isNotBlank() }
        val author = doc.select("a[href*=/author/]").firstOrNull()?.text()?.trim()
            ?.takeIf { it.isNotBlank() }
        val cover = doc.select("img").firstOrNull { img ->
            val src = img.absUrl("src").ifBlank { img.attr("src") }
            src.contains("brzimg", true)
        }?.let { img -> img.absUrl("src").ifBlank { img.attr("src") } }
        val text = doc.text().lowercase()
        val genres = doc.select("a[href*=/genre/]").map { it.text().trim() }
            .filter { it.isNotBlank() }.distinct().take(12)
        val typeText = doc.select("*").firstOrNull { it.ownText().trim().startsWith("Type:", true) }
            ?.ownText().orEmpty()
        return manga.copy(
            title = title,
            author = author ?: manga.author,
            description = description ?: manga.description,
            genres = genres.ifEmpty { manga.genres },
            status = statusOf(text).takeUnless { it == MangaStatus.UNKNOWN } ?: manga.status,
            format = detectMangaFormat(
                typeText + " " + genres.joinToString(" "),
            ).takeIf { it != dev.akkord.core.MangaFormat.UNKNOWN } ?: manga.format,
            coverUrl = cover?.takeIf { it.startsWith("http") } ?: manga.coverUrl,
        )
    }

    internal fun parseChapters(doc: Document, manga: Manga): List<Chapter> {
        val links = doc.select("a[href^=/read/]").toList()
            .filter { it.attr("href").contains("/en/") }
            .ifEmpty { doc.select("a[href^=/read/]") }
        val seen = HashSet<String>()
        val chapters = links.mapNotNull { a ->
            val path = a.attr("href").substringBefore('?').substringBefore('#')
            if (path.isBlank() || !seen.add(path)) return@mapNotNull null
            val name = a.text().trim().ifBlank { a.attr("title").trim() }
            if (name.isBlank()) return@mapNotNull null
            val parsed = ChapterNumbers.parse(name)
            val number = parsed.chapter.takeIf { it >= 0 } ?: (seen.size).toDouble()
            Chapter(
                id = "${manga.id}:$path",
                mangaId = manga.id,
                url = path,
                name = name,
                number = number,
                volume = parsed.volume,
            )
        }
        return chapters.distinctBy { it.id }.sortedWith(compareBy({ it.volume }, { it.number }, { it.name }))
    }

    internal fun parsePages(doc: Document): List<String> = doc.select("img")
        .mapNotNull { img ->
            val url = img.absUrl("data-src").ifBlank { img.absUrl("data-lazy-src") }
                .ifBlank { img.absUrl("src") }
                .ifBlank { img.attr("data-src").ifBlank { img.attr("data-lazy-src").ifBlank { img.attr("src") } } }
                .trim()
            val alt = img.attr("alt").lowercase()
            url.takeIf { it.startsWith("http") && (it.contains("brzimg", true) || alt.contains("chapter")) }
        }
        .distinct()

    private fun fetch(url: String): Document {
        val response = try {
            Http.textWithMeta(url, timeout = Duration.ofSeconds(7))
        } catch (t: Throwable) {
            throw SourceUnavailable("MangaFire не ответил: ${t.message ?: "ошибка сети"}", t)
        }
        if (!response.contentType.contains("html", true) && !response.body.trimStart().startsWith("<")) {
            throw SourceUnavailable("MangaFire вернул неожиданный формат страницы")
        }
        return Jsoup.parse(response.body, url)
    }

    private fun statusOf(value: String): MangaStatus {
        val status = value.trim().lowercase()
        return when {
            status.contains("completed") || status.contains("finished") -> MangaStatus.COMPLETED
            status.contains("ongoing") || status.contains("releasing") || status.contains("publishing") -> MangaStatus.ONGOING
            status.contains("hiatus") -> MangaStatus.ON_HIATUS
            status.contains("cancelled") || status.contains("canceled") || status.contains("discontinued") -> MangaStatus.CANCELLED
            else -> MangaStatus.UNKNOWN
        }
    }
}
