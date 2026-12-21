package com.flo.mediaclub.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val SerifFamily = FontFamily.Serif
private val SansFamily = FontFamily.SansSerif

private fun editorialStyle(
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

/** Editorial Carbon: serif headings with sans body and labels. */
val Typography = Typography(
    displayLarge = editorialStyle(SerifFamily, FontWeight.Normal, 48, 54, -0.5f),
    displayMedium = editorialStyle(SerifFamily, FontWeight.Normal, 40, 46, -0.3f),
    displaySmall = editorialStyle(SerifFamily, FontWeight.Normal, 34, 40, -0.2f),
    headlineLarge = editorialStyle(SerifFamily, FontWeight.Normal, 32, 38),
    headlineMedium = editorialStyle(SerifFamily, FontWeight.Normal, 28, 34),
    headlineSmall = editorialStyle(SerifFamily, FontWeight.SemiBold, 24, 30),
    titleLarge = editorialStyle(SerifFamily, FontWeight.SemiBold, 21, 27),
    titleMedium = editorialStyle(SerifFamily, FontWeight.SemiBold, 17, 23),
    titleSmall = editorialStyle(SerifFamily, FontWeight.SemiBold, 14, 20),
    bodyLarge = editorialStyle(SansFamily, FontWeight.Normal, 16, 24),
    bodyMedium = editorialStyle(SansFamily, FontWeight.Normal, 14, 21),
    bodySmall = editorialStyle(SansFamily, FontWeight.Normal, 12, 18),
    labelLarge = editorialStyle(SansFamily, FontWeight.Medium, 14, 20, 0.2f),
    labelMedium = editorialStyle(SansFamily, FontWeight.Medium, 12, 16, 0.4f),
    labelSmall = editorialStyle(SansFamily, FontWeight.Medium, 11, 14, 0.5f),
)
