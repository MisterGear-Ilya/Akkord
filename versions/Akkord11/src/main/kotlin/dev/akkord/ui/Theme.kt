@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package dev.akkord.ui

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import dev.akkord.data.Settings

private data class AkkordPalette(
    val ink: Color,
    val surface0: Color,
    val surface1: Color,
    val surface2: Color,
    val surface3: Color,
    val border: Color,
    val accent: Color,
    val accentDim: Color,
    val accent2: Color,
    val amber: Color,
    val success: Color,
    val danger: Color,
    val textMain: Color,
    val textDim: Color,
)

private val DefaultPalette = AkkordPalette(
    ink = Color(0xFF090B13),
    surface0 = Color(0xFF101522),
    surface1 = Color(0xFF151C2B),
    surface2 = Color(0xFF1D283B),
    surface3 = Color(0xFF29354B),
    border = Color(0xFF303B51),
    accent = Color(0xFFB9A2FF),
    accentDim = Color(0xFF8171C5),
    accent2 = Color(0xFF70E7D3),
    amber = Color(0xFFFFC76A),
    success = Color(0xFF77E2A8),
    danger = Color(0xFFFF8D9A),
    textMain = Color(0xFFF1F4FC),
    textDim = Color(0xFF9BAAC2),
)

private val LocalAkkordPalette = staticCompositionLocalOf { DefaultPalette }
private val LocalReduceMotion = staticCompositionLocalOf { false }

val Ink: Color @Composable get() = LocalAkkordPalette.current.ink
val Surface0: Color @Composable get() = LocalAkkordPalette.current.surface0
val Surface1: Color @Composable get() = LocalAkkordPalette.current.surface1
val Surface2: Color @Composable get() = LocalAkkordPalette.current.surface2
val Surface3: Color @Composable get() = LocalAkkordPalette.current.surface3
val Border: Color @Composable get() = LocalAkkordPalette.current.border
val Accent: Color @Composable get() = LocalAkkordPalette.current.accent
val AccentDim: Color @Composable get() = LocalAkkordPalette.current.accentDim
val Accent2: Color @Composable get() = LocalAkkordPalette.current.accent2
val Amber: Color @Composable get() = LocalAkkordPalette.current.amber
val Success: Color @Composable get() = LocalAkkordPalette.current.success
val Danger: Color @Composable get() = LocalAkkordPalette.current.danger
val TextMain: Color @Composable get() = LocalAkkordPalette.current.textMain
val TextDim: Color @Composable get() = LocalAkkordPalette.current.textDim
val AkkordReducedMotion: Boolean @Composable get() = LocalReduceMotion.current

/** Segoe UI аккуратно рендерит кириллицу и не выглядит «сырым» системным шрифтом. */
val UiFont: FontFamily = FontFamily("Segoe UI")

/** Для длинного текста книг: засечный шрифт читается спокойнее на больших экранах. */
val ReadingFont: FontFamily = FontFamily("Georgia")

private fun paletteFor(settings: Settings): AkkordPalette {
    val base = when (settings.appearancePreset.uppercase()) {
        "AMOLED" -> DefaultPalette.copy(
            ink = Color(0xFF000000),
            surface0 = Color(0xFF050609),
            surface1 = Color(0xFF0B0E14),
            surface2 = Color(0xFF121722),
            surface3 = Color(0xFF1B2330),
            border = Color(0xFF242C3A),
        )
        "GRAPHITE" -> DefaultPalette.copy(
            ink = Color(0xFF0D1015),
            surface0 = Color(0xFF12171E),
            surface1 = Color(0xFF181F28),
            surface2 = Color(0xFF222C38),
            surface3 = Color(0xFF303D4C),
            border = Color(0xFF354252),
        )
        else -> DefaultPalette
    }
    return when (settings.accentPreset.uppercase()) {
        "MINT" -> base.copy(
            accent = Color(0xFF78E5C5),
            accentDim = Color(0xFF4BAA91),
            accent2 = Color(0xFFB9A2FF),
        )
        "ROSE" -> base.copy(
            accent = Color(0xFFFF9DB8),
            accentDim = Color(0xFFB96D86),
            accent2 = Color(0xFFFFC7D6),
        )
        "SKY" -> base.copy(
            accent = Color(0xFF8BBEFF),
            accentDim = Color(0xFF5B86C0),
            accent2 = Color(0xFF83E0E8),
        )
        else -> base
    }
}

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
fun AkkordTheme(settings: Settings = Settings(), content: @Composable () -> Unit) {
    val palette = paletteFor(settings)
    val scheme = darkColorScheme(
        primary = palette.accent,
        onPrimary = Color(0xFF17112B),
        primaryContainer = palette.accentDim.copy(alpha = 0.34f),
        onPrimaryContainer = palette.textMain,
        secondary = palette.accent2,
        onSecondary = Color(0xFF08221F),
        secondaryContainer = palette.accent2.copy(alpha = 0.22f),
        onSecondaryContainer = palette.textMain,
        tertiary = palette.amber,
        onTertiary = Color(0xFF2B1B00),
        background = palette.ink,
        onBackground = palette.textMain,
        surface = palette.surface1,
        onSurface = palette.textMain,
        surfaceVariant = palette.surface2,
        onSurfaceVariant = palette.textDim,
        outline = palette.border,
        outlineVariant = palette.border.copy(alpha = 0.72f),
        error = palette.danger,
        onError = Color(0xFF2B0A10),
    )
    CompositionLocalProvider(
        LocalAkkordPalette provides palette,
        LocalReduceMotion provides settings.reduceMotion,
        LocalContentColor provides palette.textMain,
    ) {
        MaterialTheme(colorScheme = scheme, typography = typography, content = content)
    }
}
