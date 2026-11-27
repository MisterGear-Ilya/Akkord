package dev.akkord.core

import kotlinx.serialization.Serializable

/** Что именно читает пользователь: полосу манги или текст книги. */
@Serializable
enum class ContentKind { MANGA, BOOK }

@Serializable
enum class MangaFormat(val label: String) {
    UNKNOWN("Тип не определён"),
    MANGA("Манга"),
    MANHWA("Манхва"),
    MANHUA("Маньхуа"),
    WEBTOON("Вебтун"),
    COMIC("Комикс"),
    LIGHT_NOVEL("Ранобэ"),
    NOVEL("Новелла"),
    BOOK("Книга"),
}

/**
 * Личный статус чтения. Это не статус публикации ([MangaStatus]) и не полка
 * категорий: так же, как в Senkuro, пользователь сам отмечает, что делает с тайтлом.
 */
@Serializable
enum class LibraryStatus(val label: String) {
    NONE("Без статуса"),
    READING("Читаю"),
    PLANNED("В планах"),
    COMPLETED("Прочитано"),
    PAUSED("Отложено"),
    DROPPED("Брошено"),
}

/** Как листать мангу: по одной странице или непрерывной лентой. */
@Serializable
enum class ReadingMode(val label: String, val hint: String) {
    PAGED("Компьютерный", "Одна страница на экран — удобно на мониторе"),
    WEBTOON("Телефонный", "Непрерывная лента — удобно для манхвы"),
}

@Serializable
enum class RightsStatus(val label: String) {
    UNKNOWN("Не проверено (не означает, что нелицензировано)"),
    PUBLIC_DOMAIN_US("Общественное достояние США"),
    OPEN_LICENSE("Открытая лицензия"),
    PLATFORM_LICENSED("Доступ лицензирован платформой"),
    COPYRIGHT_PERMISSION("Размещено с разрешения правообладателя"),
}

fun detectMangaFormat(text: String?, originalLanguage: String? = null): MangaFormat {
    val value = text.orEmpty().lowercase().replace('_', ' ').replace('-', ' ')
    when {
        value.contains("webtoon") || value.contains("вебтун") || value.contains("vertical scroll") ||
            value.contains("long strip") -> return MangaFormat.WEBTOON
        value.contains("manhua") || value.contains("маньхуа") || value.contains("китайск") ->
            return MangaFormat.MANHUA
        value.contains("manhwa") || value.contains("манхва") || value.contains("корейск") ->
            return MangaFormat.MANHWA
        value.contains("light novel") || value.contains("ranobe") || value.contains("ранобэ") ||
            value.contains("ранобе") -> return MangaFormat.LIGHT_NOVEL
        value.contains("comic") || value.contains("комикс") || value.contains("graphic novel") ->
            return MangaFormat.COMIC
        value.contains("novel") || value.contains("новелл") -> return MangaFormat.NOVEL
    }
    when (originalLanguage?.trim()?.lowercase()) {
        "ko", "ko-ro", "korean", "корейский", "корейская", "корея" -> return MangaFormat.MANHWA
        "zh", "zh-hk", "zh-ro", "zh-tw", "chinese", "mandarin", "китайский", "китайская", "китай" ->
            return MangaFormat.MANHUA
        "ja", "ja-ro", "japanese", "японский", "японская", "япония" -> return MangaFormat.MANGA
    }
    if (value.contains("manga") || value.contains("манга") || value == "японская") return MangaFormat.MANGA
    return MangaFormat.UNKNOWN
}

/**
 * Определяет формат только по явным метаданным источника.
 * Одна общая метка «manga» не доказывает, что произведение японское:
 * агрегаторы часто используют её для манги, манхвы и маньхуа одновременно.
 */
fun detectMangaFormatFromMetadata(text: String?, originalLanguage: String? = null): MangaFormat {
    val detected = detectMangaFormat(text, originalLanguage)
    if (detected != MangaFormat.MANGA) return detected

    val language = originalLanguage.orEmpty().trim().lowercase()
    val japaneseLanguage = language in setOf("ja", "ja-jp", "japanese", "японский", "японская", "япония")
    if (japaneseLanguage) return MangaFormat.MANGA

    val value = text.orEmpty().lowercase()
    val explicitlyJapanese = listOf(
        "japanese", "япон", "日本", "にほん", "にっぽん", "jp manga", "manga jp",
    ).any(value::contains)
    return if (explicitlyJapanese) MangaFormat.MANGA else MangaFormat.UNKNOWN
}

