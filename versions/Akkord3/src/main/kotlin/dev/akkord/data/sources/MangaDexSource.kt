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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Манга с MangaDex: открытый API, без ключей. */
class MangaDexSource : Source {

    override val id = "mangadex"
    override val name = "MangaDex"
    override val lang = "en"
    override val siteUrl = "https://mangadex.org"
    override val description = "Многоязычный каталог манги. Тип определяется по меткам и языку оригинала; есть манга, манхва и маньхуа."
    override val kinds = setOf(ContentKind.MANGA)

    private val api = "https://api.mangadex.org"
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun popular(page: Int): List<Manga> = withContext(Dispatchers.IO) {
        catalog(
            "$api/manga?limit=24&offset=${page * 24}&includes[]=cover_art" +
                "&contentRating[]=safe&contentRating[]=suggestive" +
                "&order[followedCount]=desc"
        )
    }

    override suspend fun latest(page: Int): List<Manga> = withContext(Dispatchers.IO) {
        catalog(
            "$api/manga?limit=24&offset=${page * 24}&includes[]=cover_art" +
                "&contentRating[]=safe&contentRating[]=suggestive" +
                "&order[latestUploadedChapter]=desc"
        )
    }

    override suspend fun search(query: String, page: Int): List<Manga> = withContext(Dispatchers.IO) {
        val q = java.net.URLEncoder.encode(query, "UTF-8")
        catalog(
            "$api/manga?limit=24&offset=${page * 24}&includes[]=cover_art&title=$q" +
                "&contentRating[]=safe&contentRating[]=suggestive&order[relevance]=desc"
        )
    }

