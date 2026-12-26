package com.flo.mediaclub.ui

import com.flo.mediaclub.domain.ArchiveSort
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import com.flo.mediaclub.domain.ReadingRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

class LibraryLabelTest {
    @Test
    fun `own progress label puts space between season and episode counts`() {
        val participation = Participation(
            progress = Progress.SeasonEpisode(2, 5, listOf(7, 13, 13, 13, 16)),
        )
        assertEquals("S2 E5", ownProgressLabel(participation))
    }

    @Test
    fun `own progress label shows S1 E0 at season zero`() {
        val participation = Participation(
            progress = Progress.SeasonEpisode(0, 0, listOf(7, 13)),
        )
        assertEquals("S1 E0", ownProgressLabel(participation))
    }

    @Test
    fun `archive sort labels are concise for sort dropdown`() {
        assertEquals("A-Z", archiveSortLabel(ArchiveSort.TITLE_AZ))
        assertEquals("Z-A", archiveSortLabel(ArchiveSort.TITLE_ZA))
        assertEquals("Newest first", archiveSortLabel(ArchiveSort.NEWEST_FIRST))
        assertEquals("Oldest first", archiveSortLabel(ArchiveSort.OLDEST_FIRST))
    }

    @Test
    fun `ongoing range labels match the dropdown options`() {
        assertEquals("1 day", ongoingRangeLabel(ReadingRange.ONE_DAY))
        assertEquals("3 days", ongoingRangeLabel(ReadingRange.THREE_DAYS))
        assertEquals("7 days", ongoingRangeLabel(ReadingRange.SEVEN_DAYS))
        assertEquals("1 month", ongoingRangeLabel(ReadingRange.ONE_MONTH))
        assertEquals("6 months", ongoingRangeLabel(ReadingRange.SIX_MONTHS))
        assertEquals("1 year", ongoingRangeLabel(ReadingRange.ONE_YEAR))
        assertEquals("All time", ongoingRangeLabel(ReadingRange.ALL_TIME))
    }

    @Test
    fun `activity timestamp formats compact date and before-joining fallback`() {
        val instant = Instant.parse("2026-12-26T12:00:00Z")
        assertEquals(
            "Dec. 26, 26",
            formatActivityTimestamp(instant, ZoneOffset.UTC),
        )
        assertEquals(
            "Dec. 26, 26",
            Participation(
                progress = Progress.Tracked(ProgressMethod.PAGES, 10, 100),
                lastReadingActivityAt = instant,
            ).activityTimestampLabel(),
        )
        assertEquals(
            "before joining",
            Participation(completed = true).activityTimestampLabel(),
        )
        assertNull(Participation().activityTimestampLabel())
        assertNull(
            Participation(lastReadingActivityAt = instant).activityTimestampLabel(),
        )
        assertNull(
            Participation(
                progress = Progress.Tracked(ProgressMethod.PAGES, 0, 100),
                lastReadingActivityAt = instant,
            ).activityTimestampLabel(),
        )
    }
}
