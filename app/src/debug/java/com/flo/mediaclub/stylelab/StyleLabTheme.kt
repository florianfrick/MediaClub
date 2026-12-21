package com.flo.mediaclub.stylelab

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Third-round Editorial Carbon palette variants. Both variants share the same
 * Editorial paper light theme, serif typography, flat outlined cards, and
 * action placement; only the dark accent roles differ:
 * - [EDITORIAL_BRICK]: brick-red primary with sage-green secondary.
 * - [EDITORIAL_FOREST]: sage-green primary with brick-red secondary.
 */
internal enum class StyleDirection(
    val label: String,
    val tagline: String,
    val darkAccents: String,
) {
    EDITORIAL_BRICK(
        label = "Carbon · Brick",
        tagline = "Paper light · carbon dark · brick leads, sage supports",
        darkAccents = "brick-red primary with sage-green secondary",
    ),
    EDITORIAL_FOREST(
        label = "Carbon · Forest",
        tagline = "Paper light · carbon dark · sage leads, brick supports",
        darkAccents = "sage-green primary with brick-red secondary",
    ),
}

internal data class StyleProfile(
    val direction: StyleDirection,
    val darkTheme: Boolean,
)

internal val LocalStyleProfile = staticCompositionLocalOf {
    StyleProfile(StyleDirection.EDITORIAL_FOREST, darkTheme = false)
}

@Composable
internal fun StyleLabTheme(
    direction: StyleDirection,
    darkTheme: Boolean,
    content: @Composable () -> Unit,
) {
    val profile = StyleProfile(direction, darkTheme)
    val colorScheme = when {
        !darkTheme -> EditorialLightColors
        direction == StyleDirection.EDITORIAL_BRICK -> CarbonBrickDarkColors
        else -> CarbonForestDarkColors
    }
    CompositionLocalProvider(LocalStyleProfile provides profile) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = EditorialTypography,
            shapes = EditorialShapes,
            content = content,
        )
    }
}

private val SerifFamily = FontFamily.Serif
private val SansFamily = FontFamily.SansSerif

private fun style(
    family: FontFamily,
    weight: FontWeight,
    size: Int,
    lineHeight: Int,
    letterSpacing: Float = 0f,
) = TextStyle(
    fontFamily = family,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = letterSpacing.sp,
)

private val EditorialTypography = Typography(
    displayLarge = style(SerifFamily, FontWeight.Normal, 48, 54, -0.5f),
    displayMedium = style(SerifFamily, FontWeight.Normal, 40, 46, -0.3f),
    displaySmall = style(SerifFamily, FontWeight.Normal, 34, 40, -0.2f),
    headlineLarge = style(SerifFamily, FontWeight.Normal, 32, 38),
    headlineMedium = style(SerifFamily, FontWeight.Normal, 28, 34),
    headlineSmall = style(SerifFamily, FontWeight.SemiBold, 24, 30),
    titleLarge = style(SerifFamily, FontWeight.SemiBold, 21, 27),
    titleMedium = style(SerifFamily, FontWeight.SemiBold, 17, 23),
    titleSmall = style(SerifFamily, FontWeight.SemiBold, 14, 20),
    bodyLarge = style(SansFamily, FontWeight.Normal, 16, 24),
    bodyMedium = style(SansFamily, FontWeight.Normal, 14, 21),
    bodySmall = style(SansFamily, FontWeight.Normal, 12, 18),
    labelLarge = style(SansFamily, FontWeight.Medium, 14, 20, 0.2f),
    labelMedium = style(SansFamily, FontWeight.Medium, 12, 16, 0.4f),
    labelSmall = style(SansFamily, FontWeight.Medium, 11, 14, 0.5f),
)

/** Warm paper light theme shared by both variants. */
private val EditorialLightColors: ColorScheme = lightColorScheme(
    primary = Color(0xFF9E3B2C),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFF7DAD3),
    onPrimaryContainer = Color(0xFF3B0902),
    secondary = Color(0xFF3F5F53),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD6E8DF),
    onSecondaryContainer = Color(0xFF10251D),
    tertiary = Color(0xFF8B5E24),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFF5E2C8),
    onTertiaryContainer = Color(0xFF2C1B06),
    background = Color(0xFFF7F2E8),
    onBackground = Color(0xFF25211B),
    surface = Color(0xFFFFFCF5),
    onSurface = Color(0xFF25211B),
    surfaceVariant = Color(0xFFEFE7D9),
    onSurfaceVariant = Color(0xFF6A6154),
    outline = Color(0xFFC9BDAA),
    outlineVariant = Color(0xFFE2D8C8),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
    inverseSurface = Color(0xFF332E27),
    inverseOnSurface = Color(0xFFF8F0E4),
    inversePrimary = Color(0xFFF7B5A8),
    surfaceTint = Color(0xFF9E3B2C),
    surfaceBright = Color(0xFFFFFCF5),
    surfaceDim = Color(0xFFE6DED0),
    surfaceContainerLowest = Color(0xFFFFFDF9),
    surfaceContainerLow = Color(0xFFFCF6EC),
    surfaceContainer = Color(0xFFF6EFE3),
    surfaceContainerHigh = Color(0xFFF1E9DC),
    surfaceContainerHighest = Color(0xFFEBE3D5),
)

