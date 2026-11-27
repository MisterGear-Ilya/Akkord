package dev.akkord.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.max
import kotlin.math.min

/**
 * Мини-портрет «героя книги» для помощника чтения.
 *
 * Силуэт строится детерминированно по имени персонажа: палитра, волосы и
 * одежда меняются от книги к книге. Это не сетевая генерация и не стандартная
 * иконка пользователя — один и тот же герой всегда выглядит одинаково.
 */
@Composable
fun HeroPortrait(
    name: String,
    modifier: Modifier = Modifier.size(32.dp),
    accent: Color = Accent,
    ring: Boolean = true,
    showBadge: Boolean = false,
) {
    val seed = name.ifBlank { "Герой" }
    val hue = remember(seed) { ((seed.hashCode() ushr 8) and 0xFF) / 255f * 360f }
    val base = remember(hue) { Color.hsv(hue, 0.30f, 0.38f) }
    val deep = remember(hue) { Color.hsv((hue + 32f) % 360f, 0.28f, 0.20f) }
    val rim = remember(hue) { Color.hsv(hue, 0.28f, 0.72f) }
    val hair = remember(hue) { Color.hsv(hue, 0.34f, 0.20f) }
    val cloak = remember(hue) { Color.hsv((hue + 12f) % 360f, 0.28f, 0.28f) }
    val skin = Color(0xFFD2B49A)

    Box(
        modifier.clip(CircleShape)
            .let { if (ring) it.border(1.dp, rim.copy(alpha = 0.55f), CircleShape) else it },
    ) {
        Canvas(Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            val unit = min(w, h)

            drawCircle(
                brush = Brush.linearGradient(
                    listOf(base, deep),
                    start = Offset(0f, 0f),
                    end = Offset(w, h),
                ),
                radius = unit / 2f,
            )
            drawCircle(
                color = rim.copy(alpha = 0.16f),
                radius = unit * 0.45f,
                center = Offset(w * 0.5f, h * 0.46f),
                style = Stroke(width = max(1f, unit * 0.012f)),
            )

            // Плечи / плащ.
            val shoulders = Path().apply {
                moveTo(w * 0.12f, h * 1.02f)
                cubicTo(
                    w * 0.15f, h * 0.69f,
                    w * 0.34f, h * 0.57f,
                    w * 0.50f, h * 0.57f,
                )
                cubicTo(
                    w * 0.66f, h * 0.57f,
                    w * 0.85f, h * 0.69f,
                    w * 0.88f, h * 1.02f,
                )
                close()
            }
            drawPath(shoulders, cloak)
            drawPath(shoulders, rim.copy(alpha = 0.16f), style = Stroke(width = max(0.8f, unit * 0.012f)))

            // Воротник и тонкая акцентная линия.
            val collar = Path().apply {
                moveTo(w * 0.50f, h * 0.62f)
                lineTo(w * 0.40f, h * 0.80f)
                lineTo(w * 0.50f, h * 0.88f)
                lineTo(w * 0.60f, h * 0.80f)
                close()
            }
            drawPath(collar, accent.copy(alpha = 0.38f))
            drawLine(
                accent.copy(alpha = 0.45f),
                Offset(w * 0.50f, h * 0.66f),
                Offset(w * 0.50f, h * 0.91f),
                strokeWidth = max(0.8f, unit * 0.014f),
            )

            // Шея и голова: овал, а не «кружок пользователя».
            drawRoundRect(
                color = skin.copy(alpha = 0.82f),
                topLeft = Offset(w * 0.45f, h * 0.49f),
                size = Size(w * 0.10f, h * 0.16f),
                cornerRadius = CornerRadius(unit * 0.05f),
            )
            drawOval(
                color = skin,
                topLeft = Offset(w * 0.35f, h * 0.20f),
                size = Size(w * 0.30f, h * 0.34f),
            )

            // Волосы: асимметричная чёлка и тёмная масса.
            val hairPath = Path().apply {
                moveTo(w * 0.30f, h * 0.40f)
                cubicTo(
                    w * 0.28f, h * 0.12f,
                    w * 0.65f, h * 0.08f,
                    w * 0.71f, h * 0.38f,
                )
                cubicTo(
                    w * 0.63f, h * 0.28f,
                    w * 0.47f, h * 0.27f,
                    w * 0.30f, h * 0.40f,
                )
                close()
            }
            drawPath(hairPath, hair)
            drawArc(
                color = rim.copy(alpha = 0.42f),
                startAngle = 205f,
                sweepAngle = 88f,
                useCenter = false,
                topLeft = Offset(w * 0.36f, h * 0.24f),
                size = Size(w * 0.26f, h * 0.18f),
                style = Stroke(width = max(0.8f, unit * 0.012f)),
            )

            // Глаза и линия рта — минимальные, чтобы лицо не выглядело пустым.
            val eyeY = h * 0.38f
            val eyeColor = Color(0xFF2A2620).copy(alpha = 0.72f)
            drawLine(eyeColor, Offset(w * 0.42f, eyeY), Offset(w * 0.46f, eyeY), max(0.8f, unit * 0.014f))
            drawLine(eyeColor, Offset(w * 0.54f, eyeY), Offset(w * 0.58f, eyeY), max(0.8f, unit * 0.014f))
            drawLine(
                Color(0xFF6A4A3A).copy(alpha = 0.55f),
                Offset(w * 0.47f, h * 0.47f),
                Offset(w * 0.53f, h * 0.47f),
                max(0.6f, unit * 0.01f),
            )
        }
        if (showBadge) {
            Box(
                Modifier.align(Alignment.BottomEnd)
                    .padding(3.dp)
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(rim)
                    .border(1.dp, Ink, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    initialsOf(name).take(1),
                    color = Ink,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}
