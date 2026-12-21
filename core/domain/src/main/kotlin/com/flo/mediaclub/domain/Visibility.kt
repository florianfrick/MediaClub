package com.flo.mediaclub.domain

import java.time.Instant

/**
 * Hide and skip flags on a member's participation row.
 *
 * Hiding is private and removes an item only from the owner's Ongoing view.
 * Skipping is visible to the club, keeps the item in Ongoing, and shows
 * "Intending to skip" instead of progress. Neither flag counts as activity.
 */
object ItemVisibility {
    fun setHidden(participation: Participation, hidden: Boolean): Participation =
        participation.copy(hidden = hidden)

    /** Skipping applies to books and shows, not movies (see `docs/DESIGN.md`). */
    fun allowsSkip(mediaType: MediaType): Boolean =
        mediaType == MediaType.BOOK || mediaType == MediaType.TV

    /** Completed items cannot be marked as intending to skip. */
    fun setSkipped(participation: Participation, skipped: Boolean): Participation =
        if (skipped && participation.completed) {
            participation
        } else {
            participation.copy(skipped = skipped)
        }

    /**
     * The hidden flag is private to its owner. Other viewers get null so an API
     * response never reveals whether another member hid an item.
     */
    fun hiddenForViewer(
        participation: Participation,
        ownerId: String,
        viewerId: String,
    ): Boolean? = if (ownerId == viewerId) participation.hidden else null
}

/**
 * Computed views over the club's full item list. Neither Ongoing nor Club
 * Library is a stored status: Ongoing is the subset whose activity window is
 * open, excluding the caller's own hidden items; Club Library is every item.
 */
object OngoingView {
    /** True when the item's window is open and the viewer has not hidden it. */
    fun isVisible(
        activity: ItemActivity,
        viewerParticipation: Participation?,
        now: Instant,
    ): Boolean = activity.isOngoing(now) && viewerParticipation?.hidden != true

    fun <T> filter(
        items: List<T>,
        now: Instant,
        activityOf: (T) -> ItemActivity,
        viewerParticipationOf: (T) -> Participation?,
    ): List<T> = items.filter { item ->
        isVisible(
            activity = activityOf(item),
            viewerParticipation = viewerParticipationOf(item),
            now = now,
        )
    }

    /** Skipped incomplete items stay in Ongoing but display "Intending to skip". */
    fun showsIntendingToSkip(participation: Participation?): Boolean =
        participation?.let { it.skipped && !it.completed } == true
}
