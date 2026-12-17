package com.flo.mediaclub.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class RatingTest {
    private val completedAt = Instant.parse("2026-03-01T18:00:00Z")
    private val completed = Participation(
        progress = Progress.Tracked(ProgressMethod.PAGES, 304, 304),
        completed = true,
        hasCompletedBefore = true,
        completionDates = listOf(completedAt),
    )
    private val inProgress = Participation(
        progress = Progress.Tracked(ProgressMethod.PAGES, 152, 304),
    )

    @Test
    fun `ratings accept zero through ten with one decimal place`() {
        assertEquals(0, Rating.of(0.0).tenths)
        assertEquals(85, Rating.of(8.5).tenths)
        assertEquals(8.5, Rating.of(8.5).value, 0.0)
        assertEquals(100, Rating.of(10.0).tenths)
        assertEquals(Rating.of(8.3), Rating.parse(" 8.3 "))
        assertEquals(Rating.of(10.0), Rating.parse("10"))
    }

    @Test
    fun `ratings reject out of range and extra decimal places`() {
        listOf(-0.1, 10.1, 11.0, 8.55, 8.123, Double.NaN, Double.POSITIVE_INFINITY).forEach { value ->
            assertThrows(IllegalArgumentException::class.java) { Rating.of(value) }
        }
        listOf("", "  ", "abc", "8.55", "11").forEach { raw ->
            assertThrows(IllegalArgumentException::class.java) { Rating.parse(raw) }
        }
        assertThrows(IllegalArgumentException::class.java) { Rating.fromTenths(-1) }
        assertThrows(IllegalArgumentException::class.java) { Rating.fromTenths(101) }
    }

    @Test
    fun `a completed item can be rated and the rating cleared`() {
        val rated = Ratings.set(completed, Rating.of(8.5))

        assertEquals(Rating.of(8.5), rated.rating)
        assertEquals(completed.completionDates, rated.completionDates)
        assertTrue(rated.completed)

        val cleared = Ratings.clear(rated)
        assertNull(cleared.rating)
        assertEquals(completed.completionDates, cleared.completionDates)
        assertTrue(cleared.completed)
    }

    @Test
    fun `unfinished media cannot be rated or cleared`() {
        assertThrows(IllegalArgumentException::class.java) {
            Ratings.set(inProgress, Rating.of(8.0))
        }
        assertThrows(IllegalArgumentException::class.java) {
            Ratings.clear(inProgress)
        }
        assertNull(inProgress.rating)
    }

    @Test
    fun `starting a new read keeps the rating and history`() {
        val rated = Ratings.set(completed, Rating.of(9.0))

        val reread = Completion.editProgress(rated, Progress.Tracked(ProgressMethod.PAGES, 10, 304))

        assertFalse(reread.completed)
        assertEquals(Rating.of(9.0), reread.rating)
        assertEquals(completed.completionDates, reread.completionDates)
        assertEquals(3, reread.displayPercent)
    }

    @Test
    fun `marking complete again after a reread keeps the previous rating`() {
        val rated = Ratings.set(completed, Rating.of(9.0))
        val reread = Completion.editProgress(rated, Progress.Tracked(ProgressMethod.PAGES, 10, 304))

        val finishedAgain = Completion.markComplete(reread, completedAt.plusSeconds(3600))

        assertEquals(Rating.of(9.0), finishedAgain.rating)
        assertEquals(2, finishedAgain.completionDates.size)
    }
}
