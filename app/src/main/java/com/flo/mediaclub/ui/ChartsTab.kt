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
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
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
import com.flo.mediaclub.domain.ChartItem
import com.flo.mediaclub.domain.ChartMemberData
import com.flo.mediaclub.domain.ClubMemberRating
import com.flo.mediaclub.domain.ClubRatingComparison
import com.flo.mediaclub.domain.ClubRatingItem
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.RatingComparison
import com.flo.mediaclub.domain.RatingComparisonPoint
import com.flo.mediaclub.domain.ScoreAxis
import com.flo.mediaclub.domain.ScoresQuery
import com.flo.mediaclub.ui.components.MediaClubAnchoredDropdown
import com.flo.mediaclub.ui.components.MediaClubCard
import com.flo.mediaclub.ui.components.MediaClubDropdownFilterPill
import com.flo.mediaclub.ui.components.MediaClubTag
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

private const val AXIS_KEY_PROVIDER = "provider"
private const val AXIS_KEY_CLUB = "club"
private const val AXIS_KEY_MEMBER_PREFIX = "member:"

private data class ChartViewport(
    val zoom: Float,
    val centerX: Float,
    val centerY: Float,
)

private enum class AxisSlot { X, Y }

private enum class ChartKind(
    val label: String,
    val description: String,
    val personalLabel: String = label,
    val personalDescription: String = description,
    val availableInPersonal: Boolean = true,
) {
    RATINGS_SCATTER(
        label = "Ratings scatter",
        description = "Compares any two rating sources—provider, club average, or individual members—for items that have both.",
        personalDescription = "Compares your rating with the general rating for items that have both.",
    ),
    TASTE_MATRIX(
        label = "Member taste matrix",
        description = "Shows how closely each pair of members rates shared items, with smaller gaps meaning more similar taste.",
        availableInPersonal = false,
    ),
    MOST_DIVISIVE(
        label = "Most divisive items",
        description = "Ranks items with the widest rating gap between club members so you can spot the ones that split opinions.",
        availableInPersonal = false,
    ),
    CLUB_VS_PROVIDER(
        label = "Club vs public",
        description = "Shows which items the club rates higher or lower than the public by comparing club average with provider rating.",
        personalLabel = "You vs public",
        personalDescription = "Shows which items you rate higher or lower than the public by comparing your rating with the general rating.",
    ),
    MEMBER_VS_PUBLIC(
        label = "Members vs public",
        description = "Shows whether each member tends to rate items higher or lower than the public, averaged across items both have rated.",
        personalLabel = "Your rating vs public",
        personalDescription = "Shows whether you tend to rate items higher or lower than the public, averaged across items both you and the public have rated.",
    ),
    CLUB_PULSE(
        label = "Club pulse timeline",
        description = "Shows how many books, movies, and TV shows the club completed each month over the last six months.",
        personalLabel = "Your timeline",
        personalDescription = "Shows how many books, movies, and TV shows you completed each month over the last six months.",
    ),
    GENRE_COMPARISON(
        label = "Genre comparison",
        description = "Compares club-average and provider ratings by media type and genre, showing where the club agrees or disagrees with the public.",
        personalDescription = "Compares your average and general ratings by media type and genre, showing where you agree or disagree with the public.",
    ),
}

