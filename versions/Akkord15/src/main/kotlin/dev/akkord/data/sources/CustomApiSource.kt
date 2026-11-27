package dev.akkord.data.sources

import dev.akkord.core.Chapter
import dev.akkord.core.ChapterPayload
import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import dev.akkord.core.MangaFormat
import dev.akkord.core.RightsStatus
import dev.akkord.core.detectMangaFormat
import dev.akkord.core.detectMangaFormatFromMetadata
import dev.akkord.data.Http
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/** Универсальный GET-адаптер для пользовательских JSON API. */
class CustomApiSource(val config: CustomApiConfig) : Source, FormatMetadataSource {
    override val id: String = "custom-${config.id}"
    override val name: String = config.name
    override val lang: String = "API"
    override val description: String = "Пользовательский REST API"
    override val kinds: Set<ContentKind> = setOf(ContentKind.MANGA, ContentKind.BOOK)
    override val siteUrl: String = runCatching {
        URI(config.endpointTemplate.substringBefore('?').substringBefore('{')).let { "${it.scheme}://${it.rawAuthority}/" }
    }.getOrDefault("")

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val headers: Map<String, String> = config.headersText.lineSequence()
        .map { it.trim() }
        .filter { it.isNotBlank() && ':' in it }
        .associate { line ->
            val split = line.indexOf(':')
            line.substring(0, split).trim() to line.substring(split + 1).trim()
        }

    override suspend fun popular(page: Int): List<Manga> = search("", page)

    override suspend fun latest(page: Int): List<Manga> = search("", page)

    override suspend fun search(query: String, page: Int): List<Manga> {
        val url = makeUrl(config.endpointTemplate, query, page)
        val response = Http.textWithMeta(url, mapOf("Accept" to "application/json") + headers)
        if (!response.contentType.contains("json", true) && !response.body.trimStart().startsWith('{') &&
            !response.body.trimStart().startsWith('[')) {
            throw SourceUnavailable("API вернул не JSON (Content-Type: ${response.contentType.ifBlank { "не указан" }})")
        }
        val root = runCatching { json.parseToJsonElement(response.body) }
            .getOrElse { throw SourceUnavailable("Не удалось разобрать JSON API: ${it.message}") }
        val rows = arrayAt(root, config.resultsPath)
        return rows.mapNotNull { row -> parseManga(row) }.distinctBy { it.id }
    }

    override suspend fun chapters(manga: Manga): List<Chapter> {
        val template = config.chaptersEndpointTemplate.trim()
        if (template.isBlank()) return emptyList()
        val url = makeUrl(template, "", 0, manga)
        val root = parseResponse(url)
        return arrayAt(root, config.chapterResultsPath).mapNotNull { row ->
            val title = row.value(config.chapterTitleField).orEmpty().ifBlank { "Глава" }
            val rawUrl = row.value(config.chapterUrlField).orEmpty()
            if (rawUrl.isBlank()) return@mapNotNull null
            val chapterUrl = resolveUrl(rawUrl, url)
            val rawId = row.value(config.chapterIdField).orEmpty().ifBlank { chapterUrl }
            val number = row.value(config.chapterNumberField)?.toDoubleOrNull() ?: -1.0
            Chapter(
                id = "$id:${manga.id}:$rawId",
                mangaId = manga.id,
                url = chapterUrl,
                name = title,
                number = number,
            )
        }.distinctBy { it.id }
    }

    override suspend fun load(chapter: Chapter): ChapterPayload {
        val template = config.pagesEndpointTemplate.trim()
        if (template.isBlank()) throw SourceUnavailable("Для этого API не задан endpoint страниц глав")
        val url = makeUrl(template, "", 0, extra = mapOf("id" to chapter.id.substringAfterLast(':').substringBefore('/'), "url" to chapter.url))
        val root = parseResponse(url)
        val images = arrayAt(root, config.pagesPath).mapNotNull { row ->
            val raw = if (row is JsonPrimitive) row.contentOrNull() else row.value(config.imageField)
            raw?.takeIf { it.isNotBlank() }?.let { resolveUrl(it, url) }
        }
        if (images.isEmpty()) throw SourceUnavailable("API страниц не вернул изображения")
        return ChapterPayload(kind = ContentKind.MANGA, images = images)
    }

    override fun mangaUrl(manga: Manga): String? = manga.url.ifBlank { siteUrl }

