package dev.akkord.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.akkord.core.LibraryStatus
import dev.akkord.core.Manga
import dev.akkord.data.Media
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import org.jetbrains.skia.Image as SkiaImage

object BitmapCache {
    private const val MAX_BYTES = 96L * 1024L * 1024L
    private val map = LinkedHashMap<String, ImageBitmap>(32, 0.75f, true)
    private var cachedBytes = 0L

    @Synchronized
    fun get(key: String): ImageBitmap? = map[key]

    @Synchronized
    fun put(key: String, value: ImageBitmap) {
        val bytes = value.width.toLong() * value.height.toLong() * 4L
        if (bytes <= 0L || bytes > MAX_BYTES) return
        map.remove(key)?.let { old ->
            cachedBytes -= old.width.toLong() * old.height.toLong() * 4L
        }
        map[key] = value
        cachedBytes += bytes
        val iterator = map.entries.iterator()
        while (cachedBytes > MAX_BYTES && iterator.hasNext()) {
            val entry = iterator.next()
            cachedBytes -= entry.value.width.toLong() * entry.value.height.toLong() * 4L
            iterator.remove()
        }
    }
}

@Composable
fun rememberBitmap(ref: String?): ImageBitmap? {
    var bitmap by remember(ref) { mutableStateOf(ref?.let { BitmapCache.get(it) }) }
    LaunchedEffect(ref) {
        if (ref.isNullOrBlank() || bitmap != null) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                SkiaImage.makeFromEncoded(Media.resolve(ref)).toComposeImageBitmap()
            }.getOrNull()
        }
        if (loaded != null) {
            BitmapCache.put(ref, loaded)
            bitmap = loaded
        }
    }
    return bitmap
}

@Composable
fun rememberCoverAmbient(manga: Manga?, fallback: Color? = null): Color {
    val ref = manga?.coverFile?.takeIf { it.isNotBlank() }
        ?: manga?.coverUrl?.takeIf { it.isNotBlank() }
    val bitmap = rememberBitmap(ref)
    val seed = manga?.title.orEmpty()
    return remember(bitmap, seed, fallback) {
        val sampled = bitmap?.let(::dominantColor)
        sampled ?: fallback ?: gradientAverage(seed)
    }
}

private fun dominantColor(bitmap: ImageBitmap): Color? {
    val pixels = runCatching { bitmap.toPixelMap() }.getOrNull() ?: return null
    val step = max(1, min(pixels.width, pixels.height) / 40)
    var weight = 0f
    var r = 0f
    var g = 0f
    var b = 0f
    var y = 0
    while (y < pixels.height) {
        var x = 0
        while (x < pixels.width) {
            val color = pixels[x, y]
            val maxChannel = max(color.red, max(color.green, color.blue))
            val minChannel = min(color.red, min(color.green, color.blue))
            val saturation = if (maxChannel <= 0f) 0f else (maxChannel - minChannel) / maxChannel
            val luminance = 0.2126f * color.red + 0.7152f * color.green + 0.0722f * color.blue
            val w = (0.15f + saturation * 1.8f) * (1f - kotlin.math.abs(luminance - 0.52f))
            if (w > 0f) {
                r += color.red * w
                g += color.green * w
                b += color.blue * w
                weight += w
            }
            x += step
        }
        y += step
    }
    if (weight <= 0f) return null
    val hsv = rgbToHsv(r / weight, g / weight, b / weight)
    return Color.hsv(
        hsv[0],
        hsv[1].coerceIn(0.28f, 0.55f),
        hsv[2].coerceIn(0.24f, 0.42f),
    )
}

private fun rgbToHsv(r: Float, g: Float, b: Float): FloatArray {
    val max = max(r, max(g, b))
    val min = min(r, min(g, b))
    val delta = max - min
    val hue = when {
        delta == 0f -> 0f
        max == r -> 60f * (((g - b) / delta) % 6f)
        max == g -> 60f * (((b - r) / delta) + 2f)
        else -> 60f * (((r - g) / delta) + 4f)
    }
    val saturation = if (max == 0f) 0f else delta / max
    return floatArrayOf((hue + 360f) % 360f, saturation, max)
}

