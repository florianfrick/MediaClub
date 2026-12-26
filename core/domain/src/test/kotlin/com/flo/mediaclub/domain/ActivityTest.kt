package com.flo.mediaclub.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

class ActivityTest {
    private val start = Instant.parse("2026-03-01T18:00:00Z")

    @Test
    fun `recording reading activity stores timestamp and event`() {
        val tracked = Participation(progress = Progress.Tracked(ProgressMethod.PAGES, 50, 100))

        val recorded = ReadingActivity.record(tracked, start)

        assertEquals(start, recorded.lastReadingActivityAt)
        assertEquals(listOf(ReadingEvent(start, percent = 50, completed = false)), recorded.readingHistory)
    }

    @Test
    fun `reading history keeps only the newest capped events`() {
        var participation = Participation()
        repeat(ReadingActivity.MAX_HISTORY_EVENTS + 5) { index ->
            participation = ReadingActivity.record(
                participation = participation.copy(
                    progress = Progress.Tracked(ProgressMethod.PAGES, index, 3000),
                ),
                at = start.plusSeconds(index.toLong()),
            )
        }

        assertEquals(ReadingActivity.MAX_HISTORY_EVENTS, participation.readingHistory.size)
        assertEquals(
            ReadingActivity.MAX_HISTORY_EVENTS + 4L,
            Duration.between(start, participation.lastReadingActivityAt).seconds,
        )
        assertEquals(start.plusSeconds(5), participation.readingHistory.first().at)
    }

    @Test
    fun `latest activity falls back to the last history event`() {
        val legacy = Participation(readingHistory = listOf(ReadingEvent(start, 25, false)))

        assertEquals(start, ReadingActivity.latestActivity(legacy))
        assertEquals(null, ReadingActivity.latestActivity(Participation()))
    }

    @Test
    fun `rolling ranges include their cutoff instant and exclude older activity`() {
        val now = start.plus(Duration.ofDays(30))

        assertTrue(ReadingRange.SEVEN_DAYS.includes(now.minus(Duration.ofDays(7)), now))
        assertFalse(ReadingRange.SEVEN_DAYS.includes(now.minus(Duration.ofDays(7)).minusSeconds(1), now))
        assertTrue(ReadingRange.ONE_MONTH.includes(now.minus(Duration.ofDays(30)), now))
        assertFalse(ReadingRange.ONE_MONTH.includes(now.minus(Duration.ofDays(31)), now))
        assertTrue(ReadingRange.ALL_TIME.includes(Instant.EPOCH, now))
    }

    @Test
    fun `range cutoffs match their named durations`() {
        assertEquals(Duration.ofDays(1), ReadingRange.ONE_DAY.days?.let(Duration::ofDays))
        assertEquals(Duration.ofDays(3), ReadingRange.THREE_DAYS.days?.let(Duration::ofDays))
        assertEquals(Duration.ofDays(7), ReadingRange.SEVEN_DAYS.days?.let(Duration::ofDays))
        assertEquals(Duration.ofDays(30), ReadingRange.ONE_MONTH.days?.let(Duration::ofDays))
        assertEquals(Duration.ofDays(180), ReadingRange.SIX_MONTHS.days?.let(Duration::ofDays))
        assertEquals(Duration.ofDays(365), ReadingRange.ONE_YEAR.days?.let(Duration::ofDays))
        assertEquals(null, ReadingRange.ALL_TIME.cutoff(start))
    }
}
