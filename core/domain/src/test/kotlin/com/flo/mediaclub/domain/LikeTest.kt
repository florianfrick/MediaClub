package com.flo.mediaclub.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class LikeTest {
    private val completedAt = Instant.parse("2026-03-01T18:00:00Z")
    private val completed = Participation(
        progress = Progress.Tracked(ProgressMethod.WATCHED, 1, 1),
        completed = true,
        hasCompletedBefore = true,
        completionDates = listOf(completedAt),
    )
    private val inProgress = Participation(
        progress = Progress.Tracked(ProgressMethod.WATCHED, 0, 1),
    )

    @Test
    fun `liked defaults to neutral false`() {
        assertFalse(Participation().liked)
        assertFalse(inProgress.liked)
    }

    @Test
    fun `a completed item can be liked and returned to neutral`() {
        val liked = Likes.set(completed, true)
        assertTrue(liked.liked)
        assertEquals(completed.completionDates, liked.completionDates)
        assertTrue(liked.completed)

        val neutral = Likes.set(liked, false)
        assertFalse(neutral.liked)
        assertTrue(neutral.completed)
    }

    @Test
    fun `unfinished media cannot be liked`() {
        assertThrows(IllegalArgumentException::class.java) {
            Likes.set(inProgress, true)
        }
        assertFalse(inProgress.liked)
    }

    @Test
    fun `liked survives a reread and clearing progress`() {
        val liked = Likes.set(completed, true)

        val reread = Completion.editProgress(
            liked,
            Progress.Tracked(ProgressMethod.WATCHED, 0, 1),
        )
        assertFalse(reread.completed)
        assertTrue(reread.liked)

        val cleared = Completion.clearProgress(liked)
        assertFalse(cleared.completed)
        assertTrue(cleared.liked)

        val restarted = Completion.startReread(liked)
        assertFalse(restarted.completed)
        assertTrue(restarted.liked)
    }
}