private fun gradientAverage(seed: String): Color {
    val hue = ((seed.hashCode() ushr 8) and 0xFF) / 255f * 360f
    return Color.hsv(hue, 0.25f, 0.28f)
}

fun gradientFor(seed: String): Brush {
    val hue = ((seed.hashCode() ushr 8) and 0xFF) / 255f * 360f
    val first = Color.hsv(hue, 0.34f, 0.36f)
    val second = Color.hsv((hue + 56f) % 360f, 0.42f, 0.16f)
    return Brush.linearGradient(listOf(first, second))
}


fun initialsOf(title: String): String {
    val words = title.split(' ', '-', '—', ':', '.', '\n').filter { it.isNotBlank() }
    val letters = words.take(2).mapNotNull { it.firstOrNull()?.uppercaseChar() }
    return if (letters.isEmpty()) "?" else letters.joinToString("")
}

private val CyrillicText = Regex("[А-Яа-яЁё]")

fun displayTitle(manga: Manga): String {
    if (CyrillicText.containsMatchIn(manga.title)) return manga.title
    return manga.alternateTitles.firstOrNull { CyrillicText.containsMatchIn(it) } ?: manga.title
}

fun relativeTime(millis: Long): String {
    if (millis <= 0) return "никогда"
    val diff = (System.currentTimeMillis() - millis).coerceAtLeast(0)
    val minutes = diff / 60_000
    return when {
        minutes < 1 -> "только что"
        minutes < 60 -> "$minutes мин назад"
        minutes < 24 * 60 -> "${minutes / 60} ч назад"
        minutes < 30 * 24 * 60 -> "${minutes / (24 * 60)} дн назад"
        else -> "${minutes / (30 * 24 * 60)} мес назад"
    }
}

@Composable
fun Cover(
    manga: Manga,
    modifier: Modifier = Modifier,
    corner: Dp = 8.dp,
) {
    val candidates = remember(manga.coverFile, manga.coverUrl) {
        listOfNotNull(manga.coverFile, manga.coverUrl)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
    }
    var bitmap by remember(candidates) {
        mutableStateOf(candidates.firstNotNullOfOrNull { BitmapCache.get(it) })
    }
    var attempt by remember(candidates) { mutableIntStateOf(0) }
    var manualRequest by remember(candidates) { mutableIntStateOf(0) }
    var failed by remember(candidates) { mutableStateOf(false) }

    LaunchedEffect(candidates, attempt, manualRequest) {
        if (bitmap != null || candidates.isEmpty()) return@LaunchedEffect
        failed = false
        val loaded = withContext(Dispatchers.IO) {
            candidates.firstNotNullOfOrNull { ref ->
                BitmapCache.get(ref) ?: run {
                    val bytes = runCatching { Media.resolve(ref) }.getOrNull() ?: return@run null
                    runCatching { SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap() }
                        .onFailure { Media.invalidate(ref) }
                        .getOrNull()
                        ?.also { BitmapCache.put(ref, it) }
                }
            }
        }
        if (loaded != null) {
            bitmap = loaded
        } else if (attempt < COVER_AUTO_RETRIES) {
            delay(COVER_RETRY_DELAY_MS * (attempt + 1))
            attempt += 1
        } else {
            failed = true
        }
    }

    Box(
        modifier.clip(RoundedCornerShape(corner))
            .background(gradientFor(manga.title))
            .border(1.dp, Border.copy(alpha = 0.55f), RoundedCornerShape(corner)),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                painter = BitmapPainter(bitmap!!),
                contentDescription = displayTitle(manga),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier.padding(6.dp),
            ) {
                Text(
                    initialsOf(displayTitle(manga)),
                    fontFamily = DisplayFont,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Normal,
                    color = Color.White.copy(alpha = 0.78f),
                )
                when {
                    failed -> {
                        Text(
                            "Обложка не загрузилась",
                            color = Color.White.copy(alpha = 0.75f),
                            style = MaterialTheme.typography.labelSmall,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                        TextButton(onClick = {
                            attempt = 0
                            manualRequest += 1
                        }) { Text("Загрузить") }
                    }
                    candidates.isNotEmpty() -> CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        modifier = Modifier.padding(top = 6.dp).size(16.dp),
                        color = Accent,
                    )
                }
            }
        }
    }
}

