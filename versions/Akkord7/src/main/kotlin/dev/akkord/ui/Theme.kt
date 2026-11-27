@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package dev.akkord.ui

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val Ink = Color(0xFF090B13)
val Surface0 = Color(0xFF101522)
val Surface1 = Color(0xFF151C2B)
val Surface2 = Color(0xFF1D283B)
val Surface3 = Color(0xFF29354B)
val Border = Color(0xFF303B51)
val Accent = Color(0xFFB9A2FF)
val AccentDim = Color(0xFF8171C5)
val Accent2 = Color(0xFF70E7D3)
val Amber = Color(0xFFFFC76A)
val Success = Color(0xFF77E2A8)
val Danger = Color(0xFFFF8D9A)
val TextMain = Color(0xFFF1F4FC)
val TextDim = Color(0xFF9BAAC2)

/** Segoe UI аккуратно рендерит кириллицу и не выглядит «сырым» системным шрифтом. */
val UiFont: FontFamily = FontFamily("Segoe UI")

/** Для длинного текста книг: засечный шрифт читается спокойнее на больших экранах. */
val ReadingFont: FontFamily = FontFamily("Georgia")

private val scheme = darkColorScheme(
    primary = Accent,
    onPrimary = Color(0xFF17112B),
    primaryContainer = Color(0xFF413565),
    onPrimaryContainer = TextMain,
    secondary = Accent2,
    onSecondary = Color(0xFF08221F),
    secondaryContainer = Color(0xFF1C4A48),
    onSecondaryContainer = TextMain,
    tertiary = Amber,
    onTertiary = Color(0xFF2B1B00),
    background = Ink,
    onBackground = TextMain,
    surface = Surface1,
    onSurface = TextMain,
    surfaceVariant = Surface2,
    onSurfaceVariant = TextDim,
    outline = Border,
    outlineVariant = Color(0xFF26354B),
    error = Danger,
    onError = Color(0xFF2B0A10),
)

private fun ui(
    size: Int,
    lineHeight: Int = (size * 1.45f).toInt(),
    weight: FontWeight = FontWeight.Normal,
    spacing: Double = 0.0,
) = TextStyle(
    fontFamily = UiFont,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = spacing.sp,
)

private val typography = Typography(
    displayLarge = ui(34, 42, FontWeight.Bold, -0.4),
    displayMedium = ui(30, 38, FontWeight.Bold, -0.2),
    displaySmall = ui(26, 34, FontWeight.Bold),
    headlineLarge = ui(24, 32, FontWeight.Bold),
    headlineMedium = ui(21, 29, FontWeight.SemiBold),
    headlineSmall = ui(19, 27, FontWeight.SemiBold),
    titleLarge = ui(18, 25, FontWeight.Bold, 0.1),
    titleMedium = ui(15, 22, FontWeight.SemiBold),
    titleSmall = ui(13, 19, FontWeight.Medium),
    bodyLarge = ui(16, 25),
    bodyMedium = ui(14, 21),
    bodySmall = ui(12, 18),
    labelLarge = ui(13, 18, FontWeight.SemiBold, 0.1),
    labelMedium = ui(12, 17, FontWeight.Medium, 0.2),
    labelSmall = ui(11, 16, FontWeight.Medium, 0.25),
)

@Composable
fun AkkordTheme(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalContentColor provides TextMain) {
        MaterialTheme(colorScheme = scheme, typography = typography, content = content)
    }
}