    override suspend fun chapters(manga: Manga): List<Chapter> = withContext(Dispatchers.IO) {
        val id = manga.url
        val url = "$api/manga/$id/feed?limit=500&includes[]=scanlation_group" +
            "&translatedLanguage[]=ru&translatedLanguage[]=en" +
            "&order[volume]=asc&order[chapter]=asc&contentRating[]=safe&contentRating[]=suggestive"
        val root = runCatching { json.parseToJsonElement(apiText(url)).jsonObject }
            .getOrElse { throw unavailable(it) }
        val data = root["data"]?.jsonArray ?: return@withContext emptyList()
        data.mapNotNull { el ->
            val o = el.jsonObject
            val cid = o["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val a = o["attributes"]?.jsonObject ?: return@mapNotNull null
            val number = a["chapter"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: -1.0
            val volume = a["volume"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: -1.0
            val title = a["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val pages = a["pages"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0
            if (pages <= 0) return@mapNotNull null
            val group = o["relationships"]?.jsonArray
                ?.firstOrNull { it.jsonObject["type"]?.jsonPrimitive?.contentOrNull == "scanlation_group" }
                ?.jsonObject?.get("attributes")?.jsonObject
                ?.get("name")?.jsonPrimitive?.contentOrNull
            val name = buildString {
                if (number >= 0) append("Глава ").append(trimNumber(number)) else append("Глава")
                if (title.isNotBlank()) append(" — ").append(title)
            }
            Chapter(
                id = "${manga.id}/$cid",
                mangaId = manga.id,
                url = cid,
                name = name,
                number = number,
                volume = volume,
                scanlator = group,
                dateUpload = 0L,
                pageCount = pages,
            )
        }.sortedWith(compareBy({ it.volume }, { it.number }))
    }

    override suspend fun load(chapter: Chapter): ChapterPayload = withContext(Dispatchers.IO) {
        val root = runCatching {
            json.parseToJsonElement(apiText("$api/at-home/server/${chapter.url}")).jsonObject
        }.getOrElse { throw unavailable(it) }
        val base = root["baseUrl"]?.jsonPrimitive?.contentOrNull
            ?: error("MangaDex не отдал baseUrl")
        val ch = root["chapter"]?.jsonObject ?: error("MangaDex не отдал главу")
        val hash = ch["hash"]?.jsonPrimitive?.contentOrNull ?: error("Нет хэша главы")
        val files = ch["data"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
        ChapterPayload(ContentKind.MANGA, images = files.map { "$base/data/$hash/$it" })
    }

    // ------------------------------------------------------------- внутреннее

    private fun catalog(url: String): List<Manga> {
        val root = runCatching { json.parseToJsonElement(apiText(url)).jsonObject }
            .getOrElse { throw unavailable(it) }
        val data = root["data"]?.jsonArray ?: return emptyList()
        return data.mapNotNull { el ->
            val o = el.jsonObject
            val id = o["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val a = o["attributes"]?.jsonObject ?: return@mapNotNull null
            val title = localized(a["title"]?.jsonObject) ?: return@mapNotNull null
            val cover = o["relationships"]?.jsonArray
                ?.firstOrNull { it.jsonObject["type"]?.jsonPrimitive?.contentOrNull == "cover_art" }
                ?.jsonObject?.get("attributes")?.jsonObject
                ?.get("fileName")?.jsonPrimitive?.contentOrNull
            Manga(
                id = "mangadex:$id",
                sourceId = this.id,
                url = id,
                title = title,
                author = localized(a["author"]?.jsonObject),
                description = localized(a["description"]?.jsonObject),
                genres = a["tags"]?.jsonArray?.mapNotNull { tag ->
                    localized(tag.jsonObject["attributes"]?.jsonObject?.get("name")?.jsonObject)
                }.orEmpty(),
                status = when (a["status"]?.jsonPrimitive?.contentOrNull) {
                    "ongoing" -> MangaStatus.ONGOING
                    "completed" -> MangaStatus.COMPLETED
                    "hiatus" -> MangaStatus.ON_HIATUS
                    "cancelled" -> MangaStatus.CANCELLED
                    else -> MangaStatus.UNKNOWN
                },
                kind = ContentKind.MANGA,
                format = run {
                    val tags = a["tags"]?.jsonArray?.mapNotNull { tag ->
                        localized(tag.jsonObject["attributes"]?.jsonObject?.get("name")?.jsonObject)
                    }.orEmpty()
                    detectMangaFormat(tags.joinToString(" "), a["originalLanguage"]?.jsonPrimitive?.contentOrNull)
                },
                formatNote = run {
                    val tags = a["tags"]?.jsonArray?.mapNotNull { tag ->
                        localized(tag.jsonObject["attributes"]?.jsonObject?.get("name")?.jsonObject)
                    }.orEmpty()
                    val language = a["originalLanguage"]?.jsonPrimitive?.contentOrNull
                    if (detectMangaFormat(tags.joinToString(" ")) == MangaFormat.UNKNOWN && language in setOf("ko", "zh", "zh-hk", "zh-tw", "ja")) {
                        "Тип предположен по языку оригинала ($language), а не подтверждён жанровой меткой."
                    } else null
                },
                officialUrl = a["links"]?.jsonObject?.get("engtl")?.jsonPrimitive?.contentOrNull,
                rightsNote = if (a["links"]?.jsonObject?.get("engtl")?.jsonPrimitive?.contentOrNull != null) {
                    "Есть ссылка MangaDex на официальный английский релиз. Права на загруженные сюда главы этим не подтверждаются."
                } else null,
                coverUrl = cover?.let { "https://uploads.mangadex.org/covers/$id/$it" },
            )
        }
    }

    private fun localized(obj: JsonObject?): String? {
        if (obj == null) return null
        for (key in listOf("ru", "en", "ja-ro", "ja")) {
            val v = obj[key]?.jsonPrimitive?.contentOrNull
            if (!v.isNullOrBlank()) return v
        }
        return obj.values.firstOrNull()?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
    }

    /**
     * MangaDex из некоторых сетей отдаёт не JSON, а HTML-страницу блокировки
     * с кодом 200. Проверяем Content-Type и начало ответа, чтобы пользователь
     * видел причину, а не «пустой каталог».
     */
    private fun apiText(url: String): String {
        val reply = Http.textWithMeta(url, mapOf("Accept" to "application/json"))
        val body = reply.body.trimStart()
        if (!reply.contentType.contains("json", ignoreCase = true) ||
            body.startsWith("<") ||
            body.startsWith("<!DOCTYPE", ignoreCase = true)
        ) {
            throw SourceUnavailable(
                "MangaDex недоступен из вашей сети: вместо API сайт вернул HTML-страницу " +
                    "(вероятно, блокировка провайдера). Открой другой источник или включи VPN.",
            )
        }
        return reply.body
    }

    private fun unavailable(t: Throwable): SourceUnavailable =
        if (t is SourceUnavailable) t
        else SourceUnavailable("MangaDex не ответил: ${t.message ?: t::class.simpleName}", t)

    override fun mangaUrl(manga: Manga): String = "$siteUrl/title/${manga.url}"

    override fun chapterUrl(chapter: Chapter): String = "$siteUrl/chapter/${chapter.url}"

    private fun trimNumber(value: Double): String =
        if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()
}
