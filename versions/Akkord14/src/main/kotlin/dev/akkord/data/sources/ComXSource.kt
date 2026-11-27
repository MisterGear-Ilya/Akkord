package dev.akkord.data.sources

import dev.akkord.core.Chapter
import dev.akkord.core.ChapterPayload
import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import dev.akkord.core.MangaStatus
import dev.akkord.core.MangaFormat
import dev.akkord.core.detectMangaFormatFromMetadata
import dev.akkord.data.Media
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap

/**
 * Прямой адаптер Com-X.
 *
 * Расширение Mihon для Com-X не работает в Suwayomi: сайт включает
 * JavaScript-проверку, для которой расширение открывает Android WebView.
 * Доступная proof-of-work-проверка решается HTTP-запросом, а страницы
 * разбираются напрямую. Интерактивный Turnstile или полностью JavaScript-
 * рендерируемую страницу без браузера этот адаптер обойти не может.
 */
class ComXSource(
    suwayomiSourceId: String? = null,
) : Source, FormatAwareSource, FormatMetadataSource, ContinueFormatSearchOnEmpty {

    override val id: String = suwayomiSourceId?.let { "suwayomi:$it" } ?: DIRECT_ID
    override val name: String = "Com-X (RU)"
    override val lang: String = "ru"
    override val description: String =
        "Прямой адаптер com-x.life · автоматическая PoW-проверка · каталог, главы и страницы"
    override val kinds: Set<ContentKind> = setOf(ContentKind.MANGA)
    override val unsupportedFormats: Set<MangaFormat> = setOf(
        MangaFormat.WEBTOON,
        MangaFormat.LIGHT_NOVEL,
        MangaFormat.NOVEL,
        MangaFormat.BOOK,
    )
    override val siteUrl: String = BASE_URL

    override suspend fun popular(page: Int): List<Manga> =
        withContext(Dispatchers.IO) { catalog(page, "rating") }

    override suspend fun latest(page: Int): List<Manga> =
        withContext(Dispatchers.IO) { catalog(page, "editdate") }

    override suspend fun popularByFormat(page: Int, format: MangaFormat): List<Manga> =
        withContext(Dispatchers.IO) { formatCatalog(page, format) }

    override suspend fun searchByFormat(query: String, page: Int, format: MangaFormat): List<Manga> =
        withContext(Dispatchers.IO) {
            val clean = query.trim()
            if (clean.isBlank()) return@withContext formatCatalog(page, format)
            val results = ComXParser.catalog(
                ComXWeb.get("$BASE_URL/search/${encodePath(clean)}/page/${page + 1}/", referer = BASE_URL),
                BASE_URL,
                id,
            )
            resolveSearchFormats(results, format)
        }

    override suspend fun search(query: String, page: Int): List<Manga> =
        withContext(Dispatchers.IO) {
            val clean = query.trim()
            if (clean.isBlank()) return@withContext catalog(page, "rating")
            val url = "$BASE_URL/search/${encodePath(clean)}/page/${page + 1}/"
            ComXParser.catalog(ComXWeb.get(url), BASE_URL, id)
        }

    override suspend fun details(manga: Manga): Manga? =
        withContext(Dispatchers.IO) {
            try {
                val html = ComXWeb.get(absolute(manga.url), referer = BASE_URL)
                ComXParser.details(html, BASE_URL, manga)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                throw comXError(t)
            }
        }

    override suspend fun chapters(manga: Manga): List<Chapter> =
        withContext(Dispatchers.IO) {
            try {
                val html = ComXWeb.get(absolute(manga.url), referer = BASE_URL)
                ComXParser.chapters(html, manga).also {
                    if (it.isEmpty()) {
                        throw SourceUnavailable(
                            "Com-X: у тайтла нет доступных глав. Возможно, контент удалён " +
                                "или сайт требует входа — открой главу в браузере и проверь.",
                        )
                    }
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                throw comXError(t)
            }
        }

    override suspend fun load(chapter: Chapter): ChapterPayload =
        withContext(Dispatchers.IO) {
            try {
                val html = ComXWeb.get(absolute(chapter.url), referer = BASE_URL)
                ComXParser.pages(html)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                throw comXError(t)
            }
        }

    override fun mangaUrl(manga: Manga): String? = absolute(manga.url)

    override fun chapterUrl(chapter: Chapter): String? = absolute(chapter.url)

    private suspend fun resolveSearchFormats(items: List<Manga>, format: MangaFormat): List<Manga> = coroutineScope {
        val limiter = Semaphore(6)
        items.map { item ->
            async(Dispatchers.IO) {
                val resolved = if (item.format != MangaFormat.UNKNOWN) item else {
                    limiter.withPermit { runCatching { details(item) }.getOrNull() ?: item }
                }
                resolved.takeIf { it.format == format }
            }
        }.awaitAll().filterNotNull().distinctBy { it.id }
    }

    private fun formatCatalog(page: Int, format: MangaFormat): List<Manga> {
        val path = ComXParser.catalogPathForFormat(format) ?: return emptyList()
        val safePage = page.coerceAtLeast(0)
        val url = if (safePage == 0) {
            "$BASE_URL$path"
        } else {
            "$BASE_URL${path.trimEnd('/')}/page/${safePage + 1}/"
        }
        val html = ComXWeb.get(url, referer = BASE_URL)
        return ComXParser.catalogForFormat(html, BASE_URL, id, format).distinctBy { it.id }
    }

    private fun catalog(page: Int, sort: String): List<Manga> {
        val safePage = page.coerceAtLeast(0)
        val url = if (safePage == 0) "$BASE_URL/comix-read/"
        else "$BASE_URL/comix-read/page/${safePage + 1}/"
        val body = "dlenewssortby=$sort&dledirection=desc" +
            "&set_new_sort=dle_sort_cat_1&set_direction_sort=dle_direction_cat_1"
        var getFailure: Throwable? = null
        val getHtml = try {
            ComXWeb.get(url, referer = BASE_URL)
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            getFailure = t
            null
        }
        val getItems = getHtml?.let { ComXParser.catalog(it, BASE_URL, id) }.orEmpty()
        if (getItems.isNotEmpty()) return getItems

        var postFailure: Throwable? = null
        val postHtml = try {
            ComXWeb.post(url, body, referer = BASE_URL)
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            postFailure = t
            null
        }
        val postItems = postHtml?.let { ComXParser.catalog(it, BASE_URL, id) }.orEmpty()
        if (postItems.isNotEmpty()) return postItems
        if (getHtml != null) return getItems
        if (postHtml != null) return postItems

        val cause = postFailure ?: getFailure
        throw SourceUnavailable(
            "Com-X: не удалось загрузить каталог. Проверь доступ к com-x.life и повтори попытку.",
            cause,
        )
    }

    private fun absolute(value: String): String = when {
        value.isBlank() -> BASE_URL
        value.startsWith("http://") || value.startsWith("https://") -> value
            .replace("://ru.com-x.life", "://com-x.life")
            .replace("://www.com-x.life", "://com-x.life")
        else -> runCatching { URI("$BASE_URL/").resolve(value).toString() }.getOrDefault("$BASE_URL/$value")
    }

    private fun comXError(t: Throwable): SourceUnavailable {
        if (t is SourceUnavailable && t.message?.contains("Com-X") == true) return t
        return SourceUnavailable(
            "Com-X не ответил: ${t.message?.take(240) ?: t::class.simpleName}. " +
                "Сайт com-x.life включает защиту от автоматических запросов; " +
                "обнови страницу в браузере или попробуй позже.",
            t,
        )
    }

    private fun encodePath(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8).replace("+", "%20")

    companion object {
        const val DIRECT_ID = "com-x-direct"
        const val BASE_URL = "https://com-x.life"

        /** Один и тот же Com-X может прийти из Suwayomi под разными именами. */
        fun matches(info: SuwayomiSourceInfo): Boolean {
            val haystack = "${info.name} ${info.homeUrl}".lowercase()
            return haystack.contains("com-x") || haystack.contains("comx")
        }
    }
}

// --------------------------------------------------------------- HTTP + guard

/**
 * HTTP-клиент com-x.life с собственным cookie-хранилищем и решением
 * JavaScript-проверки. Проверка представляет собой SHA-256 proof-of-work:
 * нужно найти nonce, при котором хэш `token:nonce` начинается с `00`.
 */
internal object ComXWeb {

    private const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private val client: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(7))
        .followRedirects(HttpClient.Redirect.NEVER)
        .build()

    private val cookies = ConcurrentHashMap<String, String>()
    private val guardLock = Any()

    fun get(url: String, referer: String? = null): String = request("GET", url, referer, null)

    fun post(url: String, form: String, referer: String? = null): String =
        request("POST", url, referer, form)

    private fun request(
        method: String,
        url: String,
        referer: String?,
        body: String?,
        redirects: Int = 0,
    ): String {
        if (redirects > 8) error("Com-X: слишком много перенаправлений")
        val uri = URI(url)
        val response = send(method, uri, referer, body)
        storeCookies(response)
        val code = response.statusCode()
        val location = response.headers().firstValue("location").orElse(null)

        if (code in 300..399 && !location.isNullOrBlank()) {
            val next = uri.resolve(location).toString()
            if (location.contains("/_c") || next.contains("/_c?")) {
                solveGuard(next, uri)
                return request(method, url, referer, body, redirects + 1)
            }
            val nextMethod = if (code == 303 || (method == "POST" && code in 301..302)) "GET" else method
            return request(
                nextMethod,
                next,
                referer,
                if (nextMethod == "GET") null else body,
                redirects + 1,
            )
        }

        if (code !in 200..299 && isGuardPage(response.body())) {
            solveGuardHtml(response.body(), uri, url)
            return request(method, url, referer, body, redirects + 1)
        }

        if (code !in 200..299) {
            val snippet = response.body().take(180).replace('\n', ' ')
            error("Com-X HTTP $code: $snippet")
        }

        if (isGuardPage(response.body())) {
            solveGuardHtml(response.body(), uri, url)
            return request(method, url, referer, body, redirects + 1)
        }
        return response.body()
    }

    private fun handleResponse(response: HttpResponse<String>): HttpResponse<String> {
        storeCookies(response)
        return response
    }

    private fun send(
        method: String,
        uri: URI,
        referer: String?,
        body: String?,
    ): HttpResponse<String> {
        val builder = HttpRequest.newBuilder(uri)
            .timeout(Duration.ofSeconds(7))
            .header("User-Agent", UA)
            .header(
                "Accept",
                "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8",
            )
            .header("Accept-Language", "ru-RU,ru;q=0.9,en;q=0.8")
            .header("Upgrade-Insecure-Requests", "1")
        if (!referer.isNullOrBlank()) builder.header("Referer", referer)
        val cookieHeader = cookieHeader(uri)
        if (cookieHeader.isNotBlank()) builder.header("Cookie", cookieHeader)
        if (method == "POST") {
            builder.header("Content-Type", "application/x-www-form-urlencoded")
                .header("Origin", "${uri.scheme}://${uri.rawAuthority}")
                .POST(HttpRequest.BodyPublishers.ofString(body.orEmpty(), Charsets.UTF_8))
        } else {
            builder.GET()
        }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString(Charsets.UTF_8))
    }

    /** Запрос без проверки статуса: страница защиты отдаёт 404, но содержит HTML. */
    private fun raw(uri: URI, method: String = "GET", body: String? = null, referer: String? = null): HttpResponse<String> =
        handleResponse(send(method, uri, referer, body))

    /**
     * Решает проверку сайта и сохраняет cookie `__guard_trust`.
     * Повторный вызов бесплатен: cookie уже в памяти.
     */
    private fun solveGuard(challengeUrl: String, original: URI) {
        synchronized(guardLock) {
            val challenge = raw(
                URI(challengeUrl),
                referer = "${original.scheme}://${original.rawAuthority}/",
            )
            solveGuardHtmlLocked(challenge.body(), original, challengeUrl)
        }
    }

    private fun solveGuardHtml(body: String, original: URI, challengeUrl: String) {
        synchronized(guardLock) {
            solveGuardHtmlLocked(body, original, challengeUrl)
        }
    }

    private fun solveGuardHtmlLocked(body: String, original: URI, challengeUrl: String) {
        // Cookie мог устареть: сайт снова показывает проверку, хотя __guard_trust
        // ещё лежит в памяти. Иначе повторные запросы бесконечно упирались бы
        // в тот же экран и заканчивались ошибкой «слишком много перенаправлений».
        clearGuardCookies(original)
        val token = Regex("""token\s*:\s*[\"']([^\"']+)[\"']""")
            .find(body)
            ?.groupValues
            ?.getOrNull(1)
            ?: error("Com-X: страница защиты не содержит токен проверки")

        val proof = solveProof(token)
        val verification = raw(
            URI("${original.scheme}://${original.rawAuthority}/_v"),
            method = "POST",
            body = buildForm(token, proof),
            referer = challengeUrl,
        )
        if (verification.body().startsWith("TS ")) {
            error(
                "Com-X требует Cloudflare Turnstile. Открой сайт в браузере, " +
                    "пройди проверку и повтори запрос.",
            )
        }
        if (!hasGuardCookie(original)) {
            error("Com-X: проверка сайта не пройдена (${verification.body().take(160)})")
        }
    }

    private fun hasGuardCookie(uri: URI): Boolean {
        val host = uri.host?.lowercase().orEmpty()
        return cookies.keys.any { key ->
            val domain = key.substringBefore('|')
            key.endsWith("|__guard_trust") && (host == domain || host.endsWith(".$domain"))
        }
    }

    private fun clearGuardCookies(uri: URI) {
        val host = uri.host?.lowercase().orEmpty()
        cookies.keys
            .filter { key ->
                val domain = key.substringBefore('|')
                key.endsWith("|__guard_trust") && (host == domain || host.endsWith(".$domain"))
            }
            .forEach(cookies::remove)
    }

    private fun isGuardPage(body: String): Boolean {
        if (body.isBlank()) return false
        val hasToken = Regex("""token\s*:\s*[\"']([^\"']+)[\"']""").containsMatchIn(body)
        if (!hasToken) return false
        val markers = listOf(
            "pow_nonce", "pow_hash", "/_v", "p.mode", "hasCrypto", "turnstile",
        )
        return markers.any { body.contains(it, ignoreCase = true) }
    }

    internal data class Proof(
        val nonce: Long,
        val hash: String,
        val elapsedMs: Long,
        val iterations: Long,
    )

    internal fun solveProof(token: String): Proof {
        val digest = MessageDigest.getInstance("SHA-256")
        val start = System.nanoTime()
        var nonce = 0L
        while (nonce < 5_000_000L) {
            val hash = digest.digest("$token:$nonce".toByteArray(Charsets.UTF_8))
            if (hash[0].toInt() == 0 && (hash[1].toInt() and 0xF0) == 0) {
                return Proof(
                    nonce = nonce,
                    hash = hash.toHex(),
                    elapsedMs = ((System.nanoTime() - start) / 1_000_000).coerceAtLeast(1),
                    iterations = nonce + 1,
                )
            }
            nonce += 1
        }
        error("Com-X: не удалось решить proof-of-work за разумное время")
    }

    private fun buildForm(token: String, proof: Proof): String {
        val screen = runCatching {
            java.awt.Toolkit.getDefaultToolkit().screenSize
        }.getOrNull()
        val timezoneOffset = -(TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000)
        val fields = linkedMapOf(
            "token" to token,
            "mode" to "modern",
            "workTime" to proof.elapsedMs.toString(),
            "iterations" to proof.iterations.toString(),
            "hasCrypto" to "1",
            "gms" to "-1",
            "fi" to "1",
            "rtc" to "-1",
            "rtip" to "",
            "pow_nonce" to proof.nonce.toString(),
            "pow_hash" to proof.hash,
            "webdriver" to "0",
            "touch" to "0",
            "screen_w" to (screen?.width ?: 1920).toString(),
            "screen_h" to (screen?.height ?: 1080).toString(),
            "screen_cd" to "24",
            "tz" to timezoneOffset.toString(),
            "dpr" to "1",
            "cdp" to "0",
            "cdpf" to "",
        )
        return fields.entries.joinToString("&") {
            "${URLEncoder.encode(it.key, Charsets.UTF_8)}=${URLEncoder.encode(it.value, Charsets.UTF_8)}"
        }
    }

    private fun storeCookies(response: HttpResponse<String>) {
        val host = response.uri().host?.lowercase().orEmpty()
        response.headers().allValues("set-cookie").forEach { header ->
            val parts = header.split(';')
            val pair = parts.firstOrNull()?.trim().orEmpty()
            val name = pair.substringBefore('=', "").trim()
            val value = pair.substringAfter('=', "").trim()
            val declaredDomain = parts.drop(1).firstOrNull {
                it.trim().startsWith("domain=", ignoreCase = true)
            }?.substringAfter('=')?.trim()?.removePrefix(".")?.lowercase()
            val domain = declaredDomain?.takeIf { host == it || host.endsWith(".$it") } ?: host
            if (name.isNotBlank() && domain.isNotBlank()) {
                if (value.isBlank()) cookies.remove("$domain|$name")
                else cookies["$domain|$name"] = value
            }
        }
    }

    private fun cookieHeader(uri: URI): String {
        val host = uri.host?.lowercase().orEmpty()
        return cookies.entries
            .filter { (key, _) ->
                val domain = key.substringBefore('|')
                host == domain || host.endsWith(".$domain")
            }
            .joinToString("; ") { (key, value) -> "${key.substringAfter('|')}=$value" }
    }

    internal fun clearCookies() {
        cookies.clear()
    }

    private fun ByteArray.toHex(): String {
        val builder = StringBuilder(size * 2)
        for (byte in this) {
            val value = byte.toInt() and 0xFF
            if (value < 0x10) builder.append('0')
            builder.append(value.toString(16))
        }
        return builder.toString()
    }
}

