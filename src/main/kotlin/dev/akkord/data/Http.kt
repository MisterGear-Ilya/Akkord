package dev.akkord.data

import java.net.URI
import java.io.IOException
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.io.ByteArrayOutputStream
import java.io.InputStream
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
    ): HttpText = withRetries(url) {
        val resp = client.send(
            request(url, headers, timeout = timeout).GET().build(),
            HttpResponse.BodyHandlers.ofInputStream(),
        )
        resp.body().use { input ->
            val length = resp.headers().firstValueAsLong("content-length").orElse(-1L)
            require(length < 0 || length <= MAX_TEXT_BYTES.toLong()) {
                "Текстовый ответ превышает допустимый размер $MAX_TEXT_BYTES байт — $url"
            }
            val bodyBytes = readLimited(input, MAX_TEXT_BYTES)
            val body = bodyBytes.toString(Charsets.UTF_8)
            if (resp.statusCode() >= 400) {
                val retryAfter = resp.headers().firstValue("retry-after")
                    .orElseGet { resp.headers().firstValue("x-ratelimit-retry-after").orElse(null) }
                    ?.toLongOrNull()
                val snippet = body.replace(Regex("\\s+"), " ").take(180)
                throw HttpStatusException(resp.statusCode(), url, snippet, retryAfter)
            }
            val type = resp.headers().firstValue("content-type").orElse("")
            HttpText(resp.statusCode(), type, body)
        }
    }

    fun bytes(url: String, headers: Map<String, String> = emptyMap()): ByteArray = withRetries(url) {
        val resp = client.send(
            request(url, headers, timeout = Duration.ofSeconds(45)).GET().build(),
            HttpResponse.BodyHandlers.ofInputStream(),
        )
        resp.body().use { body ->
            if (resp.statusCode() >= 400) {
                val snippet = readLimited(body, ERROR_BODY_LIMIT).toString(Charsets.UTF_8)
                    .replace(Regex("\\s+"), " ").take(180)
                throw HttpStatusException(resp.statusCode(), url, snippet, null)
            }
            val length = resp.headers().firstValueAsLong("content-length").orElse(-1L)
            require(length < 0 || length <= MAX_DOWNLOAD_BYTES.toLong()) {
                "Загрузка превышает допустимый размер $MAX_DOWNLOAD_BYTES байт — $url"
            }
            readLimited(body, MAX_DOWNLOAD_BYTES)
        }
    }

    /**
     * Загружает именно изображение. Проверяет сигнатуру файла, чтобы HTML-заглушка
     * или страница «доступ запрещён» никогда не попала в кэш обложек.
     */
    fun image(url: String, headers: Map<String, String> = emptyMap()): ByteArray = withRetries(url) {
        val resp = client.send(
            request(url, headers, image = true, timeout = Duration.ofSeconds(45)).GET().build(),
            HttpResponse.BodyHandlers.ofInputStream(),
        )
        val data = resp.body().use { body ->
            if (resp.statusCode() >= 400) {
                val snippet = readLimited(body, ERROR_BODY_LIMIT).toString(Charsets.UTF_8)
                    .replace(Regex("\\s+"), " ").take(180)
                throw HttpStatusException(resp.statusCode(), url, snippet, null)
            }
            val length = resp.headers().firstValueAsLong("content-length").orElse(-1L)
            require(length < 0 || length <= MAX_IMAGE_BYTES.toLong()) {
                "Изображение превышает допустимый размер $MAX_IMAGE_BYTES байт — $url"
            }
            readLimited(body, MAX_IMAGE_BYTES)
        }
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
        data
    }

    /**
     * Повторяет только транспортные ошибки и временные ответы сервера.
     * 4xx (кроме 429) не повторяются: это ошибка запроса, а не сети.
     */
    private inline fun <T> withRetries(url: String, block: () -> T): T {
        var attempt = 0
        while (true) {
            try {
                return block()
            } catch (error: Throwable) {
                if (attempt >= MAX_ATTEMPTS - 1 || !retryable(error)) throw error
                val waitMs = when (error) {
                    is HttpStatusException -> (error.retryAfterSeconds ?: (1L shl attempt))
                        .coerceIn(1L, 5L) * 1000L
                    else -> (350L shl attempt).coerceAtMost(2500L)
                }
                Thread.sleep(waitMs)
                attempt++
            }
        }
    }

    private fun retryable(error: Throwable): Boolean = when (error) {
        is HttpStatusException -> error.status == 429 || error.status in 500..599
        is IOException -> true
        else -> false
    }

    private fun readLimited(input: InputStream, maxBytes: Int): ByteArray {
        val output = ByteArrayOutputStream(minOf(maxBytes, 64 * 1024))
        val buffer = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            require(total <= maxBytes) { "Ответ превышает допустимый размер $maxBytes байт" }
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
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

    const val MAX_IMAGE_BYTES = 64 * 1024 * 1024
    const val MAX_DOWNLOAD_BYTES = 128 * 1024 * 1024
    private const val MAX_TEXT_BYTES = 16 * 1024 * 1024
    private const val ERROR_BODY_LIMIT = 8 * 1024
    private const val MAX_ATTEMPTS = 3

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
