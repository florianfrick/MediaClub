package com.flo.mediaclub.domain

import java.time.Duration
import java.time.Instant

/**
 * Item activity windows. The window is a timestamp on the item that member
 * actions refresh and time expires, so it needs no scheduled cleanup and does
 * not depend on whether the acting member is still active.
 */
object ActivityWindow {
    /** A newly added item starts here. */
    val NEW_ITEM: Duration = Duration.ofDays(30)

    /** Any qualifying action refreshes the window to this. */
    val AFTER_ACTIVITY: Duration = Duration.ofDays(7)

    /** Ongoing until the window runs out; the instant of expiry is already stale. */
    fun isOngoing(lastActivityAt: Instant, now: Instant, window: Duration): Boolean =
        now.isBefore(lastActivityAt.plus(window))
}

/**
 * One item's activity window: when a member last acted on it and how long it
 * stays ongoing. A new item gets [ActivityWindow.NEW_ITEM]; a qualifying
 * member action refreshes the window to [ActivityWindow.AFTER_ACTIVITY].
 */
data class ItemActivity(
    val lastActivityAt: Instant,
    val window: Duration = ActivityWindow.NEW_ITEM,
) {
    fun isOngoing(now: Instant): Boolean =
        ActivityWindow.isOngoing(lastActivityAt, now, window)

    /** Records a qualifying action at [at], refreshing the window to seven days. */
    fun refreshed(at: Instant): ItemActivity =
        ItemActivity(lastActivityAt = at, window = ActivityWindow.AFTER_ACTIVITY)
}