// ------------------------------------------------------------------- parsing

internal object ComXParser {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val chapterDate = DateTimeFormatter.ofPattern("[d.M.yyyy][dd.MM.yyyy][d.MM.yyyy]")
    private val newsIdRegex = Regex("""/(\d+)-""")
    private val titleLinkRegex = Regex("""/\d+-[^/?#]+\.html/?$""", RegexOption.IGNORE_CASE)
    private val chapterNumberRegex = Regex("""(?:глава|chapter|том)?\s*(\d+(?:[.,]\d+)?)""", RegexOption.IGNORE_CASE)
    private val readerLinkRegex = Regex("""/reader/(\d+)/(\d+)/?""", RegexOption.IGNORE_CASE)

    internal fun categoryIdForFormat(format: MangaFormat): Int? = when (format) {
        MangaFormat.MANGA -> 3
        MangaFormat.MANHWA -> 44
        MangaFormat.MANHUA -> 45
        MangaFormat.COMIC -> 18
        else -> null
    }

    internal fun catalogPathForFormat(format: MangaFormat): String? =
        categoryIdForFormat(format)?.let { "/ComicList/p.cat=$it/" }

    fun catalogForFormat(html: String, baseUrl: String, sourceId: String, format: MangaFormat): List<Manga> =
        catalog(html, baseUrl, sourceId).map { it.copy(format = format) }

