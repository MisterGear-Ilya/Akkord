package dev.akkord.data.sources

import dev.akkord.core.Chapter
import dev.akkord.core.ChapterNumbers
import dev.akkord.core.ChapterPayload
import dev.akkord.core.ContentKind
import dev.akkord.core.Manga
import dev.akkord.core.MangaStatus
import dev.akkord.core.MangaFormat
import dev.akkord.data.Media
import dev.akkord.data.TextSplitter
import dev.akkord.data.epub.EpubParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.LinkedHashMap
import java.util.zip.ZipFile
import kotlin.io.path.extension
import kotlin.io.path.name
import kotlin.io.path.nameWithoutExtension

/**
 * Локальная библиотека в раскладке Mihon Local source:
 *
 * ```
 * library/
 *   Моя манга/
 *     Глава 01.cbz
 *     Глава 02/  (папка с картинками)
 *   Моя книга/
 *     Роман.epub
 * ```
 *
 * Папка верхнего уровня — тайтл, всё внутри — главы. Книги (EPUB/TXT) читаются
 * текстом, архивы и папки с картинками — как манга.
 */
class LocalSource : Source {

    override val id = "local"
    override val name = "Локальная библиотека"
    override val lang = "ru"
    override val description =
        "Папка на диске: EPUB и TXT — книги, CBZ/ZIP и папки с картинками — манга. " +
            "Раскладка совместима с Local source в Mihon."
    override val kinds = setOf(ContentKind.MANGA, ContentKind.BOOK)

    @Volatile
    var root: Path = Media.root.resolve("library")

