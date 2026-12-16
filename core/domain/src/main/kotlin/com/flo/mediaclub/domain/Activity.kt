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