    fun catalog(html: String, baseUrl: String, sourceId: String): List<Manga> {
        val doc = Jsoup.parse(html, baseUrl)
        val cards = doc.select(
            "#dle-content > .readed, #dle-content .readed, .comix-card, .catalog-item, " +
                ".shortstory, article, .comic-card, .manga-card",
        ).mapNotNull { card -> cardToManga(card, baseUrl, sourceId) }
        if (cards.isNotEmpty()) return cards.groupBy { it.id }.values.map { candidates ->
            candidates.maxByOrNull(::cardQuality)!!
        }

        // Fallback for templates where the site exposes only standalone links.
        val linked = doc.select("a[href]").mapNotNull { anchor ->
            val href = anchor.absUrl("href").ifBlank { anchor.attr("href") }
            val path = runCatching { URI(href).path.orEmpty() }.getOrDefault("")
            if (!titleLinkRegex.containsMatchIn(path)) return@mapNotNull null
            anchorToManga(anchor, cardContainer(anchor), baseUrl, sourceId)
        }
        return linked.groupBy { it.id }.values.map { candidates ->
            candidates.maxByOrNull(::cardQuality)!!
        }
    }

    private fun cardQuality(manga: Manga): Int =
        (if (manga.format != MangaFormat.UNKNOWN) 100 else 0) +
            manga.genres.size * 5 +
            (if (manga.coverUrl != null) 2 else 0) +
            manga.title.length.coerceAtMost(40)

