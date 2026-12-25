package com.flo.mediaclub.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MultiChoiceSegmentedButtonRow
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flo.mediaclub.R
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.ui.mediaTypePluralLabel
import com.flo.mediaclub.ui.theme.LocalMediaClubDarkTheme

/** Flat Editorial Carbon surface card with a 1 dp outline and no elevation. */
@Composable
fun MediaClubCard(
    modifier: Modifier = Modifier,
    contentPadding: Dp = 14.dp,
    verticalArrangement: Arrangement.Vertical = Arrangement.spacedBy(8.dp),
    onClick: (() -> Unit)? = null,
    toggleState: Boolean? = null,
    onToggle: ((Boolean) -> Unit)? = null,
    containerColor: Color? = null,
    contentColor: Color? = null,
    borderColor: Color? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val interactionModifier = when {
        toggleState != null -> Modifier.toggleable(
            value = toggleState,
            enabled = onToggle != null,
            role = Role.Switch,
            onValueChange = { enabled -> onToggle?.invoke(enabled) },
        )
        onClick != null -> Modifier.clickable(role = Role.Button, onClick = onClick)
        else -> Modifier
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = containerColor ?: scheme.surface,
        contentColor = contentColor ?: scheme.onSurface,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        border = BorderStroke(1.dp, borderColor ?: scheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier
                .then(interactionModifier)
                .fillMaxWidth()
                .padding(contentPadding),
            verticalArrangement = verticalArrangement,
            content = content,
        )
    }
}

/** Compact editorial tag for genres, privacy, statuses, and other metadata. */
@Composable
fun MediaClubTag(
    text: String,
    modifier: Modifier = Modifier,
    containerColor: Color? = null,
    contentColor: Color? = null,
    borderColor: Color? = null,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = containerColor ?: scheme.surfaceContainerHigh,
        contentColor = contentColor ?: scheme.onSurfaceVariant,
        border = BorderStroke(1.dp, borderColor ?: scheme.outlineVariant),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

/**
 * Editorial filter pill: brick primary when selected, outlined neutral when not.
 * Pills are identified by their selection state for accessibility; action
 * pills without selection state belong in [MediaClubPillButton].
 */
@Composable
fun MediaClubFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = RoundedCornerShape(50),
    fillWidth: Boolean = false,
    alignStart: Boolean = false,
    showDropdownArrow: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    val contentAlignment = if (alignStart) Alignment.CenterStart else Alignment.Center
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(shape)
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.Checkbox,
                onClick = onClick,
            )
            .alpha(if (enabled) 1f else 0.38f),
        contentAlignment = contentAlignment,
    ) {
        Box(
            modifier = Modifier
                .then(if (fillWidth) Modifier.fillMaxWidth() else Modifier)
                .clip(shape)
                .background(if (selected) scheme.primary else scheme.surfaceContainerHigh)
                .border(
                    width = 1.dp,
                    color = if (selected) scheme.primary else scheme.outline,
                    shape = shape,
                )
                .padding(horizontal = 14.dp, vertical = 8.dp),
            contentAlignment = contentAlignment,
        ) {
            val labelColor = if (selected) scheme.onPrimary else scheme.onSurfaceVariant
            if (showDropdownArrow) {
                Row(
                    modifier = Modifier.then(if (fillWidth) Modifier.fillMaxWidth() else Modifier),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        color = labelColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = if (alignStart) TextAlign.Start else TextAlign.Center,
                        modifier = if (fillWidth) Modifier.weight(1f) else Modifier,
                    )
                    Text(
                        text = "▾",
                        style = MaterialTheme.typography.labelMedium,
                        color = labelColor,
                        maxLines = 1,
                    )
                }
            } else {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = labelColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Shared segmented-button colors with one explicit divider border color on both
 * selected and unselected segments, so every boundary draws a visible vertical
 * separator line regardless of which segment is selected.
 */
@Composable
private fun mediaClubSegmentedColors() = SegmentedButtonDefaults.colors(
    activeContainerColor = MaterialTheme.colorScheme.primary,
    activeContentColor = MaterialTheme.colorScheme.onPrimary,
    activeBorderColor = MaterialTheme.colorScheme.outline,
    inactiveContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    inactiveContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    inactiveBorderColor = MaterialTheme.colorScheme.outline,
    disabledActiveContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.38f),
    disabledActiveContentColor = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.38f),
    disabledActiveBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.38f),
    disabledInactiveContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.38f),
    disabledInactiveContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f),
    disabledInactiveBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.38f),
)

/**
 * Compact multi-choice media type selector shared by the meeting filter and
 * the club question editor. Every media type can be toggled independently;
 * callers decide how the selected set maps to their own filtering or scope.
 */
