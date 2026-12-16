package com.flo.mediaclub.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

class ActivityTest {
    private val added = Instant.parse("2026-03-01T18:00:00Z")

    @Test
    fun `a refreshed item stays ongoing inside its week`() {
        assertTrue(
            ActivityWindow.isOngoing(
                added,
                added.plus(Duration.ofDays(6)),
                ActivityWindow.AFTER_ACTIVITY,
            ),
        )
    }

    @Test
    fun `a refreshed item expires after a week`() {
        assertFalse(
            ActivityWindow.isOngoing(
                added,
                added.plus(Duration.ofDays(8)),
                ActivityWindow.AFTER_ACTIVITY,
            ),
        )
    }

    @Test
    fun `the expiry instant itself is no longer ongoing`() {
        assertFalse(
            ActivityWindow.isOngoing(
                added,
                added.plus(ActivityWindow.AFTER_ACTIVITY),
                ActivityWindow.AFTER_ACTIVITY,
            ),
        )
    }

    @Test
    fun `a new item lives for a month`() {
        assertTrue(
            ActivityWindow.isOngoing(
                added,
                added.plus(Duration.ofDays(29)),
                ActivityWindow.NEW_ITEM,
            ),
        )
        assertFalse(
            ActivityWindow.isOngoing(
                added,
                added.plus(ActivityWindow.NEW_ITEM),
                ActivityWindow.NEW_ITEM,
            ),
        )
    }
}
