package com.flo.mediaclub.ui

import com.flo.mediaclub.domain.ArchiveSort
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ReadingRange
import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryLabelTest {
    @Test
    fun `own progress label puts space between season and episode counts`() {
        val participation = Participation(
            progress = Progress.SeasonEpisode(2, 5, listOf(7, 13, 13, 13, 16)),
        )
        assertEquals("S2 E5", ownProgressLabel(participation))
    }

    @Test
    fun `own progress label keeps zero percent at season zero`() {
        val participation = Participation(
            progress = Progress.SeasonEpisode(0, 0, listOf(7, 13)),
        )
        assertEquals("0%", ownProgressLabel(participation))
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
}
