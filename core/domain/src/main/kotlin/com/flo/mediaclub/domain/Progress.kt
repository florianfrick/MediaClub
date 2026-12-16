package com.flo.mediaclub.domain

import kotlin.math.roundToInt

/** How a member measures progress. Each member picks their own method per item. */
enum class ProgressMethod { PAGES, CHAPTERS }

/**
 * A member's position through one item, in that member's own units.
 *
 * Untracked progress is [Untracked], never a zero value: a member who does not
 * track progress is not "0% through", they simply have nothing to show.
 */
sealed interface Progress {
    data object Untracked : Progress

    data class Tracked(
        val method: ProgressMethod,
        val current: Int,
        val total: Int,
    ) : Progress {
        init {
            require(total > 0) { "total must be positive, was $total" }
            require(current >= 0) { "current must not be negative, was $current" }
            require(current <= total) { "current must not exceed total" }
        }

        /** Rounded to a whole percent, the value other members see. */
        val percent: Int
            get() = ((current * 100.0) / total).roundToInt()
    }
}

/** True when a tracked member has reached the last page or chapter. */
val Progress.isFull: Boolean
    get() = when (this) {
        Progress.Untracked -> false
        is Progress.Tracked -> current == total
    }

/** The same method and total, back at the beginning. Untracked stays untracked. */
fun Progress.restarted(): Progress = when (this) {
    Progress.Untracked -> Progress.Untracked
    is Progress.Tracked -> copy(current = 0)
}

/** Jumped to the last page or chapter, keeping the member's method and total. */
fun Progress.finished(): Progress = when (this) {
    Progress.Untracked -> Progress.Untracked
    is Progress.Tracked -> copy(current = total)
}