    fun details(html: String, baseUrl: String, manga: Manga): Manga {
        val doc = Jsoup.parse(html, baseUrl)
        val title = sequenceOf(
            doc.selectFirst("header.page__header h1"),
            doc.selectFirst("h1[itemprop=name]"),
            doc.selectFirst("main h1"),
            doc.selectFirst("h1"),
        ).filterNotNull().map { it.text().trim() }.firstOrNull { it.isNotBlank() } ?: manga.title
        val poster = imgUrl(
            doc.selectFirst("div.page__poster img, .poster img, .comic-cover img, [itemprop=image] img"),
            baseUrl,
        )
        val original = doc.selectFirst(".page__title-original, .original-title, [itemprop=alternateName]")
            ?.text()?.trim().orEmpty()
        val body = sequenceOf(
            doc.selectFirst("div.page__text"),
            doc.selectFirst(".full-text"),
            doc.selectFirst(".description"),
            doc.selectFirst("[itemprop=description]"),
        ).filterNotNull().map { it.text().trim() }.firstOrNull { it.isNotBlank() }
            ?: doc.selectFirst("meta[name=description]")?.attr("content").orEmpty()
        val description = listOf(original, body).filter { it.isNotBlank() }.distinct()
            .joinToString("\n\n").ifBlank { manga.description }
        val categoryLabels = doc.select(".speedbar a, .page__tags a, .genres a, .genre a, a[href*=genre], a[href*=tag]")
            .eachText().map { it.trim() }.filter { it.isNotBlank() }
        val genres = categoryLabels.distinct()
        val detectedFormat = detectMangaFormatFromMetadata(categoryLabels.joinToString(" "))
        return manga.copy(
            title = title,
            author = listItem(doc, "Автор") ?: manga.author,
            description = description,
            genres = genres.ifEmpty { manga.genres },
            status = status(listItem(doc, "Статус")),
            format = detectedFormat.takeIf { it != MangaFormat.UNKNOWN } ?: manga.format,
            coverUrl = poster ?: manga.coverUrl,
        )
    }

