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
        hasCompletedBefore = true,
        rating = Rating.of(5.0),
        answers = mapOf("q1" to "yes"),
        completionDates = listOf(firstRead, secondRead),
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
        val participation = Participation(completed = true, hasCompletedBefore = true)

        assertEquals(100, participation.displayPercent)
    }

    @Test
    fun `completion counts as one hundred percent even partway through`() {
        assertEquals(100, halfway.copy(completed = true).displayPercent)
    }

    @Test
    fun `marking complete fills progress to the member's total`() {
        val complete = Completion.markComplete(halfway, thirdRead, rating = Rating.of(4.0))

        assertEquals(Progress.Tracked(ProgressMethod.PAGES, 400, 400), complete.progress)
        assertEquals(100, complete.displayPercent)
        assertTrue(complete.completed)
        assertTrue(complete.hasCompletedBefore)
        assertEquals(Rating.of(4.0), complete.rating)
    }

    @Test
    fun `marking complete leaves untracked progress untracked`() {
        val complete = Completion.markComplete(Participation(), thirdRead)

        assertEquals(Progress.Untracked, complete.progress)
        assertTrue(complete.completed)
    }

    @Test
    fun `marking completed before joining fills progress without inventing a date`() {
        val complete = Completion.markCompletedBeforeJoining(halfway)

        assertEquals(Progress.Tracked(ProgressMethod.PAGES, 400, 400), complete.progress)
        assertTrue(complete.completed)
        assertTrue(complete.hasCompletedBefore)
        assertTrue(complete.completionDates.isEmpty())
    }

    @Test
    fun `marking completed before joining keeps existing rating answers and history`() {
        val complete = Completion.markCompletedBeforeJoining(
            Participation(
                rating = Rating.of(7.0),
                answers = mapOf("q1" to "yes"),
                completionDates = listOf(firstRead),
            ),
        )

        assertEquals(Progress.Untracked, complete.progress)
        assertTrue(complete.completed)
        assertTrue(complete.hasCompletedBefore)
        assertEquals(Rating.of(7.0), complete.rating)
        assertEquals(mapOf("q1" to "yes"), complete.answers)
        assertEquals(listOf(firstRead), complete.completionDates)
    }

    @Test
    fun `marking complete appends the read date`() {
        val complete = Completion.markComplete(halfway, thirdRead)

        assertEquals(listOf(thirdRead), complete.completionDates)
    }

    @Test
    fun `another read adds a second date`() {
        val another = Completion.markComplete(finished, thirdRead)

        assertEquals(listOf(firstRead, secondRead, thirdRead), another.completionDates)
    }

    @Test
    fun `marking complete stores the answers given with it`() {
        val complete = Completion.markComplete(finished, thirdRead, answers = mapOf("q2" to "no"))

        assertEquals(mapOf("q2" to "no"), complete.answers)
    }

    @Test
    fun `reaching the last page is not completion`() {
        val atEnd = Participation(progress = Progress.Tracked(ProgressMethod.PAGES, 400, 400))

        assertFalse(atEnd.completed)
        assertEquals(100, atEnd.displayPercent)
        assertTrue(atEnd.completionDates.isEmpty())
    }

    @Test
    fun `editing an incomplete item applies directly`() {
        val edited = Completion.editProgress(halfway, Progress.Tracked(ProgressMethod.PAGES, 250, 400))

        assertEquals(halfway.copy(progress = Progress.Tracked(ProgressMethod.PAGES, 250, 400)), edited)
    }

    @Test
    fun `moving a completed item to the last page keeps it complete`() {
        val edited = Completion.editProgress(finished, Progress.Tracked(ProgressMethod.PAGES, 400, 400))

        assertTrue(edited.completed)
    }

    @Test
    fun `dropping below the end starts a new read and keeps ratings`() {
        val reread = Completion.editProgress(finished, Progress.Tracked(ProgressMethod.PAGES, 120, 400))

        assertFalse(reread.completed)
        assertEquals(Progress.Tracked(ProgressMethod.PAGES, 120, 400), reread.progress)
        assertEquals(Rating.of(5.0), reread.rating)
        assertEquals(mapOf("q1" to "yes"), reread.answers)
        assertEquals(finished.completionDates, reread.completionDates)
    }

    @Test
    fun `starting a reread goes back to the beginning`() {
        val reread = Completion.startReread(finished)

        assertFalse(reread.completed)
        assertEquals(Progress.Tracked(ProgressMethod.PAGES, 0, 400), reread.progress)
        assertEquals(Rating.of(5.0), reread.rating)
        assertEquals(finished.completionDates, reread.completionDates)
    }

    @Test
    fun `removing an older read leaves the current completion alone`() {
        val edited = Completion.removeCompletion(finished, firstRead)

        assertEquals(listOf(secondRead), edited.completionDates)
        assertTrue(edited.completed)
        assertTrue(edited.hasCompletedBefore)
    }

    @Test
    fun `removing the most recent read clears the current completion`() {
        val edited = Completion.removeCompletion(finished, secondRead)

        assertFalse(edited.completed)
        assertEquals(listOf(firstRead), edited.completionDates)
        assertTrue(edited.hasCompletedBefore)
    }

    @Test
    fun `removing a read keeps the member's progress`() {
        val edited = Completion.removeCompletion(finished, secondRead)

        assertEquals(finished.progress, edited.progress)
    }

    @Test
    fun `removing a date that is not in the history changes nothing`() {
        val edited = Completion.removeCompletion(finished, thirdRead)

        assertEquals(finished, edited)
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
    fun `marking a movie complete fills watched progress and appends a date`() {
        val unwatched = Participation(progress = Progress.Tracked(ProgressMethod.WATCHED, 0, 1))

        val complete = Completion.markComplete(unwatched, thirdRead)

        assertEquals(Progress.Tracked(ProgressMethod.WATCHED, 1, 1), complete.progress)
        assertTrue(complete.completed)
        assertEquals(listOf(thirdRead), complete.completionDates)
        assertEquals(100, complete.displayPercent)
    }

    @Test
    fun `dropping a completed movie to unwatched starts a new watch and keeps ratings`() {
        val watched = Participation(
            progress = Progress.Tracked(ProgressMethod.WATCHED, 1, 1),
            completed = true,
            hasCompletedBefore = true,
            rating = Rating.of(8.0),
            answers = mapOf("q1" to "fun"),
            completionDates = listOf(firstRead),
        )

        val rewatch = Completion.editProgress(
            watched,
            Progress.Tracked(ProgressMethod.WATCHED, 0, 1),
        )

        assertFalse(rewatch.completed)
        assertEquals(Progress.Tracked(ProgressMethod.WATCHED, 0, 1), rewatch.progress)
        assertEquals(Rating.of(8.0), rewatch.rating)
        assertEquals(mapOf("q1" to "fun"), rewatch.answers)
        assertEquals(listOf(firstRead), rewatch.completionDates)
        assertEquals(0, rewatch.displayPercent)
    }

    @Test
    fun `show season episode progress completes to final episode and restarts at zero`() {
        val counts = listOf(7, 13, 13, 13, 16)
        val watching = Participation(
            progress = Progress.SeasonEpisode(currentSeason = 2, currentEpisode = 5, counts),
        )
        val complete = Completion.markComplete(watching, thirdRead)
        assertEquals(Progress.SeasonEpisode(5, 16, counts), complete.progress)
        assertEquals(100, complete.displayPercent)

        val rewatch = Completion.editProgress(
            complete,
            Progress.SeasonEpisode(0, 0, counts),
        )
        assertFalse(rewatch.completed)
        assertEquals(0, rewatch.displayPercent)
        assertTrue(rewatch.hasCompletedBefore)
        assertEquals(listOf(thirdRead), rewatch.completionDates)
    }

    @Test
    fun `clearing progress makes it untracked and ends completion while keeping history`() {
        val cleared = Completion.clearProgress(finished)

        assertEquals(Progress.Untracked, cleared.progress)
        assertFalse(cleared.completed)
        assertNull(cleared.displayPercent)
        assertTrue(cleared.hasCompletedBefore)
        assertEquals(Rating.of(5.0), cleared.rating)
        assertEquals(mapOf("q1" to "yes"), cleared.answers)
        assertEquals(finished.completionDates, cleared.completionDates)
    }
}
