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
import java.util.concurrent.ConcurrentHashMap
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

    private val textCache = ConcurrentHashMap<String, List<TextSplitter.Part>>()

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
                val images = listFiles(dir)
                    .filter { it.extension.lowercase() in imageExt }
                    .sortedBy { naturalKey(it.name) }
                    .map { "file:${it.toAbsolutePath()}" }
                ChapterPayload(ContentKind.MANGA, images = images)
            }

            else -> error("Неизвестная ссылка главы: $ref")
        }
    }

    private fun partsOf(file: Path): List<TextSplitter.Part> {
        val key = file.toString() + ":" + runCatching {
            Files.getLastModifiedTime(file).toMillis()
        }.getOrDefault(0L)
        return textCache.computeIfAbsent(key) {
            TextSplitter.split(Files.readString(file, Charsets.UTF_8))
        }
    }

    private fun imagesOf(archive: Path): List<String> = ZipFile(archive.toFile()).use { zip ->
        zip.entries().asSequence()
            .filter { !it.isDirectory }
            .filter { it.name.substringAfterLast('.').lowercase() in imageExt }
            .filterNot { it.name.startsWith("__MACOSX") || it.name.startsWith(".") }
            .sortedBy { naturalKey(it.name) }
            .map { "zip:${archive.toAbsolutePath()}!${it.name}" }
            .toList()
    }

    private fun hasImages(dir: Path): Boolean =
        listFiles(dir).any { it.extension.lowercase() in imageExt }

    private fun listFiles(dir: Path): List<Path> =
        Files.newDirectoryStream(dir).use { s -> s.filter { Files.isRegularFile(it) } }

    private fun listDirs(dir: Path): List<Path> =
        Files.newDirectoryStream(dir).use { s -> s.filter { Files.isDirectory(it) } }

    private fun naturalKey(text: String): String =
        Regex("\\d+").replace(text.lowercase()) { it.value.padStart(8, '0') }
}
