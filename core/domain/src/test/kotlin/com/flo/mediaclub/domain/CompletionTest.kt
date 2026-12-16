package com.flo.mediaclub.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompletionTest {
    private val halfway = Participation(
        progress = Progress.Tracked(ProgressMethod.PAGES, 200, 400),
    )

    private val finished = Participation(
        progress = Progress.Tracked(ProgressMethod.PAGES, 400, 400),
        completed = true,
        hasCompletedBefore = true,
        rating = 5,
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
        val participation = Participation(completed = true, hasCompletedBefore = true)

        assertEquals(100, participation.displayPercent)
    }

    @Test
    fun `completion counts as one hundred percent even partway through`() {
        assertEquals(100, halfway.copy(completed = true).displayPercent)
    }

    @Test
    fun `marking complete keeps the position the member reached`() {
        val complete = Completion.markComplete(halfway, rating = 4)

        assertTrue(complete.completed)
        assertTrue(complete.hasCompletedBefore)
        assertEquals(halfway.progress, complete.progress)
        assertEquals(4, complete.rating)
    }

    @Test
    fun `marking complete stores the answers given with it`() {
        val complete = Completion.markComplete(finished, rating = 3, answers = mapOf("q2" to "no"))

        assertEquals(mapOf("q2" to "no"), complete.answers)
    }

    @Test
    fun `editing an incomplete item applies directly`() {
        val edit = Completion.editProgress(halfway, Progress.Tracked(ProgressMethod.PAGES, 250, 400))

        assertEquals(
            ProgressEdit.Applied(halfway.copy(progress = Progress.Tracked(ProgressMethod.PAGES, 250, 400))),
            edit,
        )
    }

    @Test
    fun `moving a completed item to the last page needs no decision`() {
        val edit = Completion.editProgress(finished, Progress.Tracked(ProgressMethod.PAGES, 400, 400))

        assertTrue(edit is ProgressEdit.Applied)
    }

    @Test
    fun `lowering a completed item asks whether it is an undo or a reread`() {
        val edit = Completion.editProgress(finished, Progress.Tracked(ProgressMethod.PAGES, 120, 400))

        assertTrue(edit is ProgressEdit.NeedsDecision)
    }

    @Test
    fun `the undo choice keeps the typed position and clears completion data`() {
        val edit = Completion.editProgress(
            finished,
            Progress.Tracked(ProgressMethod.PAGES, 120, 400),
        ) as ProgressEdit.NeedsDecision

        assertEquals(Progress.Tracked(ProgressMethod.PAGES, 120, 400), edit.undo.progress)
        assertEquals(false, edit.undo.completed)
        assertNull(edit.undo.rating)
        assertTrue(edit.undo.answers.isEmpty())
        assertTrue(edit.undo.hasCompletedBefore)
    }

    @Test
    fun `the reread choice keeps rating and answers and restarts at zero`() {
        val edit = Completion.editProgress(
            finished,
            Progress.Tracked(ProgressMethod.PAGES, 120, 400),
        ) as ProgressEdit.NeedsDecision

        assertEquals(Progress.Tracked(ProgressMethod.PAGES, 0, 400), edit.reread.progress)
        assertEquals(false, edit.reread.completed)
        assertEquals(5, edit.reread.rating)
        assertEquals(mapOf("q1" to "yes"), edit.reread.answers)
        assertTrue(edit.reread.hasCompletedBefore)
    }

    @Test
    fun `undoing a completion clears its rating and answers`() {
        val undone = Completion.undoCompletion(finished)

        assertEquals(false, undone.completed)
        assertNull(undone.rating)
        assertTrue(undone.answers.isEmpty())
    }

    @Test
    fun `a reread starts a new read with the previous rating intact`() {
        val reread = Completion.startReread(finished)

        assertEquals(false, reread.completed)
        assertEquals(0, (reread.progress as Progress.Tracked).current)
        assertEquals(400, (reread.progress as Progress.Tracked).total)
        assertEquals(5, reread.rating)
    }
}
