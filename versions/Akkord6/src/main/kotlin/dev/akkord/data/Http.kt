package dev.akkord.data

import java.net.URI
import java.io.IOException
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/** Ответ сети: тип содержимого нужен, чтобы отличить API от HTML-заглушки. */
data class HttpText(
    val status: Int,
    val contentType: String,
    val body: String,
)

class HttpStatusException(
    val status: Int,
    val requestUrl: String,
    val responseSnippet: String,
    val retryAfterSeconds: Long? = null,
) : IOException(
    buildString {
        append("HTTP ").append(status).append(" — ").append(requestUrl)
        if (responseSnippet.isNotBlank()) append(" — ").append(responseSnippet)
    },
)

/** Тонкая обёртка над HttpClient: без лишних зависимостей, удобно потом менять на Ktor. */
object Http {

    const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

    /** Заголовок для картинок: некоторые CDN отдают HTML, если просят JSON. */
    const val IMAGE_ACCEPT = "image/avif,image/webp,image/apng,image/svg+xml,image/*,*/*;q=0.8"

    private val client: HttpClient = HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NORMAL)
        .connectTimeout(Duration.ofSeconds(4))
        .build()

    fun text(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeout: Duration = Duration.ofSeconds(7),
    ): String = textWithMeta(url, headers, timeout).body

    /**
     * Возвращает ещё и Content-Type. Так MangaDex можно отличить от страницы
     * блокировки: вместо JSON приходит HTML с кодом 200.
     */
    fun textWithMeta(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeout: Duration = Duration.ofSeconds(7),
    ): HttpText {
        val resp = client.send(
            request(url, headers, timeout = timeout).GET().build(),
            HttpResponse.BodyHandlers.ofString(Charsets.UTF_8),
        )
        val body = resp.body()
        if (resp.statusCode() >= 400) {
            val retryAfter = resp.headers().firstValue("retry-after")
                .orElseGet { resp.headers().firstValue("x-ratelimit-retry-after").orElse(null) }
                ?.toLongOrNull()
            val snippet = body.replace(Regex("\\s+"), " ").take(180)
            throw HttpStatusException(resp.statusCode(), url, snippet, retryAfter)
        }
        val type = resp.headers().firstValue("content-type").orElse("")
        return HttpText(resp.statusCode(), type, body)
    }

    fun bytes(url: String, headers: Map<String, String> = emptyMap()): ByteArray {
        val resp = client.send(
            request(url, headers, timeout = Duration.ofSeconds(45)).GET().build(),
            HttpResponse.BodyHandlers.ofByteArray(),
        )
        if (resp.statusCode() >= 400) error("HTTP ${resp.statusCode()} — $url")
        return resp.body()
    }

    /**
     * Загружает именно изображение. Проверяет сигнатуру файла, чтобы HTML-заглушка
     * или страница «доступ запрещён» никогда не попала в кэш обложек.
     */
    fun image(url: String, headers: Map<String, String> = emptyMap()): ByteArray {
        val resp = client.send(
            request(url, headers, image = true, timeout = Duration.ofSeconds(45)).GET().build(),
            HttpResponse.BodyHandlers.ofByteArray(),
        )
        if (resp.statusCode() >= 400) error("HTTP ${resp.statusCode()} — $url")
        val data = resp.body()
        val type = resp.headers().firstValue("content-type").orElse("")
        if (data.isEmpty()) error("Пустой ответ вместо изображения — $url")
        if (!looksLikeImage(data)) {
            val reason = when {
                type.contains("html", true) -> "сервер вернул HTML вместо картинки"
                type.isNotBlank() -> "неподдерживаемый тип $type"
                else -> "ответ не является изображением"
            }
            error("$reason — $url")
        }
        return data
    }

    /** JPEG, PNG, WebP, GIF, BMP, AVIF/HEIF и ICO по первым байтам. */
    fun looksLikeImage(data: ByteArray): Boolean {
        if (data.size < 12) return false
        fun byte(index: Int) = data[index].toInt() and 0xFF
        val jpeg = byte(0) == 0xFF && byte(1) == 0xD8 && byte(2) == 0xFF
        val png = byte(0) == 0x89 && byte(1) == 0x50 && byte(2) == 0x4E && byte(3) == 0x47
        val gif = byte(0) == 0x47 && byte(1) == 0x49 && byte(2) == 0x46 && byte(3) == 0x38
        val webp = byte(0) == 0x52 && byte(1) == 0x49 && byte(2) == 0x46 && byte(3) == 0x46 &&
            byte(8) == 0x57 && byte(9) == 0x45 && byte(10) == 0x42 && byte(11) == 0x50
        val bmp = byte(0) == 0x42 && byte(1) == 0x4D
        val ftyp = byte(4) == 0x66 && byte(5) == 0x74 && byte(6) == 0x79 && byte(7) == 0x70
        val ico = byte(0) == 0x00 && byte(1) == 0x00 && (byte(2) == 0x01 || byte(2) == 0x02)
        return jpeg || png || gif || webp || bmp || ftyp || ico
    }

    private fun request(
        url: String,
        headers: Map<String, String>,
        image: Boolean = false,
        timeout: Duration = if (image) Duration.ofSeconds(45) else Duration.ofSeconds(7),
    ): HttpRequest.Builder {
        val builder = HttpRequest.newBuilder(URI(url))
            .timeout(timeout)
            .header("User-Agent", UA)
            .header("Accept", if (image) IMAGE_ACCEPT else "application/json, text/plain, */*")
            .header("Accept-Language", "ru,en;q=0.8")
        if (image) {
            builder.header("Sec-Fetch-Dest", "image")
            builder.header("Sec-Fetch-Mode", "no-cors")
            builder.header("Sec-Fetch-Site", "cross-site")
        }
        // setHeader, а не header: источник может заменить Accept своим значением.
        headers.forEach { (k, v) -> builder.setHeader(k, v) }
        return builder
    }
}