    private fun parseManga(row: JsonElement): Manga? {
        val title = row.value(config.titleField)?.trim().orEmpty()
        val rawUrl = row.value(config.urlField)?.trim().orEmpty()
        if (title.isBlank() || rawUrl.isBlank()) return null
        val url = resolveUrl(rawUrl, siteUrl.ifBlank { config.endpointTemplate })
        val rawId = row.value(config.idField).orEmpty().ifBlank { url }
        val formatText = row.value(config.formatField)?.takeIf { it.isNotBlank() }
        val language = row.value(config.languageField)
        val genreValue = at(row, config.genresField)
        val genreMetadata = when (genreValue) {
            is JsonArray -> genreValue.mapNotNull { it.contentOrNull() }.joinToString(" ")
            is JsonPrimitive -> genreValue.content
            else -> ""
        }
        val format = if (formatText != null) {
            detectMangaFormat(formatText, language)
        } else {
            detectMangaFormatFromMetadata(genreMetadata, language)
        }
        val rawKind = row.value(config.kindField).orEmpty().lowercase()
        val kind = if (rawKind.contains("book") || rawKind.contains("novel") || format == MangaFormat.BOOK ||
            format == MangaFormat.NOVEL || format == MangaFormat.LIGHT_NOVEL) ContentKind.BOOK else ContentKind.MANGA
        val rawLicense = row.value(config.licenseField).orEmpty().lowercase().trim()
        val negativeLicense = rawLicense.startsWith("not ") || rawLicense.startsWith("un") || rawLicense.startsWith("no ")
        val rights = when {
            !negativeLicense && (rawLicense == "pd" || rawLicense == "public domain" || rawLicense.startsWith("public domain mark")) ->
                RightsStatus.PUBLIC_DOMAIN_US
            !negativeLicense && (rawLicense.contains("creative commons") || rawLicense.contains("creativecommons.org") ||
                rawLicense.startsWith("cc-") || rawLicense.contains("cc by") || rawLicense.contains("cc0")) ->
                RightsStatus.OPEN_LICENSE
            rawLicense == "licensed" || rawLicense.contains("licensed by the publisher") || rawLicense.contains("platform licensed") ->
                RightsStatus.PLATFORM_LICENSED
            else -> RightsStatus.UNKNOWN
        }
        val cover = row.value(config.coverField)?.takeIf { it.isNotBlank() }?.let { resolveUrl(it, url) }
        return Manga(
            id = "$id:$rawId",
            sourceId = id,
            url = url,
            title = title,
            author = row.value(config.authorField)?.takeIf { it.isNotBlank() },
            description = row.value(config.descriptionField)?.takeIf { it.isNotBlank() },
            genres = when (genreValue) {
                is JsonArray -> genreValue.mapNotNull { it.contentOrNull() }
                is JsonPrimitive -> genreValue.content.split(',', ';').map { it.trim() }.filter { it.isNotBlank() }
                else -> emptyList()
            },
            kind = kind,
            format = format,
            rightsStatus = rights,
            rightsNote = row.value(config.licenseField)?.takeIf { it.isNotBlank() }
                ?: "API не предоставил сведения о лицензии. Статус не проверен.",
            rightsUrl = row.value(config.rightsUrlField)?.takeIf { it.isNotBlank() }?.let { resolveUrl(it, url) },
            officialUrl = row.value(config.officialUrlField)?.takeIf { it.isNotBlank() }?.let { resolveUrl(it, url) },
            coverUrl = cover,
            formatNote = formatText?.takeIf { it.isNotBlank() },
        )
    }

    private fun parseResponse(url: String): JsonElement {
        val response = Http.textWithMeta(url, mapOf("Accept" to "application/json") + headers)
        return runCatching { json.parseToJsonElement(response.body) }
            .getOrElse { throw SourceUnavailable("Не удалось разобрать JSON API: ${it.message}") }
    }

    private fun arrayAt(root: JsonElement, path: String): List<JsonElement> {
        val value = at(root, path)
        return when (value) {
            is JsonArray -> value.toList()
            is JsonObject -> value.values.toList()
            else -> emptyList()
        }
    }

    private fun at(root: JsonElement, path: String): JsonElement {
        if (path.isBlank()) return root
        var current = root
        for (part in path.split('.').filter { it.isNotBlank() }) {
            val key = part.substringBefore('[')
            if (key.isNotBlank()) current = (current as? JsonObject)?.get(key) ?: return JsonNull
            val index = part.substringAfter('[', "").substringBefore(']').toIntOrNull()
            if (index != null) current = (current as? JsonArray)?.getOrNull(index) ?: return JsonNull
        }
        return current
    }

    private fun JsonElement.value(path: String): String? = at(this, path).contentOrNull()

    private fun JsonElement.contentOrNull(): String? = when (this) {
        JsonNull -> null
        is JsonPrimitive -> if (isString) content else content.takeUnless { it == "null" }
        else -> null
    }

    private fun makeUrl(
        template: String,
        query: String,
        page: Int,
        manga: Manga? = null,
        extra: Map<String, String> = emptyMap(),
    ): String {
        val tokens = mapOf(
            "query" to query,
            "page" to (page + config.pageOffset).toString(),
            "id" to (manga?.id?.substringAfterLast(':') ?: ""),
            "url" to (manga?.url ?: ""),
            "mangaId" to (manga?.id ?: ""),
            "mangaUrl" to (manga?.url ?: ""),
        ) + extra
        var result = template
        tokens.forEach { (key, value) -> result = result.replace("{$key}", encode(value)) }
        if ("{query}" !in template && query.isNotBlank() && config.queryParameter.isNotBlank()) {
            result = appendParam(result, config.queryParameter, query)
        }
        if ("{page}" !in template && config.pageParameter.isNotBlank() && manga == null) {
            result = appendParam(result, config.pageParameter, (page + config.pageOffset).toString())
        }
        return result
    }

    private fun appendParam(url: String, key: String, value: String): String =
        url + (if ('?' in url) "&" else "?") + encode(key) + "=" + encode(value)

    private fun encode(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8)

    private fun resolveUrl(raw: String, base: String): String = runCatching {
        URI(base).resolve(raw).toString()
    }.getOrDefault(raw)
}
