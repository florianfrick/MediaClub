package com.flo.mediaclub.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ProgressTest {
    @Test
    fun `percent is rounded to a whole number`() {
        assertEquals(85, Progress.Tracked(ProgressMethod.PAGES, 340, 400).percent)
    }

    @Test
    fun `percent rounds rather than truncating`() {
        assertEquals(33, Progress.Tracked(ProgressMethod.PAGES, 1, 3).percent)
    }

    @Test
    fun `untouched progress is zero percent`() {
        assertEquals(0, Progress.Tracked(ProgressMethod.CHAPTERS, 0, 12).percent)
    }

    @Test
    fun `finishing is one hundred percent`() {
        assertEquals(100, Progress.Tracked(ProgressMethod.CHAPTERS, 12, 12).percent)
    }

    @Test
    fun `total must be positive`() {
        assertThrows(IllegalArgumentException::class.java) {
            Progress.Tracked(ProgressMethod.PAGES, 0, 0)
        }
    }

    @Test
    fun `current must not be negative`() {
        assertThrows(IllegalArgumentException::class.java) {
            Progress.Tracked(ProgressMethod.PAGES, -1, 400)
        }
    }

    @Test
    fun `current must not exceed total`() {
        assertThrows(IllegalArgumentException::class.java) {
            Progress.Tracked(ProgressMethod.PAGES, 401, 400)
        }
    }

    @Test
    fun `only a tracked member at the last unit is full`() {
        assertTrue(Progress.Tracked(ProgressMethod.PAGES, 400, 400).isFull)
        assertFalse(Progress.Tracked(ProgressMethod.PAGES, 399, 400).isFull)
        assertFalse(Progress.Untracked.isFull)
    }

    @Test
    fun `restart keeps method and total`() {
        val restarted = Progress.Tracked(ProgressMethod.CHAPTERS, 9, 12).restarted()

        assertEquals(Progress.Tracked(ProgressMethod.CHAPTERS, 0, 12), restarted)
    }

    @Test
    fun `restart leaves untracked progress untracked`() {
        assertEquals(Progress.Untracked, Progress.Untracked.restarted())
    }

    @Test
    fun `finishing keeps method and total`() {
        val finished = Progress.Tracked(ProgressMethod.CHAPTERS, 4, 12).finished()

        assertEquals(Progress.Tracked(ProgressMethod.CHAPTERS, 12, 12), finished)
    }

    @Test
    fun `finishing leaves untracked progress untracked`() {
        assertEquals(Progress.Untracked, Progress.Untracked.finished())
    }

    @Test
    fun `watched progress is binary and normalizes to zero or one hundred`() {
        assertEquals(0, Progress.Tracked(ProgressMethod.WATCHED, 0, 1).percent)
        assertEquals(100, Progress.Tracked(ProgressMethod.WATCHED, 1, 1).percent)
        assertThrows(IllegalArgumentException::class.java) {
            Progress.Tracked(ProgressMethod.WATCHED, 1, 2)
        }
        assertThrows(IllegalArgumentException::class.java) {
            Progress.Tracked(ProgressMethod.WATCHED, 2, 1)
        }
    }

    @Test
    fun `season and episode progress normalize like book units`() {
        assertEquals(38, Progress.Tracked(ProgressMethod.SEASONS, 3, 8).percent)
        assertEquals(19, Progress.Tracked(ProgressMethod.EPISODES, 12, 62).percent)
    }

    @Test
    fun `progress methods are restricted by media type`() {
        assertEquals(
            setOf(ProgressMethod.PAGES, ProgressMethod.CHAPTERS),
            ProgressRules.methodsFor(MediaType.BOOK),
        )
        assertEquals(setOf(ProgressMethod.WATCHED), ProgressRules.methodsFor(MediaType.MOVIE))
        assertEquals(
            setOf(ProgressMethod.SEASONS, ProgressMethod.EPISODES),
            ProgressRules.methodsFor(MediaType.TV),
        )
        assertTrue(ProgressRules.allows(MediaType.MOVIE, ProgressMethod.WATCHED))
        assertFalse(ProgressRules.allows(MediaType.MOVIE, ProgressMethod.PAGES))
        assertFalse(ProgressRules.allows(MediaType.BOOK, ProgressMethod.SEASONS))
        assertTrue(ProgressRules.allows(MediaType.TV, ProgressMethod.EPISODES))
    }
}
