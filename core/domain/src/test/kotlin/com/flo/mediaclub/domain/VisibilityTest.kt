package com.flo.mediaclub.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

class VisibilityTest {
    private val now = Instant.parse("2026-03-20T18:00:00Z")
    private val open = ItemActivity(lastActivityAt = now.minus(Duration.ofDays(2)))
    private val stale = ItemActivity(
        lastActivityAt = now.minus(Duration.ofDays(10)),
        window = ActivityWindow.AFTER_ACTIVITY,
    )

    private data class Row(
        val id: String,
        val activity: ItemActivity,
        val viewer: Participation?,
    )

    @Test
    fun `hiding and unhiding toggles the private flag`() {
        val hidden = ItemVisibility.setHidden(Participation(), true)
        assertTrue(hidden.hidden)
        assertFalse(hidden.skipped)
        assertEquals(Participation(), ItemVisibility.setHidden(hidden, false))
    }

    @Test
    fun `skipping and undoing toggles the visible flag`() {
        val skipped = ItemVisibility.setSkipped(Participation(), true)
        assertTrue(skipped.skipped)
        assertFalse(skipped.hidden)
        assertEquals(Participation(), ItemVisibility.setSkipped(skipped, false))
    }

    @Test
    fun `a completed item cannot be marked as intending to skip`() {
        val completed = Participation(
            progress = Progress.Tracked(ProgressMethod.PAGES, 300, 300),
            completed = true,
            completedAt = now,
        )

        val attempted = ItemVisibility.setSkipped(completed, true)
        assertFalse(attempted.skipped)
        assertEquals(completed, attempted)
        assertEquals(100, attempted.displayPercent)
        assertFalse(OngoingView.showsIntendingToSkip(attempted))

        val legacy = completed.copy(skipped = true)
        assertEquals(100, legacy.displayPercent)
        assertFalse(OngoingView.showsIntendingToSkip(legacy))
    }

    @Test
    fun `skip is allowed for books and shows but not movies`() {
        assertTrue(ItemVisibility.allowsSkip(MediaType.BOOK))
        assertTrue(ItemVisibility.allowsSkip(MediaType.TV))
        assertFalse(ItemVisibility.allowsSkip(MediaType.MOVIE))
    }

    @Test
    fun `hidden is only exposed to its owner`() {
        val hidden = Participation(hidden = true)

        assertEquals(true, ItemVisibility.hiddenForViewer(hidden, ownerId = "alex", viewerId = "alex"))
        assertNull(ItemVisibility.hiddenForViewer(hidden, ownerId = "alex", viewerId = "maya"))

        val visible = Participation(hidden = false)
        assertEquals(false, ItemVisibility.hiddenForViewer(visible, ownerId = "alex", viewerId = "alex"))
        assertNull(ItemVisibility.hiddenForViewer(visible, ownerId = "alex", viewerId = "maya"))
    }

    @Test
    fun `a skipped member shows no percentage and intends to skip`() {
        val skipped = Participation(
            progress = Progress.Tracked(ProgressMethod.PAGES, 100, 300),
            skipped = true,
        )

        assertNull(skipped.displayPercent)
        assertTrue(OngoingView.showsIntendingToSkip(skipped))
        assertFalse(OngoingView.showsIntendingToSkip(Participation()))
    }

    @Test
    fun `ongoing excludes stale items and the caller's hidden items but keeps skipped ones`() {
        val rows = listOf(
            Row("open", open, Participation()),
            Row("stale", stale, Participation()),
            Row("hidden", open, Participation(hidden = true)),
            Row("skipped", open, Participation(skipped = true)),
        )

        val ongoing = OngoingView.filter(
            items = rows,
            now = now,
            activityOf = { it.activity },
            viewerParticipationOf = { it.viewer },
        )

        assertEquals(listOf("open", "skipped"), ongoing.map { it.id })
    }

    @Test
    fun `an item with no viewer participation stays ongoing while its window is open`() {
        assertTrue(OngoingView.isVisible(open, viewerParticipation = null, now = now))
        assertFalse(OngoingView.isVisible(stale, viewerParticipation = null, now = now))
    }

    @Test
    fun `hiding an item does not affect another member's ongoing view`() {
        val activity = open
        val alex = Participation(hidden = true)
        val maya = Participation()

        assertFalse(OngoingView.isVisible(activity, alex, now))
        assertTrue(OngoingView.isVisible(activity, maya, now))
    }

    @Test
    fun `the expiry instant is no longer ongoing`() {
        val activity = ItemActivity(
            lastActivityAt = now.minus(ActivityWindow.AFTER_ACTIVITY),
            window = ActivityWindow.AFTER_ACTIVITY,
        )

        assertFalse(OngoingView.isVisible(activity, null, now))
    }
}
