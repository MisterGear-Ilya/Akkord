package dev.akkord.audio

import dev.akkord.data.Http
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image as SkiaImage
import java.security.MessageDigest

internal data class ValidatedMangaImage(
    val jpegBytes: ByteArray,
    val width: Int,
    val height: Int,
    val sourceBytes: Int,
    val jpegBytesCount: Int,
    val sha256: String,
)

/** Проверяет, что вход действительно является декодируемой страницей манги, и нормализует его в JPEG. */
internal object MangaImageValidator {
    const val MAX_SOURCE_BYTES = 20_000_000
    const val MAX_JPEG_BYTES = 5_000_000
    private const val MIN_EDGE = 64
    private const val MAX_EDGE = 24_000
    private const val MAX_PIXELS = 45_000_000L
    private val jpegQualities = intArrayOf(86, 78, 70, 62, 54)

    fun prepare(source: ByteArray, pageNumber: Int): ValidatedMangaImage {
        require(Http.looksLikeImage(source)) {
            "страница $pageNumber: источник вернул не изображение (возможно, HTML-ошибку или заглушку)"
        }
        require(source.size >= 256) {
            "страница $pageNumber: файл слишком маленький (${source.size} байт)"
        }
        require(source.size <= MAX_SOURCE_BYTES) {
            "страница $pageNumber: исходный файл превышает 20 МБ"
        }

        val image = runCatching { SkiaImage.makeFromEncoded(source) }
            .getOrElse { error("страница $pageNumber: изображение повреждено или не поддерживается (${it.message.orEmpty().take(120)})") }

        try {
            val width = image.width
            val height = image.height
            require(width >= MIN_EDGE && height >= MIN_EDGE) {
                "страница $pageNumber: слишком маленькое изображение ${width}×$height"
            }
            require(width <= MAX_EDGE && height <= MAX_EDGE && width.toLong() * height <= MAX_PIXELS) {
                "страница $pageNumber: слишком большое разрешение ${width}×$height"
            }
            val ratio = maxOf(width.toDouble() / height, height.toDouble() / width)
            require(ratio <= 100.0) {
                "страница $pageNumber: подозрительные пропорции изображения ${width}×$height"
            }

            var jpeg: ByteArray? = null
            for (quality in jpegQualities) {
                val encoded = runCatching { image.encodeToData(EncodedImageFormat.JPEG, quality) }
                    .getOrElse { error("страница $pageNumber: ошибка преобразования в JPEG (${it.message.orEmpty().take(100)})") }
                    ?: error("страница $pageNumber: Skia не смогла преобразовать изображение в JPEG")
                val candidate = try {
                    encoded.bytes
                } finally {
                    encoded.close()
                }
                if (candidate.isNotEmpty() && candidate.size <= MAX_JPEG_BYTES && Http.looksLikeImage(candidate)) {
                    jpeg = candidate
                    break
                }
            }

            val normalized = jpeg ?: error(
                "страница $pageNumber: после сжатия JPEG всё ещё больше 5 МБ; изображение не отправлено модели",
            )
            val normalizedImage = runCatching { SkiaImage.makeFromEncoded(normalized) }
                .getOrElse { error("страница $pageNumber: контрольная проверка JPEG не пройдена") }
            try {
                require(normalizedImage.width == width && normalizedImage.height == height) {
                    "страница $pageNumber: разрешение изменилось при подготовке изображения"
                }
            } finally {
                normalizedImage.close()
            }

            val hash = MessageDigest.getInstance("SHA-256")
                .digest(normalized)
                .joinToString("") { "%02x".format(it) }
            return ValidatedMangaImage(
                jpegBytes = normalized,
                width = width,
                height = height,
                sourceBytes = source.size,
                jpegBytesCount = normalized.size,
                sha256 = hash,
            )
        } finally {
            image.close()
        }
    }
}
