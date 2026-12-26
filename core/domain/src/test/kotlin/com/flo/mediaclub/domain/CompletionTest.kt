package com.flo.mediaclub.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class CompletionTest {
    private val firstRead = Instant.parse("2026-01-10T20:00:00Z")
    private val secondRead = Instant.parse("2026-02-10T20:00:00Z")
    private val thirdRead = Instant.parse("2026-03-10T20:00:00Z")

    private val halfway = Participation(
        progress = Progress.Tracked(ProgressMethod.PAGES, 200, 400),
    )

    private val finished = Participation(
        progress = Progress.Tracked(ProgressMethod.PAGES, 400, 400),
        completed = true,
        completedAt = firstRead,
        rating = Rating.of(5.0),
        liked = true,
        answers = mapOf("q1" to "yes"),
    )

    @Test
    fun `an untracked unfinished member shows nothing`() {
        assertNull(Participation().displayPercent)
    }

    @Test
    fun `a tracked member shows their percentage`() {
        assertEquals(50, halfway.displayPercent)
    }

    @Test
    fun `completion counts as one hundred percent without tracking`() {
        val participation = Participation(completed = true, completedAt = firstRead)

        assertEquals(100, participation.displayPercent)
        assertFalse(OngoingView.showsIntendingToSkip(participation))
    }

    @Test
    fun `recording reading activity caps history and updates the latest timestamp`() {
        val first = ReadingActivity.record(
            Participation(progress = Progress.Tracked(ProgressMethod.PAGES, 10, 100)),
            at = firstRead,
        )
        val second = Completion.editProgress(
            first,
            Progress.Tracked(ProgressMethod.PAGES, 50, 100),
            at = secondRead,
        )
        val complete = Completion.markComplete(second, thirdRead)

        assertEquals(thirdRead, complete.lastReadingActivityAt)
        assertEquals(
            listOf(
                ReadingEvent(firstRead, 10, false),
                ReadingEvent(secondRead, 50, false),
                ReadingEvent(thirdRead, 100, true),
            ),
            complete.readingHistory,
        )

        val cleared = Completion.clearProgress(complete, at = thirdRead.plusSeconds(60))
        assertEquals(thirdRead.plusSeconds(60), cleared.lastReadingActivityAt)
        assertEquals(ReadingEvent(thirdRead.plusSeconds(60), 0, false), cleared.readingHistory.last())
    }

    @Test
    fun `completed before joining records no reading activity or history`() {
        val complete = Completion.markCompletedBeforeJoining(Participation(skipped = true))

        assertNull(complete.lastReadingActivityAt)
        assertTrue(complete.readingHistory.isEmpty())
    }

    @Test
    fun `marking complete fills progress and records the single completion date`() {
        val complete = Completion.markComplete(halfway, thirdRead, rating = Rating.of(4.0))

        assertEquals(Progress.Tracked(ProgressMethod.PAGES, 400, 400), complete.progress)
        assertEquals(100, complete.displayPercent)
        assertTrue(complete.completed)
        assertEquals(thirdRead, complete.completedAt)
        assertEquals(Rating.of(4.0), complete.rating)
    }

    @Test
    fun `marking complete on a skipped item clears the skip intent`() {
        val skipped = Participation(
            progress = Progress.Tracked(ProgressMethod.PAGES, 50, 400),
            skipped = true,
        )

        val complete = Completion.markComplete(skipped, thirdRead)

        assertTrue(complete.completed)
        assertFalse(complete.skipped)
        assertFalse(OngoingView.showsIntendingToSkip(complete))
        assertEquals(100, complete.displayPercent)
    }

    @Test
    fun `marking complete leaves untracked progress untracked`() {
        val complete = Completion.markComplete(Participation(), thirdRead)

        assertEquals(Progress.Untracked, complete.progress)
        assertTrue(complete.completed)
        assertEquals(thirdRead, complete.completedAt)
    }

    @Test
    fun `marking completed before joining fills progress without inventing a date`() {
        val skipped = Participation(
            progress = Progress.Tracked(ProgressMethod.PAGES, 200, 400),
            skipped = true,
        )
        val complete = Completion.markCompletedBeforeJoining(skipped)

        assertEquals(Progress.Tracked(ProgressMethod.PAGES, 400, 400), complete.progress)
        assertTrue(complete.completed)
        assertNull(complete.completedAt)
        assertFalse(complete.skipped)
    }

    @Test
    fun `marking complete stores the answers given with it`() {
        val complete = Completion.markComplete(
            halfway,
            thirdRead,
            answers = mapOf("q2" to "no"),
        )

        assertEquals(mapOf("q2" to "no"), complete.answers)
        assertEquals(thirdRead, complete.completedAt)
    }

    @Test
    fun `marking complete replaces the completion date rather than keeping history`() {
        val another = Completion.markComplete(finished, thirdRead)

        assertEquals(thirdRead, another.completedAt)
        assertTrue(another.completed)
    }

    @Test
    fun `reaching the last page is not completion`() {
        val atEnd = Participation(progress = Progress.Tracked(ProgressMethod.PAGES, 400, 400))

        assertFalse(atEnd.completed)
        assertNull(atEnd.completedAt)
        assertEquals(100, atEnd.displayPercent)
    }

    @Test
    fun `editing an incomplete item applies directly`() {
        val edited = Completion.editProgress(halfway, Progress.Tracked(ProgressMethod.PAGES, 250, 400))

        assertEquals(halfway.copy(progress = Progress.Tracked(ProgressMethod.PAGES, 250, 400)), edited)
    }

    @Test
    fun `tracking progress clears an intending-to-skip flag`() {
        val skipped = Participation(skipped = true)
        val tracked = Completion.editProgress(
            skipped,
            Progress.Tracked(ProgressMethod.PAGES, 20, 400),
        )

        assertFalse(tracked.skipped)
        assertFalse(OngoingView.showsIntendingToSkip(tracked))

        val stillSkipped = Completion.editProgress(skipped, Progress.Untracked)
        assertTrue(stillSkipped.skipped)
    }

    @Test
    fun `tracking progress clears skip even when legacy completion data is also cleared`() {
        val legacy = Participation(
            progress = Progress.Tracked(ProgressMethod.PAGES, 50, 400),
            skipped = true,
            rating = Rating.of(8.0),
            liked = true,
            answers = mapOf("q1" to "yes"),
        )

        val tracked = Completion.editProgress(
            legacy,
            Progress.Tracked(ProgressMethod.PAGES, 75, 400),
        )

        assertFalse(tracked.skipped)
        assertFalse(tracked.completed)
        assertNull(tracked.rating)
        assertFalse(tracked.liked)
        assertTrue(tracked.answers.isEmpty())
        assertEquals(Progress.Tracked(ProgressMethod.PAGES, 75, 400), tracked.progress)
    }

    @Test
    fun `moving a completed item to the last page keeps it complete`() {
        val edited = Completion.editProgress(finished, Progress.Tracked(ProgressMethod.PAGES, 400, 400))

        assertTrue(edited.completed)
        assertEquals(firstRead, edited.completedAt)
    }

    @Test
    fun `dropping below the end clears completion along with rating like and answers`() {
        val reread = Completion.editProgress(finished, Progress.Tracked(ProgressMethod.PAGES, 120, 400))

        assertFalse(reread.completed)
        assertNull(reread.completedAt)
        assertEquals(Progress.Tracked(ProgressMethod.PAGES, 120, 400), reread.progress)
        assertNull(reread.rating)
        assertFalse(reread.liked)
        assertTrue(reread.answers.isEmpty())
    }

    @Test
    fun `starting a reread goes back to the beginning and clears completion data`() {
        val reread = Completion.startReread(finished)

        assertFalse(reread.completed)
        assertNull(reread.completedAt)
        assertEquals(Progress.Tracked(ProgressMethod.PAGES, 0, 400), reread.progress)
        assertNull(reread.rating)
        assertFalse(reread.liked)
        assertTrue(reread.answers.isEmpty())
    }

    @Test
    fun `unwatched movie is zero percent while untracked shows nothing`() {
        assertEquals(
            0,
            Participation(progress = Progress.Tracked(ProgressMethod.WATCHED, 0, 1))
                .displayPercent,
        )
        assertNull(Participation().displayPercent)
    }

    @Test
    fun `marking a movie complete fills watched progress and records a date`() {
        val unwatched = Participation(progress = Progress.Tracked(ProgressMethod.WATCHED, 0, 1))

        val complete = Completion.markComplete(unwatched, thirdRead)

        assertEquals(Progress.Tracked(ProgressMethod.WATCHED, 1, 1), complete.progress)
        assertTrue(complete.completed)
        assertEquals(thirdRead, complete.completedAt)
        assertEquals(100, complete.displayPercent)
    }

    @Test
    fun `dropping a completed movie to unwatched clears completion rating like and answers`() {
        val watched = Participation(
            progress = Progress.Tracked(ProgressMethod.WATCHED, 1, 1),
            completed = true,
            completedAt = firstRead,
            rating = Rating.of(8.0),
            liked = true,
            answers = mapOf("q1" to "fun"),
        )

        val rewatch = Completion.editProgress(
            watched,
            Progress.Tracked(ProgressMethod.WATCHED, 0, 1),
        )

        assertFalse(rewatch.completed)
        assertNull(rewatch.completedAt)
        assertEquals(Progress.Tracked(ProgressMethod.WATCHED, 0, 1), rewatch.progress)
        assertNull(rewatch.rating)
        assertFalse(rewatch.liked)
        assertTrue(rewatch.answers.isEmpty())
        assertEquals(0, rewatch.displayPercent)
    }

    @Test
    fun `show season episode progress completes to final episode and restart clears data`() {
        val counts = listOf(7, 13, 13, 13, 16)
        val watching = Participation(
            progress = Progress.SeasonEpisode(currentSeason = 2, currentEpisode = 5, counts),
        )
        val complete = Completion.markComplete(
            watching,
            thirdRead,
            rating = Rating.of(9.0),
            answers = mapOf("q1" to "great"),
        )
        assertEquals(Progress.SeasonEpisode(5, 16, counts), complete.progress)
        assertEquals(100, complete.displayPercent)
        assertEquals(thirdRead, complete.completedAt)

        val rewatch = Completion.editProgress(
            complete,
            Progress.SeasonEpisode(0, 0, counts),
        )
        assertFalse(rewatch.completed)
        assertNull(rewatch.completedAt)
        assertNull(rewatch.rating)
        assertTrue(rewatch.answers.isEmpty())
        assertEquals(0, rewatch.displayPercent)
    }

    @Test
    fun `clearing progress makes it untracked and removes completion rating like and answers`() {
        val cleared = Completion.clearProgress(finished)

        assertEquals(Progress.Untracked, cleared.progress)
        assertFalse(cleared.completed)
        assertNull(cleared.completedAt)
        assertNull(cleared.displayPercent)
        assertNull(cleared.rating)
        assertFalse(cleared.liked)
        assertTrue(cleared.answers.isEmpty())
    }
}