/**
 * Dark carbon surfaces with brick-red leading and sage-green supporting.
 * Shared neutral carbon values keep dark mode crisp rather than brown.
 */
private val CarbonBrickDarkColors: ColorScheme = darkColorScheme(
    primary = Color(0xFFE87A67),
    onPrimary = Color(0xFF3E0B05),
    primaryContainer = Color(0xFF5F2017),
    onPrimaryContainer = Color(0xFFFFDAD4),
    secondary = Color(0xFF8DC2AA),
    onSecondary = Color(0xFF0E2A21),
    secondaryContainer = Color(0xFF24483B),
    onSecondaryContainer = Color(0xFFD3ECDF),
    tertiary = Color(0xFFD3A07C),
    onTertiary = Color(0xFF3A1E0C),
    tertiaryContainer = Color(0xFF5A3620),
    onTertiaryContainer = Color(0xFFF8E0D0),
    background = Color(0xFF0A0A0B),
    onBackground = Color(0xFFF2EEE5),
    surface = Color(0xFF141416),
    onSurface = Color(0xFFF2EEE5),
    surfaceVariant = Color(0xFF1F1F23),
    onSurfaceVariant = Color(0xFFB4AEA3),
    outline = Color(0xFF8B867C),
    outlineVariant = Color(0xFF403E39),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    inverseSurface = Color(0xFFF2EEE5),
    inverseOnSurface = Color(0xFF2B2B2F),
    inversePrimary = Color(0xFF9E3B2C),
    surfaceTint = Color(0xFFE87A67),
    surfaceBright = Color(0xFF3A3A40),
    surfaceDim = Color(0xFF0A0A0B),
    surfaceContainerLowest = Color(0xFF070708),
    surfaceContainerLow = Color(0xFF101012),
    surfaceContainer = Color(0xFF16161A),
    surfaceContainerHigh = Color(0xFF1E1E23),
    surfaceContainerHighest = Color(0xFF28282E),
)

/**
 * Dark carbon surfaces with sage-green leading and brick-red supporting.
 */
private val CarbonForestDarkColors: ColorScheme = darkColorScheme(
    primary = Color(0xFF8DC2AA),
    onPrimary = Color(0xFF0E2A21),
    primaryContainer = Color(0xFF24483B),
    onPrimaryContainer = Color(0xFFD3ECDF),
    secondary = Color(0xFFE87A67),
    onSecondary = Color(0xFF3E0B05),
    secondaryContainer = Color(0xFF5F2017),
    onSecondaryContainer = Color(0xFFFFDAD4),
    tertiary = Color(0xFFD3A07C),
    onTertiary = Color(0xFF3A1E0C),
    tertiaryContainer = Color(0xFF5A3620),
    onTertiaryContainer = Color(0xFFF8E0D0),
    background = Color(0xFF0A0A0B),
    onBackground = Color(0xFFF2EEE5),
    surface = Color(0xFF141416),
    onSurface = Color(0xFFF2EEE5),
    surfaceVariant = Color(0xFF1F1F23),
    onSurfaceVariant = Color(0xFFB4AEA3),
    outline = Color(0xFF8B867C),
    outlineVariant = Color(0xFF403E39),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    inverseSurface = Color(0xFFF2EEE5),
    inverseOnSurface = Color(0xFF2B2B2F),
    inversePrimary = Color(0xFF3F5F53),
    surfaceTint = Color(0xFF8DC2AA),
    surfaceBright = Color(0xFF3A3A40),
    surfaceDim = Color(0xFF0A0A0B),
    surfaceContainerLowest = Color(0xFF070708),
    surfaceContainerLow = Color(0xFF101012),
    surfaceContainer = Color(0xFF16161A),
    surfaceContainerHigh = Color(0xFF1E1E23),
    surfaceContainerHighest = Color(0xFF28282E),
)

private val EditorialShapes = Shapes(
    extraSmall = RoundedCornerShape(3.dp),
    small = RoundedCornerShape(5.dp),
    medium = RoundedCornerShape(9.dp),
    large = RoundedCornerShape(14.dp),
    extraLarge = RoundedCornerShape(20.dp),
)
