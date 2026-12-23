package com.flo.mediaclub.ui

import com.flo.mediaclub.domain.ArchiveSort
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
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
        assertEquals("Recent activity", archiveSortLabel(ArchiveSort.RECENT_ACTIVITY))
        assertEquals("Title", archiveSortLabel(ArchiveSort.TITLE))
    }
}
