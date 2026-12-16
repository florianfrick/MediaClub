package com.flo.mediaclub.domain

/** A member's answers to club questions, keyed by question id. */
typealias Answers = Map<String, String>

/**
 * One member's participation in one item. There is exactly one of these per
 * member and item, so ratings and answers are current values rather than a
 * history of every read; the read history lives in completion dates.
 */
data class Participation(
    val progress: Progress = Progress.Untracked,
    val completed: Boolean = false,
    val hasCompletedBefore: Boolean = false,
    val rating: Int? = null,
    val answers: Answers = emptyMap(),
) {
    /**
     * What other members see. Completion counts as 100%; an untracked member
     * who has not finished shows nothing rather than 0%.
     */
    val displayPercent: Int?
        get() = when {
            completed -> 100
            progress is Progress.Tracked -> progress.percent
            else -> null
        }
}

/** The result of changing progress, which may require the member to decide. */
sealed interface ProgressEdit {
    data class Applied(val participation: Participation) : ProgressEdit

    /**
     * The new progress is below 100% while the item is marked complete, so the
     * member must choose: [undo] clears the completion's rating and answers,
     * [reread] keeps them and restarts the item at zero.
     */
    data class NeedsDecision(
        val undo: Participation,
        val reread: Participation,
    ) : ProgressEdit
}

object Completion {
    /**
     * Marks the item complete. Progress itself is left alone, so undoing later
     * returns the member to the position they actually reached.
     */
    fun markComplete(
        participation: Participation,
        rating: Int? = participation.rating,
        answers: Answers = participation.answers,
    ): Participation = participation.copy(
        completed = true,
        hasCompletedBefore = true,
        rating = rating,
        answers = answers,
    )

    /**
     * Applies new progress. Below 100% on a completed item returns a decision
     * instead of guessing which one the member meant.
     */
    fun editProgress(participation: Participation, progress: Progress): ProgressEdit {
        if (!participation.completed || progress.isFull) {
            return ProgressEdit.Applied(participation.copy(progress = progress))
        }
        return ProgressEdit.NeedsDecision(
            undo = undoCompletion(participation).copy(progress = progress),
            reread = startReread(participation),
        )
    }

    /**
     * Undoes the completion: rating and answers are cleared, as if it had not
     * happened. `hasCompletedBefore` keeps its value, because it records that
     * the member has read or watched the item at some point.
     */
    fun undoCompletion(participation: Participation): Participation =
        participation.copy(completed = false, rating = null, answers = emptyMap())

    /** Starts a new read: keeps the rating and answers, restarts progress at zero. */
    fun startReread(participation: Participation): Participation =
        participation.copy(completed = false, progress = participation.progress.restarted())
}
