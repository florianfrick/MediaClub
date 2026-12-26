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
 * Query for the Ongoing view: items with reading activity in [range], optionally
 * only for one active [memberId]. The default is 7 days across all active
 * members.
 */
data class OngoingQuery(
    val range: ReadingRange = ReadingRange.SEVEN_DAYS,
    val memberId: String? = null,
) {
    val isDefault: Boolean
        get() = range == ReadingRange.SEVEN_DAYS && memberId == null
}

/**
 * Computed views over the club's full item list. Neither Ongoing nor Club
 * Library is a stored status: Ongoing is items with a member reading timestamp
 * inside the selected range (excluding the caller's own hidden items); Club
 * Library is every item.
 */
object OngoingView {
    /** Skipped incomplete items stay in Ongoing but display "Intending to skip". */
    fun showsIntendingToSkip(participation: Participation?): Boolean =
        participation?.let { it.skipped && !it.completed } == true

    /**
     * Most recent reading activity matching [query] among active members
     * ([activeMemberIds]). A selected member must be active; former members are
     * not shown as Ongoing participants.
     */
    fun <T> latestReadingAt(
        item: T,
        query: OngoingQuery,
        activeMemberIds: Set<String>,
        participationOf: (T, String) -> Participation?,
    ): Instant? {
        val memberIds = query.memberId?.let(::listOf) ?: activeMemberIds.toList()
        return memberIds.asSequence()
            .filter { it in activeMemberIds }
            .mapNotNull { memberId ->
                ReadingActivity.latestActivity(participationOf(item, memberId))
            }
            .maxOrNull()
    }

    /** True when the item has qualifying reading activity and the viewer has not hidden it. */
    fun <T> isVisible(
        item: T,
        query: OngoingQuery,
        now: Instant,
        activeMemberIds: Set<String>,
        viewerParticipation: Participation?,
        participationOf: (T, String) -> Participation?,
    ): Boolean {
        if (viewerParticipation?.hidden == true) return false
        val latest = latestReadingAt(item, query, activeMemberIds, participationOf) ?: return false
        return query.range.includes(latest, now)
    }

    /**
     * Filters to items with matching reading activity in range, excluding the
     * viewer's hidden items, and sorts by most recent matching reading activity.
     */
    fun <T> filter(
        items: List<T>,
        query: OngoingQuery,
        now: Instant,
        activeMemberIds: Set<String>,
        viewerParticipationOf: (T) -> Participation?,
        participationOf: (T, String) -> Participation?,
    ): List<T> = items
        .mapNotNull { item ->
            if (viewerParticipationOf(item)?.hidden == true) return@mapNotNull null
            val latest = latestReadingAt(item, query, activeMemberIds, participationOf)
                ?: return@mapNotNull null
            if (!query.range.includes(latest, now)) return@mapNotNull null
            item to latest
        }
        .sortedByDescending { it.second }
        .map { it.first }
}
