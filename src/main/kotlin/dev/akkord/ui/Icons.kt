package dev.akkord.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/**
 * Собственный набор линейных иконок Akkord.
 *
 * Мы не используем юникод-глифы (⌂, ▤, ⚙): на разных ОС они выглядят
 * по-разному, прыгают по базовой линии и выдают «сборку из подручного».
 * Здесь все иконки нарисованы на одной сетке 24×24 с одинаковой толщиной
 * штриха — это и есть визуальная подпись приложения.
 */
enum class Glyph {
    HOME,
    LIBRARY,
    SEARCH,
    COMPASS,
    HISTORY,
    BOOKMARK,
    SPARK,
    SETTINGS,
    USER,
    MUSIC,
    PLAY,
    PAUSE,
    STOP,
    ARROW_LEFT,
    ARROW_RIGHT,
    SIDEBAR,
    FULLSCREEN,
    CHEVRON_RIGHT,
    CHEVRON_LEFT,
    CHEVRON_DOWN,
    GRID,
    LIST,
    DOWNLOAD,
    CLOSE,
    CHECK,
    BOOK,
    MONITOR,
    SMARTPHONE,
    WIFI,
    WIFI_OFF,
    STAR,
    PLUS,
    FILTER,
    MOON,
    MORE,
    EXTERNAL,
    REFRESH,
}

