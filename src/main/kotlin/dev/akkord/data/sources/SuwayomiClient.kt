package dev.akkord.data.sources

import dev.akkord.core.Chapter
import dev.akkord.core.ChapterNumbers
import dev.akkord.core.ChapterPayload
import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import dev.akkord.core.MangaStatus
import dev.akkord.core.MangaFormat
import dev.akkord.core.detectMangaFormatFromMetadata
import dev.akkord.data.Http
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/** Source metadata obtained from installed Mihon-compatible extensions. */
@Serializable
data class SuwayomiSourceInfo(
    val id: String,
    val name: String,
    val lang: String,
    val iconUrl: String = "",
    val homeUrl: String = "",
    val enabled: Boolean = true,
)

@Serializable
data class SuwayomiExtensionInfo(
    val pkgName: String,
    val name: String,
    val lang: String,
    val versionName: String,
    val isInstalled: Boolean,
    val hasUpdate: Boolean,
    val isObsolete: Boolean,
    val iconUrl: String = "",
)

/** Local GraphQL client for Suwayomi-Server. Extensions themselves run in Suwayomi. */
class SuwayomiClient(baseUrl: String) {
    val baseUrl: String = baseUrl.trim().trimEnd('/')
    private val endpoint = "${this.baseUrl}/api/graphql"
    private val client = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(4))
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build()
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun testConnection(): String {
        val data = gql("query ConnectionTest { __typename }")
        return data["__typename"]?.jsonPrimitive?.contentOrNull ?: "Suwayomi connected"
    }

    fun hasKeiyoushiStore(): Boolean {
        val data = gql("""
            query ExtensionStores {
              extensionStores(first: 100) { nodes { indexUrl name } }
            }
        """.trimIndent())
        return data["extensionStores"]?.obj()?.get("nodes")?.arr().orEmpty().any {
            it.obj().string("indexUrl") == KEIYOUSHI_STORE
        }
    }

    fun addKeiyoushiStore() {
        if (hasKeiyoushiStore()) return
        val query = """
            mutation AddStore(${'$'}input: AddExtensionStoreInput!) {
              addExtensionStore(input: ${'$'}input) {
                extensionStore { name indexUrl }
              }
            }
        """.trimIndent()
        val variables = """{"input":{"indexUrl":"$KEIYOUSHI_STORE"}}"""
        gql(query, variables)
    }

    fun refreshExtensions() {
        gql("""
            mutation RefreshExtensions(${'$'}input: FetchExtensionsInput!) {
              fetchExtensions(input: ${'$'}input) { clientMutationId }
            }
        """.trimIndent(), """{"input":{}}""")
    }

    fun sources(): List<SuwayomiSourceInfo> {
        val data = gql("""
            query InstalledSources {
              sources(first: 1000) {
                nodes { id name displayName lang iconUrl homeUrl }
              }
            }
        """.trimIndent())
        val nodes = data["sources"]?.obj()?.get("nodes")?.arr().orEmpty()
        return nodes.mapNotNull { item ->
            val obj = item.obj()
            val id = obj.string("id") ?: return@mapNotNull null
            SuwayomiSourceInfo(
                id = id,
                name = Mojibake.repair(
                    obj.string("displayName")?.takeIf { it.isNotBlank() }
                        ?: obj.string("name") ?: "Source $id",
                ) ?: "Source $id",
                lang = obj.string("lang") ?: "all",
                iconUrl = resolveUrl(obj.string("iconUrl").orEmpty()),
                homeUrl = obj.string("homeUrl").orEmpty(),
            )
        }.distinctBy { it.id }.sortedBy { it.name.lowercase() }
    }

    fun extensions(): List<SuwayomiExtensionInfo> {
        val data = gql("""
            query ExtensionCatalog {
              extensions(first: 1000) {
                nodes {
                  pkgName name lang versionName isInstalled hasUpdate isObsolete iconUrl
                }
              }
            }
        """.trimIndent())
        return data["extensions"]?.obj()?.get("nodes")?.arr().orEmpty().mapNotNull { item ->
            val obj = item.obj()
            val pkgName = obj.string("pkgName") ?: return@mapNotNull null
            SuwayomiExtensionInfo(
                pkgName = pkgName,
                name = Mojibake.repair(obj.string("name")) ?: pkgName,
                lang = obj.string("lang") ?: "all",
                versionName = obj.string("versionName") ?: "",
                isInstalled = obj["isInstalled"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false,
                hasUpdate = obj["hasUpdate"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false,
                isObsolete = obj["isObsolete"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false,
                iconUrl = resolveUrl(obj.string("iconUrl").orEmpty()),
            )
        }.sortedWith(compareBy<SuwayomiExtensionInfo> { !it.isInstalled }.thenBy { it.name.lowercase() })
    }

    fun updateExtension(pkgName: String, action: String) {
        require(action in setOf("install", "uninstall", "update"))
        val query = """
            mutation UpdateExtension(${"$"}input: UpdateExtensionInput!) {
              updateExtension(input: ${"$"}input) {
                extension { pkgName isInstalled hasUpdate versionName }
              }
            }
        """.trimIndent()
        val variables = """{"input":{"id":"${escape(pkgName)}","patch":{"$action":true}}}"""
        gql(query, variables)
    }

    fun search(
        sourceId: String,
        query: String,
        page: Int,
        mode: String = "SEARCH",
        sourceBaseUrl: String? = null,
    ): List<Manga> {
        val safePage = (page + 1).coerceAtLeast(1)
        val inputQuery = if (mode == "SEARCH") query else ""
        val gqlQuery = """
            mutation BrowseSource(${'$'}input: FetchSourceMangaInput!) {
              fetchSourceManga(input: ${'$'}input) {
                hasNextPage
                mangas {
                  id sourceId url realUrl title author artist description genre status thumbnailUrl
                }
              }
            }
        """.trimIndent()
        val variables = """{"input":{"source":"${escape(sourceId)}","page":$safePage,"type":"$mode","query":"${escape(inputQuery)}"}}"""
        val payload = gql(gqlQuery, variables)["fetchSourceManga"]?.obj() ?: return emptyList()
        val nodes = payload["mangas"]?.let { it.objOrNull()?.get("nodes")?.arr() ?: it.arrOrNull() }.orEmpty()
        return nodes.mapNotNull { item -> mapManga(item.obj(), sourceId, sourceBaseUrl) }
    }

    fun details(manga: Manga, sourceBaseUrl: String? = null): Manga? {
        val id = mangaServerId(manga) ?: return null
        val query = """
            mutation FetchMangaAndChapters(${'$'}input: FetchMangaAndChaptersInput!) {
              fetchMangaAndChapters(input: ${'$'}input) {
                manga { id sourceId url realUrl title author artist description genre status thumbnailUrl }
              }
            }
        """.trimIndent()
        val result = gql(query, """{"input":{"id":$id,"fetchManga":true,"fetchChapters":false}}""")
        val raw = result["fetchMangaAndChapters"]?.obj()?.get("manga")?.obj() ?: return null
        return mapManga(raw, manga.sourceId.substringAfter(':'), sourceBaseUrl)?.copy(
            id = manga.id,
            sourceId = manga.sourceId,
            format = manga.format,
            rightsStatus = manga.rightsStatus,
            rightsUrl = manga.rightsUrl,
            rightsNote = manga.rightsNote,
            officialUrl = manga.officialUrl,
        )
    }

    fun chapters(manga: Manga, sourceBaseUrl: String? = null): List<Chapter> {
        val mangaId = mangaServerId(manga) ?: return emptyList()
        val fields = "id mangaId name chapterNumber url realUrl uploadDate scanlator pageCount"
        val primaryResult = runCatching {
            val query = """
                mutation FetchMangaAndChapters(${'$'}input: FetchMangaAndChaptersInput!) {
                  fetchMangaAndChapters(input: ${'$'}input) {
                    chapters { $fields }
                  }
                }
            """.trimIndent()
            val result = gql(query, """{"input":{"id":$mangaId,"fetchManga":false,"fetchChapters":true}}""")
            parseChapterList(result["fetchMangaAndChapters"]?.obj()?.get("chapters"), manga, sourceBaseUrl)
        }
        val primary = primaryResult.getOrDefault(emptyList())
        if (primary.isNotEmpty()) return primary

        // Deprecated, но всё ещё поддерживаемый GraphQL mutation в старых сборках Suwayomi.
        val legacyResult = runCatching {
            val query = """
                mutation FetchChapters(${'$'}input: FetchChaptersInput!) {
                  fetchChapters(input: ${'$'}input) {
                    chapters { $fields }
                  }
                }
            """.trimIndent()
            val result = gql(query, """{"input":{"mangaId":$mangaId}}""")
            parseChapterList(result["fetchChapters"]?.obj()?.get("chapters"), manga, sourceBaseUrl)
        }
        val legacy = legacyResult.getOrDefault(emptyList())
        if (legacy.isNotEmpty()) return legacy

        val failures = listOfNotNull(primaryResult.exceptionOrNull(), legacyResult.exceptionOrNull())
            .mapNotNull { it.message?.takeIf(String::isNotBlank) }.distinct()
        if (failures.isNotEmpty()) {
            throw SourceUnavailable("Suwayomi не смог получить главы: ${failures.joinToString("; ")}")
        }
        return emptyList()
    }

    internal fun parseChapterList(
        element: JsonElement?,
        manga: Manga,
        sourceBaseUrl: String?,
    ): List<Chapter> = element?.arr().orEmpty().mapNotNull { item ->
        val obj = item.obj()
        val chapterId = obj.string("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val number = obj.number("chapterNumber") ?: -1.0
        val rawName = obj.string("name")
        val name = Mojibake.repair(rawName)?.takeIf { it.isNotBlank() }
            ?: if (number >= 0) ChapterNumbers.title(number, -1.0) else "Глава"
        val rawUrl = obj.string("realUrl")?.takeIf { it.isNotBlank() }
            ?: obj.string("url")?.takeIf { it.isNotBlank() }
            ?: chapterId
        Chapter(
            id = "${manga.id}/$chapterId",
            mangaId = manga.id,
            url = resolveUrl(rawUrl, sourceBaseUrl),
            name = name,
            number = number,
            scanlator = Mojibake.repair(obj.string("scanlator")),
            dateUpload = obj.string("uploadDate")?.toLongOrNull() ?: 0L,
            pageCount = obj.string("pageCount")?.toIntOrNull() ?: 0,
        )
    }.distinctBy { it.id }.sortedWith(compareBy({ it.number }, { it.name }))

    fun load(chapter: Chapter, sourceBaseUrl: String? = null): ChapterPayload {
        val chapterId = chapter.id.substringAfterLast('/').toIntOrNull() ?: chapter.url.toIntOrNull()
            ?: error("Invalid Suwayomi chapter id")
        val query = """
            mutation FetchPages(${'$'}input: FetchChapterPagesInput!) {
              fetchChapterPages(input: ${'$'}input) { pages }
            }
        """.trimIndent()
        val data = gql(query, """{"input":{"chapterId":$chapterId}}""")
        val pages = data["fetchChapterPages"]?.obj()?.get("pages")?.arr().orEmpty()
            .mapNotNull { it.jsonPrimitive.contentOrNull }
            .map { resolveUrl(it, sourceBaseUrl) }
        return ChapterPayload(ContentKind.MANGA, images = pages)
    }

    fun openServerUrl(): String = baseUrl

    private fun mapManga(obj: JsonObject, sourceId: String, sourceBaseUrl: String? = null): Manga? {
        val id = obj.string("id") ?: return null
        val title = Mojibake.repair(obj.string("title"))?.takeIf { it.isNotBlank() } ?: return null
        val source = obj.string("sourceId") ?: sourceId
        val url = resolveUrl(obj.string("realUrl")?.takeIf { it.isNotBlank() } ?: obj.string("url") ?: id, sourceBaseUrl)
        val genreElement = obj["genre"] ?: obj["genres"]
        val genres = when (genreElement) {
            is JsonArray -> genreElement.mapNotNull { it.jsonPrimitive.contentOrNull }
            is JsonPrimitive -> genreElement.content.split(',', ';').map { it.trim() }.filter { it.isNotBlank() }
            else -> emptyList()
        }.mapNotNull { Mojibake.repair(it) }.filter { it.isNotBlank() }
        val status = when (obj.string("status")?.lowercase()) {
            "ongoing", "1" -> MangaStatus.ONGOING
            "completed", "2" -> MangaStatus.COMPLETED
            "hiatus", "on_hiatus", "3" -> MangaStatus.ON_HIATUS
            "cancelled", "canceled", "4" -> MangaStatus.CANCELLED
            "publishing_finished", "published", "finished" -> MangaStatus.COMPLETED
            else -> MangaStatus.UNKNOWN
        }
        return Manga(
            id = "suwayomi:$source:$id",
            sourceId = "suwayomi:$source",
            url = url,
            title = title,
            author = Mojibake.repair(obj.string("author") ?: obj.string("artist")),
            description = Mojibake.repair(obj.string("description")),
            genres = genres,
            status = status,
            kind = ContentKind.MANGA,
            // Обложки Suwayomi отдаёт по своему адресу `/api/v1/manga/.../thumbnail`,
            // поэтому их нельзя склеивать с домашним адресом сайта-источника.
            coverUrl = resolveUrl(obj.string("thumbnailUrl").orEmpty()).ifBlank { null },
        )
    }

    private fun mangaServerId(manga: Manga): Int? = manga.id.substringAfterLast(':').toIntOrNull()

    private fun gql(query: String, variables: String = "{}"): JsonObject {
        val body = """{"query":${JsonPrimitive(query)},"variables":$variables}"""
        val request = HttpRequest.newBuilder(URI(endpoint))
            .timeout(Duration.ofSeconds(7))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .header("User-Agent", Http.UA)
            .POST(HttpRequest.BodyPublishers.ofString(body, Charsets.UTF_8))
            .build()
        val response = client.send(request, HttpResponse.BodyHandlers.ofString(Charsets.UTF_8))
        if (response.statusCode() !in 200..299) error("Suwayomi HTTP ${response.statusCode()}: ${response.body().take(300)}")
        val root = json.parseToJsonElement(response.body()).obj()
        root["errors"]?.arr()?.firstOrNull()?.obj()?.string("message")?.let { error("Suwayomi: $it") }
        return root["data"]?.obj() ?: error("Suwayomi вернул пустой GraphQL data")
    }

    private fun resolveUrl(value: String, sourceBaseUrl: String? = null): String {
        if (value.isBlank()) return ""
        return runCatching {
            val base = sourceBaseUrl?.takeIf { it.isNotBlank() } ?: baseUrl
            val normalizedBase = if (base.endsWith('/')) base else "$base/"
            URI(normalizedBase).resolve(value).toString()
        }.getOrDefault(value)
    }

    private fun escape(value: String): String = value
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", "\\n")
        .replace("\r", "\\r")

    private fun JsonElement?.obj(): JsonObject = this as? JsonObject ?: JsonObject(emptyMap())
    private fun JsonElement?.objOrNull(): JsonObject? = this as? JsonObject
    private fun JsonElement?.arr(): List<JsonElement> = (this as? JsonArray)?.toList().orEmpty()
    private fun JsonElement?.arrOrNull(): List<JsonElement>? = (this as? JsonArray)?.toList()
    private fun JsonObject.string(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull
    private fun JsonObject.number(key: String): Double? = this[key]?.jsonPrimitive?.doubleOrNull

    companion object {
        const val KEIYOUSHI_STORE = "https://github.com/keiyoushi/extensions/raw/repo/index.pb"
    }
}

/** A Mihon/Tachiyomi extension exposed by a local Suwayomi server. */
class SuwayomiSource(
    private val info: SuwayomiSourceInfo,
    private val serverUrl: String,
    senkuroBearerToken: String = "",
) : Source, FormatAwareSource, FormatMetadataSource, ContinueFormatSearchOnEmpty {
    private val client = SuwayomiClient(serverUrl)
    private val senkuroClient = SenkuroSource(senkuroBearerToken)
    private val mangaLibClient = MangaLibSource()
    /**
     * Com-X в Suwayomi не работает: расширение открывает Android WebView для
     * проверки сайта, а сервер не умеет показывать WebView. Поэтому запросы
     * этого источника прозрачно уходят во встроенный HTTP-адаптер, который
     * сам решает proof-of-work. Id источника (`suwayomi:<id>`) сохраняется,
     * чтобы уже добавленные в библиотеку тайтлы продолжали открываться.
     */
    private val comXClient: ComXSource? = if (ComXSource.matches(info)) ComXSource(info.id) else null
    private val isSenkuro = info.name.contains("senkuro", ignoreCase = true) ||
        info.homeUrl.contains("senkuro.com", ignoreCase = true) ||
        info.homeUrl.contains("senkuro.me", ignoreCase = true)
    private val isMangaLib = !isSenkuro && (
        info.name.contains("mangalib", ignoreCase = true) ||
            info.homeUrl.contains("mangalib", ignoreCase = true) ||
            info.homeUrl.contains("cdnlibs.org", ignoreCase = true)
        )

    override val id: String = "suwayomi:${info.id}"
    override val name: String = info.name
    override val lang: String = info.lang
    override val description: String = when {
        comXClient != null ->
            "Com-X через встроенный HTTP-адаптер · защита сайта решается автоматически"
        isSenkuro -> "Senkuro GraphQL · поиск локализованных названий · главы и страницы"
        isMangaLib -> "MangaLib JSON API · поиск, главы и изображения без WebView"
        else -> "Расширение Mihon · ${info.lang} · Suwayomi"
    }
    override val kinds = setOf(ContentKind.MANGA)
    override val siteUrl: String = when {
        comXClient != null -> ComXSource.BASE_URL
        isSenkuro -> senkuroClient.siteUrl
        isMangaLib -> mangaLibClient.siteUrl
        else -> info.homeUrl.ifBlank { serverUrl.trimEnd('/') }
    }

    override suspend fun popular(page: Int): List<Manga> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            when {
                comXClient != null -> comXClient.popular(page)
                isSenkuro -> adoptSenkuro(senkuroClient.popular(page))
                isMangaLib -> adoptMangaLib(mangaLibClient.popular(page))
                else -> markFormats(client.search(info.id, "", page, "POPULAR", info.homeUrl))
            }
        }

    override suspend fun popularByFormat(page: Int, format: MangaFormat): List<Manga> =
        withContext(Dispatchers.IO) {
            val items = when {
                comXClient != null -> comXClient.popularByFormat(page, format)
                isSenkuro -> adoptSenkuro(senkuroClient.popularByFormat(page, format))
                isMangaLib -> adoptMangaLib(mangaLibClient.popularByFormat(page, format))
                else -> markFormats(client.search(info.id, "", page, "POPULAR", info.homeUrl))
            }
            resolveFormatCandidates(items, format)
        }

    override suspend fun searchByFormat(query: String, page: Int, format: MangaFormat): List<Manga> =
        withContext(Dispatchers.IO) {
            val clean = query.trim()
            val items = when {
                clean.isBlank() -> popularByFormat(page, format)
                comXClient != null -> comXClient.search(clean, page)
                isSenkuro -> adoptSenkuro(senkuroClient.search(clean, page))
                isMangaLib -> adoptMangaLib(mangaLibClient.search(clean, page))
                else -> markFormats(client.search(info.id, clean, page, "SEARCH", info.homeUrl))
            }
            resolveFormatCandidates(items, format)
        }

    override suspend fun latest(page: Int): List<Manga> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            when {
                comXClient != null -> comXClient.latest(page)
                isSenkuro -> adoptSenkuro(senkuroClient.latest(page))
                isMangaLib -> adoptMangaLib(mangaLibClient.latest(page))
                else -> markFormats(client.search(info.id, "", page, "LATEST", info.homeUrl))
            }
        }

    override suspend fun search(query: String, page: Int): List<Manga> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            when {
                comXClient != null -> comXClient.search(query, page)
                isSenkuro -> {
                    val directResult = runCatching { senkuroClient.search(query, page) }
                    val extensionResult = runCatching { client.search(info.id, query, page, "SEARCH", info.homeUrl) }
                    val direct = directResult.getOrDefault(emptyList())
                        .map { it.copy(id = "$id:${it.url}", sourceId = id) }
                    val extension = extensionResult.getOrDefault(emptyList())
                        .map { it.copy(id = "$id:${it.id.substringAfterLast(':')}", sourceId = id) }
                    val combined = (direct + extension).distinctBy { manga ->
                        val path = runCatching {
                            val uri = java.net.URI(manga.url)
                            if (uri.isAbsolute) uri.path.orEmpty() else manga.url
                        }.getOrDefault(manga.url)
                        path.trim('/').substringAfterLast('/').substringBefore('?')
                            .ifBlank { manga.title.trim().lowercase() }
                    }
                    if (combined.isEmpty()) {
                        val errors = listOfNotNull(
                            directResult.exceptionOrNull()?.message,
                            extensionResult.exceptionOrNull()?.message,
                        ).distinct()
                        if (errors.isNotEmpty()) throw SourceUnavailable("Senkuro: оба способа поиска не сработали. ${errors.joinToString("; ")}")
                    }
                    combined
                }
                isMangaLib -> adoptMangaLib(mangaLibClient.search(query, page))
                else -> markFormats(client.search(info.id, query, page, "SEARCH", info.homeUrl))
            }
        }

    override suspend fun details(manga: Manga): Manga? =
        withContext(Dispatchers.IO) {
            val resolved = when {
                comXClient != null -> comXClient.details(manga)
                isSenkuro -> {
                    val direct = runCatching { senkuroClient.details(manga) }.getOrNull()
                    if (direct != null) direct.copy(id = manga.id, sourceId = id)
                    else {
                        val fallback = extensionManga(manga)
                        fallback?.let { client.details(it, info.homeUrl)?.copy(id = manga.id, sourceId = id) }
                    }
                }
                isMangaLib -> mangaLibClient.details(manga)?.copy(id = manga.id, sourceId = id)
                else -> client.details(manga, info.homeUrl)
            }
            resolved?.let { markFormats(listOf(it)).firstOrNull() }
        }

    override suspend fun chapters(manga: Manga): List<Chapter> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            when {
                comXClient != null -> comXClient.chapters(manga)
                isSenkuro -> {
                    val directResult = runCatching { senkuroClient.chapters(manga) }
                    val direct = directResult.getOrDefault(emptyList())
                    if (direct.isNotEmpty()) direct
                    else {
                        val fallbackResult = runCatching {
                            val fallback = extensionManga(manga)
                                ?: throw SourceUnavailable("Расширение Senkuro не нашло тайтл «${manga.title}»")
                            client.chapters(fallback, info.homeUrl).map { chapter ->
                                val extensionChapterId = chapter.id.substringAfterLast('/')
                                chapter.copy(
                                    id = "${manga.id}/extension:$extensionChapterId",
                                    mangaId = manga.id,
                                )
                            }
                        }
                        val fallback = fallbackResult.getOrDefault(emptyList())
                        if (fallback.isNotEmpty()) fallback
                        else {
                            val directError = directResult.exceptionOrNull()?.message
                            val fallbackError = fallbackResult.exceptionOrNull()?.message
                            val detail = listOfNotNull(directError, fallbackError).distinct().joinToString("; ")
                            if (detail.isNotBlank()) throw SourceUnavailable("Senkuro: не удалось получить главы. $detail")
                            emptyList()
                        }
                    }
                }
                isMangaLib -> mangaLibClient.chapters(manga)
                else -> client.chapters(manga, info.homeUrl)
            }
        }

    override suspend fun load(chapter: Chapter): ChapterPayload =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            when {
                comXClient != null -> comXClient.load(chapter)
                isSenkuro -> {
                    val chapterMarker = chapter.id.substringAfterLast('/')
                    if (chapterMarker.startsWith("extension:")) {
                        val extensionId = chapterMarker.substringAfter("extension:")
                        val extensionChapter = chapter.copy(id = "${chapter.mangaId}/$extensionId")
                        client.load(extensionChapter, info.homeUrl)
                    } else {
                        senkuroClient.load(chapter)
                    }
                }
                isMangaLib -> mangaLibClient.load(chapter)
                else -> client.load(chapter, info.homeUrl)
            }
        }

    override fun mangaUrl(manga: Manga): String? = when {
        comXClient != null -> comXClient.mangaUrl(manga)
        isSenkuro -> senkuroClient.mangaUrl(manga)
        isMangaLib -> mangaLibClient.mangaUrl(manga)
        else -> runCatching { java.net.URI(siteUrl).resolve(manga.url).toString() }.getOrDefault(manga.url)
    }

    override fun chapterUrl(chapter: Chapter): String? = when {
        comXClient != null -> comXClient.chapterUrl(chapter)
        isSenkuro && chapter.id.substringAfterLast('/').startsWith("extension:") -> chapter.url
        isSenkuro -> senkuroClient.chapterUrl(chapter)
        isMangaLib -> mangaLibClient.chapterUrl(chapter)
        else -> runCatching { java.net.URI(siteUrl).resolve(chapter.url).toString() }.getOrDefault(chapter.url)
    }


    private suspend fun resolveFormatCandidates(items: List<Manga>, format: MangaFormat): List<Manga> = coroutineScope {
        val limiter = Semaphore(6)
        items.map { item ->
            async(Dispatchers.IO) {
                val marked = markFormats(listOf(item)).first()
                val resolved = if (marked.format != MangaFormat.UNKNOWN) marked else {
                    limiter.withPermit {
                        try {
                            details(marked) ?: marked
                        } catch (t: Throwable) {
                            if (t is CancellationException) throw t
                            marked
                        }
                    }
                }
                resolved.takeIf { it.format == format }
            }
        }.awaitAll().filterNotNull().distinctBy { it.id }
    }

    private fun markFormats(items: List<Manga>): List<Manga> = items.map { manga ->
        if (manga.format != MangaFormat.UNKNOWN) manga
        else {
            val metadata = listOf(info.name, info.homeUrl, manga.genres.joinToString(" "))
                .filter { it.isNotBlank() }
                .joinToString(" ")
            manga.copy(format = detectMangaFormatFromMetadata(metadata))
        }
    }

    private fun adoptSenkuro(items: List<Manga>): List<Manga> = items.map { item ->
        item.copy(id = "$id:${item.url}", sourceId = id)
    }

    private fun adoptMangaLib(items: List<Manga>): List<Manga> = items.map { item ->
        item.copy(id = "$id:${item.url}", sourceId = id)
    }

    private fun extensionManga(manga: Manga): Manga? {
        val candidates = runCatching { client.search(info.id, manga.title, 0, "SEARCH", info.homeUrl) }
            .getOrDefault(emptyList())
        val item = candidates.firstOrNull { it.title.equals(manga.title, true) } ?: candidates.firstOrNull()
        return item?.copy(id = "$id:${item.id.substringAfterLast(':')}", sourceId = id)
    }
}
