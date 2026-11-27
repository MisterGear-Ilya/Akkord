package dev.akkord.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlin.random.Random

/**
 * Фон Akkord: не иллюстрация и не «сгенерированная картинка», а спокойная
 * генеративная композиция из световых лент, нотного стана и виниловых дуг.
 *
 * Всё строится векторно и детерминированно: одинаковый фон на каждом запуске,
 * никакой сети, никаких тяжёлых изображений. Слева остаётся затемнение под
 * текст и карточки, справа — мягкое свечение и музыкальная геометрия.
 */
@Composable
fun AkkordAuroraBackdrop(
    modifier: Modifier = Modifier,
    visible: Boolean = true,
) {
    if (!visible) return
    val accent = Accent
    val accent2 = Accent2
    val ink = Ink
    val surface = Surface0
    Canvas(modifier) {
        drawAurora(accent, accent2, ink, surface)
    }
}

private fun DrawScope.drawAurora(
    accent: Color,
    accent2: Color,
    ink: Color,
    surface: Color,
) {
    val w = size.width
    val h = size.height

    // Глубокий градиент вместо плоской заливки.
    drawRect(
        Brush.verticalGradient(
            0f to ink,
            0.45f to surface,
            1f to ink,
        ),
    )

    // Два мягких источника света: тёплый справа сверху, холодный слева снизу.
    drawCircle(
        brush = Brush.radialGradient(
            listOf(accent.copy(alpha = 0.16f), Color.Transparent),
            center = Offset(w * 0.82f, -h * 0.02f),
            radius = w * 0.58f,
        ),
        radius = w * 0.58f,
        center = Offset(w * 0.82f, -h * 0.02f),
    )
    drawCircle(
        brush = Brush.radialGradient(
            listOf(accent2.copy(alpha = 0.10f), Color.Transparent),
            center = Offset(w * 0.08f, h * 1.02f),
            radius = w * 0.52f,
        ),
        radius = w * 0.52f,
        center = Offset(w * 0.08f, h * 1.02f),
    )

    // Световые ленты — главный визуальный мотив. Они широкие и почти
    // прозрачные, поэтому не спорят с интерфейсом.
    drawRibbon(y0 = 0.14f, width = 0.16f, amp = 0.08f, color = accent, alpha = 0.075f)
    drawRibbon(y0 = 0.30f, width = 0.09f, amp = 0.05f, color = accent2, alpha = 0.05f)
    drawRibbon(y0 = 0.47f, width = 0.12f, amp = 0.07f, color = accent, alpha = 0.035f)

    // Нотный стан: пять тонких линий, уходящих в перспективу.
    val staffTop = h * 0.60f
    val staffGap = 13.dp.toPx()
    repeat(5) { index ->
        val base = staffTop + index * staffGap
        val path = Path().apply {
            moveTo(-w * 0.02f, base)
            cubicTo(
                w * 0.28f, base - h * 0.012f,
                w * 0.58f, base + h * 0.016f,
                w * 1.02f, base - h * 0.008f,
            )
        }
        drawPath(
            path,
            color = accent2.copy(alpha = if (index == 2) 0.075f else 0.045f),
            style = Stroke(width = 1f, cap = StrokeCap.Round),
        )
    }

    // Виниловые дуги в правом нижнем углу: намёк на музыку, а не на рисунок.
    val vinylCenter = Offset(w * 1.04f, h * 1.06f)
    repeat(5) { index ->
        drawCircle(
            color = accent.copy(alpha = 0.055f - index * 0.007f),
            radius = h * (0.34f + index * 0.075f),
            center = vinylCenter,
            style = Stroke(width = 1f),
        )
    }

    // Пылинки-созвездие. Детерминированы, чтобы фон не «кипел».
    val random = Random(41)
    repeat(86) { index ->
        val x = random.nextFloat() * w
        val y = random.nextFloat() * h
        val radius = 0.55f + random.nextFloat() * 1.35f
        val alpha = 0.05f + random.nextFloat() * 0.15f
        val color = when {
            index % 17 == 0 -> accent
            index % 11 == 0 -> accent2
            else -> Color.White
        }
        drawCircle(
            color = color.copy(alpha = alpha),
            radius = radius,
            center = Offset(x, y),
        )
    }

    // Растворение под контент: слева и по краям фон тише.
    drawRect(
        Brush.horizontalGradient(
            0f to ink.copy(alpha = 0.62f),
            0.34f to ink.copy(alpha = 0.18f),
            0.72f to Color.Transparent,
            1f to Color.Transparent,
        ),
    )
    drawRect(
        Brush.verticalGradient(
            0f to ink.copy(alpha = 0.34f),
            0.20f to Color.Transparent,
            0.80f to Color.Transparent,
            1f to ink.copy(alpha = 0.48f),
        ),
    )
}

private fun DrawScope.drawRibbon(
    y0: Float,
    width: Float,
    amp: Float,
    color: Color,
    alpha: Float,
) {
    val w = size.width
    val h = size.height
    val top = h * y0
    val bottom = top + h * width
    val path = Path().apply {
        moveTo(-w * 0.08f, top)
        cubicTo(
            w * 0.26f, top - h * amp,
            w * 0.58f, top + h * amp,
            w * 1.08f, top - h * amp * 0.35f,
        )
        lineTo(w * 1.08f, bottom - h * amp * 0.35f)
        cubicTo(
            w * 0.58f, bottom + h * amp,
            w * 0.26f, bottom - h * amp,
            -w * 0.08f, bottom,
        )
        close()
    }
    drawPath(
        path,
        brush = Brush.linearGradient(
            listOf(
                Color.Transparent,
                color.copy(alpha = alpha),
                color.copy(alpha = alpha * 0.35f),
                Color.Transparent,
            ),
            start = Offset(0f, top),
            end = Offset(w, bottom),
        ),
    )
}
