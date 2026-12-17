package com.flo.mediaclub.backend

import com.flo.mediaclub.domain.ClubPrivacy
import com.flo.mediaclub.domain.Invite
import com.flo.mediaclub.domain.ItemActivity
import com.flo.mediaclub.domain.Membership
import com.flo.mediaclub.domain.Participation
import java.time.Instant

data class ClubRecord(
    val id: String,
    val name: String,
    val privacy: ClubPrivacy = ClubPrivacy.PRIVATE,
)

data class MemberRecord(
    val id: String,
    val name: String,
    val membership: Membership = Membership(),
)

data class BookRecord(
    val id: String,
    val title: String,
    val author: String,
    val totalPages: Int?,
    val totalChapters: Int?,
    val activity: ItemActivity,
    val createdAt: Instant,
)

data class ParticipationRecord(
    val bookId: String,
    val memberId: String,
    val participation: Participation,
    val version: Int,
)

data class ClubRecords(
    val club: ClubRecord,
    val members: List<MemberRecord>,
    val books: List<BookRecord>,
    val participations: List<ParticipationRecord>,
)

/** Raised when a conditional participation write loses an optimistic-concurrency race. */
class VersionConflictException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/** Raised when a conditional club-creation write finds an existing club or membership row. */
class ClubConflictException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/** Raised when an invite code collides with an existing invite or its creator row vanished. */
class InviteConflictException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/** Raised when a conditional join/reactivation/leave write loses a membership race. */
class MembershipConflictException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/**
 * Storage boundary shared by the API handler and the dev seeder. Both the
 * DynamoDB implementation and the test in-memory implementation enforce the
 * same version and transaction semantics.
 */
interface ClubStore {
    /** Loads a club and all of its library rows, or null when the club does not exist. */
    fun loadClub(clubId: String): ClubRecords?

    /** Clubs where [userId] has an active membership, ordered by name then id. */
    fun listActiveClubs(userId: String): List<ClubRecord>

    /**
     * Atomically writes [club] and [creator]'s active membership row with
     * conditional writes. Throws [ClubConflictException] when a row exists.
     */
    fun createClub(club: ClubRecord, creator: MemberRecord)

    fun addBook(clubId: String, book: BookRecord)

    /**
     * Atomically writes [invite] with a conditional put (throwing
     * [InviteConflictException] when the code already exists) and records
     * [invite.createdAt] as the creator's last write. When [memberName] is
     * non-null the creator's stored display name is refreshed too.
     */
    fun createInvite(invite: Invite, memberName: String? = null)

    /** Looks up an invite by its normalized code, or null when unknown. */
    fun findInvite(code: String): Invite?

    /**
     * Atomically writes [member]'s membership row and the `USER#` index row.
     * When [isNewMember] is true both rows must not exist yet; otherwise the
     * existing membership row is replaced with the reactivated one (preserving
     * any revocation flags on [member.membership]) and the index row is
     * updated. Throws [MembershipConflictException] on a concurrent race.
     */
    fun joinClub(clubId: String, member: MemberRecord, isNewMember: Boolean)

    /**
     * Atomically marks the member's membership `LEFT` with [now] as its last
     * write and mirrors `LEFT` to the `USER#` index row. Throws
     * [MembershipConflictException] when the member is not active or vanished.
     */
    fun leaveClub(clubId: String, memberId: String, now: Instant)

    /**
     * Atomically writes [participation] (expecting [expectedVersion], zero when
     * the member has no row yet) and appends a completion-date row when
     * [newCompletionDate] is not null. When [activity] is non-null the book's
     * activity window is refreshed too; hide/skip pass null so they do not
     * count as activity.
     */
    fun updateParticipation(
        clubId: String,
        bookId: String,
        memberId: String,
        expectedVersion: Int,
        participation: Participation,
        activity: ItemActivity?,
        newCompletionDate: Instant?,
    )

    /** Explicit dev-only seed. Replaces the club's existing rows. */
    fun seedClub(
        club: ClubRecord,
        members: List<MemberRecord>,
        books: List<BookRecord>,
        participations: List<ParticipationRecord>,
    )
}
