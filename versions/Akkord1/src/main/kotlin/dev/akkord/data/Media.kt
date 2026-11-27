package dev.akkord.data

import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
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

    fun resolve(ref: String): ByteArray = when {
        ref.startsWith("http://") || ref.startsWith("https://") ->
            fromCache(ref) { Http.image(ref, imageHeaders(ref)) }

        ref.startsWith("file:") -> Files.readAllBytes(Paths.get(URI(ref)))
        ref.startsWith("zip:") -> fromZip(ref)
        ref.startsWith("raw:") ->
            java.util.Base64.getDecoder().decode(ref.removePrefix("raw:"))

        else -> Files.readAllBytes(Paths.get(ref))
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
        if (!Files.exists(file)) {
            val data = resolve(ref)
            val tmp = imageCache.resolve(file.fileName.toString() + "." + Thread.currentThread().id + ".tmp")
            Files.write(tmp, data)
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING)
        }
        return file
    }

    private fun fromZip(ref: String): ByteArray {
        val body = ref.removePrefix("zip:")
        val sep = body.lastIndexOf('!')
        require(sep > 0) { "Некорректная ссылка на архив: $ref" }
        val zipPath = Paths.get(body.substring(0, sep))
        val entry = body.substring(sep + 1)
        ZipFile(zipPath.toFile()).use { zip ->
            val e = zip.getEntry(entry) ?: error("В архиве нет записи $entry")
            return zip.getInputStream(e).readBytes()
        }
    }

    private fun fromCache(key: String, load: () -> ByteArray): ByteArray {
        val file = imageCache.resolve(sha1(key) + ".img")
        if (Files.exists(file)) {
            val cached = runCatching { Files.readAllBytes(file) }.getOrDefault(ByteArray(0))
            if (Http.looksLikeImage(cached)) return cached
            // Старый кэш мог сохранить HTML-заглушку или страницу 403.
            runCatching { Files.deleteIfExists(file) }
        }
        val data = load()
        require(Http.looksLikeImage(data)) { "Ответ не похож на изображение: $key" }
        val tmp = imageCache.resolve(file.fileName.toString() + "." + Thread.currentThread().id + ".tmp")
        Files.write(tmp, data)
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING)
        return data
    }

    fun sha1(text: String): String {
        val md = MessageDigest.getInstance("SHA-1")
        return md.digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