    fun chapters(html: String, manga: Manga): List<Chapter> {
        val data = data(html)
        if (data != null) {
            val parsed = runCatching { json.decodeFromString(ChaptersData.serializer(), data) }.getOrNull()
            if (parsed != null && parsed.chapters.isNotEmpty()) {
                return parsed.chapters.map { chapter ->
                    Chapter(
                        id = "${manga.id}/${chapter.id}",
                        mangaId = manga.id,
                        url = "/reader/${parsed.comicId}/${chapter.id}",
                        name = chapter.title.trim().ifBlank { "Глава ${chapter.number}" },
                        number = chapter.number.toDouble(),
                        volume = chapter.volume.toDouble(),
                        dateUpload = parseDate(chapter.date),
                        pageCount = chapter.pages,
                    )
                }.sortedWith(compareBy({ it.number }, { it.name }))
            }
        }

        // HTML fallback: a chapter usually points to /reader/{comicId}/{chapterId}.
        val doc = Jsoup.parse(html, ComXSource.BASE_URL)
        val comicId = readerLinkRegex.findAll(html).firstOrNull()?.groupValues?.getOrNull(1)
            ?: newsIdRegex.find(manga.url)?.groupValues?.getOrNull(1)
            ?: manga.id.substringAfterLast(':', "0")
        val seen = HashSet<String>()
        return doc.select("a[href]").mapNotNull { anchor ->
            val href = anchor.absUrl("href").ifBlank { anchor.attr("href") }
            val match = readerLinkRegex.find(href) ?: return@mapNotNull null
            val chapterId = match.groupValues[2]
            if (!seen.add(chapterId)) return@mapNotNull null
            val label = anchor.text().trim().ifBlank { anchor.attr("title").trim() }
            val parsedNumber = chapterNumberRegex.find(label)?.groupValues?.getOrNull(1)
                ?.replace(',', '.')?.toDoubleOrNull()
            val number = parsedNumber ?: seen.size.toDouble()
            Chapter(
                id = "${manga.id}/$chapterId",
                mangaId = manga.id,
                url = "/reader/$comicId/$chapterId",
                name = label.ifBlank { "Глава $number" },
                number = number,
            )
        }.sortedWith(compareBy({ it.number }, { it.name }))
    }

