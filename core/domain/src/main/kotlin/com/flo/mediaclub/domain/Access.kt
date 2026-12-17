package com.flo.mediaclub.domain

import java.time.Instant

/** Membership status. Leaving or being kicked does not by itself revoke access. */
enum class MembershipStatus { ACTIVE, LEFT, KICKED }

/**
 * The permission edge between a member and a club. Whole-member revocations
 * live here; per-item revocations live on [ItemShare].
 */
data class Membership(
    val status: MembershipStatus = MembershipStatus.ACTIVE,
    /** When the member last performed a write action (active-member rule). */
    val lastWriteAt: Instant? = null,
    /** Set when the club voted to revoke its access to this member's data. */
    val clubDataHiddenAt: Instant? = null,
    /** Set when the member deleted all of their data. */
    val memberDeletedAt: Instant? = null,
)

/** One member's sharing state for one item. */
data class ItemShare(
    /** Set when the member revoked this item from the club's view. */
    val clubHiddenAt: Instant? = null,
    /** Set when the member deleted this item personally. */
    val personalDeletedAt: Instant? = null,
)

/**
 * Read access for member-owned data. The club never holds a copy, so these
 * predicates are the whole of the permission model.
 */
object Access {
    fun clubCanRead(membership: Membership, share: ItemShare): Boolean =
        membership.clubDataHiddenAt == null &&
            membership.memberDeletedAt == null &&
            share.clubHiddenAt == null &&
            share.personalDeletedAt == null

    fun ownerCanRead(membership: Membership, share: ItemShare): Boolean =
        membership.memberDeletedAt == null && share.personalDeletedAt == null
}