    private val textCache = object : LinkedHashMap<String, List<TextSplitter.Part>>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<TextSplitter.Part>>?): Boolean =
            size > MAX_CACHED_TEXT_BOOKS
    }

    private val bookExt = setOf("epub", "txt", "md")
    private val archiveExt = setOf("cbz", "zip")
    private val imageExt = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")

    fun ensureRoot(): Path {
        val dir = root
        if (!Files.isDirectory(dir)) Files.createDirectories(dir)
        return dir
    }

    // ------------------------------------------------------------- каталог

    override suspend fun popular(page: Int): List<Manga> = withContext(Dispatchers.IO) {
        scan().sortedBy { it.title.lowercase() }
    }

    override suspend fun latest(page: Int): List<Manga> = withContext(Dispatchers.IO) {
        scan().sortedByDescending { it.addedAt }
    }

    override suspend fun search(query: String, page: Int): List<Manga> = withContext(Dispatchers.IO) {
        if (query.isBlank()) scan() else scan().filter {
            it.title.contains(query, ignoreCase = true) ||
                it.author?.contains(query, ignoreCase = true) == true
        }
    }

    private fun scan(): List<Manga> {
        val dir = root
        if (!Files.isDirectory(dir)) return emptyList()
        return listDirs(dir).mapNotNull { dirToManga(it) }
    }

    private fun dirToManga(dir: Path): Manga? {
        val files = listFiles(dir)
        if (files.isEmpty()) return null

        val books = files.filter { it.extension.lowercase() in bookExt }
        val archives = files.filter { it.extension.lowercase() in archiveExt }
        val folders = listDirs(dir).filter { hasImages(it) }
        if (books.isEmpty() && archives.isEmpty() && folders.isEmpty()) return null

        val kind = if (books.isNotEmpty()) ContentKind.BOOK else ContentKind.MANGA
        val cover = files.firstOrNull {
            it.nameWithoutExtension.equals("cover", ignoreCase = true) &&
                it.extension.lowercase() in imageExt
        }

        return Manga(
            id = "local:" + Media.sha1(dir.toString()),
            sourceId = id,
            url = dir.toString(),
            title = dir.name,
            author = null,
            description = null,
            status = MangaStatus.UNKNOWN,
            kind = kind,
            format = if (kind == ContentKind.BOOK) MangaFormat.BOOK else MangaFormat.UNKNOWN,
            coverFile = cover?.let { "file:${it.toAbsolutePath()}" },
            addedAt = runCatching { Files.getLastModifiedTime(dir).toMillis() }.getOrDefault(0L),
        )
    }

    // --------------------------------------------------------------- главы

    override suspend fun chapters(manga: Manga): List<Chapter> = withContext(Dispatchers.IO) {
        val dir = Paths.get(manga.url)
        if (!Files.isDirectory(dir)) return@withContext emptyList()
        val files = listFiles(dir)

        val out = if (manga.kind == ContentKind.BOOK) {
            files.filter { it.extension.lowercase() in bookExt }
                .sortedBy { it.name.lowercase() }
                .flatMap { bookChapters(manga, it) }
        } else {
            val archives = files.filter { it.extension.lowercase() in archiveExt }
                .sortedBy { it.name.lowercase() }
                .map { chapterOf(manga, "cbz:${it.toAbsolutePath()}", it.nameWithoutExtension) }
            val folders = listDirs(dir).filter { hasImages(it) }
                .sortedBy { it.name.lowercase() }
                .map { chapterOf(manga, "dir:${it.toAbsolutePath()}", it.name) }
            archives + folders
        }
        out.sortedWith(compareBy({ it.volume }, { it.number }, { it.name }))
    }

    private fun bookChapters(manga: Manga, file: Path): List<Chapter> =
        when (file.extension.lowercase()) {
            "epub" -> EpubParser.parse(file).parts.mapIndexed { i, part ->
                Chapter(
                    id = "${manga.id}/${file.name}#$i",
                    mangaId = manga.id,
                    url = "epub:${file.toAbsolutePath()}#$i",
                    name = part.title,
                    number = (i + 1).toDouble(),
                    pageCount = part.blocks.size,
                )
            }

            else -> partsOf(file).mapIndexed { i, part ->
                Chapter(
                    id = "${manga.id}/${file.name}#$i",
                    mangaId = manga.id,
                    url = "txt:${file.toAbsolutePath()}#$i",
                    name = part.title,
                    number = (i + 1).toDouble(),
                    pageCount = part.blocks.size,
                )
            }
        }

    private fun chapterOf(manga: Manga, ref: String, name: String): Chapter {
        val parsed = ChapterNumbers.parse(name)
        return Chapter(
            id = "${manga.id}/$ref",
            mangaId = manga.id,
            url = ref,
            name = name,
            number = parsed.chapter,
            volume = parsed.volume,
        )
    }

    // -------------------------------------------------------------- чтение

    override suspend fun load(chapter: Chapter): ChapterPayload = withContext(Dispatchers.IO) {
        val ref = chapter.url
        when {
            ref.startsWith("epub:") -> {
                val body = ref.removePrefix("epub:")
                val index = body.substringAfterLast('#').toInt()
                val file = Paths.get(body.substringBeforeLast('#'))
                val parts = EpubParser.parse(file).parts
                ChapterPayload(ContentKind.BOOK, blocks = parts[index].blocks)
            }

            ref.startsWith("txt:") -> {
                val body = ref.removePrefix("txt:")
                val index = body.substringAfterLast('#').toInt()
                val file = Paths.get(body.substringBeforeLast('#'))
                ChapterPayload(ContentKind.BOOK, blocks = partsOf(file)[index].blocks)
            }

            ref.startsWith("cbz:") ->
                ChapterPayload(ContentKind.MANGA, images = imagesOf(Paths.get(ref.removePrefix("cbz:"))))

            ref.startsWith("dir:") -> {
                val dir = Paths.get(ref.removePrefix("dir:"))
                val files = listFiles(dir)
                    .filter { it.extension.lowercase() in imageExt }
                    .sortedBy { naturalKey(it.name) }
                require(files.size <= MAX_CHAPTER_PAGES) { "В главе слишком много страниц: ${files.size}" }
                ChapterPayload(ContentKind.MANGA, images = files.map { "file:${it.toAbsolutePath()}" })
            }

            else -> error("Неизвестная ссылка главы: $ref")
        }
    }

    private fun partsOf(file: Path): List<TextSplitter.Part> {
        val size = Files.size(file)
        require(size <= MAX_TEXT_FILE_BYTES) {
            "Текстовый файл превышает допустимый размер $MAX_TEXT_FILE_BYTES байт"
        }
        val key = file.toAbsolutePath().toString() + ":" + runCatching {
            "${Files.getLastModifiedTime(file).toMillis()}:$size"
        }.getOrDefault("0:$size")
        synchronized(textCache) {
            textCache.keys.filter { it.startsWith(file.toAbsolutePath().toString() + ":") && it != key }
                .forEach { textCache.remove(it) }
            textCache[key]?.let { return it }
            val parts = TextSplitter.split(Files.readString(file, Charsets.UTF_8))
            textCache[key] = parts
            return parts
        }
    }

    private fun imagesOf(archive: Path): List<String> = ZipFile(archive.toFile()).use { zip ->
        require(Files.size(archive) <= MAX_CHAPTER_ARCHIVE_BYTES) { "Архив главы слишком большой" }
        val allEntries = zip.entries()
        var entryCount = 0
        while (allEntries.hasMoreElements()) {
            allEntries.nextElement()
            entryCount++
            require(entryCount <= MAX_ARCHIVE_ENTRIES) { "В архиве слишком много файлов" }
        }
        val entries = zip.entries().asSequence()
            .filter { !it.isDirectory }
            .filter { it.name.substringAfterLast('.').lowercase() in imageExt }
            .filterNot { it.name.startsWith("__MACOSX") || it.name.startsWith(".") }
            .sortedBy { naturalKey(it.name) }
            .toList()
        require(entries.size <= MAX_CHAPTER_PAGES) { "В архиве слишком много страниц: ${entries.size}" }
        entries.forEach { entry ->
            require(entry.size < 0 || entry.size <= Media.MAX_IMAGE_BYTES.toLong()) {
                "Страница ${entry.name} превышает допустимый размер"
            }
        }
        entries.map { "zip:${archive.toAbsolutePath()}!${it.name}" }
    }

    private fun hasImages(dir: Path): Boolean =
        listFiles(dir).any { it.extension.lowercase() in imageExt }

    private fun listFiles(dir: Path): List<Path> =
        Files.newDirectoryStream(dir).use { s -> s.filter { Files.isRegularFile(it) } }

    private fun listDirs(dir: Path): List<Path> =
        Files.newDirectoryStream(dir).use { s -> s.filter { Files.isDirectory(it) } }

    private fun naturalKey(text: String): String =
        Regex("\\d+").replace(text.lowercase()) { it.value.padStart(8, '0') }

    private companion object {
        const val MAX_CHAPTER_PAGES = 10_000
        const val MAX_TEXT_FILE_BYTES = 64L * 1024 * 1024
        const val MAX_CACHED_TEXT_BOOKS = 4
        const val MAX_CHAPTER_ARCHIVE_BYTES = 512L * 1024 * 1024
        const val MAX_ARCHIVE_ENTRIES = 50_000
    }
}
