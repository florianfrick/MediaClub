package com.flo.mediaclub.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.data.ClubBook
import com.flo.mediaclub.data.Member
import com.flo.mediaclub.domain.ClubMemberRating
import com.flo.mediaclub.domain.ClubRatingComparison
import com.flo.mediaclub.domain.ClubRatingItem
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.RatingComparison
import com.flo.mediaclub.domain.RatingComparisonPoint
import com.flo.mediaclub.ui.components.MediaClubCard
import com.flo.mediaclub.ui.components.MediaClubTag
import java.util.Locale
import kotlin.math.roundToInt

private data class ChartPadding(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

@Composable
internal fun ClubScoresTab(
    books: List<ClubBook>,
    members: List<Member>,
    onBookClick: (String) -> Unit,
) {
    val comparison = remember(books) {
        ClubRatingComparison.compare(
            books.map { book ->
                ClubRatingItem(
                    id = book.id,
                    title = book.title,
                    mediaType = book.mediaType,
                    providerRating = book.providerRating,
                    providerRatingCount = book.providerRatingCount,
                    memberRatings = book.participation.mapNotNull { (memberId, participation) ->
                        participation.rating?.let { ClubMemberRating(memberId, it) }
                    },
                )
            },
        )
    }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = comparison.points.firstOrNull { it.id == selectedId }
    val selectedBook = selected?.let { point -> books.firstOrNull { it.id == point.id } }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (comparison.totalCount > 0) {
            Text(
                text = scoresSummary(comparison),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (comparison.points.isEmpty()) {
            Text(
                text = when {
                    books.isEmpty() -> "No items in the Club Archive yet."
                    else ->
                        "No items have both a club rating and a general rating yet. " +
                            "Rate an item and make sure it has a general rating to see it here."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            MediaClubCard {
                Text(
                    text = "Club vs general ratings",
                    style = MaterialTheme.typography.titleMedium,
                )
                RatingScatterPlot(
                    comparison = comparison,
                    selectedId = selectedId,
                    onSelect = { selectedId = it },
                )
            }
            MediaTypeLegend()
            if (selected != null && selectedBook != null) {
                SelectedScoreCard(
                    point = selected,
                    book = selectedBook,
                    members = members,
                    onBookClick = onBookClick,
                )
            } else {
                Text(
                    text = "Tap a point to see its ratings and member scores.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (comparison.points.any { it.mediaType != MediaType.BOOK }) {
                TmdbAttribution(modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

@Composable
private fun RatingScatterPlot(
    comparison: RatingComparison,
    selectedId: String?,
    onSelect: (String) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val gridColor = scheme.outlineVariant
    val axisColor = scheme.outline
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = scheme.onSurfaceVariant)
    val axisTitleStyle = MaterialTheme.typography.labelMedium.copy(color = scheme.onSurfaceVariant)
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val padding = ChartPadding(
        left = with(density) { 40.dp.toPx() },
        top = with(density) { 10.dp.toPx() },
        right = with(density) { 12.dp.toPx() },
        bottom = with(density) { 42.dp.toPx() },
    )
    val selectedLabel = comparison.points.firstOrNull { it.id == selectedId }?.title

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(280.dp)
            .graphicsLayer()
            .semantics {
                contentDescription = "Scatter plot of club rating versus general rating " +
                    "for ${comparison.points.size} items." +
                    (selectedLabel?.let { " Selected: $it." } ?: "")
            }
            .pointerInput(comparison.points) {
                detectTapGestures { tap ->
                    val nearest = comparison.points.minByOrNull { point ->
                        (
                            plotOffset(point, size.width.toFloat(), size.height.toFloat(), padding) -
                                tap
                            ).getDistance()
                    } ?: return@detectTapGestures
                    val distance = (
                        plotOffset(nearest, size.width.toFloat(), size.height.toFloat(), padding) -
                            tap
                        ).getDistance()
                    if (distance <= 28.dp.toPx()) onSelect(nearest.id)
                }
            },
    ) {
        val left = padding.left
        val top = padding.top
        val right = size.width - padding.right
        val bottom = size.height - padding.bottom
        val plotWidth = (right - left).coerceAtLeast(1f)
        val plotHeight = (bottom - top).coerceAtLeast(1f)
        val gridStroke = 1.dp.toPx()

        // Grid and tick labels at 0, 2, 4, 6, 8, 10. Snap hairlines so
        // scrolling does not shimmer across subpixel boundaries.
        (0..10 step 2).forEach { value ->
            val fraction = value / 10f
            val x = snapToPixel(left + fraction * plotWidth)
            val y = snapToPixel(bottom - fraction * plotHeight)
            drawLine(gridColor, Offset(x, top), Offset(x, bottom), strokeWidth = gridStroke)
            drawLine(gridColor, Offset(left, y), Offset(right, y), strokeWidth = gridStroke)

            val label = value.toString()
            val layout = textMeasurer.measure(text = label, style = labelStyle)
            drawText(
                textLayoutResult = layout,
                topLeft = Offset(
                    x = x - layout.size.width / 2f,
                    y = bottom + 6.dp.toPx(),
                ),
            )
            drawText(
                textLayoutResult = layout,
                topLeft = Offset(
                    x = left - layout.size.width - 6.dp.toPx(),
                    y = y - layout.size.height / 2f,
                ),
            )
        }

        // Axes and the y = x reference line.
        drawLine(axisColor, Offset(left, top), Offset(left, bottom), strokeWidth = 2f)
        drawLine(axisColor, Offset(left, bottom), Offset(right, bottom), strokeWidth = 2f)
        drawLine(
            color = axisColor.copy(alpha = 0.55f),
            start = Offset(left, bottom),
            end = Offset(right, top),
            strokeWidth = 1.5f,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)),
        )

        // Axis titles along their actual axes.
        val xTitle = textMeasurer.measure(text = "Club rating", style = axisTitleStyle)
        drawText(
            textLayoutResult = xTitle,
            topLeft = Offset(
                x = (left + right) / 2f - xTitle.size.width / 2f,
                y = size.height - xTitle.size.height - 2.dp.toPx(),
            ),
        )
        val yTitle = textMeasurer.measure(text = "General rating", style = axisTitleStyle)
        val yTitleCenter = Offset(
            x = 10.dp.toPx(),
            y = (top + bottom) / 2f,
        )
        rotate(degrees = -90f, pivot = yTitleCenter) {
            drawText(
                textLayoutResult = yTitle,
                topLeft = Offset(
                    x = yTitleCenter.x - yTitle.size.width / 2f,
                    y = yTitleCenter.y - yTitle.size.height / 2f,
                ),
            )
        }

        // Selected point last so it sits on top of overlapping points.
        val ordered = comparison.points.sortedBy { it.id == selectedId }
        ordered.forEach { point ->
            val center = plotOffset(point, size.width, size.height, padding)
            val color = mediaTypeColor(point.mediaType, scheme)
            val selected = point.id == selectedId
            if (selected) {
                drawCircle(
                    color = color.copy(alpha = 0.24f),
                    radius = 14.dp.toPx(),
                    center = center,
                )
            }
            drawCircle(
                color = color,
                radius = if (selected) 7.dp.toPx() else 5.dp.toPx(),
                center = center,
            )
            drawCircle(
                color = scheme.surface,
                radius = if (selected) 2.5.dp.toPx() else 2.dp.toPx(),
                center = center,
            )
        }
    }
}

private fun snapToPixel(value: Float): Float =
    value.roundToInt().toFloat() + 0.5f

@Composable
private fun MediaTypeLegend() {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        listOf(MediaType.BOOK, MediaType.MOVIE, MediaType.TV).forEach { type ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(mediaTypeColor(type, scheme)),
                )
                Text(
                    text = when (type) {
                        MediaType.BOOK -> "Books"
                        MediaType.MOVIE -> "Movies"
                        MediaType.TV -> "TV shows"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SelectedScoreCard(
    point: RatingComparisonPoint,
    book: ClubBook,
    members: List<Member>,
    onBookClick: (String) -> Unit,
) {
    val memberNames = remember(members) { members.associate { it.id to it.name } }
    val memberOrder = remember(members) { members.mapIndexed { index, member -> member.id to index }.toMap() }
    val orderedRatings = remember(point.memberRatings, memberOrder) {
        point.memberRatings.sortedWith(
            compareBy(
                { memberOrder[it.memberId] ?: Int.MAX_VALUE },
                { it.memberId },
            ),
        )
    }

    MediaClubCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            BookCover(
                coverUrl = book.coverUrl,
                title = book.title,
                width = if (book.mediaType == MediaType.BOOK) 56.dp else 64.dp,
                height = if (book.mediaType == MediaType.BOOK) 84.dp else 96.dp,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = point.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onBookClick(point.id) },
                    )
                    MediaClubTag(text = mediaTypeLabel(point.mediaType))
                }
                if (book.genres.isNotEmpty()) {
                    Text(
                        text = book.genres.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = "Club average: ${formatRating(point.clubAverage.value)} " +
                        "(${point.clubRatingCount} ${if (point.clubRatingCount == 1) "rating" else "ratings"})",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = providerRatingLabel(point),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        if (orderedRatings.isNotEmpty()) {
            Text(
                text = "Member scores",
                style = MaterialTheme.typography.labelLarge,
            )
            orderedRatings.forEach { memberRating ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = memberNames[memberRating.memberId] ?: memberRating.memberId,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = formatRating(memberRating.rating.value),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
}

private fun plotOffset(
    point: RatingComparisonPoint,
    width: Float,
    height: Float,
    padding: ChartPadding,
): Offset {
    val plotWidth = (width - padding.left - padding.right).coerceAtLeast(1f)
    val plotHeight = (height - padding.top - padding.bottom).coerceAtLeast(1f)
    val x = padding.left + (point.clubAverage.value / 10.0).toFloat() * plotWidth
    val y = height - padding.bottom - (point.providerRating / 10.0).toFloat() * plotHeight
    return Offset(x, y)
}

private fun mediaTypeColor(type: MediaType, scheme: androidx.compose.material3.ColorScheme): Color =
    when (type) {
        MediaType.BOOK -> scheme.primary
        MediaType.MOVIE -> scheme.secondary
        MediaType.TV -> scheme.tertiary
    }

private fun scoresSummary(comparison: RatingComparison): String {
    val parts = mutableListOf("${comparison.comparableCount} comparable")
    if (comparison.withoutClubRatingCount > 0) {
        parts += "${comparison.withoutClubRatingCount} without a club rating"
    }
    if (comparison.withoutProviderRatingCount > 0) {
        parts += "${comparison.withoutProviderRatingCount} without a general rating"
    }
    return parts.joinToString(" · ")
}

private fun providerRatingLabel(point: RatingComparisonPoint): String {
    val normalized = formatRating(point.providerRating)
    val count = point.providerRatingCount?.let { String.format(Locale.US, "%,d", it) }
    return when (point.mediaType) {
        MediaType.BOOK -> listOfNotNull(
            normalized,
            count?.let { "$it Hardcover ratings" },
        ).joinToString(" · ")
        MediaType.MOVIE, MediaType.TV -> listOfNotNull(
            normalized,
            count?.let { "$it TMDB votes" },
        ).joinToString(" · ")
    }
}

private fun formatRating(value: Double): String {
    val tenths = (value * 10.0).roundToInt()
    return String.format(Locale.US, "%.1f", tenths / 10.0)
}
