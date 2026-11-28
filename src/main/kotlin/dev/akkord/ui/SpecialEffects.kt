package dev.akkord.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Необязательные визуальные эффекты читалки. Не влияют на текст и страницы. */
@Composable
fun SpecialEffectsOverlay(modifier: Modifier = Modifier) {
    val reduced = AkkordReducedMotion
    val accent = Accent
    val accent2 = Accent2
    val y by rememberInfiniteTransition(label = "scanline").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(4200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "scanline-y",
    )
    Canvas(modifier) {
        var lineY = 0f
        val gap = 6.dp.toPx()
        while (lineY <= size.height) {
            drawLine(
                Color.White.copy(alpha = 0.022f),
                Offset(0f, lineY),
                Offset(size.width, lineY),
                1f,
            )
            lineY += gap
        }
        val scan = if (reduced) size.height * 0.45f else size.height * y
        drawLine(
            accent.copy(alpha = 0.18f),
            Offset(0f, scan),
            Offset(size.width, scan),
            strokeWidth = 1.4f,
        )
        drawLine(
            accent2.copy(alpha = 0.08f),
            Offset(0f, scan + 5.dp.toPx()),
            Offset(size.width, scan + 5.dp.toPx()),
            strokeWidth = 4f,
        )
        // Угловые акценты.
        val len = 24.dp.toPx()
        val inset = 12.dp.toPx()
        val tint = accent.copy(alpha = 0.24f)
        drawLine(tint, Offset(inset, inset), Offset(inset + len, inset), 1.5f)
        drawLine(tint, Offset(inset, inset), Offset(inset, inset + len), 1.5f)
        drawLine(tint, Offset(size.width - inset, inset), Offset(size.width - inset - len, inset), 1.5f)
        drawLine(tint, Offset(size.width - inset, inset), Offset(size.width - inset, inset + len), 1.5f)
    }
}

/** Видимая телеметрия загрузки страниц. */
@Composable
fun ImagePipelineHud(
    entries: List<ImageLoadEntry>,
    modifier: Modifier = Modifier,
) {
    val stats = ImagePipelineMonitor.stats(entries)
    val slow = stats.maxMs > 800
    Surface(
        modifier = modifier.widthIn(max = 276.dp),
        color = Surface1.copy(alpha = 0.92f),
        shape = RoundedCornerShape(10.dp),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (slow) Amber.copy(alpha = 0.55f) else Border,
        ),
        shadowElevation = 8.dp,
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("PIPELINE", color = Accent, fontSize = 9.sp, letterSpacing = 1.1.sp)
                Spacer(Modifier.weight(1f))
                Text(
                    if (stats.loading > 0) "загрузка ${stats.loading}" else "готово ${stats.ready}",
                    color = if (stats.loading > 0) Accent2 else TextDim,
                    fontSize = 9.sp,
                )
            }
            Text(
                "среднее ${stats.averageMs} мс · макс ${stats.maxMs} мс",
                color = if (slow) Amber else TextMain,
                style = MaterialTheme.typography.labelSmall,
            )
            Text(
                "кэш ${stats.cacheHits} · ${"%.1f".format(stats.memoryMb)} МБ · ошибок ${stats.failed}",
                color = TextDim,
                style = MaterialTheme.typography.labelSmall,
            )
            if (slow) {
                Text("Медленно: декодирование дольше 800 мс", color = Amber, fontSize = 9.sp)
            }
            entries.take(3).forEach { entry ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    androidx.compose.foundation.layout.Box(
                        Modifier.size(5.dp).background(
                            when (entry.state) {
                                ImageLoadState.READY -> Success
                                ImageLoadState.LOADING -> Accent2
                                ImageLoadState.FAILED -> Danger
                            },
                            CircleShape,
                        ),
                    )
                    Text(
                        entry.ref.substringAfterLast('/').take(18).ifBlank { "page" },
                        color = TextDim,
                        fontSize = 9.sp,
                        maxLines = 1,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        if (entry.state == ImageLoadState.LOADING) "..."
                        else "${entry.millis} мс",
                        color = if (entry.millis > 800) Amber else TextDim,
                        fontSize = 9.sp,
                    )
                }
            }
            if (entries.isEmpty()) {
                Text("Открой страницу — здесь появятся тайминги", color = TextDim, fontSize = 9.sp)
            }
        }
    }
}
