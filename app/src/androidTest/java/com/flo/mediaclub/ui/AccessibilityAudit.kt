package com.flo.mediaclub.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import kotlin.math.roundToInt

/**
 * Shared Compose accessibility audit used by the deterministic visual tour and
 * the normal instrumentation suite.
 *
 * It checks every visible semantics root for clickable controls that have no
 * spoken label (content description, text, or editable text) and for touch
 * targets whose effective bounds are smaller than the 48dp Android minimum
 * after accounting for Compose's touch expansion. Controls partially clipped
 * by a scrolling viewport are skipped until scrolled fully into view.
 */
internal fun ComposeContentTestRule.accessibilityErrors(): List<String> {
    val density = density.density
    val errors = mutableListOf<String>()

    fun nodeDescription(node: SemanticsNode): String {
        val description = node.config.getOrNull(SemanticsProperties.ContentDescription)
            ?.joinToString(" / ")
            .orEmpty()
        val text = node.config.getOrNull(SemanticsProperties.Text)
            ?.joinToString(" / ") { it.text }
            .orEmpty()
        val editable = node.config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()
        val label = listOf(description, text, editable)
            .filter { it.isNotBlank() }
            .joinToString(" | ")
        return label.ifBlank { "<unlabeled #${node.id}>" }
    }

    fun visit(root: SemanticsNode, node: SemanticsNode) {
        val clickable = node.config.getOrNull(SemanticsActions.OnClick) != null
        val disabled = node.config.getOrNull(SemanticsProperties.Disabled) != null
        if (clickable && !disabled) {
            val description = node.config.getOrNull(SemanticsProperties.ContentDescription)
            val text = node.config.getOrNull(SemanticsProperties.Text)
            val editable = node.config.getOrNull(SemanticsProperties.EditableText)
            if (description.isNullOrEmpty() && text.isNullOrEmpty() && editable == null) {
                errors += "unlabeled clickable: ${nodeDescription(node)}"
            }

            val position = node.positionInRoot
            val unclippedWidth = node.size.width.toFloat()
            val unclippedHeight = node.size.height.toFloat()
            val outsideViewport =
                position.x < -0.5f ||
                    position.y < -0.5f ||
                    position.x + unclippedWidth > root.size.width + 0.5f ||
                    position.y + unclippedHeight > root.size.height + 0.5f
            val bounds = node.boundsInRoot
            val clippedByAncestor =
                bounds.width + 0.5f < unclippedWidth ||
                    bounds.height + 0.5f < unclippedHeight
            if (!outsideViewport && !clippedByAncestor) {
                val touch = node.touchBoundsInRoot
                val widthDp = touch.width / density
                val heightDp = touch.height / density
                val boundsWidthDp = bounds.width / density
                val boundsHeightDp = bounds.height / density
                if ((widthDp < 47.5f || heightDp < 47.5f) &&
                    (boundsWidthDp > 0.5f || boundsHeightDp > 0.5f)
                ) {
                    errors += "small touch target ${widthDp.roundToInt()}x${heightDp.roundToInt()}dp " +
                        "(bounds ${boundsWidthDp.roundToInt()}x${boundsHeightDp.roundToInt()}dp): " +
                        nodeDescription(node)
                }
            }
        }
        node.children.forEach { visit(root, it) }
    }

    onAllNodes(isRoot()).fetchSemanticsNodes().forEach { root -> visit(root, root) }
    return errors.distinct().sorted()
}
