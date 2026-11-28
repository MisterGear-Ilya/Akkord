package dev.akkord.ui

import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.LinkedHashMap

enum class ImageLoadState { LOADING, READY, FAILED }

data class ImageLoadEntry(
    val ref: String,
    val state: ImageLoadState,
    val millis: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
    val bytes: Long = 0L,
    val cacheHit: Boolean = false,
    val error: String? = null,
) {
    val megapixels: Float get() = (width.toLong() * height.toLong()) / 1_000_000f
    val megabytes: Float get() = bytes / (1024f * 1024f)
}

data class ImagePipelineStats(
    val ready: Int,
    val loading: Int,
    val failed: Int,
    val cacheHits: Int,
    val averageMs: Long,
    val maxMs: Long,
    val memoryMb: Float,
    val slowest: ImageLoadEntry?,
)

/**
 * Видимая телеметрия загрузки страниц: сколько декодируется, сколько заняло,
 * попали ли в кэш. Нужна, чтобы «медленно» было видно, а не ощущалось.
 */
object ImagePipelineMonitor {
    private const val LIMIT = 64
    private val map = LinkedHashMap<String, ImageLoadEntry>(32, 0.75f, true)
    private val _entries = MutableStateFlow<List<ImageLoadEntry>>(emptyList())
    val entries: StateFlow<List<ImageLoadEntry>> = _entries.asStateFlow()

    @Synchronized
    fun start(ref: String) {
        if (ref.isBlank()) return
        map[ref] = ImageLoadEntry(ref, ImageLoadState.LOADING)
        publish()
    }

    @Synchronized
    fun ready(ref: String, bitmap: ImageBitmap, millis: Long, cacheHit: Boolean) {
        if (ref.isBlank()) return
        map[ref] = ImageLoadEntry(
            ref = ref,
            state = ImageLoadState.READY,
            millis = millis.coerceAtLeast(0),
            width = bitmap.width,
            height = bitmap.height,
            bytes = bitmap.width.toLong() * bitmap.height.toLong() * 4L,
            cacheHit = cacheHit,
        )
        publish()
    }

    @Synchronized
    fun failed(ref: String, millis: Long, error: String?) {
        if (ref.isBlank()) return
        map[ref] = ImageLoadEntry(
            ref = ref,
            state = ImageLoadState.FAILED,
            millis = millis.coerceAtLeast(0),
            error = error?.take(160),
        )
        publish()
    }

    @Synchronized
    fun clear() {
        map.clear()
        publish()
    }

    fun stats(entries: List<ImageLoadEntry>): ImagePipelineStats {
        val ready = entries.filter { it.state == ImageLoadState.READY }
        val timed = ready.filter { it.millis > 0 }
        val avg = if (timed.isEmpty()) 0L else timed.sumOf { it.millis } / timed.size
        val max = timed.maxOfOrNull { it.millis } ?: 0L
        return ImagePipelineStats(
            ready = ready.size,
            loading = entries.count { it.state == ImageLoadState.LOADING },
            failed = entries.count { it.state == ImageLoadState.FAILED },
            cacheHits = entries.count { it.cacheHit },
            averageMs = avg,
            maxMs = max,
            memoryMb = ready.sumOf { it.bytes }.let { it / (1024.0 * 1024.0) }.toFloat(),
            slowest = ready.maxByOrNull { it.millis },
        )
    }

    private fun publish() {
        while (map.size > LIMIT) {
            val first = map.entries.iterator()
            if (first.hasNext()) {
                first.next()
                first.remove()
            } else {
                break
            }
        }
        _entries.value = map.values.toList().asReversed()
    }
}