    fun pages(html: String): ChapterPayload {
        val data = data(html)
        if (data != null) {
            val parsed = runCatching { json.decodeFromString(PagesData.serializer(), data) }.getOrNull()
            if (parsed != null && parsed.images.isNotEmpty()) {
                val host = parsed.host.ifBlank { parsed.hostRu }.ifBlank { "img.com-x.life" }
                val base = if (host.startsWith("http://") || host.startsWith("https://")) {
                    host.trimEnd('/')
                } else {
                    "https://${host.removePrefix("//").trimEnd('/')}"
                }
                return ChapterPayload(
                    kind = ContentKind.MANGA,
                    images = parsed.images.map { image ->
                        when {
                            image.startsWith("http://") || image.startsWith("https://") -> image
                            image.startsWith("//") -> "https:$image"
                            else -> "$base/comix/${image.removePrefix("/")}"
                        }
                    }.distinct(),
                )
            }
        }

        // HTML fallback for reader pages if Com-X changes the inline JSON object.
        val doc = Jsoup.parse(html, ComXSource.BASE_URL)
        val imageNodes = doc.select(
            ".reader img, .reading-content img, .chapter-content img, .page__reader img, " +
                ".comix-pages img, img[data-page], img[data-src*=comix]",
        )
        val images = imageNodes.mapNotNull { image ->
            val value = image.absUrl("data-src").ifBlank {
                image.absUrl("data-original").ifBlank { image.absUrl("src") }
            }
            value.takeIf {
                it.startsWith("http") &&
                    it.substringBefore('?').substringAfterLast('/').contains('.') &&
                    !it.contains("logo", true) && !it.contains("avatar", true)
            }
        }.distinct()
        if (images.isEmpty()) {
            throw SourceUnavailable(
                "Com-X: не удалось найти изображения страниц. Возможно, сайт изменил защиту или требует входа.",
            )
        }
        return ChapterPayload(kind = ContentKind.MANGA, images = images)
    }

