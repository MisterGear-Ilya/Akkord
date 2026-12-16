@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package dev.akkord.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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

/**
 * Midnight — основной визуальный язык Akkord: графитово-синяя основа,
 * приглушённая лаванда и мягкий шалфейный акцент. Контраст рассчитан
 * под длительную работу с текстом и таблицами глав.
 */
private val DefaultPalette = AkkordPalette(
    ink = Color(0xFF0B0F16),
    surface0 = Color(0xFF10151F),
    surface1 = Color(0xFF151C28),
    surface2 = Color(0xFF1C2534),
    surface3 = Color(0xFF263145),
    border = Color(0xFF2B374B),
    accent = Color(0xFFA99BD6),
    accentDim = Color(0xFF6F6599),
    accent2 = Color(0xFF86B3A3),
    amber = Color(0xFFD8B57A),
    success = Color(0xFF79B89B),
    danger = Color(0xFFD97882),
    textMain = Color(0xFFE8ECF4),
    textDim = Color(0xFF8D98AD),
)

private val AtelierPalette = AkkordPalette(
    ink = Color(0xFF10100E),
    surface0 = Color(0xFF161614),
    surface1 = Color(0xFF1C1C19),
    surface2 = Color(0xFF242420),
    surface3 = Color(0xFF2E2E29),
    border = Color(0xFF2E2D28),
    accent = Color(0xFFD59B58),
    accentDim = Color(0xFF8A6234),
    accent2 = Color(0xFF7CA694),
    amber = Color(0xFFDDB26B),
    success = Color(0xFF75B08B),
    danger = Color(0xFFD47878),
    textMain = Color(0xFFEEECE6),
    textDim = Color(0xFF96938A),
)

private val SakuraPalette = AkkordPalette(
    ink = Color(0xFF0A0912),
    surface0 = Color(0xFF12101C),
    surface1 = Color(0xFF181426),
    surface2 = Color(0xFF221B33),
    surface3 = Color(0xFF2E2442),
    border = Color(0xFF3B3053),
    accent = Color(0xFFFF8FBE),
    accentDim = Color(0xFFA85378),
    accent2 = Color(0xFF72D6D0),
    amber = Color(0xFFF4C86C),
    success = Color(0xFF7BD6A3),
    danger = Color(0xFFF07178),
    textMain = Color(0xFFF8EEF7),
    textDim = Color(0xFFA99BB5),
)

private val ShonenPalette = AkkordPalette(
    ink = Color(0xFF0B0A0C),
    surface0 = Color(0xFF141014),
    surface1 = Color(0xFF1B151A),
    surface2 = Color(0xFF261C24),
    surface3 = Color(0xFF352431),
    border = Color(0xFF493240),
    accent = Color(0xFFFF6B4A),
    accentDim = Color(0xFFA63E2A),
    accent2 = Color(0xFFFFD166),
    amber = Color(0xFFFFB703),
    success = Color(0xFF7BD6A3),
    danger = Color(0xFFFF4D5E),
    textMain = Color(0xFFFFF3EC),
    textDim = Color(0xFFB09A9A),
)

private val SeinenPalette = AkkordPalette(
    ink = Color(0xFF070B0D),
    surface0 = Color(0xFF0F1418),
    surface1 = Color(0xFF141B20),
    surface2 = Color(0xFF1C262D),
    surface3 = Color(0xFF26343D),
    border = Color(0xFF34464F),
    accent = Color(0xFFE05252),
    accentDim = Color(0xFF8F3333),
    accent2 = Color(0xFF6FB7B0),
    amber = Color(0xFFD9A75A),
    success = Color(0xFF7ABF9A),
    danger = Color(0xFFE05252),
    textMain = Color(0xFFE7EEF2),
    textDim = Color(0xFF92A3AC),
)

private val LocalAkkordPalette = staticCompositionLocalOf { DefaultPalette }
private val LocalReduceMotion = staticCompositionLocalOf { false }
private val LocalAnimeStyle = staticCompositionLocalOf { false }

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
val AkkordAnime: Boolean @Composable get() = LocalAnimeStyle.current

val Hairline: Color @Composable get() = Border.copy(alpha = 0.85f)

val PanelShape = RoundedCornerShape(8.dp)

val AkkordEyebrow: TextStyle @Composable
    get() = MaterialTheme.typography.labelSmall.copy(
        fontFamily = UiFont,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.4.sp,
    )