private const val COVER_AUTO_RETRIES = 2
private const val COVER_RETRY_DELAY_MS = 700L

@Composable
fun Pill(text: String, modifier: Modifier = Modifier, color: Color? = null) {
    val tint = color ?: Accent
    Box(
        modifier
            .clip(RoundedCornerShape(6.dp))
            .background(tint.copy(alpha = 0.12f))
            .border(1.dp, tint.copy(alpha = 0.32f), RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(text, color = tint, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun MangaCard(
    manga: Manga,
    unread: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    sourceCount: Int = 0,
    menuItems: List<Pair<String, () -> Unit>> = emptyList(),
    progressLabel: String? = null,
    dense: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val border by animateColorAsState(
        if (hovered) Accent.copy(alpha = 0.42f) else Color.Transparent,
        label = "card-border",
    )
    val surface by animateColorAsState(
        if (hovered) Surface2.copy(alpha = 0.55f) else Color.Transparent,
        label = "card-surface",
    )

    val cardShape = RoundedCornerShape(if (dense) 11.dp else 16.dp)
    val coverCorner = if (dense) 8.dp else 11.dp
    val body: @Composable () -> Unit = {
        Column(
            modifier
                .clip(cardShape)
                .background(surface)
                .border(1.dp, border, cardShape)
                .clickable(interactionSource = interaction, indication = null, onClick = onClick)
                .hoverableSource(interaction)
                .padding(if (dense) 4.dp else 6.dp),
        ) {
            Box {
                Cover(manga, Modifier.fillMaxWidth().aspectRatio(0.70f), coverCorner)
                Box(
                    Modifier.matchParentSize().clip(RoundedCornerShape(coverCorner)).background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color.Transparent, Ink.copy(alpha = 0.78f)),
                        ),
                    ),
                )
                if (unread > 0) {
                    Box(
                        Modifier.align(Alignment.TopEnd).padding(6.dp)
                            .clip(RoundedCornerShape(50))
                            .background(Ink.copy(alpha = 0.82f))
                            .border(1.dp, Accent.copy(alpha = 0.45f), RoundedCornerShape(50))
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    ) {
                        Text(
                            unread.toString(),
                            color = Accent,
                            fontFamily = MonoFont,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                if (manga.libraryStatus != LibraryStatus.NONE) {
                    if (dense) {
                        Box(
                            Modifier.align(Alignment.BottomStart).padding(4.dp).size(7.dp)
                                .clip(androidx.compose.foundation.shape.CircleShape)
                                .background(libraryStatusColor(manga.libraryStatus))
                                .border(1.dp, Ink, androidx.compose.foundation.shape.CircleShape),
                        )
                    } else {
                        Box(
                            Modifier.align(Alignment.BottomStart).padding(5.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(Ink.copy(alpha = 0.88f))
                                .border(1.dp, Border, RoundedCornerShape(4.dp))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text(
                                manga.libraryStatus.label,
                                color = libraryStatusColor(manga.libraryStatus),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
                if (sourceCount > 1 && !dense) {
                    Box(
                        Modifier.align(Alignment.BottomEnd).padding(5.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(Ink.copy(alpha = 0.88f))
                            .padding(horizontal = 5.dp, vertical = 2.dp),
                    ) {
                        Text(
                            "$sourceCount×",
                            color = Accent2,
                            fontFamily = MonoFont,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
            Spacer(Modifier.height(if (dense) 6.dp else 10.dp))
            Text(
                displayTitle(manga),
                softWrap = !dense,
                maxLines = if (dense) 1 else 2,
                overflow = TextOverflow.Ellipsis,
                color = TextMain,
                style = if (dense) {
                    MaterialTheme.typography.labelMedium
                } else {
                    MaterialTheme.typography.titleMedium
                },
                fontWeight = FontWeight.SemiBold,
                modifier = if (dense) Modifier else Modifier.padding(horizontal = 2.dp),
            )
            if (!dense) {
                Spacer(Modifier.height(3.dp))
                val subtitle = manga.author ?: manga.format.label.takeUnless {
                    manga.format == dev.akkord.core.MangaFormat.UNKNOWN
                } ?: if (manga.kind == dev.akkord.core.ContentKind.BOOK) "Книга" else "Манга"
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        subtitle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = TextDim,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.weight(1f),
                    )
                    if (!progressLabel.isNullOrBlank()) {
                        Text(
                            progressLabel,
                            maxLines = 1,
                            color = Accent2,
                            fontFamily = MonoFont,
                            fontSize = 10.sp,
                        )
                    }
                }
            }
        }
    }

    if (menuItems.isEmpty()) {
        body()
    } else {
        ContextMenuArea(items = { menuItems.map { (label, action) -> ContextMenuItem(label, action) } }) {
            body()
        }
    }
}

private fun Modifier.hoverableSource(source: MutableInteractionSource): Modifier =
    this.hoverable(source)

@Composable
fun libraryStatusColor(status: LibraryStatus): Color = when (status) {
    LibraryStatus.NONE -> TextDim
    LibraryStatus.READING -> Accent2
    LibraryStatus.PLANNED -> Amber
    LibraryStatus.COMPLETED -> Success
    LibraryStatus.PAUSED -> Accent
    LibraryStatus.DROPPED -> Danger
}

@Composable
fun PageImage(ref: String, modifier: Modifier = Modifier) {
    var bitmap by remember(ref) { mutableStateOf(BitmapCache.get(ref)) }
    var failed by remember(ref) { mutableStateOf(false) }
    var retry by remember(ref) { mutableStateOf(0) }

    LaunchedEffect(ref, retry) {
        if (bitmap != null) {
            ImagePipelineMonitor.ready(ref, bitmap!!, 0L, cacheHit = true)
            return@LaunchedEffect
        }
        failed = false
        ImagePipelineMonitor.start(ref)
        val started = System.nanoTime()
        val loaded = withContext(Dispatchers.IO) {
            runCatching { SkiaImage.makeFromEncoded(Media.resolve(ref)).toComposeImageBitmap() }.getOrNull()
        }
        val millis = (System.nanoTime() - started) / 1_000_000L
        if (loaded != null) {
            BitmapCache.put(ref, loaded)
            bitmap = loaded
            ImagePipelineMonitor.ready(ref, loaded, millis, cacheHit = false)
        } else {
            failed = true
            ImagePipelineMonitor.failed(ref, millis, "decode failed")
        }
    }

    when {
        bitmap != null -> {
            val image = bitmap!!
            val ratio = image.width.toFloat() / image.height.coerceAtLeast(1)
            Box(modifier.fillMaxWidth().aspectRatio(ratio)) {
                Image(
                    painter = BitmapPainter(image),
                    contentDescription = null,
                    contentScale = ContentScale.FillWidth,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        failed -> Surface(
            modifier.fillMaxWidth().height(220.dp),
            color = Surface2,
            contentColor = TextMain,
            shape = RoundedCornerShape(8.dp),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text("Не удалось загрузить страницу", color = TextMain)
                Spacer(Modifier.height(6.dp))
                Text("Проверь соединение или попробуй ещё раз.", color = TextDim)
                TextButton(onClick = { retry++ }) { Text("Повторить") }
            }
        }
        else -> Box(
            modifier.fillMaxWidth().height(420.dp).background(Surface2),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
        }
    }
}

@Composable
fun PageImageFit(ref: String, modifier: Modifier = Modifier) {
    var bitmap by remember(ref) { mutableStateOf(BitmapCache.get(ref)) }
    var failed by remember(ref) { mutableStateOf(false) }
    var retry by remember(ref) { mutableStateOf(0) }

    LaunchedEffect(ref, retry) {
        if (bitmap != null) {
            ImagePipelineMonitor.ready(ref, bitmap!!, 0L, cacheHit = true)
            return@LaunchedEffect
        }
        failed = false
        ImagePipelineMonitor.start(ref)
        val started = System.nanoTime()
        val loaded = withContext(Dispatchers.IO) {
            runCatching { SkiaImage.makeFromEncoded(Media.resolve(ref)).toComposeImageBitmap() }.getOrNull()
        }
        val millis = (System.nanoTime() - started) / 1_000_000L
        if (loaded != null) {
            BitmapCache.put(ref, loaded)
            bitmap = loaded
            ImagePipelineMonitor.ready(ref, loaded, millis, cacheHit = false)
        } else {
            failed = true
            ImagePipelineMonitor.failed(ref, millis, "decode failed")
        }
    }

    when {
        bitmap != null -> Image(
            painter = BitmapPainter(bitmap!!),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = modifier.fillMaxSize(),
        )
        failed -> Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Surface(color = Surface2, contentColor = TextMain, shape = RoundedCornerShape(8.dp)) {
                Column(
                    Modifier.padding(22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text("Страница не загрузилась")
                    Spacer(Modifier.height(6.dp))
                    Text("Проверь соединение и попробуй ещё раз.", color = TextDim, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { retry++ }) { Text("Повторить") }
                }
            }
        }
        else -> Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(26.dp))
        }
    }
}

@Composable
fun EmptyState(title: String, subtitle: String, modifier: Modifier = Modifier) {
    Column(
        modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier.size(54.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Surface1)
                .border(1.dp, Border.copy(alpha = 0.75f), RoundedCornerShape(18.dp)),
            contentAlignment = Alignment.Center,
        ) {
            AkkordIcon(Glyph.BOOK, Modifier.size(22.dp), Accent)
        }
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(6.dp))
        Text(
            subtitle,
            color = TextDim,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

@Composable
fun AkkordProgress(
    value: Float,
    modifier: Modifier = Modifier,
    height: Dp = 3.dp,
    color: Color = Accent2,
) {
    androidx.compose.foundation.Canvas(modifier.fillMaxWidth().height(height)) {
        val radius = size.height / 2f
        drawRoundRect(
            color = Color.White.copy(alpha = 0.08f),
            cornerRadius = CornerRadius(radius),
            size = Size(size.width, size.height),
        )
        val filled = (size.width * value.coerceIn(0f, 1f)).coerceAtLeast(if (value > 0f) size.height else 0f)
        if (filled > 0f) {
            drawRoundRect(
                color = color,
                cornerRadius = CornerRadius(radius),
                size = Size(filled, size.height),
            )
        }
    }
}

@Composable
fun AkkordChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = Accent,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Surface(
        modifier = modifier.clickable(onClick = onClick).hoverable(interaction),
        color = when {
            selected -> Accent.copy(alpha = 0.14f)
            hovered -> Surface2
            else -> Surface1.copy(alpha = 0.72f)
        },
        shape = RoundedCornerShape(9.dp),
        border = BorderStroke(
            1.dp,
            when {
                selected -> Accent.copy(alpha = 0.55f)
                hovered -> Border
                else -> Border.copy(alpha = 0.55f)
            },
        ),
    ) {
        Text(
            text,
            color = if (selected) TextMain else TextDim,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
        )
    }
}

@Composable
fun KeyCap(text: String, modifier: Modifier = Modifier) {
    Surface(
        modifier,
        color = Surface2,
        contentColor = TextDim,
        shape = RoundedCornerShape(4.dp),
        border = BorderStroke(1.dp, Border),
    ) {
        Text(
            text,
            fontFamily = MonoFont,
            fontSize = 10.sp,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
        )
    }
}

fun pluralRu(count: Int, one: String, few: String, many: String): String {
    val mod100 = count % 100
    val mod10 = count % 10
    return when {
        mod100 in 11..14 -> many
        mod10 == 1 -> one
        mod10 in 2..4 -> few
        else -> many
    }
}
