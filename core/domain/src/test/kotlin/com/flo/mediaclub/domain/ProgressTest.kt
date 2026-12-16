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
}
