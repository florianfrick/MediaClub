package com.flo.mediaclub.domain

import java.time.Instant

/** A member's answers to club questions, keyed by question id. */
typealias Answers = Map<String, String>

/**
 * One member's participation in one item. There is exactly one of these per
 * member and item, so ratings and answers are current values rather than a
 * history of every read; read history lives in [completionDates].
 */
data class Participation(
    val progress: Progress = Progress.Untracked,
    val completed: Boolean = false,
    val hasCompletedBefore: Boolean = false,
    val rating: Rating? = null,
    /** Optional binary heart flag: true = liked, false = default neutral. */
    val liked: Boolean = false,
    val answers: Answers = emptyMap(),
    /** One entry per finished read, oldest first. */
    val completionDates: List<Instant> = emptyList(),
    /** Private: removes the item from this member's Ongoing view only. */
    val hidden: Boolean = false,
    /** Club-visible: keeps the item in Ongoing and shows "Intending to skip". */
    val skipped: Boolean = false,
) {
    /**
     * What other members see. Completion counts as 100%; an untracked member
     * who has not finished shows nothing rather than 0%. A skipped item shows
     * "Intending to skip" instead of progress.
     */
    val displayPercent: Int?
        get() = when {
            skipped -> null
            completed -> 100
            progress is Progress.Tracked -> progress.percent
            progress is Progress.SeasonEpisode -> progress.percent
            else -> null
        }
}

object Completion {
    /**
     * Marks the item complete: progress jumps to the member's total and the
     * date is appended to their read history. Untracked members have nothing to
     * fill, so their progress stays untracked and only the flag changes.
     */
    fun markComplete(
        participation: Participation,
        completedAt: Instant,
        rating: Rating? = participation.rating,
        answers: Answers = participation.answers,
    ): Participation = participation.copy(
        progress = participation.progress.finished(),
        completed = true,
        hasCompletedBefore = true,
        rating = rating,
        answers = answers,
        completionDates = participation.completionDates + completedAt,
    )

    /**
     * Marks an item complete when the member finished it before joining. No
     * completion date is invented: progress fills to the member's total, the
     * current completion is set, and `hasCompletedBefore` stays on.
     */
    fun markCompletedBeforeJoining(participation: Participation): Participation =
        participation.copy(
            progress = participation.progress.finished(),
            completed = true,
            hasCompletedBefore = true,
        )

    /**
     * Applies new progress. Dropping below the end of a completed item starts a
     * new read: completion clears, the rating and answers stay, and the read
     * history keeps its dates.
     */
    fun editProgress(participation: Participation, progress: Progress): Participation =
        if (participation.completed && !progress.isFull) {
            participation.copy(progress = progress, completed = false)
        } else {
            participation.copy(progress = progress)
        }

    /**
     * Clears the member's progress back to untracked and ends the current
     * completion. Completion-date history, `hasCompletedBefore`, rating, and
     * answers are preserved.
     */
    fun clearProgress(participation: Participation): Participation =
        participation.copy(progress = Progress.Untracked, completed = false)

    /** Starts a fresh read at the beginning, keeping the rating and answers. */
    fun startReread(participation: Participation): Participation =
        participation.copy(completed = false, progress = participation.progress.restarted())

    /**
     * Removes one read from the history. Removing the most recent date also
     * clears the current completion, because that read no longer counts.
     * `hasCompletedBefore` is unaffected: it records that the member has read
     * the item at some point.
     */
    fun removeCompletion(participation: Participation, completedAt: Instant): Participation {
        val clearsCurrent = participation.completed &&
            participation.completionDates.lastOrNull() == completedAt

        return participation.copy(
            completionDates = participation.completionDates - completedAt,
            completed = if (clearsCurrent) false else participation.completed,
        )
    }
}