@Composable
fun MediaTypeSegmentedButton(
    selected: Set<MediaType>,
    onSelectionChange: (Set<MediaType>) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val options = MediaType.values()
    val colors = mediaClubSegmentedColors()

    MultiChoiceSegmentedButtonRow(
        modifier = modifier,
    ) {
        options.forEachIndexed { index, option ->
            val checked = option in selected
            SegmentedButton(
                checked = checked,
                onCheckedChange = { isChecked ->
                    if (enabled) {
                        onSelectionChange(
                            if (isChecked) selected + option else selected - option,
                        )
                    }
                },
                enabled = enabled,
                shape = SegmentedButtonDefaults.itemShape(
                    index = index,
                    count = options.size,
                ),
                icon = {},
                contentPadding = PaddingValues(0.dp),
                colors = colors,
                label = {
                    Text(
                        text = mediaTypePluralLabel(option),
                        style = MaterialTheme.typography.labelSmall.copy(
                            letterSpacing = 0.sp,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        }
    }
}

/**
 * Single-choice media type filter with an explicit All option (null selection)
 * for the Club Archive: `All | Books | Movies | TV shows` with vertical dividers.
 */
@Composable
fun MediaTypeFilterSegmentedButton(
    selected: MediaType?,
    onSelectionChange: (MediaType?) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val options: List<MediaType?> = listOf<MediaType?>(null) + MediaType.values()
    val colors = mediaClubSegmentedColors()

    SingleChoiceSegmentedButtonRow(modifier = modifier) {
        options.forEachIndexed { index, option ->
            SegmentedButton(
                selected = option == selected,
                onClick = { if (enabled) onSelectionChange(option) },
                enabled = enabled,
                shape = SegmentedButtonDefaults.itemShape(
                    index = index,
                    count = options.size,
                ),
                icon = {},
                contentPadding = PaddingValues(0.dp),
                colors = colors,
                label = {
                    Text(
                        text = option?.let { mediaTypePluralLabel(it) } ?: "All",
                        style = MaterialTheme.typography.labelSmall.copy(
                            letterSpacing = 0.sp,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        }
    }
}

/**
 * Flat pill action such as Questions, Save/Cancel, or filter/clear actions.
 * Pass null [iconRes] for text-only actions.
 */
@Composable
fun MediaClubPillButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconRes: Int? = null,
    primary: Boolean = false,
    enabled: Boolean = true,
    centered: Boolean = false,
    fillWidth: Boolean = false,
    contentColor: Color? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(50)
    val resolvedContentColor = contentColor ?: if (primary) scheme.onPrimary else scheme.onSurface
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .alpha(if (enabled) 1f else 0.38f),
        contentAlignment = if (centered) Alignment.Center else Alignment.CenterStart,
    ) {
        Row(
            modifier = Modifier
                .then(if (fillWidth) Modifier.fillMaxWidth() else Modifier)
                .clip(shape)
                .background(if (primary) scheme.primary else scheme.surfaceContainerHigh)
                .border(
                    width = 1.dp,
                    color = if (primary) scheme.primary else scheme.outline,
                    shape = shape,
                )
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (centered) {
                Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)
            } else {
                Arrangement.spacedBy(6.dp)
            },
        ) {
            iconRes?.let { icon ->
                Icon(
                    imageVector = ImageVector.vectorResource(icon),
                    contentDescription = null,
                    tint = contentColor ?: if (primary) scheme.onPrimary else scheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = resolvedContentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Heart toggle used on library cards and item detail. */
@Composable
fun MediaClubHeartButton(
    liked: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    likedContentDescription: String = "Liked",
    notLikedContentDescription: String = "Not liked",
) {
    val scheme = MaterialTheme.colorScheme
    val darkTheme = LocalMediaClubDarkTheme.current
    val shape = CircleShape
    val background = when {
        liked && darkTheme -> scheme.primary
        liked -> scheme.primaryContainer
        else -> scheme.surfaceContainerHigh
    }
    val borderColor = when {
        liked && darkTheme -> scheme.primary
        liked -> scheme.primary.copy(alpha = 0.5f)
        else -> scheme.outline
    }
    val iconTint = when {
        liked && darkTheme -> scheme.onPrimary
        liked -> scheme.primary
        else -> scheme.onSurfaceVariant
    }
    Box(
        modifier = modifier
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .size(48.dp)
            .clip(shape)
            .alpha(if (enabled) 1f else 0.38f),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(shape)
                .background(background)
                .border(1.dp, borderColor, shape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = ImageVector.vectorResource(
                    if (liked) R.drawable.favorite else R.drawable.favorite_border,
                ),
                contentDescription = if (liked) {
                    likedContentDescription
                } else {
                    notLikedContentDescription
                },
                tint = iconTint,
                modifier = Modifier.size(19.dp),
            )
        }
    }
}

/** Compact rating badge; becomes clickable when an edit handler is supplied. */
@Composable
fun MediaClubRatingBadge(
    text: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    muted: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(50)
    val interaction = if (onClick != null) {
        Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    } else {
        Modifier
    }
    val touchTarget = if (onClick != null) {
        Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
    } else {
        Modifier
    }
    Box(
        modifier = modifier
            .then(interaction)
            .then(touchTarget)
            .alpha(if (enabled) 1f else 0.38f),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .clip(shape)
                .background(scheme.surfaceContainerHigh)
                .border(1.dp, scheme.outline, shape)
                .padding(horizontal = 11.dp, vertical = 7.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                color = if (muted) {
                    scheme.onSurfaceVariant
                } else {
                    scheme.onSurface
                },
                maxLines = 1,
            )
        }
    }
}

/** Thin rounded progress track in the brand primary colour. */
@Composable
fun MediaClubProgressBar(
    progress: Float,
    modifier: Modifier = Modifier,
    height: Dp = 6.dp,
    color: Color = MaterialTheme.colorScheme.primary,
) {
    val scheme = MaterialTheme.colorScheme
    val clamped = progress.coerceIn(0f, 1f)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(50))
            .background(scheme.surfaceContainerHighest)
            .semantics { progressBarRangeInfo = ProgressBarRangeInfo(clamped, 0f..1f) },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(clamped)
                .fillMaxHeight()
                .background(color),
        )
    }
}
