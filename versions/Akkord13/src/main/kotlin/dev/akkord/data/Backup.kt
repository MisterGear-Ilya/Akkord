package dev.akkord.data

import dev.akkord.core.Chapter
import dev.akkord.core.ChapterNumbers
import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import dev.akkord.core.MangaStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Импорт/экспорт библиотеки.
 *
 * Свой формат — просто AppState в JSON. Дополнительно понимаем старый
 * JSON-бэкап Tachiyomi/Mihon (`{"manga": [...]}`), чтобы библиотеку можно было
 * перенести из привычной читалки.
 */
object Backup {

    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }

    fun exportOwn(state: AppState): String = json.encodeToString(AppState.serializer(), state)

    fun importOwn(text: String): AppState? =
        runCatching { json.decodeFromString(AppState.serializer(), text) }.getOrNull()

    data class Imported(val mangas: List<Manga>, val chapters: List<Chapter>)

    fun importMihon(text: String): Imported? {
        val root = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
        val array = root["manga"]?.jsonArray ?: root["mangas"]?.jsonArray ?: return null
        val mangas = ArrayList<Manga>()
        val chapters = ArrayList<Chapter>()

        for (el in array) {
            val o = el.jsonObject
            val title = o.str("title") ?: continue
            val url = o.str("url") ?: title
            val source = o.num("source")?.toString() ?: "mihon"
            val manga = Manga(
                id = "mihon:$source:$url",
                sourceId = "mihon",
                url = url,
                title = title,
                author = o.str("author"),
                description = o.str("description"),
                genres = o["genre"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty(),
                status = statusOf(o.str("status")),
                kind = ContentKind.MANGA,
                coverUrl = o.str("thumbnail_url"),
            )
            mangas += manga
            o["chapters"]?.jsonArray?.forEach { chEl ->
                val c = chEl.jsonObject
                val name = c.str("name") ?: return@forEach
                val parsed = ChapterNumbers.parse(name)
                chapters += Chapter(
                    id = "${manga.id}/$name",
                    mangaId = manga.id,
                    url = c.str("url") ?: name,
                    name = name,
                    number = parsed.chapter,
                    volume = parsed.volume,
                    read = c["read"]?.jsonPrimitive?.contentOrNull == "true" ||
                        (c["read"] as? JsonObject)?.get("value")?.jsonPrimitive?.contentOrNull == "true",
                    bookmark = c.str("bookmark") == "true",
                )
            }
        }
        return Imported(mangas, chapters)
    }

    private fun JsonObject.str(key: String): String? =
        this[key]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.num(key: String): Int? = this[key]?.jsonPrimitive?.intOrNull

    private fun statusOf(raw: String?): MangaStatus = when (raw?.lowercase()) {
        "ongoing", "1" -> MangaStatus.ONGOING
        "completed", "2" -> MangaStatus.COMPLETED
        "licensed", "3" -> MangaStatus.COMPLETED
        "publishing finished", "4" -> MangaStatus.COMPLETED
        "cancelled", "5" -> MangaStatus.CANCELLED
        "on hiatus", "6" -> MangaStatus.ON_HIATUS
        else -> MangaStatus.UNKNOWN
    }
}