private fun paletteFor(settings: Settings): AkkordPalette {
    val base = when (settings.appearancePreset.uppercase()) {
        "AMOLED" -> DefaultPalette.copy(
            ink = Color(0xFF000000),
            surface0 = Color(0xFF08090C),
            surface1 = Color(0xFF101216),
            surface2 = Color(0xFF171A20),
            surface3 = Color(0xFF21252E),
            border = Color(0xFF222630),
        )
        "GRAPHITE" -> DefaultPalette.copy(
            ink = Color(0xFF111316),
            surface0 = Color(0xFF16191D),
            surface1 = Color(0xFF1C2026),
            surface2 = Color(0xFF242930),
            surface3 = Color(0xFF2E343D),
            border = Color(0xFF2E343E),
        )
        "ATELIER" -> AtelierPalette
        "SAKURA" -> SakuraPalette
        "SHONEN" -> ShonenPalette
        "SEINEN" -> SeinenPalette
        else -> DefaultPalette
    }
    return when (settings.accentPreset.uppercase()) {
        "SAKURA" -> base.copy(
            accent = Color(0xFFFF8FBE),
            accentDim = Color(0xFFA85378),
            accent2 = Color(0xFF72D6D0),
        )
        "CYAN" -> base.copy(
            accent = Color(0xFF67DDE8),
            accentDim = Color(0xFF3B8E96),
            accent2 = Color(0xFFFF8FBE),
        )
        "MINT" -> base.copy(
            accent = Color(0xFF63B89B),
            accentDim = Color(0xFF3E7A66),
            accent2 = Color(0xFF78A9C9),
        )
        "ROSE" -> base.copy(
            accent = Color(0xFFD17D8E),
            accentDim = Color(0xFF8A4F5B),
            accent2 = Color(0xFFD9A773),
        )
        "SKY" -> base.copy(
            accent = Color(0xFF6BA4D9),
            accentDim = Color(0xFF456D94),
            accent2 = Color(0xFF67B3A8),
        )
        "BRASS" -> base.copy(
            accent = Color(0xFFD99652),
            accentDim = Color(0xFF8C5F32),
            accent2 = Color(0xFF63ADA0),
        )
        "LAVENDER" -> base.copy(
            accent = Color(0xFF9688CC),
            accentDim = Color(0xFF62578A),
            accent2 = Color(0xFF63ADA0),
        )
        else -> base
    }
}

private fun ui(
    size: Int,
    lineHeight: Int = (size * 1.4f).toInt(),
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
    displayLarge = ui(30, 36, FontWeight.SemiBold, -0.3),
    displayMedium = ui(26, 32, FontWeight.SemiBold, -0.2),
    displaySmall = ui(24, 30, FontWeight.SemiBold, -0.2),
    headlineLarge = ui(20, 26, FontWeight.SemiBold, -0.1),
    headlineMedium = ui(17, 23, FontWeight.SemiBold, -0.1),
    headlineSmall = ui(15, 21, FontWeight.SemiBold),
    titleLarge = ui(15, 21, FontWeight.SemiBold),
    titleMedium = ui(13, 19, FontWeight.SemiBold),
    titleSmall = ui(12, 17, FontWeight.SemiBold),
    bodyLarge = ui(14, 21),
    bodyMedium = ui(13, 19),
    bodySmall = ui(12, 17),
    labelLarge = ui(12, 16, FontWeight.Medium),
    labelMedium = ui(11, 15, FontWeight.Medium),
    labelSmall = ui(11, 14, FontWeight.Normal),
)

private val animeTypography = typography.copy(
    displayLarge = typography.displayLarge.copy(fontFamily = AnimeFont, fontWeight = FontWeight.Bold, letterSpacing = 0.2.sp),
    displayMedium = typography.displayMedium.copy(fontFamily = AnimeFont, fontWeight = FontWeight.Bold, letterSpacing = 0.2.sp),
    displaySmall = typography.displaySmall.copy(fontFamily = AnimeFont, fontWeight = FontWeight.Bold, letterSpacing = 0.2.sp),
    headlineLarge = typography.headlineLarge.copy(fontFamily = AnimeFont, fontWeight = FontWeight.SemiBold),
    headlineMedium = typography.headlineMedium.copy(fontFamily = AnimeFont, fontWeight = FontWeight.SemiBold),
    headlineSmall = typography.headlineSmall.copy(fontFamily = AnimeFont, fontWeight = FontWeight.SemiBold),
    titleLarge = typography.titleLarge.copy(fontFamily = AnimeFont, fontWeight = FontWeight.SemiBold),
)

@Composable
fun AkkordTheme(settings: Settings = Settings(), content: @Composable () -> Unit) {
    val palette = paletteFor(settings)
    val animeStyle =
        settings.appearancePreset.uppercase() in setOf("SAKURA", "SHONEN", "SEINEN") ||
            settings.accentPreset.uppercase() in setOf("SAKURA", "CYAN")
    val scheme = darkColorScheme(
        primary = palette.accent,
        onPrimary = Color(0xFF12100E),
        primaryContainer = palette.accentDim.copy(alpha = 0.32f),
        onPrimaryContainer = palette.textMain,
        secondary = palette.accent2,
        onSecondary = Color(0xFF0A1C19),
        secondaryContainer = palette.accent2.copy(alpha = 0.22f),
        onSecondaryContainer = palette.textMain,
        tertiary = palette.amber,
        onTertiary = Color(0xFF1F1505),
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
        LocalAnimeStyle provides animeStyle,
        LocalContentColor provides palette.textMain,
    ) {
        MaterialTheme(
            colorScheme = scheme,
            typography = if (animeStyle) animeTypography else typography,
            content = content,
        )
    }
}