@Serializable
enum class MangaStatus(val label: String) {
    UNKNOWN("Неизвестно"),
    ONGOING("Выходит"),
    COMPLETED("Завершено"),
    ON_HIATUS("Пауза"),
    CANCELLED("Отменено"),
}

/**
 * Тайтл в библиотеке. Форма повторяет Mihon: источник + url внутри источника
 * дают стабильный id, поэтому записи можно переносить между устройствами и
 * сравнивать с бэкапом Mihon.
 */
@Serializable
data class Manga(
    val id: String,
    val sourceId: String,
    val url: String,
    val title: String,
    val author: String? = null,
    val description: String? = null,
    val genres: List<String> = emptyList(),
    val status: MangaStatus = MangaStatus.UNKNOWN,
    val kind: ContentKind = ContentKind.MANGA,
    val format: MangaFormat = MangaFormat.UNKNOWN,
    val rightsStatus: RightsStatus = RightsStatus.UNKNOWN,
    val rightsUrl: String? = null,
    val rightsNote: String? = null,
    val officialUrl: String? = null,
    val formatNote: String? = null,
    val coverUrl: String? = null,
    val coverFile: String? = null,
    val addedAt: Long = System.currentTimeMillis(),
    val categoryIds: List<Long> = emptyList(),
    /** Личный статус: «Читаю», «В планах», «Прочитано» и т. д. */
    val libraryStatus: LibraryStatus = LibraryStatus.NONE,
    /** Индивидуальный режим чтения. null — использовать значение из настроек. */
    val readingMode: ReadingMode? = null,
    /** Альтернативные названия для поиска тайтла в других источниках. */
    val alternateTitles: List<String> = emptyList(),
    /** Другие источники, где найдено это же произведение. */
    val links: List<MangaLink> = emptyList(),
    /** Источники, которые пользователь явно отделил от этого произведения. */
    val separateFrom: List<String> = emptyList(),
    /** Следить за новыми главами и показывать их в разделе «Новинки». */
    val tracked: Boolean = false,
    /** Когда последний раз проверяли новые главы (миллисекунды). */
    val lastCheckedAt: Long = 0L,
    /** Id глав, появившихся после предыдущей проверки. */
    val newChapterIds: List<String> = emptyList(),
)

/** Ссылка на это же произведение в другом источнике. */
@Serializable
data class MangaLink(
    val mangaId: String,
    val sourceId: String,
    val title: String,
    val url: String = "",
)

/** Глава. [number] и [volume] разбираются так же терпимо, как в Mihon. */
@Serializable
data class Chapter(
    val id: String,
    val mangaId: String,
    val url: String,
    val name: String,
    val number: Double = -1.0,
    val volume: Double = -1.0,
    val scanlator: String? = null,
    val dateUpload: Long = 0L,
    val read: Boolean = false,
    val bookmark: Boolean = false,
    /** Страница/абзац закладки; null для старых закладок только на главу. */
    val bookmarkPage: Int? = null,
    val lastPageRead: Int = 0,
    val pageCount: Int = 0,
    /** Источник, с которого реально получена глава; null означает источник тайтла (старые записи). */
    val sourceId: String? = null,
    /** Когда глава впервые появилась в локальной базе (0 — до появления отслеживания). */
    val discoveredAt: Long = 0L,
    /** Короткое автоматическое описание закладки. */
    val bookmarkNote: String? = null,
    /** Краткое содержание главы для напоминания о предыдущих событиях. */
    val summary: String? = null,
)

@Serializable
data class Category(val id: Long, val name: String, val order: Int = 0)

@Serializable
data class HistoryItem(
    val mangaId: String,
    val chapterId: String,
    val at: Long = System.currentTimeMillis(),
    val page: Int = 0,
)

@Serializable
enum class BlockType { HEADING, PARAGRAPH, QUOTE, IMAGE }

/** Абзац текста. Для книг это единица, к которой привязана музыка. */
@Serializable
data class TextBlock(
    val type: BlockType,
    val text: String = "",
    val imageRef: String? = null,
)

/**
 * Содержимое главы после загрузки из источника.
 *
 * Для манги заполнен [images] — ссылки, которые умеет открыть [dev.akkord.data.Media].
 * Для книги заполнен [blocks] — абзацы, по которым двигается читалка и
 * переключается музыка.
 */
@Serializable
data class ChapterPayload(
    val kind: ContentKind,
    val images: List<String> = emptyList(),
    val blocks: List<TextBlock> = emptyList(),
) {
    val pageCount: Int
        get() = if (kind == ContentKind.BOOK) blocks.size else images.size

    val isEmpty: Boolean
        get() = images.isEmpty() && blocks.isEmpty()
}