    /** Достаёт объект из `window.__DATA__ = {...};`, не ломаясь на `;` внутри строк. */
    fun data(html: String): String? {
        val marker = html.indexOf("window.__DATA__")
        if (marker < 0) return null
        val start = html.indexOf('{', marker)
        if (start < 0) return null
        var depth = 0
        var inString = false
        var escaped = false
        for (index in start until html.length) {
            val char = html[index]
            if (inString) {
                when {
                    escaped -> escaped = false
                    char == '\\' -> escaped = true
                    char == '"' -> inString = false
                }
            } else {
                when (char) {
                    '"' -> inString = true
                    '{' -> depth += 1
                    '}' -> {
                        depth -= 1
                        if (depth == 0) return html.substring(start, index + 1)
                    }
                }
            }
        }
        return null
    }

    private fun cardToManga(card: Element, baseUrl: String, sourceId: String): Manga? {
        val preferred = card.select(".readed__title > a[href], h2 a[href], h3 a[href], .title a[href]")
            .firstOrNull { anchor ->
                val href = anchor.absUrl("href").ifBlank { anchor.attr("href") }
                titleLinkRegex.containsMatchIn(runCatching { URI(href).path.orEmpty() }.getOrDefault(""))
            }
        val anchor = preferred ?: card.select("a[href]").firstOrNull { element ->
            val href = element.absUrl("href").ifBlank { element.attr("href") }
            titleLinkRegex.containsMatchIn(runCatching { URI(href).path.orEmpty() }.getOrDefault(""))
        } ?: return null
        return anchorToManga(anchor, card, baseUrl, sourceId)
    }

    private fun cardContainer(anchor: Element): Element {
        var current = anchor.parent() ?: anchor
        var best = current
        repeat(7) {
            if (current.`is`("article, .readed, .comix-card, .catalog-item, .shortstory, .comic-card, .manga-card")) {
                return current
            }
            val hasImage = current.selectFirst("img") != null
            val hasMetadata = current.selectFirst(
                ".genres, .genre, .categories, .category, [class*=genre], [class*=category], [data-format], [data-type]",
            ) != null
            if (hasImage) best = current
            if (hasImage && hasMetadata) return current
            current = current.parent() ?: return best
        }
        return best
    }

