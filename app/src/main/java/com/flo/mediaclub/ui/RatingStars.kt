package com.flo.mediaclub.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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

/** Nearest half-star step (0..10) for a saved rating. */
internal fun ratingHalfSteps(rating: Rating?): Int =
    rating?.let { it.value.roundToInt().coerceIn(0, 10) } ?: 0

/**
 * Five interactive stars with half-star options. The left half of star
 * [index] (0-based) selects the half-star value (1.0, 3.0, ..., 9.0); the
 * right half selects the full-star value (2.0, 4.0, ..., 10.0).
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
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(5) { index ->
            val halfTenths = index * 20 + 10
            val fullTenths = (index + 1) * 20
            val filled = halfSteps >= (index + 1) * 2
            val half = !filled && halfSteps == index * 2 + 1
            val iconRes = when {
                filled -> R.drawable.star
                half -> R.drawable.star_half
                else -> R.drawable.star_border
            }
            Box(
                modifier = Modifier.size(width = 40.dp, height = 48.dp),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = ImageVector.vectorResource(iconRes),
                    contentDescription = null,
                    tint = if (filled || half) scheme.primary else scheme.onSurfaceVariant,
                    modifier = Modifier.size(32.dp),
                )
                Row(modifier = Modifier.matchParentSize()) {
                    val halfRating = Rating.fromTenths(halfTenths)
                    val fullRating = Rating.fromTenths(fullTenths)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clickable(
                                enabled = enabled,
                                role = Role.Button,
                                onClickLabel = "Set rating to ${formatRating(halfRating)}",
                                onClick = { onRatingSelected(halfRating) },
                            )
                            .semantics {
                                contentDescription =
                                    "Set rating to ${formatRating(halfRating)}"
                            },
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clickable(
                                enabled = enabled,
                                role = Role.Button,
                                onClickLabel = "Set rating to ${formatRating(fullRating)}",
                                onClick = { onRatingSelected(fullRating) },
                            )
                            .semantics {
                                contentDescription =
                                    "Set rating to ${formatRating(fullRating)}"
                            },
                    )
                }
            }
        }
    }
}
