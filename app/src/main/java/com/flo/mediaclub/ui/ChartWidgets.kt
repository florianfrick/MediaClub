package com.flo.mediaclub.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.data.Member
import com.flo.mediaclub.domain.ChartItem
import com.flo.mediaclub.domain.ClubCharts
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.ui.components.MediaClubCard
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

@Composable
private fun ChartEmptyCard(message: String) {
    MediaClubCard {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun MemberTasteMatrixChart(items: List<ChartItem>, members: List<Member>) {
    if (members.isEmpty()) {
        ChartEmptyCard("Add club members to compare their ratings.")
        return
    }
    val memberIds = remember(members) { members.map { it.id } }
    val matrix = remember(items, memberIds) { ClubCharts.tasteMatrix(items, memberIds) }
    val pairLookup = remember(matrix.pairs) {
        buildMap {
            matrix.pairs.forEach { pair ->
                put(pair.memberA to pair.memberB, pair)
                put(pair.memberB to pair.memberA, pair)
            }
        }
    }
    val summaryById = remember(matrix.summaries) { matrix.summaries.associateBy { it.memberId } }
    val scheme = MaterialTheme.colorScheme
    val cellWidth = 58.dp
    val rowHeight = 46.dp
    val labelWidth = 84.dp
    val headerHeight = 38.dp
    val scroll = rememberScrollState()

    MediaClubCard {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(scroll),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Spacer(Modifier.width(labelWidth))
                        members.forEach { member ->
                            Box(
                                modifier = Modifier
                                    .width(cellWidth)
                                    .height(headerHeight),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = member.name,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                    members.forEach { rowMember ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Box(
                                modifier = Modifier.width(labelWidth),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                Text(
                                    text = rowMember.name,
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            members.forEach { colMember ->
                                val diagonal = rowMember.id == colMember.id
                                val pair = pairLookup[rowMember.id to colMember.id]
                                val gap = pair?.averageGap
                                val shared = pair?.sharedCount ?: 0
                                val similarity = if (gap != null) {
                                    (1.0 - gap / 10.0).coerceIn(0.0, 1.0)
                                } else {
                                    0.0
                                }
                                val background = when {
                                    diagonal -> scheme.surfaceContainerHigh
                                    gap != null -> scheme.primary.copy(
                                        alpha = (0.10f + 0.55f * similarity.toFloat()),
                                    )
                                    else -> scheme.surfaceContainerHigh
                                }
                                val contentColor = if (!diagonal && gap != null && similarity > 0.65) {
                                    scheme.onPrimary
                                } else {
                                    scheme.onSurface
                                }
                                Column(
                                    modifier = Modifier
                                        .width(cellWidth)
                                        .height(rowHeight)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(background)
                                        .padding(3.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                ) {
                                    if (diagonal) {
                                        val average = summaryById[rowMember.id]?.averageRating
                                        Text(
                                            text = average?.let(::formatRating) ?: "—",
                                            style = MaterialTheme.typography.labelMedium,
                                        )
                                    } else if (gap != null) {
                                        Text(
                                            text = formatRating(gap),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = contentColor,
                                        )
                                        Text(
                                            text = shared.toString(),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = contentColor.copy(alpha = 0.8f),
                                            maxLines = 1,
                                        )
                                    } else {
                                        Text(
                                            text = "—",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = scheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Text(
                text = "Cells show average rating gap over shared items (count below); diagonal shows each member's average rating.",
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun MostDivisiveItemsChart(items: List<ChartItem>) {
    val rows = remember(items) { ClubCharts.mostDivisive(items) }
    if (rows.isEmpty()) {
        ChartEmptyCard("Need at least two member ratings on an item to show divisiveness.")
        return
    }
    val scheme = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        MediaClubCard {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                rows.forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = row.title,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${formatRating(row.minRating)}–${formatRating(row.maxRating)} range · " +
                                    "${row.ratingCount} ratings",
                                style = MaterialTheme.typography.labelSmall,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .width(96.dp)
                                .height(10.dp)
                                .clip(RoundedCornerShape(50))
                                .background(scheme.surfaceContainerHighest),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth((row.spread / 10.0).toFloat().coerceIn(0.04f, 1f))
                                    .background(mediaTypeColor(row.mediaType, scheme)),
                            )
                        }
                        Text(
                            text = formatRating(row.spread),
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.width(36.dp),
                            textAlign = TextAlign.End,
                        )
                    }
                }
            }
        }
        MediaTypeLegend()
    }
}

@Composable
internal fun ClubVsProviderChart(items: List<ChartItem>, personal: Boolean = false) {
    val rows = remember(items) { ClubCharts.clubVsProvider(items) }
    if (rows.isEmpty()) {
        ChartEmptyCard(
            if (personal) {
                "Need items with both your rating and a general rating."
            } else {
                "Need items with both a club rating and a general rating."
            },
        )
        return
    }
    val shown = remember(rows) {
        if (rows.size <= 10) rows else rows.take(5) + rows.takeLast(5)
    }
    val scheme = MaterialTheme.colorScheme
    MediaClubCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            shown.forEach { row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = row.title,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1.1f),
                    )
                    Canvas(
                        modifier = Modifier
                            .weight(1f)
                            .height(24.dp),
                    ) {
                        val middle = size.width / 2f
                        val centerY = size.height / 2f
                        drawLine(
                            color = scheme.outlineVariant,
                            start = Offset(middle, 2.dp.toPx()),
                            end = Offset(middle, size.height - 2.dp.toPx()),
                            strokeWidth = 1.dp.toPx(),
                        )
                        val fraction = (abs(row.delta) / 10.0).toFloat().coerceIn(0f, 1f)
                        val endX = if (row.delta >= 0.0) {
                            middle + fraction * middle
                        } else {
                            middle - fraction * middle
                        }
                        drawLine(
                            color = if (row.delta >= 0.0) scheme.primary else scheme.tertiary,
                            start = Offset(middle, centerY),
                            end = Offset(endX, centerY),
                            strokeWidth = 10.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                    }
                    Text(
                        text = (if (row.delta >= 0.0) "+" else "−") + formatRating(abs(row.delta)),
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.width(40.dp),
                        textAlign = TextAlign.End,
                    )
                }
            }
            if (rows.size > shown.size) {
                Text(
                    text = if (personal) {
                        "Showing your 5 biggest favorites and 5 biggest public favorites."
                    } else {
                        "Showing the 5 biggest club favorites and 5 biggest public favorites."
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
internal fun MemberVsPublicChart(
    items: List<ChartItem>,
    members: List<Member>,
    personal: Boolean = false,
) {
    val memberIds = remember(members) { members.map { it.id } }
    val rows = remember(items, memberIds) { ClubCharts.memberVsPublic(items, memberIds) }
    if (rows.isEmpty()) {
        ChartEmptyCard(
            if (personal) {
                "Need items you rated that also have a general rating."
            } else {
                "Need items rated by club members that also have a general rating."
            },
        )
        return
    }
    val nameById = remember(members) { members.associate { it.id to it.name } }
    val maxAbsDelta = remember(rows) { rows.maxOf { abs(it.delta) }.coerceAtLeast(1.0) }
    val scheme = MaterialTheme.colorScheme

    MediaClubCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Spacer(Modifier.width(104.dp))
                Box(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "More critical",
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.CenterStart),
                    )
                    Text(
                        text = "More positive",
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.CenterEnd),
                    )
                }
                Spacer(Modifier.width(48.dp))
            }
            rows.forEach { row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(
                        modifier = Modifier.width(104.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = nameById[row.memberId] ?: row.memberId,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${row.comparedCount} compared",
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                    Canvas(
                        modifier = Modifier
                            .weight(1f)
                            .height(24.dp),
                    ) {
                        val middle = size.width / 2f
                        val centerY = size.height / 2f
                        drawLine(
                            color = scheme.outlineVariant,
                            start = Offset(middle, 2.dp.toPx()),
                            end = Offset(middle, size.height - 2.dp.toPx()),
                            strokeWidth = 1.dp.toPx(),
                        )
                        val fraction = (abs(row.delta) / maxAbsDelta).toFloat().coerceIn(0f, 1f)
                        val endX = if (row.delta >= 0.0) {
                            middle + fraction * middle
                        } else {
                            middle - fraction * middle
                        }
                        if (fraction > 0f) {
                            drawLine(
                                color = if (row.delta >= 0.0) scheme.primary else scheme.tertiary,
                                start = Offset(middle, centerY),
                                end = Offset(endX, centerY),
                                strokeWidth = 10.dp.toPx(),
                                cap = StrokeCap.Round,
                            )
                        }
                    }
                    Text(
                        text = (if (row.delta >= 0.0) "+" else "−") + formatRating(abs(row.delta)),
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.width(48.dp),
                        textAlign = TextAlign.End,
                    )
                }
            }
        }
    }
}

@Composable
internal fun ClubPulseTimelineChart(items: List<ChartItem>) {
    val now = remember { Instant.now() }
    val months = remember(items, now) {
        ClubCharts.monthlyCompletions(items, now, months = 6, zone = ZoneId.systemDefault())
    }
    if (months.sumOf { it.totalCount } == 0) {
        ChartEmptyCard("No completions in the last six months yet.")
        return
    }
    val scheme = MaterialTheme.colorScheme
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = scheme.onSurfaceVariant)
    val monthFormatter = remember { DateTimeFormatter.ofPattern("MMM", Locale.getDefault()) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        MediaClubCard {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(250.dp)
                    .semantics {
                        contentDescription = "Stacked bar chart of monthly completions by media type for the last six months."
                    },
            ) {
                val left = 38.dp.toPx()
                val top = 22.dp.toPx()
                val right = size.width - 10.dp.toPx()
                val bottom = size.height - 36.dp.toPx()
                val plotWidth = (right - left).coerceAtLeast(1f)
                val plotHeight = (bottom - top).coerceAtLeast(1f)
                val maxTotal = months.maxOf { it.totalCount }.coerceAtLeast(1)
                val ticks = if (maxTotal <= 4) {
                    (0..maxTotal).toList()
                } else {
                    listOf(0, maxTotal / 2, maxTotal).distinct()
                }
                ticks.forEach { tick ->
                    val y = bottom - (tick.toFloat() / maxTotal) * plotHeight
                    drawLine(
                        color = scheme.outlineVariant,
                        start = Offset(left, y),
                        end = Offset(right, y),
                        strokeWidth = 1.dp.toPx(),
                    )
                    val layout = textMeasurer.measure(tick.toString(), labelStyle)
                    drawText(
                        textLayoutResult = layout,
                        topLeft = Offset(left - layout.size.width - 6.dp.toPx(), y - layout.size.height / 2f),
                    )
                }
                drawLine(scheme.outline, Offset(left, top), Offset(left, bottom), strokeWidth = 2f)
                drawLine(scheme.outline, Offset(left, bottom), Offset(right, bottom), strokeWidth = 2f)

                val slot = plotWidth / months.size
                val barWidth = slot * 0.55f
                months.forEachIndexed { index, month ->
                    val x = left + slot * index + (slot - barWidth) / 2f
                    var cursorY = bottom
                    listOf(
                        month.bookCount to mediaTypeColor(MediaType.BOOK, scheme),
                        month.movieCount to mediaTypeColor(MediaType.MOVIE, scheme),
                        month.tvCount to mediaTypeColor(MediaType.TV, scheme),
                    ).forEach { (count, color) ->
                        if (count <= 0) return@forEach
                        val segmentHeight = (count.toFloat() / maxTotal) * plotHeight
                        drawRect(
                            color = color,
                            topLeft = Offset(x, cursorY - segmentHeight),
                            size = Size(barWidth, segmentHeight),
                        )
                        cursorY -= segmentHeight
                    }
                    if (month.totalCount > 0) {
                        val countLayout = textMeasurer.measure(month.totalCount.toString(), labelStyle)
                        drawText(
                            textLayoutResult = countLayout,
                            topLeft = Offset(
                                x + barWidth / 2f - countLayout.size.width / 2f,
                                cursorY - countLayout.size.height - 2.dp.toPx(),
                            ),
                        )
                    }
                    val label = textMeasurer.measure(
                        month.yearMonth.format(monthFormatter),
                        labelStyle,
                    )
                    drawText(
                        textLayoutResult = label,
                        topLeft = Offset(
                            x = x + barWidth / 2f - label.size.width / 2f,
                            y = bottom + 8.dp.toPx(),
                        ),
                    )
                }
            }
        }
        MediaTypeLegend()
    }
}

@Composable
internal fun GenreComparisonChart(items: List<ChartItem>, personal: Boolean = false) {
    val rows = remember(items) { ClubCharts.ratingDumbbells(items) }
    if (rows.isEmpty()) {
        ChartEmptyCard(
            if (personal) {
                "Need items with both your rating and a general rating."
            } else {
                "Need items with both a club rating and a general rating."
            },
        )
        return
    }
    val scheme = MaterialTheme.colorScheme
    MediaClubCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(11.dp)
                            .clip(CircleShape)
                            .background(scheme.surface),
                        contentAlignment = Alignment.Center,
                    ) {
                        Canvas(Modifier.size(9.dp)) {
                            drawCircle(
                                color = scheme.onSurfaceVariant,
                                style = Stroke(1.5.dp.toPx()),
                            )
                        }
                    }
                    Text(
                        text = "General",
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(scheme.primary),
                    )
                    Text(
                        text = if (personal) "Your average" else "Club average",
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Spacer(Modifier.width(96.dp))
                Box(modifier = Modifier.weight(1f)) {
                    Text("0", style = MaterialTheme.typography.labelSmall, modifier = Modifier.align(Alignment.CenterStart))
                    Text("5", style = MaterialTheme.typography.labelSmall, modifier = Modifier.align(Alignment.Center))
                    Text("10", style = MaterialTheme.typography.labelSmall, modifier = Modifier.align(Alignment.CenterEnd))
                }
                Spacer(Modifier.width(38.dp))
            }
            rows.forEach { row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = row.label,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.width(96.dp),
                    )
                    Canvas(
                        modifier = Modifier
                            .weight(1f)
                            .height(24.dp),
                    ) {
                        val y = size.height / 2f
                        listOf(0f, 0.5f, 1f).forEach { fraction ->
                            drawLine(
                                color = scheme.outlineVariant,
                                start = Offset(size.width * fraction, 2.dp.toPx()),
                                end = Offset(size.width * fraction, size.height - 2.dp.toPx()),
                                strokeWidth = 1.dp.toPx(),
                            )
                        }
                        val providerX = (row.providerAverage / 10.0).toFloat().coerceIn(0f, 1f) * size.width
                        val clubX = (row.clubAverage / 10.0).toFloat().coerceIn(0f, 1f) * size.width
                        drawLine(
                            color = scheme.outline,
                            start = Offset(providerX, y),
                            end = Offset(clubX, y),
                            strokeWidth = 2.dp.toPx(),
                        )
                        drawCircle(
                            color = scheme.surface,
                            radius = 4.dp.toPx(),
                            center = Offset(providerX, y),
                        )
                        drawCircle(
                            color = scheme.onSurfaceVariant,
                            radius = 4.dp.toPx(),
                            center = Offset(providerX, y),
                            style = Stroke(1.5.dp.toPx()),
                        )
                        drawCircle(
                            color = scheme.primary,
                            radius = 5.dp.toPx(),
                            center = Offset(clubX, y),
                        )
                    }
                    val diff = row.clubAverage - row.providerAverage
                    Text(
                        text = (if (diff >= 0.0) "+" else "−") + formatRating(abs(diff)),
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.width(38.dp),
                        textAlign = TextAlign.End,
                    )
                }
            }
        }
    }
}