    private fun anchorToManga(anchor: Element, card: Element, baseUrl: String, sourceId: String): Manga? {
        val href = anchor.absUrl("href").ifBlank { anchor.attr("href") }
        if (href.isBlank()) return null
        val rawTitle = sequenceOf(
            anchor.attr("title"),
            anchor.ownText(),
            anchor.text(),
            card.selectFirst("img")?.attr("alt").orEmpty(),
        ).firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        if (rawTitle.isBlank()) return null
        val title = rawTitle.replace(" / ", " | ").substringAfterLast(" | ").trim()
            .ifBlank { rawTitle }
        val newsId = newsIdRegex.find(href)?.groupValues?.getOrNull(1)
            ?: Media.sha1(href).take(12)
        val metadataNodes = card.select(
            ".speedbar a, .page__tags a, .genres a, .genre a, .category a, .categories a, " +
                "[class*=genre] a, [class*=category] a, a[href*=genre], a[href*=tag], " +
                "[data-format], [data-type]",
        )
        val metadata = buildList {
            metadataNodes.forEach { node ->
                add(node.text())
                add(node.attr("data-format"))
                add(node.attr("data-type"))
                add(node.attr("href"))
            }
            add(card.attr("data-format"))
            add(card.attr("data-type"))
        }.filter { it.isNotBlank() }
        val format = detectMangaFormatFromMetadata(metadata.joinToString(" "))
        return Manga(
            id = "$sourceId:$newsId",
            sourceId = sourceId,
            url = href,
            title = title,
            kind = ContentKind.MANGA,
            format = format,
            genres = metadataNodes.eachText().map { it.trim() }.filter { it.isNotBlank() }.distinct(),
            coverUrl = imgUrl(card.selectFirst("img"), baseUrl),
        )
    }

    private fun imgUrl(image: Element?, baseUrl: String): String? {
        if (image == null) return null
        val fromData = image.absUrl("data-src").ifBlank { image.attr("data-src") }
        val fromSrc = image.absUrl("src").ifBlank { image.attr("src") }
        val value = fromData.ifBlank { fromSrc }
        if (value.isBlank()) return null
        return if (value.startsWith("http://") || value.startsWith("https://")) value
        else runCatching { URI("$baseUrl/").resolve(value).toString() }.getOrDefault(value)
    }

    private fun listItem(doc: Document, label: String): String? {
        val element = doc.select(".page__list li, .page__info li, .comic-info li, .short-info li, main li")
            .firstOrNull { it.text().contains(label, ignoreCase = true) }
            ?: doc.selectFirst(".page__list > li:has(> div:contains($label))")
            ?: return null
        val linkedValue = element.selectFirst("a")?.text()?.trim().orEmpty()
        val textValue = element.text().substringAfter(label, "").trim().trimStart(':', ' ', '\t')
        return linkedValue.ifBlank { textValue }.takeIf { it.isNotBlank() }
    }

    private fun category(text: String): String = when (text.trim().lowercase()) {
        "manga", "манга" -> "Манга"
        "manhwa", "манхва" -> "Манхва"
        "manhua", "маньхуа" -> "Маньхуа"
        "comic", "comics", "комикс", "комиксы" -> "Комикс"
        else -> text.trim()
    }

    private fun status(value: String?): MangaStatus = when {
        value == null -> MangaStatus.UNKNOWN
        value.contains("Продолжается", true) || value.contains("Онгоинг", true) -> MangaStatus.ONGOING
        value.contains("Заверш", true) || value.contains("Ван шот", true) ||
            value.contains("Графический роман", true) -> MangaStatus.COMPLETED
        value.contains("Заморожен", true) || value.contains("Приостановлен", true) -> MangaStatus.ON_HIATUS
        value.contains("Отмен", true) -> MangaStatus.CANCELLED
        else -> MangaStatus.UNKNOWN
    }

    private fun parseDate(value: String): Long = runCatching {
        LocalDate.parse(value.trim(), chapterDate)
            .atStartOfDay(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()
    }.getOrDefault(0L)

    @Serializable
    private data class ChaptersData(
        @SerialName("news_id") val comicId: Long,
        val chapters: List<ChapterData> = emptyList(),
    )

    @Serializable
    private data class ChapterData(
        val id: Long,
        val title: String = "",
        val number: Float = 0f,
        val volume: Float = 0f,
        val date: String = "",
        val pages: Int = 0,
    )

    @Serializable
    private data class PagesData(
        val host: String = "",
        @SerialName("host_ru") val hostRu: String = "",
        val images: List<String> = emptyList(),
    )
}