@Composable
internal fun ClubChartsTab(
    books: List<ClubBook>,
    members: List<Member>,
    onBookClick: (String) -> Unit,
    personal: Boolean = false,
) {
    var selectedMediaType by rememberSaveable { mutableStateOf<MediaType?>(null) }
    var selectedMemberId by rememberSaveable { mutableStateOf<String?>(null) }
    var showMediaMenu by remember { mutableStateOf(false) }
    var showMemberMenu by remember { mutableStateOf(false) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedChartName by rememberSaveable { mutableStateOf(ChartKind.RATINGS_SCATTER.name) }
    var showChartMenu by remember { mutableStateOf(false) }
    val defaultXAxis = if (personal) {
        ScoreAxis.MemberRating(PERSONAL_MEMBER_ID)
    } else {
        ScoreAxis.ClubAverage
    }
    var xAxisKey by rememberSaveable { mutableStateOf(axisKey(defaultXAxis)) }
    var yAxisKey by rememberSaveable { mutableStateOf(axisKey(ScoreAxis.ProviderRating)) }
    val availableCharts = remember(personal) {
        ChartKind.entries.filter { !personal || it.availableInPersonal }
    }
    val selectedChart = remember(selectedChartName, personal) {
        ChartKind.entries.firstOrNull { it.name == selectedChartName }
            ?.takeIf { !personal || it.availableInPersonal }
            ?: ChartKind.RATINGS_SCATTER
    }
    val chartLabel: (ChartKind) -> String = { if (personal) it.personalLabel else it.label }
    val chartDescription: (ChartKind) -> String = {
        if (personal) it.personalDescription else it.description
    }
    val xAxis = remember(xAxisKey, personal) {
        parseAxisKey(xAxisKey).takeUnless { personal && it == ScoreAxis.ClubAverage }
            ?: if (personal) ScoreAxis.MemberRating(PERSONAL_MEMBER_ID) else ScoreAxis.ClubAverage
    }
    val yAxis = remember(yAxisKey, personal) { parseAxisKey(yAxisKey) }
    val scoreItems = remember(books) {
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
        }
    }
    val filteredBooks = remember(books, selectedMediaType, selectedMemberId) {
        books.filter { book ->
            (selectedMediaType == null || book.mediaType == selectedMediaType) &&
                (selectedMemberId == null ||
                    book.participation[selectedMemberId]?.rating != null)
        }
    }
    val chartItems = remember(filteredBooks) {
        filteredBooks.map { book ->
            ChartItem(
                id = book.id,
                title = book.title,
                mediaType = book.mediaType,
                providerRating = book.providerRating,
                genres = book.genres,
                memberData = book.participation.map { (memberId, participation) ->
                    ChartMemberData(
                        memberId = memberId,
                        rating = participation.rating,
                        completed = participation.completed,
                        completedAt = participation.completedAt,
                    )
                },
            )
        }
    }
    val comparison = remember(scoreItems, selectedMediaType, selectedMemberId, xAxis, yAxis) {
        ClubRatingComparison.compare(
            items = scoreItems,
            query = ScoresQuery(
                mediaType = selectedMediaType,
                memberId = selectedMemberId,
                xAxis = xAxis,
                yAxis = yAxis,
            ),
        )
    }
    val selected = comparison.points.firstOrNull { it.id == selectedId }
    val selectedBook = selected?.let { point -> books.firstOrNull { it.id == point.id } }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MediaClubDropdownFilterPill(
                label = chartLabel(selectedChart),
                selected = true,
                expanded = showChartMenu,
                onExpandedChange = { showChartMenu = it },
                alignStart = true,
            ) {
                availableCharts.forEach { chart ->
                    DropdownMenuItem(
                        text = { Text(chartLabel(chart)) },
                        onClick = {
                            selectedChartName = chart.name
                            showChartMenu = false
                            selectedId = null
                        },
                    )
                }
            }
            MediaClubDropdownFilterPill(
                label = selectedMediaType?.let { mediaTypePluralLabel(it) } ?: "All media",
                selected = selectedMediaType != null,
                expanded = showMediaMenu,
                onExpandedChange = { showMediaMenu = it },
                alignStart = true,
            ) {
                DropdownMenuItem(
                    text = { Text("All media") },
                    onClick = {
                        selectedMediaType = null
                        selectedId = null
                        showMediaMenu = false
                    },
                )
                listOf(MediaType.BOOK, MediaType.MOVIE, MediaType.TV).forEach { type ->
                    DropdownMenuItem(
                        text = { Text(mediaTypePluralLabel(type)) },
                        onClick = {
                            selectedMediaType = type
                            selectedId = null
                            showMediaMenu = false
                        },
                    )
                }
            }
            if (!personal) {
                val selectedMemberName = members.firstOrNull { it.id == selectedMemberId }?.name
                MediaClubDropdownFilterPill(
                    label = selectedMemberName ?: "All Members",
                    selected = selectedMemberId != null,
                    expanded = showMemberMenu,
                    onExpandedChange = { showMemberMenu = it },
                    alignStart = true,
                ) {
                    DropdownMenuItem(
                        text = { Text("All Members") },
                        onClick = {
                            selectedMemberId = null
                            selectedId = null
                            showMemberMenu = false
                        },
                    )
                    members.forEach { member ->
                        DropdownMenuItem(
                            text = { Text(member.name) },
                            onClick = {
                                selectedMemberId = member.id
                                selectedId = null
                                showMemberMenu = false
                            },
                        )
                    }
                }
            }
        }
        Text(
            text = chartDescription(selectedChart),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        when (selectedChart) {
            ChartKind.RATINGS_SCATTER -> {
                if (comparison.totalCount > 0) {
                    Text(
                        text = scoresSummary(comparison, xAxis, yAxis, members, personal),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (comparison.points.isEmpty()) {
                    Text(
                        text = when {
                            books.isEmpty() -> if (personal) {
                                "No items in your library yet."
                            } else {
                                "No items in the Club Archive yet."
                            }
                            comparison.totalCount == 0 -> "No items match these filters."
                            else -> noComparableMessage(xAxis, yAxis, members, personal)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    MediaClubCard {
                        RatingScatterPlot(
                            comparison = comparison,
                            xAxis = xAxis,
                            yAxis = yAxis,
                            members = members,
                            personal = personal,
                            onXAxisChange = {
                                xAxisKey = axisKey(it)
                                selectedId = null
                            },
                            onYAxisChange = {
                                yAxisKey = axisKey(it)
                                selectedId = null
                            },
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
                            xAxis = xAxis,
                            yAxis = yAxis,
                            personal = personal,
                            onBookClick = onBookClick,
                        )
                    } else {
                        Text(
                            text = if (personal) {
                                "Tap a point to see its ratings."
                            } else {
                                "Tap a point to see its ratings and member scores."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            ChartKind.TASTE_MATRIX -> MemberTasteMatrixChart(chartItems, members)
            ChartKind.MOST_DIVISIVE -> MostDivisiveItemsChart(chartItems)
            ChartKind.CLUB_VS_PROVIDER -> ClubVsProviderChart(chartItems, personal)
            ChartKind.MEMBER_VS_PUBLIC -> MemberVsPublicChart(chartItems, members, personal)
            ChartKind.CLUB_PULSE -> ClubPulseTimelineChart(chartItems)
            ChartKind.GENRE_COMPARISON -> GenreComparisonChart(chartItems, personal)
        }
    }
}

@Composable
private fun RatingScatterPlot(
    comparison: RatingComparison,
    xAxis: ScoreAxis,
    yAxis: ScoreAxis,
    members: List<Member>,
    personal: Boolean,
    onXAxisChange: (ScoreAxis) -> Unit,
    onYAxisChange: (ScoreAxis) -> Unit,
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
    val xAxisTitle = axisTitle(xAxis, members, personal)
    val yAxisTitle = axisTitle(yAxis, members, personal)
    val options = remember(members, personal) { scoreAxisOptions(members, personal) }
    var openAxis by remember { mutableStateOf<AxisSlot?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MediaClubAnchoredDropdown(
                expanded = openAxis == AxisSlot.X,
                onExpandedChange = { expanded ->
                    openAxis = if (expanded) AxisSlot.X else null
                },
                trigger = {
                    Text(
                        text = xAxisTitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = scheme.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { openAxis = AxisSlot.X }
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                },
            ) {
                options.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(axisTitle(option, members, personal)) },
                        onClick = {
                            onXAxisChange(option)
                            openAxis = null
                        },
                    )
                }
            }
            Text(
                text = " vs ",
                style = MaterialTheme.typography.titleMedium,
                color = scheme.onSurfaceVariant,
            )
            MediaClubAnchoredDropdown(
                expanded = openAxis == AxisSlot.Y,
                onExpandedChange = { expanded ->
                    openAxis = if (expanded) AxisSlot.Y else null
                },
                trigger = {
                    Text(
                        text = yAxisTitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = scheme.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { openAxis = AxisSlot.Y }
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                },
            ) {
                options.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(axisTitle(option, members, personal)) },
                        onClick = {
                            onYAxisChange(option)
                            openAxis = null
                        },
                    )
                }
            }
        }
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(280.dp)
                .graphicsLayer()
                .semantics {
                    contentDescription = "Scatter plot of $xAxisTitle versus $yAxisTitle " +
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
                                x = point.x.toFloat(),
                                y = point.y.toFloat(),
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
                        x = point.x.toFloat(),
                        y = point.y.toFloat(),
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
            val xTitle = textMeasurer.measure(text = xAxisTitle, style = axisTitleStyle)
            drawText(
                textLayoutResult = xTitle,
                topLeft = Offset(
                    x = (left + right) / 2f - xTitle.size.width / 2f,
                    y = size.height - xTitle.size.height - 2.dp.toPx(),
                ),
            )
            val yTitle = textMeasurer.measure(text = yAxisTitle, style = axisTitleStyle)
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
            Box(
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = zoom > 1f, onClick = resetZoom),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "Reset zoom",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (zoom > 1f) {
                        scheme.primary
                    } else {
                        scheme.onSurfaceVariant.copy(alpha = 0.38f)
                    },
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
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
internal fun MediaTypeLegend() {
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
    xAxis: ScoreAxis,
    yAxis: ScoreAxis,
    personal: Boolean,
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
    val axisLines = if (xAxis == yAxis) {
        listOf(axisValueLine(xAxis, point.x, point, members, personal))
    } else {
        listOf(
            axisValueLine(xAxis, point.x, point, members, personal),
            axisValueLine(yAxis, point.y, point, members, personal),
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
                axisLines.forEach { line ->
                    Text(
                        text = line,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
        if (!personal && orderedRatings.isNotEmpty()) {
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

internal fun mediaTypeColor(type: MediaType, scheme: androidx.compose.material3.ColorScheme): Color =
    when (type) {
        MediaType.BOOK -> scheme.primary
        MediaType.MOVIE -> scheme.secondary
        MediaType.TV -> scheme.tertiary
    }

private fun axisKey(axis: ScoreAxis): String = when (axis) {
    ScoreAxis.ProviderRating -> AXIS_KEY_PROVIDER
    ScoreAxis.ClubAverage -> AXIS_KEY_CLUB
    is ScoreAxis.MemberRating -> "$AXIS_KEY_MEMBER_PREFIX${axis.memberId}"
}

private fun parseAxisKey(key: String): ScoreAxis = when {
    key == AXIS_KEY_PROVIDER -> ScoreAxis.ProviderRating
    key == AXIS_KEY_CLUB -> ScoreAxis.ClubAverage
    key.startsWith(AXIS_KEY_MEMBER_PREFIX) ->
        ScoreAxis.MemberRating(key.removePrefix(AXIS_KEY_MEMBER_PREFIX))
    else -> ScoreAxis.ClubAverage
}

private fun scoreAxisOptions(members: List<Member>, personal: Boolean): List<ScoreAxis> = buildList {
    add(ScoreAxis.ProviderRating)
    if (!personal) add(ScoreAxis.ClubAverage)
    members.forEach { member -> add(ScoreAxis.MemberRating(member.id)) }
}

private fun memberName(members: List<Member>, memberId: String): String =
    members.firstOrNull { it.id == memberId }?.name ?: memberId

private fun axisTitle(
    axis: ScoreAxis,
    members: List<Member>,
    personal: Boolean,
): String = when (axis) {
    ScoreAxis.ProviderRating -> "General rating"
    ScoreAxis.ClubAverage -> if (personal) "Your rating" else "Club rating"
    is ScoreAxis.MemberRating ->
        if (personal) "Your rating" else "${memberName(members, axis.memberId)}'s rating"
}

private fun axisSentence(
    axis: ScoreAxis,
    members: List<Member>,
    personal: Boolean,
): String = when (axis) {
    ScoreAxis.ProviderRating -> "a general rating"
    ScoreAxis.ClubAverage -> if (personal) "your rating" else "a club rating"
    is ScoreAxis.MemberRating ->
        if (personal) "your rating" else "${memberName(members, axis.memberId)}'s rating"
}

private fun noComparableMessage(
    xAxis: ScoreAxis,
    yAxis: ScoreAxis,
    members: List<Member>,
    personal: Boolean,
): String {
    if (personal) {
        return "No items have both your rating and a general rating yet. " +
            "Rate an item and make sure it has a general rating to see it here."
    }
    return if (xAxis == ScoreAxis.ClubAverage && yAxis == ScoreAxis.ProviderRating) {
        "No items have both a club rating and a general rating yet. " +
            "Rate an item and make sure it has a general rating to see it here."
    } else {
        "No items have both ${axisSentence(xAxis, members, personal)} and " +
            "${axisSentence(yAxis, members, personal)} yet. " +
            "Rate items so they have both to see them here."
    }
}

private fun axisValueLine(
    axis: ScoreAxis,
    value: Double,
    point: RatingComparisonPoint,
    members: List<Member>,
    personal: Boolean,
): String = when (axis) {
    ScoreAxis.ProviderRating -> providerRatingLabel(
        mediaType = point.mediaType,
        value = value,
        count = point.providerRatingCount,
    ) ?: formatRating(value)
    ScoreAxis.ClubAverage ->
        if (personal) {
            "Your rating: ${formatRating(value)}"
        } else {
            "Club average: ${formatRating(value)} " +
                "(${point.clubRatingCount} ${if (point.clubRatingCount == 1) "rating" else "ratings"})"
        }
    is ScoreAxis.MemberRating ->
        if (personal) {
            "Your rating: ${formatRating(value)}"
        } else {
            "${memberName(members, axis.memberId)}: ${formatRating(value)}"
        }
}

private fun scoresSummary(
    comparison: RatingComparison,
    xAxis: ScoreAxis,
    yAxis: ScoreAxis,
    members: List<Member>,
    personal: Boolean,
): String {
    val parts = mutableListOf("${comparison.comparableCount} comparable")
    if (comparison.withoutXRatingCount > 0) {
        parts += "${comparison.withoutXRatingCount} without ${axisSentence(xAxis, members, personal)}"
    }
    if (xAxis != yAxis && comparison.withoutYRatingCount > 0) {
        parts += "${comparison.withoutYRatingCount} without ${axisSentence(yAxis, members, personal)}"
    }
    return parts.joinToString(" · ")
}

internal fun formatRating(value: Double): String {
    val tenths = (value * 10.0).roundToInt()
    return String.format(Locale.US, "%.1f", tenths / 10.0)
}
