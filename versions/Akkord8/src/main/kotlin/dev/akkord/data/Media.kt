package dev.akkord.data

import java.net.URI
import dev.akkord.core.ChapterPayload
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.UUID
import java.security.MessageDigest
import java.util.zip.ZipFile

/**
 * Ссылки на картинки и их загрузка с диска.
 *
 * Формат ссылок:
 *  * `http(s)://…` — скачать и закэшировать;
 *  * `file:/абс/путь` — файл на диске;
 *  * `zip:/абс/архив.zip!entry/в/архиве` — страница внутри CBZ/EPUB.
 */
object Media {

    val root: Path = Paths.get(System.getProperty("user.home"), ".akkord")
        .also { Files.createDirectories(it) }

    private val imageCache: Path = root.resolve("cache").also { Files.createDirectories(it) }
    private val offlineStore = OfflineMediaStore(root.resolve("offline").resolve("chapters"))

    /**
     * Обложки и страницы грузятся пачкой. Без ограничения CDN получает
     * десятки одновременных запросов и часть картинок отваливается по
     * таймауту — как раз это и выглядело как «обложка не загрузилась».
     */
    private val imageLoadPermits = java.util.concurrent.Semaphore(6)

    fun resolve(ref: String): ByteArray = when {
        ref.startsWith("http://") || ref.startsWith("https://") -> {
            imageLoadPermits.acquire()
            try {
                fromCache(ref) { Http.image(ref, imageHeaders(ref)) }
            } finally {
                imageLoadPermits.release()
            }
        }

        ref.startsWith("file:") -> readFileLimited(Paths.get(URI(ref)))
        ref.startsWith("zip:") -> fromZip(ref)
        ref.startsWith("raw:") -> {
            val encoded = ref.removePrefix("raw:")
            require(encoded.length <= MAX_IMAGE_BYTES * 4 / 3 + 8) { "Изображение превышает допустимый размер" }
            java.util.Base64.getDecoder().decode(encoded).also { require(it.size <= MAX_IMAGE_BYTES) }
        }

        else -> readFileLimited(Paths.get(ref))
    }

    /** Удаляет испорченную запись кэша, чтобы следующая попытка скачала заново. */
    fun invalidate(ref: String) {
        if (!ref.startsWith("http://") && !ref.startsWith("https://")) return
        runCatching { Files.deleteIfExists(imageCache.resolve(sha1(ref) + ".img")) }
    }

    /**
     * Некоторые CDN отдают картинки только с Referer своего сайта. Для остальных
     * отправляем Referer собственного домена — это безопасный вариант, который
     * снимает большинство защит от горячих ссылок.
     */
    private fun imageHeaders(url: String): Map<String, String> {
        val headers = linkedMapOf("Accept" to Http.IMAGE_ACCEPT)
        val parsed = runCatching { URI(url) }.getOrNull()
        val origin = parsed
            ?.takeIf { it.scheme == "http" || it.scheme == "https" }
            ?.takeIf { !it.host.isNullOrBlank() }
            ?.let { "${it.scheme}://${it.host}" }
        val lower = url.lowercase()
        val referer = when {
            lower.contains("readdetectiveconan.com") || lower.contains("mangapill") -> "https://mangapill.com/"
            lower.contains("brzimg") || lower.contains("mangafire") -> "https://mangafire.cc/"
            lower.contains("reimg") || lower.contains("remanga") -> "https://remanga.org/"
            lower.contains("mangadex") -> "https://mangadex.org/"
            lower.contains("senkuro") -> "https://senkuro.com/"
            lower.contains("com-x") || lower.contains("comx") -> "https://com-x.life/"
            lower.contains("imglib.info") || lower.contains("mixlib.me") ||
                lower.contains("cdnlib") || lower.contains("mangalib") -> "https://mangalib.me/"
            lower.contains("asuracomic") -> "https://asuracomic.net/"
            else -> origin?.plus("/")
        }
        if (referer != null) headers["Referer"] = referer
        if (origin != null) headers["Origin"] = origin
        headers["Accept-Language"] = "ru,en;q=0.8"
        return headers
    }

    fun cachedFile(ref: String, ext: String = "img"): Path {
        val file = imageCache.resolve(sha1(ref) + "." + ext)
        if (Files.exists(file)) {
            val valid = runCatching {
                val size = Files.size(file)
                size in 1..MAX_IMAGE_BYTES.toLong() && Http.looksLikeImage(readFileLimited(file))
            }.getOrDefault(false)
            if (valid) return file
            runCatching { Files.deleteIfExists(file) }
        }
        val data = resolve(ref)
        require(Http.looksLikeImage(data)) { "Данные не являются изображением: $ref" }
        writeAtomically(file, data)
        return file
    }

