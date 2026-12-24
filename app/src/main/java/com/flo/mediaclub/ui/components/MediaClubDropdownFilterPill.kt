package com.flo.mediaclub.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import kotlin.math.roundToInt

/**
 * Anchors a scrollable dropdown menu strictly below [trigger]. The menu height
 * is capped to the space remaining below the anchor in the current window so
 * long lists scroll instead of flipping upward.
 */
@Composable
fun MediaClubAnchoredDropdown(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    trigger: @Composable () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val density = LocalDensity.current
    val windowHeightPx = LocalWindowInfo.current.containerSize.height
    var anchorBottomPx by remember { mutableIntStateOf(0) }
    val marginPx = with(density) { 8.dp.roundToPx() }
    val verticalPaddingPx = with(density) { 8.dp.roundToPx() }
    val minContentHeightPx = with(density) { 48.dp.roundToPx() }
    val maxContentHeight = if (windowHeightPx > 0 && anchorBottomPx > 0) {
        val availablePx = (
            windowHeightPx - anchorBottomPx - marginPx - verticalPaddingPx * 2
            ).coerceAtLeast(minContentHeightPx)
        with(density) { availablePx.toDp() }
    } else {
        280.dp
    }
    val positionProvider = remember(density) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize,
            ): IntOffset {
                val margin = with(density) { 8.dp.roundToPx() }
                val maxX = (windowSize.width - popupContentSize.width - margin)
                    .coerceAtLeast(margin)
                val x = anchorBounds.left.coerceIn(margin, maxX)
                return IntOffset(x, anchorBounds.bottom)
            }
        }
    }

    Box(
        modifier = modifier.onGloballyPositioned { coordinates ->
            val bottom = coordinates.boundsInWindow().bottom.roundToInt()
            if (bottom != anchorBottomPx) {
                anchorBottomPx = bottom
            }
        },
    ) {
        trigger()
        if (expanded) {
            val scrollState = rememberScrollState()
            Popup(
                onDismissRequest = { onExpandedChange(false) },
                popupPositionProvider = positionProvider,
                properties = PopupProperties(focusable = true),
            ) {
                Surface(
                    shape = MenuDefaults.shape,
                    color = MenuDefaults.containerColor,
                    tonalElevation = MenuDefaults.TonalElevation,
                    shadowElevation = MenuDefaults.ShadowElevation,
                ) {
                    Column(
                        modifier = Modifier
                            .padding(vertical = 8.dp)
                            .width(IntrinsicSize.Max)
                            .heightIn(max = maxContentHeight)
                            .verticalScroll(scrollState),
                        content = content,
                    )
                }
            }
        }
    }
}

/**
 * Filter pill that opens a scrollable menu anchored strictly below the button.
 */
@Composable
fun MediaClubDropdownFilterPill(
    label: String,
    selected: Boolean,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    fillWidth: Boolean = false,
    alignStart: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    MediaClubAnchoredDropdown(
        expanded = expanded,
        onExpandedChange = onExpandedChange,
        modifier = modifier,
        trigger = {
            MediaClubFilterPill(
                label = label,
                selected = selected,
                onClick = { onExpandedChange(true) },
                modifier = if (fillWidth) Modifier.fillMaxWidth() else Modifier,
                shape = RoundedCornerShape(10.dp),
                fillWidth = fillWidth,
                alignStart = alignStart,
                showDropdownArrow = true,
            )
        },
        content = content,
    )
}
