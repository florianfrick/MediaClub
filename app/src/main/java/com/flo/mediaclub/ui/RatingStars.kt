package com.flo.mediaclub.ui

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.R
import com.flo.mediaclub.domain.Rating
import kotlin.math.roundToInt

/**
 * Rounds a rating to the nearest half-star step (0..10), where each half star
 * is 1.0 rating point and five full stars are 10.0. Empty or invalid text
 * shows zero stars.
 */
internal fun ratingHalfSteps(ratingText: String): Int {
    val value = ratingText.trim().replace(',', '.').toDoubleOrNull() ?: return 0
    if (!value.isFinite() || value <= 0.0) return 0
    if (value >= 10.0) return 10
    return value.roundToInt().coerceIn(0, 10)
}

/**
 * Chooses the rating for a tap inside star [index] (0-based, 0..4). Tapping the
 * left half selects the half-star value (1.0, 3.0, ..., 9.0); tapping the right
 * half selects the full-star value (2.0, 4.0, ..., 10.0).
 */
internal fun ratingForStarTap(index: Int, x: Float, width: Float): Rating {
    require(index in 0..4) { "Star index must be between 0 and 4" }
    require(width > 0f) { "Star width must be positive" }
    val halfTenths = index * 20 + 10
    val fullTenths = (index + 1) * 20
    return Rating.fromTenths(if (x < width / 2f) halfTenths else fullTenths)
}

/**
 * Five interactive stars with half-star options. Each star is a single 48 dp
 * touch target; the left half selects the half-star value and the right half
 * selects the full-star value. Accessibility activation selects the full star,
 * with a custom action for the half star.
 */
@Composable
internal fun RatingStars(
    ratingText: String,
    onRatingSelected: (Rating) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val halfSteps = ratingHalfSteps(ratingText)
    val scheme = MaterialTheme.colorScheme
    val currentOnRatingSelected by rememberUpdatedState(onRatingSelected)
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(5) { index ->
            val halfRating = Rating.fromTenths(index * 20 + 10)
            val fullRating = Rating.fromTenths((index + 1) * 20)
            val filled = halfSteps >= (index + 1) * 2
            val half = !filled && halfSteps == index * 2 + 1
            val iconRes = when {
                filled -> R.drawable.star
                half -> R.drawable.star_half
                else -> R.drawable.star_border
            }
            val fillDescription = when {
                filled -> "Filled"
                half -> "Half filled"
                else -> "Empty"
            }
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .pointerInput(enabled) {
                        if (!enabled) return@pointerInput
                        detectTapGestures { offset ->
                            currentOnRatingSelected(
                                ratingForStarTap(index, offset.x, size.width.toFloat()),
                            )
                        }
                    }
                    .semantics {
                        contentDescription = "Rate ${formatRating(fullRating)} out of 10"
                        stateDescription = fillDescription
                        role = Role.Button
                        if (enabled) {
                            onClick(label = "Rate ${formatRating(fullRating)}") {
                                currentOnRatingSelected(fullRating)
                                true
                            }
                            customActions = listOf(
                                CustomAccessibilityAction(
                                    "Rate ${formatRating(halfRating)} for half star",
                                ) {
                                    currentOnRatingSelected(halfRating)
                                    true
                                },
                            )
                        } else {
                            disabled()
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = ImageVector.vectorResource(iconRes),
                    contentDescription = null,
                    tint = if (filled || half) scheme.primary else scheme.onSurfaceVariant,
                    modifier = Modifier.size(36.dp),
                )
            }
        }
    }
}
