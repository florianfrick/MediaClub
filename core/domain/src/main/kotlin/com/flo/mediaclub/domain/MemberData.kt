package com.flo.mediaclub.domain

import java.time.Instant

/**
 * Member actions on their own item data and per-item sharing state.
 * See `docs/decisions/0030-member-owned-data-model.md`.
 */
object ItemSharing {
    /** Revokes the item from the club view only; personal data is retained. */
    fun revokeFromClub(share: ItemShare, now: Instant): ItemShare =
        share.copy(clubHiddenAt = share.clubHiddenAt ?: now)

    /** Deletes the item personally everywhere; the first deletion time is kept. */
    fun deletePersonally(share: ItemShare, now: Instant): ItemShare =
        share.copy(personalDeletedAt = share.personalDeletedAt ?: now)

    /** Deliberately re-shares an item with clubs by clearing its club revocation. */
    fun shareAgain(share: ItemShare): ItemShare = share.copy(clubHiddenAt = null)

    /**
     * True when the member's item row holds data the club can see: tracked
     * progress, completion state or history, rating, like, answers, or an
     * "intending to skip" flag. A private hide-only row does not count as
     * sharing with the club and does not keep an item alive in the library.
     */
    fun hasSharedData(participation: Participation): Boolean =
        participation.progress !is Progress.Untracked ||
            participation.completed ||
            participation.hasCompletedBefore ||
            participation.completionDates.isNotEmpty() ||
            participation.rating != null ||
            participation.liked ||
            participation.answers.isNotEmpty() ||
            participation.skipped

    /** True when the club may read this member's data for one item. */
    fun sharesWithClub(
        membership: Membership,
        share: ItemShare,
        participation: Participation,
    ): Boolean = Access.clubCanRead(membership, share) && hasSharedData(participation)
}

/** Rules for the personal library: a member's own items outside any club. */
object PersonalLibrary {
    /** True when a member item row has anything worth showing in the personal view. */
    fun hasData(participation: Participation): Boolean =
        participation.progress !is Progress.Untracked ||
            participation.completed ||
            participation.hasCompletedBefore ||
            participation.completionDates.isNotEmpty() ||
            participation.rating != null ||
            participation.liked ||
            participation.answers.isNotEmpty() ||
            participation.hidden ||
            participation.skipped

    /** Completion history, oldest first. */
    fun history(participation: Participation): List<Instant> =
        participation.completionDates.sorted()

    /** Filters personal-library rows to those that carry member data. */
    fun <T> visible(items: List<T>, participationOf: (T) -> Participation): List<T> =
        items.filter { hasData(participationOf(it)) }
}
