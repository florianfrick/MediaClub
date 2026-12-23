package com.flo.mediaclub.ui

import com.flo.mediaclub.data.ClubBook
import com.flo.mediaclub.domain.ItemActivity
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import com.flo.mediaclub.domain.Rating
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class BookUiTest {
    @Test
    fun `audio duration formats and splits into whole hours and minutes`() {
        assertEquals("16h 10m", formatAudioDuration(58253))
        assertEquals(16 to 10, audioHoursMinutes(58253))
        assertEquals(0 to 45, audioHoursMinutes(45 * 60 + 59))
        assertEquals("0m", formatAudioDuration(59))
    }

    @Test
    fun `audio hours and minutes convert to seconds`() {
        assertEquals(37800, audioSeconds(10, 30))
        assertEquals(3600, audioSeconds(1, 0))
    }

    @Test
    fun `audio hours and minutes reject durations beyond Int range`() {
        assertThrows(IllegalArgumentException::class.java) {
            audioSeconds(Int.MAX_VALUE, 0)
        }
    }

    @Test
    fun `raw audio progress label uses hours and minutes`() {
        val progress: Progress = Progress.Tracked(ProgressMethod.AUDIO_POSITION, 37800, 58253)
        assertEquals("10h 30m / 16h 10m audio", progress.rawLabel())
    }

    @Test
    fun `start progress creates real zero from metadata totals`() {
        val base = ClubBook(
            id = "book-1",
            title = "Test",
            authors = emptyList(),
            totalPages = 300,
            totalChapters = 20,
            audioSeconds = 3600,
            activity = ItemActivity(Instant.EPOCH),
        )
        assertEquals(
            Progress.Tracked(ProgressMethod.PAGES, 0, 300),
            base.startProgress(),
        )
        assertEquals(
            Progress.Tracked(ProgressMethod.CHAPTERS, 0, 20),
            base.copy(totalPages = null).startProgress(),
        )
        assertEquals(
            Progress.Tracked(ProgressMethod.AUDIO_POSITION, 0, 3600),
            base.copy(totalPages = null, totalChapters = null).startProgress(),
        )
        assertNull(base.copy(totalPages = null, totalChapters = null, audioSeconds = null).startProgress())
        val show = base.copy(
            mediaType = MediaType.TV,
            totalSeasons = 5,
            totalEpisodes = 62,
            seasonEpisodeCounts = listOf(7, 13, 13, 13, 16),
        )
        assertEquals(
            Progress.SeasonEpisode(0, 0, listOf(7, 13, 13, 13, 16)),
            show.startProgress(),
        )
        assertNull(base.copy(mediaType = MediaType.TV).startProgress())
        assertNull(base.copy(mediaType = MediaType.MOVIE).startProgress())
    }

    @Test
    fun `tv raw progress label includes season and episode`() {
        val progress: Progress = Progress.SeasonEpisode(2, 5, listOf(7, 13, 13, 13, 16))
        assertEquals("S2 E5 / S5 E16", progress.rawLabel())
        assertEquals("0 / 62 episodes", Progress.SeasonEpisode(0, 0, listOf(7, 13, 13, 13, 16)).rawLabel())
    }

    @Test
    fun `detail progress label distinguishes untracked from tracked zero`() {
        val untracked = Participation()
        assertTrue(untracked.isStartState())
        assertEquals("Start", untracked.detailProgressLabel())

        val started = Participation(progress = Progress.Tracked(ProgressMethod.PAGES, 0, 300))
        assertFalse(started.isStartState())
        assertEquals("0 / 300 pages", started.detailProgressLabel())

        val skipped = Participation(skipped = true)
        assertFalse(skipped.isStartState())
        assertEquals("Intending to skip", skipped.detailProgressLabel())
    }

    @Test
    fun `reset progress is available for tracked book and tv progress or completion`() {
        assertFalse(Participation().canResetProgress())
        assertTrue(Participation(progress = Progress.Tracked(ProgressMethod.PAGES, 0, 300)).canResetProgress())
        assertTrue(
            Participation(
                progress = Progress.SeasonEpisode(0, 0, listOf(10)),
            ).canResetProgress(),
        )
        assertTrue(Participation(completed = true).canResetProgress())
    }

    @Test
    fun `formatted ratings parse in every default locale`() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            val formatted = formatRating(Rating.of(8.5))
            assertEquals("8.5", formatted)
            assertEquals(Rating.of(8.5), Rating.parse(formatted))
            assertEquals("8.5", sanitizeRatingInput("8,5"))
            assertEquals(Rating.of(8.5), Rating.parse(sanitizeRatingInput("8,5")))
        } finally {
            Locale.setDefault(previous)
        }
    }
}