@Composable
fun AkkordIcon(
    glyph: Glyph,
    modifier: Modifier = Modifier.size(20.dp),
    tint: Color = TextMain,
) {
    Canvas(modifier) {
        val unit = size.minDimension / 24f
        val ox = (size.width - 24f * unit) / 2f
        val oy = (size.height - 24f * unit) / 2f
        val stroke = Stroke(
            width = (1.7f * unit).coerceAtLeast(1.2f),
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        )

        fun point(x: Float, y: Float) = Offset(ox + x * unit, oy + y * unit)

        fun line(x1: Float, y1: Float, x2: Float, y2: Float) {
            drawLine(tint, point(x1, y1), point(x2, y2), stroke.width, StrokeCap.Round)
        }

        fun polyline(vararg coordinates: Float, close: Boolean = false) {
            if (coordinates.size < 4) return
            val path = Path().apply {
                moveTo(ox + coordinates[0] * unit, oy + coordinates[1] * unit)
                var index = 2
                while (index + 1 < coordinates.size) {
                    lineTo(ox + coordinates[index] * unit, oy + coordinates[index + 1] * unit)
                    index += 2
                }
                if (close) close()
            }
            drawPath(path, tint, style = stroke)
        }

        fun circle(cx: Float, cy: Float, r: Float, filled: Boolean = false, arcSweep: Float = 360f) {
            if (arcSweep >= 360f) {
                drawCircle(
                    color = tint,
                    radius = r * unit,
                    center = point(cx, cy),
                    style = if (filled) Fill else stroke,
                )
            } else {
                drawArc(
                    color = tint,
                    startAngle = -90f,
                    sweepAngle = arcSweep,
                    useCenter = false,
                    topLeft = point(cx - r, cy - r),
                    size = Size(2 * r * unit, 2 * r * unit),
                    style = stroke,
                )
            }
        }

        fun roundedRect(x: Float, y: Float, w: Float, h: Float, radius: Float, filled: Boolean = false) {
            drawRoundRect(
                color = tint,
                topLeft = point(x, y),
                size = Size(w * unit, h * unit),
                cornerRadius = CornerRadius(radius * unit),
                style = if (filled) Fill else stroke,
            )
        }

        when (glyph) {
            Glyph.HOME -> {
                polyline(3f, 10.5f, 12f, 3f, 21f, 10.5f)
                polyline(5.5f, 9f, 5.5f, 21f, 18.5f, 21f, 18.5f, 9f)
                polyline(9.5f, 21f, 9.5f, 14f, 14.5f, 14f, 14.5f, 21f)
            }

            Glyph.LIBRARY -> {
                roundedRect(4f, 6f, 4.2f, 15f, 1.2f)
                roundedRect(10f, 3.5f, 4.2f, 17.5f, 1.2f)
                polyline(16.8f, 5.2f, 20.4f, 6.2f, 18.2f, 20.3f, 14.8f, 19.4f, close = true)
                line(4f, 21f, 20.4f, 21f)
            }

            Glyph.SEARCH -> {
                circle(10.5f, 10.5f, 6.7f)
                line(15.4f, 15.4f, 21f, 21f)
            }

            Glyph.COMPASS -> {
                circle(12f, 12f, 9f)
                polyline(15.8f, 8.2f, 13.2f, 13.2f, 8.2f, 15.8f, 10.8f, 10.8f, close = true)
                circle(12f, 12f, 1.1f, filled = true)
            }

            Glyph.HISTORY -> {
                circle(12f, 12f, 8.7f, arcSweep = 300f)
                polyline(12f, 7f, 12f, 12.4f, 16f, 14.4f)
            }

            Glyph.BOOKMARK -> {
                polyline(6.5f, 3.2f, 17.5f, 3.2f, 17.5f, 21f, 12f, 16.6f, 6.5f, 21f, close = true)
            }

            Glyph.SPARK -> {
                polyline(
                    12f, 2.6f, 14.1f, 9.4f, 21.4f, 12f, 14.1f, 14.6f,
                    12f, 21.4f, 9.9f, 14.6f, 2.6f, 12f, 9.9f, 9.4f, close = true,
                )
            }

            Glyph.SETTINGS -> {
                line(3.5f, 7f, 20.5f, 7f)
                line(3.5f, 12f, 20.5f, 12f)
                line(3.5f, 17f, 20.5f, 17f)
                circle(8.5f, 7f, 2.1f, filled = true)
                circle(15.5f, 12f, 2.1f, filled = true)
                circle(7.5f, 17f, 2.1f, filled = true)
            }

            Glyph.USER -> {
                circle(12f, 8f, 4f)
                polyline(4.5f, 21f, 5.8f, 15.6f, 9f, 13.8f, 12f, 13.4f, 15f, 13.8f, 18.2f, 15.6f, 19.5f, 21f)
            }

            Glyph.MUSIC -> {
                line(9.2f, 4.2f, 9.2f, 16.4f)
                line(18.4f, 6.4f, 18.4f, 18.6f)
                line(9.2f, 5.2f, 18.4f, 7.4f)
                line(9.2f, 8.6f, 18.4f, 10.8f)
                circle(6.4f, 18.4f, 2.9f, filled = true)
                circle(15.6f, 20.6f, 2.9f, filled = true)
            }

            Glyph.PLAY -> {
                val path = Path().apply {
                    moveTo(ox + 8.4f * unit, oy + 4.6f * unit)
                    lineTo(ox + 20f * unit, oy + 12f * unit)
                    lineTo(ox + 8.4f * unit, oy + 19.4f * unit)
                    close()
                }
                drawPath(path, tint, style = Fill)
            }

            Glyph.PAUSE -> {
                roundedRect(6.5f, 4.5f, 4f, 15f, 1.2f, filled = true)
                roundedRect(13.5f, 4.5f, 4f, 15f, 1.2f, filled = true)
            }

            Glyph.STOP -> roundedRect(6f, 6f, 12f, 12f, 2.4f, filled = true)

            Glyph.ARROW_LEFT -> {
                line(20f, 12f, 4.5f, 12f)
                polyline(10f, 6.5f, 4.2f, 12f, 10f, 17.5f)
            }

            Glyph.ARROW_RIGHT -> {
                line(4f, 12f, 19.5f, 12f)
                polyline(14f, 6.5f, 19.8f, 12f, 14f, 17.5f)
            }

            Glyph.SIDEBAR -> {
                roundedRect(3f, 4f, 18f, 16f, 2f)
                line(9f, 4f, 9f, 20f)
            }

            Glyph.FULLSCREEN -> {
                polyline(4f, 9f, 4f, 4f, 9f, 4f)
                polyline(15f, 4f, 20f, 4f, 20f, 9f)
                polyline(20f, 15f, 20f, 20f, 15f, 20f)
                polyline(9f, 20f, 4f, 20f, 4f, 15f)
            }

            Glyph.CHEVRON_RIGHT -> polyline(9f, 5f, 16f, 12f, 9f, 19f)
            Glyph.CHEVRON_LEFT -> polyline(15f, 5f, 8f, 12f, 15f, 19f)
            Glyph.CHEVRON_DOWN -> polyline(5f, 9f, 12f, 16f, 19f, 9f)

            Glyph.GRID -> {
                roundedRect(3.5f, 3.5f, 7f, 7f, 1.6f)
                roundedRect(13.5f, 3.5f, 7f, 7f, 1.6f)
                roundedRect(3.5f, 13.5f, 7f, 7f, 1.6f)
                roundedRect(13.5f, 13.5f, 7f, 7f, 1.6f)
            }

            Glyph.LIST -> {
                listOf(5f, 12f, 19f).forEach { y ->
                    circle(4.2f, y, 0.9f, filled = true)
                    line(8f, y, 21f, y)
                }
            }

            Glyph.DOWNLOAD -> {
                line(12f, 3f, 12f, 15f)
                polyline(7f, 10.5f, 12f, 15.6f, 17f, 10.5f)
                polyline(4f, 17.5f, 4f, 21f, 20f, 21f, 20f, 17.5f)
            }

            Glyph.CLOSE -> {
                line(5.5f, 5.5f, 18.5f, 18.5f)
                line(18.5f, 5.5f, 5.5f, 18.5f)
            }

            Glyph.CHECK -> polyline(4.5f, 12.5f, 9.5f, 17.5f, 20f, 6.5f)

            Glyph.BOOK -> {
                polyline(
                    12f, 6.2f, 8.8f, 4.2f, 4f, 4.2f, 4f, 19f,
                    8.8f, 19f, 12f, 20.6f, 15.2f, 19f, 20f, 19f, 20f, 4.2f,
                    15.2f, 4.2f, 12f, 6.2f, close = false,
                )
                line(12f, 6.2f, 12f, 20.4f)
            }

            Glyph.MONITOR -> {
                roundedRect(3f, 4f, 18f, 12.5f, 1.8f)
                line(9f, 21f, 15f, 21f)
                line(12f, 16.5f, 12f, 21f)
            }

            Glyph.SMARTPHONE -> {
                roundedRect(7f, 2.5f, 10f, 19f, 2.2f)
                line(10.5f, 5f, 13.5f, 5f)
                circle(12f, 18.6f, 0.9f, filled = true)
            }

            Glyph.WIFI -> {
                drawArc(
                    tint, -135f, 90f, false,
                    topLeft = point(2.5f, 5f), size = Size(19f * unit, 19f * unit), style = stroke,
                )
                drawArc(
                    tint, -135f, 90f, false,
                    topLeft = point(6f, 9f), size = Size(12f * unit, 12f * unit), style = stroke,
                )
                circle(12f, 18f, 1.2f, filled = true)
            }

            Glyph.WIFI_OFF -> {
                circle(12f, 18f, 1.2f, filled = true)
                line(9.5f, 9.5f, 14.5f, 14.5f)
                line(4f, 4f, 20f, 20f)
            }

            Glyph.STAR -> polyline(
                12f, 2.8f, 14.8f, 8.8f, 21.2f, 9.7f, 16.5f, 14.3f,
                17.7f, 20.8f, 12f, 17.6f, 6.3f, 20.8f, 7.5f, 14.3f, 2.8f, 9.7f, 9.2f, 8.8f,
                close = true,
            )

            Glyph.PLUS -> {
                line(12f, 4.5f, 12f, 19.5f)
                line(4.5f, 12f, 19.5f, 12f)
            }

            Glyph.FILTER -> {
                polyline(3.5f, 5f, 20.5f, 5f, 14f, 12.2f, 14f, 20f, 10f, 17.5f, 10f, 12.2f, close = true)
            }

            Glyph.MOON -> {
                val path = Path().apply {
                    moveTo(ox + 19.4f * unit, oy + 15.2f * unit)
                    cubicTo(
                        ox + 10.6f * unit, oy + 17.4f * unit,
                        ox + 5.4f * unit, oy + 11.6f * unit,
                        ox + 8.2f * unit, oy + 4.6f * unit,
                    )
                    cubicTo(
                        ox + 4.6f * unit, oy + 13.8f * unit,
                        ox + 11.2f * unit, oy + 21.4f * unit,
                        ox + 19.4f * unit, oy + 15.2f * unit,
                    )
                    close()
                }
                drawPath(path, tint, style = stroke)
            }

            Glyph.MORE -> {
                circle(5f, 12f, 1.4f, filled = true)
                circle(12f, 12f, 1.4f, filled = true)
                circle(19f, 12f, 1.4f, filled = true)
            }

            Glyph.EXTERNAL -> {
                polyline(13f, 4f, 20f, 4f, 20f, 11f)
                line(20f, 4f, 10.5f, 13.5f)
                polyline(18f, 14f, 18f, 20f, 4f, 20f, 4f, 6f, 10f, 6f)
            }

            Glyph.REFRESH -> {
                circle(12f, 12f, 8.5f, arcSweep = 290f)
                polyline(17.5f, 3.4f, 20.6f, 7.6f, 15.6f, 8.6f)
            }
        }
    }
}
