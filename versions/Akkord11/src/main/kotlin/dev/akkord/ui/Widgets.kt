package dev.akkord.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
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

fun gradientFor(seed: String): Brush {
    val hue = ((seed.hashCode() ushr 8) and 0xFF) / 255f * 360f
    val first = Color.hsv(hue, 0.42f, 0.52f)
    val second = Color.hsv((hue + 46f) % 360f, 0.55f, 0.28f)
    return Brush.linearGradient(listOf(first, second))
}

fun initialsOf(title: String): String {
    val words = title.split(' ', '-', '—', ':', '.', '\n').filter { it.isNotBlank() }
    val letters = words.take(2).mapNotNull { it.firstOrNull()?.uppercaseChar() }
    return if (letters.isEmpty()) "?" else letters.joinToString("")
}

private val CyrillicText = Regex("[А-Яа-яЁё]")

/**
 * Название для карточки. Если основной тайтл на латинице, а источник дал
 * русское альтернативное название — показываем русское. Это заметно удобнее,
 * чем обрезанное «Второе прохожде…».
 */
fun displayTitle(manga: Manga): String {
    if (CyrillicText.containsMatchIn(manga.title)) return manga.title
    return manga.alternateTitles.firstOrNull { CyrillicText.containsMatchIn(it) } ?: manga.title
}

/** «5 минут назад», «2 ч назад», «3 дн назад» — без библиотек и локалей. */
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

private fun loadCover(refs: List<String>): ImageBitmap? = refs.firstNotNullOfOrNull { ref ->
    BitmapCache.get(ref) ?: run {
        val bytes = runCatching { Media.resolve(ref) }.getOrNull() ?: return@run null
        runCatching { SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap() }
            .onFailure { Media.invalidate(ref) }
            .getOrNull()
            ?.also { BitmapCache.put(ref, it) }
    }
}

@Composable
fun Cover(manga: Manga, modifier: Modifier = Modifier, corner: Dp = 12.dp) {
    // Сначала локальный файл, затем сетевой адрес: если кэш-файл удалён или
    // устарел, обложка всё равно загрузится по coverUrl.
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
        val loaded = withContext(Dispatchers.IO) { loadCover(candidates) }
        if (loaded != null) {
            bitmap = loaded
        } else {
            // Обложка часто не грузится из-за кратковременного сбоя CDN или
            // лимита соединений. Пробуем ещё пару раз автоматически, и только
            // после этого показываем кнопку ручной загрузки.
            if (attempt < COVER_AUTO_RETRIES) {
                delay(COVER_RETRY_DELAY_MS * (attempt + 1))
                attempt += 1
            } else {
                failed = true
            }
        }
    }

    Box(
        modifier.clip(RoundedCornerShape(corner))
            .background(gradientFor(manga.title))
            .border(1.dp, Color.White.copy(alpha = 0.07f), RoundedCornerShape(corner)),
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
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White.copy(alpha = 0.86f),
                )
                when {
                    failed -> {
                        Text(
                            "Обложка не загрузилась",
                            color = Color.White.copy(alpha = 0.8f),
                            style = MaterialTheme.typography.labelSmall,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                        TextButton(onClick = {
                            // Ручная попытка снова даёт полный набор авторетраев.
                            attempt = 0
                            manualRequest += 1
                        }) { Text("Загрузить") }
                    }
                    candidates.isNotEmpty() -> CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        modifier = Modifier.padding(top = 6.dp).size(18.dp),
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
            .clip(RoundedCornerShape(50))
            .background(tint.copy(alpha = 0.14f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(text, color = tint, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
fun MangaCard(
    manga: Manga,
    unread: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    sourceCount: Int = 0,
) {
    Column(
        modifier.shadow(9.dp, RoundedCornerShape(17.dp))
            .clip(RoundedCornerShape(17.dp))
            .background(Surface1)
            .clickable(onClick = onClick)
            .padding(8.dp),
    ) {
        Box {
            Cover(manga, Modifier.fillMaxWidth().aspectRatio(0.68f), 12.dp)
            if (unread > 0) {
                Box(
                    Modifier.align(Alignment.TopEnd).padding(7.dp)
                        .clip(RoundedCornerShape(50)).background(Accent)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    Text(unread.toString(), color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                }
            }
            if (manga.libraryStatus != LibraryStatus.NONE) {
                Box(
                    Modifier.align(Alignment.BottomStart).padding(7.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Ink.copy(alpha = 0.82f))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    Text(
                        manga.libraryStatus.label,
                        color = libraryStatusColor(manga.libraryStatus),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            if (sourceCount > 1) {
                Box(
                    Modifier.align(Alignment.BottomEnd).padding(7.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Ink.copy(alpha = 0.82f))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    Text(
                        "источников: $sourceCount",
                        color = Accent2,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        // Показываем название целиком: обрезанное «Второе прохожде…» не даёт
        // понять, что за тайтл, особенно если он на русском.
        Text(
            displayTitle(manga),
            softWrap = true,
            style = MaterialTheme.typography.titleMedium,
        )
        val subtitle = manga.author ?: manga.format.label.takeUnless { manga.format == dev.akkord.core.MangaFormat.UNKNOWN }
            ?: if (manga.kind == dev.akkord.core.ContentKind.BOOK) "книга" else "манга"
        Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, color = TextDim, style = MaterialTheme.typography.bodyMedium)
    }
}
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
        if (bitmap != null) return@LaunchedEffect
        failed = false
        val loaded = withContext(Dispatchers.IO) {
            runCatching { SkiaImage.makeFromEncoded(Media.resolve(ref)).toComposeImageBitmap() }.getOrNull()
        }
        if (loaded != null) {
            BitmapCache.put(ref, loaded)
            bitmap = loaded
        } else {
            failed = true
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
            shape = RoundedCornerShape(12.dp),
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
        if (bitmap != null) return@LaunchedEffect
        failed = false
        val loaded = withContext(Dispatchers.IO) {
            runCatching { SkiaImage.makeFromEncoded(Media.resolve(ref)).toComposeImageBitmap() }.getOrNull()
        }
        if (loaded != null) {
            BitmapCache.put(ref, loaded)
            bitmap = loaded
        } else {
            failed = true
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
            Surface(color = Surface2, contentColor = TextMain, shape = RoundedCornerShape(14.dp)) {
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
        Text(title, style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(8.dp))
        Text(subtitle, color = TextDim, style = MaterialTheme.typography.bodyLarge)
    }
}

/** Русские формы множественного числа: 1 фрагмент, 2 фрагмента, 5 фрагментов. */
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