    /** Сохраняет страницу офлайн независимо от очищаемого каталога cache. */
    fun persistOfflinePage(chapterId: String, pageIndex: Int, ref: String): Path =
        offlineStore.savePage(chapterId, pageIndex, resolve(ref))

    /** Переносит офлайн-страницы старых версий из cache/ в постоянное хранилище. */
    fun migrateLegacyOfflinePayload(chapterId: String, payload: ChapterPayload): ChapterPayload? {
        if (payload.images.isEmpty()) return payload
        val cacheRoot = imageCache.toAbsolutePath().normalize()
        val hasLegacyImages = payload.images.any { ref -> legacyCachePath(ref, cacheRoot) != null }
        if (!hasLegacyImages) return payload

        return try {
            val migrated = payload.images.mapIndexed { index, ref ->
                val legacyPath = legacyCachePath(ref, cacheRoot)
                if (legacyPath == null) ref
                else {
                    require(Files.isRegularFile(legacyPath)) { "Старая офлайн-страница отсутствует: $legacyPath" }
                    offlineStore.savePage(chapterId, index, readFileLimited(legacyPath)).toUri().toString()
                }
            }
            payload.copy(images = migrated)
        } catch (_: Exception) {
            offlineStore.removeChapter(chapterId)
            null
        }
    }

    private fun legacyCachePath(ref: String, cacheRoot: Path): Path? {
        if (!ref.startsWith("file:")) return null
        val path = runCatching { Paths.get(URI(ref)).toAbsolutePath().normalize() }.getOrNull() ?: return null
        return path.takeIf { it.startsWith(cacheRoot) }
    }

    fun removeOfflineChapter(chapterId: String) {
        runCatching { offlineStore.removeChapter(chapterId) }
    }

    fun offlineChapterSize(chapterId: String): Long = offlineStore.chapterSize(chapterId)

    private fun fromZip(ref: String): ByteArray {
        val body = ref.removePrefix("zip:")
        val sep = body.lastIndexOf('!')
        require(sep > 0) { "Некорректная ссылка на архив: $ref" }
        val zipPath = Paths.get(body.substring(0, sep))
        val entry = body.substring(sep + 1)
        ZipFile(zipPath.toFile()).use { zip ->
            val e = zip.getEntry(entry) ?: error("В архиве нет записи $entry")
            require(e.size <= MAX_IMAGE_BYTES && e.size >= -1) { "Страница в архиве превышает допустимый размер" }
            return zip.getInputStream(e).use { readLimited(it, MAX_IMAGE_BYTES) }
        }
    }

    private fun fromCache(key: String, load: () -> ByteArray): ByteArray {
        val file = imageCache.resolve(sha1(key) + ".img")
        if (Files.exists(file)) {
            val cached = runCatching { readFileLimited(file) }.getOrDefault(ByteArray(0))
            if (Http.looksLikeImage(cached)) return cached
            // Старый кэш мог сохранить HTML-заглушку или страницу 403.
            runCatching { Files.deleteIfExists(file) }
        }
        val data = load()
        require(Http.looksLikeImage(data)) { "Ответ не похож на изображение: $key" }
        writeAtomically(file, data)
        return data
    }

    private fun readFileLimited(path: Path): ByteArray {
        val size = Files.size(path)
        require(size in 1..MAX_IMAGE_BYTES.toLong()) { "Файл превышает допустимый размер изображения" }
        return Files.readAllBytes(path)
    }

    private fun readLimited(input: java.io.InputStream, maxBytes: Int): ByteArray {
        val output = java.io.ByteArrayOutputStream(minOf(maxBytes, 64 * 1024))
        val buffer = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            require(total <= maxBytes) { "Изображение превышает допустимый размер $maxBytes байт" }
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    private fun writeAtomically(target: Path, data: ByteArray) {
        Files.createDirectories(target.parent)
        val temp = Files.createTempFile(target.parent, ".${target.fileName}-", ".${UUID.randomUUID()}.tmp")
        try {
            java.nio.channels.FileChannel.open(
                temp,
                StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING,
            ).use { channel ->
                val buffer = java.nio.ByteBuffer.wrap(data)
                while (buffer.hasRemaining()) channel.write(buffer)
                channel.force(true)
            }
            try {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            runCatching { Files.deleteIfExists(temp) }
        }
    }

    const val MAX_IMAGE_BYTES = 64 * 1024 * 1024

    fun sha1(text: String): String {
        val md = MessageDigest.getInstance("SHA-1")
        return md.digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
