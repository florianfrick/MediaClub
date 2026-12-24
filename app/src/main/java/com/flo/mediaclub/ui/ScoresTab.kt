package com.flo.mediaclub.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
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
import com.flo.mediaclub.domain.ScoresQuery
import com.flo.mediaclub.ui.components.MediaClubCard
import com.flo.mediaclub.ui.components.MediaClubDropdownFilterPill
import com.flo.mediaclub.ui.components.MediaClubTag
import com.flo.mediaclub.ui.components.MediaTypeFilterSegmentedButton
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private const val RATING_RANGE = 10f
private const val HALF_RATING_RANGE = RATING_RANGE / 2f
private const val MAX_CHART_ZOOM = 4f
private val TWO_STEP_TICKS = listOf(0, 2, 4, 6, 8, 10)
private val ONE_STEP_TICKS = (0..10).toList()

private data class ChartPadding(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

private data class ChartViewport(
    val zoom: Float,
    val centerX: Float,
    val centerY: Float,
)

@Composable
internal fun ClubScoresTab(
    books: List<ClubBook>,
    members: List<Member>,
    onBookClick: (String) -> Unit,
) {
    var selectedMediaType by rememberSaveable { mutableStateOf<MediaType?>(null) }
    var selectedMemberId by rememberSaveable { mutableStateOf<String?>(null) }
    var showMemberMenu by remember { mutableStateOf(false) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val comparison = remember(books, selectedMediaType, selectedMemberId) {
        ClubRatingComparison.compare(
            items = books.map { book ->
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
            query = ScoresQuery(
                mediaType = selectedMediaType,
                memberId = selectedMemberId,
            ),
        )
    }
    val selected = comparison.points.firstOrNull { it.id == selectedId }
    val selectedBook = selected?.let { point -> books.firstOrNull { it.id == point.id } }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ScoresFilters(
            selectedMediaType = selectedMediaType,
            onMediaTypeChange = {
                selectedMediaType = it
                selectedId = null
            },
            members = members,
            selectedMemberId = selectedMemberId,
            onMemberChange = {
                selectedMemberId = it
                selectedId = null
            },
            showMemberMenu = showMemberMenu,
            onShowMemberMenuChange = { showMemberMenu = it },
        )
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
                    comparison.totalCount == 0 -> "No items match these filters."
                    else ->
                        "No items have both a club rating and a general rating yet. " +
                            "Rate an item and make sure it has a general rating to see it here."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            MediaClubCard {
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
        }
    }
}

@Composable
private fun ScoresFilters(
    selectedMediaType: MediaType?,
    onMediaTypeChange: (MediaType?) -> Unit,
    members: List<Member>,
    selectedMemberId: String?,
    onMemberChange: (String?) -> Unit,
    showMemberMenu: Boolean,
    onShowMemberMenuChange: (Boolean) -> Unit,
) {
    Text(
        text = "Filters",
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    MediaTypeFilterSegmentedButton(
        selected = selectedMediaType,
        onSelectionChange = onMediaTypeChange,
        modifier = Modifier.fillMaxWidth(),
    )
    val selectedMemberName = members.firstOrNull { it.id == selectedMemberId }?.name
    MediaClubDropdownFilterPill(
        label = "Member: ${selectedMemberName ?: "All"}",
        selected = selectedMemberId != null,
        expanded = showMemberMenu,
        onExpandedChange = onShowMemberMenuChange,
    ) {
        DropdownMenuItem(
            text = { Text("All members") },
            onClick = {
                onMemberChange(null)
                onShowMemberMenuChange(false)
            },
        )
        members.forEach { member ->
            DropdownMenuItem(
                text = { Text(member.name) },
                onClick = {
                    onMemberChange(member.id)
                    onShowMemberMenuChange(false)
                },
            )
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
    val padding = remember(density) {
        ChartPadding(
            left = with(density) { 40.dp.toPx() },
            top = with(density) { 10.dp.toPx() },
            right = with(density) { 12.dp.toPx() },
            bottom = with(density) { 42.dp.toPx() },
        )
    }
    val zoomState = rememberSaveable(comparison.points) { mutableStateOf(1f) }
    val centerXState = rememberSaveable(comparison.points) { mutableStateOf(5f) }
    val centerYState = rememberSaveable(comparison.points) { mutableStateOf(5f) }
    val zoom = zoomState.value
    val centerX = centerXState.value
    val centerY = centerYState.value
    val resetZoom: () -> Unit = {
        zoomState.value = 1f
        centerXState.value = 5f
        centerYState.value = 5f
    }
    val selectedLabel = comparison.points.firstOrNull { it.id == selectedId }?.title

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = "Club vs general ratings",
            style = MaterialTheme.typography.titleMedium,
        )
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(280.dp)
                .graphicsLayer()
                .semantics {
                    contentDescription = "Scatter plot of club rating versus general rating " +
                        "for ${comparison.points.size} items." +
                        (if (zoom > 1f) " Zoomed in." else "") +
                        (selectedLabel?.let { " Selected: $it." } ?: "") +
                        " Pinch to zoom and drag to pan."
                }
                .pointerInput(comparison.points, padding) {
                    detectTapGestures { tap ->
                        val left = padding.left
                        val top = padding.top
                        val right = size.width - padding.right
                        val bottom = size.height - padding.bottom
                        if (tap.x < left || tap.x > right || tap.y < top || tap.y > bottom) {
                            return@detectTapGestures
                        }
                        val currentZoom = zoomState.value
                        val currentCenterX = centerXState.value
                        val currentCenterY = centerYState.value
                        val visible = comparison.points.mapNotNull { point ->
                            val offset = chartOffset(
                                x = point.clubAverage.value.toFloat(),
                                y = point.providerRating.toFloat(),
                                left = left,
                                top = top,
                                right = right,
                                bottom = bottom,
                                centerX = currentCenterX,
                                centerY = currentCenterY,
                                zoom = currentZoom,
                            )
                            if (offset.x in left..right && offset.y in top..bottom) {
                                point to offset
                            } else {
                                null
                            }
                        }
                        val nearest = visible.minByOrNull { (_, offset) ->
                            (offset - tap).getDistance()
                        } ?: return@detectTapGestures
                        if ((nearest.second - tap).getDistance() <= 28.dp.toPx()) {
                            onSelect(nearest.first.id)
                        }
                    }
                }
                .pointerInput(comparison.points, padding) {
                    awaitEachGesture {
                        var accumulatedZoom = 1f
                        var accumulatedPan = Offset.Zero
                        var pastTouchSlop = false
                        val touchSlop = viewConfiguration.touchSlop
                        awaitFirstDown(requireUnconsumed = false)
                        do {
                            val event = awaitPointerEvent()
                            val canceled = event.changes.any { it.isConsumed }
                            if (!canceled) {
                                val zoomChange = event.calculateZoom()
                                val panChange = event.calculatePan()
                                if (!pastTouchSlop) {
                                    accumulatedZoom *= zoomChange
                                    accumulatedPan += panChange
                                    val centroidSize = event.calculateCentroidSize(useCurrent = false)
                                    val zoomMotion = abs(1f - accumulatedZoom) * centroidSize
                                    val panMotion = accumulatedPan.getDistance()
                                    if (zoomMotion > touchSlop || panMotion > touchSlop) {
                                        pastTouchSlop = true
                                    }
                                }
                                if (pastTouchSlop) {
                                    val currentZoom = zoomState.value
                                    val shouldZoom = zoomChange != 1f
                                    val shouldPan = currentZoom > 1f && panChange != Offset.Zero
                                    if (shouldZoom || shouldPan) {
                                        val centroid = event.calculateCentroid(useCurrent = false)
                                        if (centroid.x.isFinite() && centroid.y.isFinite()) {
                                            val transformed = transformViewport(
                                                zoom = currentZoom,
                                                centerX = centerXState.value,
                                                centerY = centerYState.value,
                                                centroid = centroid,
                                                pan = panChange,
                                                gestureZoom = zoomChange,
                                                left = padding.left,
                                                top = padding.top,
                                                right = size.width - padding.right,
                                                bottom = size.height - padding.bottom,
                                            )
                                            zoomState.value = transformed.zoom
                                            centerXState.value = transformed.centerX
                                            centerYState.value = transformed.centerY
                                            event.changes.forEach { change ->
                                                if (change.positionChanged()) change.consume()
                                            }
                                        }
                                    }
                                }
                            }
                        } while (!canceled && event.changes.any { it.pressed })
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
            val halfSpan = HALF_RATING_RANGE / zoom
            val xMin = centerX - halfSpan
            val xMax = centerX + halfSpan
            val yMin = centerY - halfSpan
            val yMax = centerY + halfSpan
            val ticks = if (RATING_RANGE / zoom > 6f) TWO_STEP_TICKS else ONE_STEP_TICKS
            val tickLabels = ticks.associateWith { value ->
                textMeasurer.measure(text = value.toString(), style = labelStyle)
            }

            // Grid, reference line, and points stay clipped to the plot frame.
            clipRect(left = left, top = top, right = right, bottom = bottom) {
                ticks.forEach { value ->
                    val rating = value.toFloat()
                    if (rating in xMin..xMax) {
                        val x = snapToPixel(
                            chartOffset(
                                x = rating,
                                y = 0f,
                                left = left,
                                top = top,
                                right = right,
                                bottom = bottom,
                                centerX = centerX,
                                centerY = centerY,
                                zoom = zoom,
                            ).x,
                        )
                        drawLine(gridColor, Offset(x, top), Offset(x, bottom), strokeWidth = gridStroke)
                    }
                    if (rating in yMin..yMax) {
                        val y = snapToPixel(
                            chartOffset(
                                x = 0f,
                                y = rating,
                                left = left,
                                top = top,
                                right = right,
                                bottom = bottom,
                                centerX = centerX,
                                centerY = centerY,
                                zoom = zoom,
                            ).y,
                        )
                        drawLine(gridColor, Offset(left, y), Offset(right, y), strokeWidth = gridStroke)
                    }
                }

                // The y = x reference line.
                drawLine(
                    color = axisColor.copy(alpha = 0.55f),
                    start = chartOffset(
                        x = 0f,
                        y = 0f,
                        left = left,
                        top = top,
                        right = right,
                        bottom = bottom,
                        centerX = centerX,
                        centerY = centerY,
                        zoom = zoom,
                    ),
                    end = chartOffset(
                        x = RATING_RANGE,
                        y = RATING_RANGE,
                        left = left,
                        top = top,
                        right = right,
                        bottom = bottom,
                        centerX = centerX,
                        centerY = centerY,
                        zoom = zoom,
                    ),
                    strokeWidth = 1.5f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)),
                )

                // Selected point last so it sits on top of overlapping points.
                val ordered = comparison.points.sortedBy { it.id == selectedId }
                ordered.forEach { point ->
                    val center = chartOffset(
                        x = point.clubAverage.value.toFloat(),
                        y = point.providerRating.toFloat(),
                        left = left,
                        top = top,
                        right = right,
                        bottom = bottom,
                        centerX = centerX,
                        centerY = centerY,
                        zoom = zoom,
                    )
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

            // Axes, tick labels, and axis titles stay fixed around the plot frame.
            drawLine(axisColor, Offset(left, top), Offset(left, bottom), strokeWidth = 2f)
            drawLine(axisColor, Offset(left, bottom), Offset(right, bottom), strokeWidth = 2f)
            ticks.forEach { value ->
                val rating = value.toFloat()
                val layout = tickLabels.getValue(value)
                if (rating in xMin..xMax) {
                    val x = chartOffset(
                        x = rating,
                        y = yMin,
                        left = left,
                        top = top,
                        right = right,
                        bottom = bottom,
                        centerX = centerX,
                        centerY = centerY,
                        zoom = zoom,
                    ).x
                    drawText(
                        textLayoutResult = layout,
                        topLeft = Offset(
                            x = x - layout.size.width / 2f,
                            y = bottom + 6.dp.toPx(),
                        ),
                    )
                }
                if (rating in yMin..yMax) {
                    val y = chartOffset(
                        x = xMin,
                        y = rating,
                        left = left,
                        top = top,
                        right = right,
                        bottom = bottom,
                        centerX = centerX,
                        centerY = centerY,
                        zoom = zoom,
                    ).y
                    drawText(
                        textLayoutResult = layout,
                        topLeft = Offset(
                            x = left - layout.size.width - 6.dp.toPx(),
                            y = y - layout.size.height / 2f,
                        ),
                    )
                }
            }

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
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Pinch to zoom · Drag to pan",
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "Reset zoom",
                style = MaterialTheme.typography.labelMedium,
                color = if (zoom > 1f) {
                    scheme.primary
                } else {
                    scheme.onSurfaceVariant.copy(alpha = 0.38f)
                },
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = zoom > 1f, onClick = resetZoom)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

private fun snapToPixel(value: Float): Float =
    value.roundToInt().toFloat() + 0.5f

private fun chartOffset(
    x: Float,
    y: Float,
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    centerX: Float,
    centerY: Float,
    zoom: Float,
): Offset {
    val plotWidth = (right - left).coerceAtLeast(1f)
    val plotHeight = (bottom - top).coerceAtLeast(1f)
    val halfSpan = HALF_RATING_RANGE / zoom
    val span = halfSpan * 2f
    val minX = centerX - halfSpan
    val minY = centerY - halfSpan
    val screenX = left + ((x - minX) / span) * plotWidth
    val screenY = bottom - ((y - minY) / span) * plotHeight
    return Offset(screenX, screenY)
}

private fun transformViewport(
    zoom: Float,
    centerX: Float,
    centerY: Float,
    centroid: Offset,
    pan: Offset,
    gestureZoom: Float,
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
): ChartViewport {
    val plotWidth = (right - left).coerceAtLeast(1f)
    val plotHeight = (bottom - top).coerceAtLeast(1f)
    val oldSpan = RATING_RANGE / zoom
    val oldHalf = oldSpan / 2f
    val focalX = (centerX - oldHalf) + ((centroid.x - left) / plotWidth) * oldSpan
    val focalY = (centerY - oldHalf) + ((bottom - centroid.y) / plotHeight) * oldSpan
    val newZoom = (zoom * gestureZoom).coerceIn(1f, MAX_CHART_ZOOM)
    val newSpan = RATING_RANGE / newZoom
    val newHalf = newSpan / 2f
    val targetX = centroid.x + pan.x
    val targetY = centroid.y + pan.y
    val newMinX = focalX - ((targetX - left) / plotWidth) * newSpan
    val newMinY = focalY - ((bottom - targetY) / plotHeight) * newSpan
    return ChartViewport(
        zoom = newZoom,
        centerX = (newMinX + newHalf).coerceIn(newHalf, RATING_RANGE - newHalf),
        centerY = (newMinY + newHalf).coerceIn(newHalf, RATING_RANGE - newHalf),
    )
}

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
