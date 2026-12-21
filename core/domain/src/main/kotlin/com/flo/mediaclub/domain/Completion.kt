package com.flo.mediaclub.domain

import java.time.Instant

/** A member's answers to club questions, keyed by question id. */
typealias Answers = Map<String, String>

/**
 * One member's participation in one item. There is exactly one of these per
 * member and item, so ratings and answers are current values for the current
 * completion rather than a history of every read.
 */
data class Participation(
    val progress: Progress = Progress.Untracked,
    val completed: Boolean = false,
    /** When the current completion happened; null when incomplete or completed before joining. */
    val completedAt: Instant? = null,
    val rating: Rating? = null,
    /** Optional binary heart flag: true = liked, false = default neutral. */
    val liked: Boolean = false,
    val answers: Answers = emptyMap(),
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
            completed -> 100
            skipped -> null
            progress is Progress.Tracked -> progress.percent
            progress is Progress.SeasonEpisode -> progress.percent
            else -> null
        }
}

object Completion {
    /**
     * Marks the item complete: progress jumps to the member's total, the single
     * completion date is set, and any "intending to skip" flag is cleared.
     * Untracked members have nothing to fill, so their progress stays untracked
     * and only the completion state changes.
     */
    fun markComplete(
        participation: Participation,
        completedAt: Instant,
        rating: Rating? = participation.rating,
        answers: Answers = participation.answers,
    ): Participation = participation.copy(
        progress = participation.progress.finished(),
        completed = true,
        completedAt = completedAt,
        skipped = false,
        rating = rating,
        answers = answers,
    )

    /**
     * Marks an item complete when the member finished it before joining. No
     * completion date is invented (completedAt stays null); progress fills to
     * the member's total and any "intending to skip" flag is cleared.
     */
    fun markCompletedBeforeJoining(participation: Participation): Participation =
        participation.copy(
            progress = participation.progress.finished(),
            completed = true,
            completedAt = null,
            skipped = false,
        )

    /**
     * Applies new progress. Dropping below the end of a completed item clears
     * the completion and its rating, like, and answers, so those belong only to
     * the current completion. Tracking progress also clears "intending to skip".
     */
    fun editProgress(participation: Participation, progress: Progress): Participation {
        if (!progress.isFull) {
            val clearsCompletionData = participation.completed ||
                participation.completedAt != null ||
                participation.rating != null ||
                participation.liked ||
                participation.answers.isNotEmpty()
            return if (clearsCompletionData) {
                participation.copy(
                    progress = progress,
                    completed = false,
                    completedAt = null,
                    rating = null,
                    liked = false,
                    answers = emptyMap(),
                    skipped = if (progress is Progress.Untracked) participation.skipped else false,
                )
            } else {
                participation.copy(
                    progress = progress,
                    skipped = if (progress is Progress.Untracked) participation.skipped else false,
                )
            }
        }
        return participation.copy(progress = progress, skipped = false)
    }

    /**
     * Clears the member's progress back to untracked and ends the current
     * completion, removing its rating, like, and answers.
     */
    fun clearProgress(participation: Participation): Participation =
        participation.copy(
            progress = Progress.Untracked,
            completed = false,
            completedAt = null,
            rating = null,
            liked = false,
            answers = emptyMap(),
        )

    /** Starts a fresh read at the beginning, clearing the completion and its data. */
    fun startReread(participation: Participation): Participation =
        participation.copy(
            completed = false,
            completedAt = null,
            rating = null,
            liked = false,
            answers = emptyMap(),
            skipped = false,
            progress = participation.progress.restarted(),
        )
}
