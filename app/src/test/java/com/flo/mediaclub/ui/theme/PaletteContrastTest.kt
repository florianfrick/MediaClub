package com.flo.mediaclub.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kotlin.math.pow
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards WCAG 2.1 contrast for the Editorial Paper and Carbon Forest palettes.
 *
 * Normal text needs at least 4.5:1. Non-text UI boundaries (outlines used for
 * buttons, filters, badges, and fields) need at least 3:1.
 */
class PaletteContrastTest {
    private data class Token(val name: String, val color: Color)

    private fun luminance(color: Color): Double {
        val argb = color.toArgb()
        fun channel(shift: Int): Double {
            val value = ((argb shr shift) and 0xFF) / 255.0
            return if (value <= 0.04045) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
    }

    private fun contrast(foreground: Color, background: Color): Double {
        val lighter = maxOf(luminance(foreground), luminance(background))
        val darker = minOf(luminance(foreground), luminance(background))
        return (lighter + 0.05) / (darker + 0.05)
    }

    @Test
    fun editorial_paper_text_and_controls_meet_wcag_contrast() {
        val tokens = with(EditorialPaperPalette) {
            mapOf(
                "primary" to primary,
                "onPrimary" to onPrimary,
                "primaryContainer" to primaryContainer,
                "onPrimaryContainer" to onPrimaryContainer,
                "secondary" to secondary,
                "onSecondary" to onSecondary,
                "secondaryContainer" to secondaryContainer,
                "onSecondaryContainer" to onSecondaryContainer,
                "tertiary" to tertiary,
                "onTertiary" to onTertiary,
                "tertiaryContainer" to tertiaryContainer,
                "onTertiaryContainer" to onTertiaryContainer,
                "background" to background,
                "onBackground" to onBackground,
                "surface" to surface,
                "onSurface" to onSurface,
                "surfaceVariant" to surfaceVariant,
                "onSurfaceVariant" to onSurfaceVariant,
                "outline" to outline,
                "error" to error,
                "onError" to onError,
                "errorContainer" to errorContainer,
                "onErrorContainer" to onErrorContainer,
                "surfaceContainerHigh" to surfaceContainerHigh,
                "inverseSurface" to inverseSurface,
                "inverseOnSurface" to inverseOnSurface,
            )
        }
        assertPalette(tokens)
    }

    @Test
    fun carbon_forest_text_and_controls_meet_wcag_contrast() {
        val tokens = with(CarbonForestPalette) {
            mapOf(
                "primary" to primary,
                "onPrimary" to onPrimary,
                "primaryContainer" to primaryContainer,
                "onPrimaryContainer" to onPrimaryContainer,
                "secondary" to secondary,
                "onSecondary" to onSecondary,
                "secondaryContainer" to secondaryContainer,
                "onSecondaryContainer" to onSecondaryContainer,
                "tertiary" to tertiary,
                "onTertiary" to onTertiary,
                "tertiaryContainer" to tertiaryContainer,
                "onTertiaryContainer" to onTertiaryContainer,
                "background" to background,
                "onBackground" to onBackground,
                "surface" to surface,
                "onSurface" to onSurface,
                "surfaceVariant" to surfaceVariant,
                "onSurfaceVariant" to onSurfaceVariant,
                "outline" to outline,
                "error" to error,
                "onError" to onError,
                "errorContainer" to errorContainer,
                "onErrorContainer" to onErrorContainer,
                "surfaceContainerHigh" to surfaceContainerHigh,
                "inverseSurface" to inverseSurface,
                "inverseOnSurface" to inverseOnSurface,
            )
        }
        assertPalette(tokens)
    }

    private fun assertPalette(tokens: Map<String, Color>) {
        val textPairs = listOf(
            "onBackground" to "background",
            "onSurface" to "surface",
            "onSurface" to "surfaceContainerHigh",
            "onSurfaceVariant" to "surface",
            "onSurfaceVariant" to "background",
            "onSurfaceVariant" to "surfaceVariant",
            "onSurfaceVariant" to "surfaceContainerHigh",
            "onPrimary" to "primary",
            "onPrimaryContainer" to "primaryContainer",
            "onSecondary" to "secondary",
            "onSecondaryContainer" to "secondaryContainer",
            "onTertiary" to "tertiary",
            "onTertiaryContainer" to "tertiaryContainer",
            "onError" to "error",
            "onErrorContainer" to "errorContainer",
            "error" to "surface",
            "error" to "background",
            "primary" to "surface",
            "primary" to "background",
            "primary" to "surfaceContainerHigh",
            "inverseOnSurface" to "inverseSurface",
        )
        for ((fgName, bgName) in textPairs) {
            val fg = tokens.getValue(fgName)
            val bg = tokens.getValue(bgName)
            val ratio = contrast(fg, bg)
            assertTrue(
                "$fgName on $bgName contrast $ratio is below 4.5:1",
                ratio >= 4.5,
            )
        }

        val controlPairs = listOf(
            "outline" to "surface",
            "outline" to "background",
            "outline" to "surfaceVariant",
            "outline" to "surfaceContainerHigh",
            "primary" to "surface",
            "primary" to "background",
        )
        for ((fgName, bgName) in controlPairs) {
            val fg = tokens.getValue(fgName)
            val bg = tokens.getValue(bgName)
            val ratio = contrast(fg, bg)
            assertTrue(
                "$fgName on $bgName contrast $ratio is below 3:1 for UI controls",
                ratio >= 3.0,
            )
        }
    }
}
