package com.flo.mediaclub.backend

import com.flo.mediaclub.domain.ClubPermissions
import com.flo.mediaclub.domain.ClubPrivacy
import com.flo.mediaclub.domain.Invite
import com.flo.mediaclub.domain.ItemShare
import com.flo.mediaclub.domain.JoinRequest
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.Meeting
import com.flo.mediaclub.domain.MeetingSeries
import com.flo.mediaclub.domain.Membership
import com.flo.mediaclub.domain.NotificationKind
import com.flo.mediaclub.domain.NotificationPreferences
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Proposal
import com.flo.mediaclub.domain.Question
import com.flo.mediaclub.domain.Rsvp
import java.time.Duration
import java.time.Instant

data class ClubRecord(
    val id: String,
    val name: String,
    val privacy: ClubPrivacy = ClubPrivacy.PRIVATE,
    val ownerId: String = "",
    val permissions: ClubPermissions = ClubPermissions(),
)

data class MemberRecord(
    val id: String,
    val name: String,
    val membership: Membership = Membership(),
)

/** Shared catalogue row, unique per provider id. Written only from the metadata provider. */
data class MediaRecord(
    val provider: String,
    val providerId: String,
    val title: String,
    val authors: List<String>,
    val totalPages: Int?,
    val audioSeconds: Int?,
    val coverUrl: String?,
    val releaseYear: Int?,
    val fetchedAt: Instant,
    val mediaType: MediaType = MediaType.BOOK,
    val overview: String? = null,
    /** Provider chapter metadata for books: count and optional 1-based starts. */
    val totalChapters: Int? = null,
    val chapterStartPages: List<Int> = emptyList(),
    /** TV metadata from TMDB: total seasons, total episodes, and episodes per season. */
    val totalSeasons: Int? = null,
    val totalEpisodes: Int? = null,
    val seasonEpisodeCounts: List<Int>? = null,
    /** Genre labels from the metadata provider (Hardcover tags or TMDB genres). */
    val genres: List<String> = emptyList(),
    /** Provider overall rating normalized to 0.0-10.0 tenths, or null when unavailable. */
    val providerRatingTenths: Int? = null,
    val providerRatingCount: Int? = null,
) {
    val mediaId: String get() = "${provider.lowercase()}:$providerId"
    val providerRating: Double? get() = providerRatingTenths?.let { it / 10.0 }

    companion object {
        const val PROVIDER_HARDCOVER = "HARDCOVER"
    }
}

/** Club-owned item row; references shared [MediaRecord] instead of copying metadata. */
data class BookItemRecord(
    val id: String,
    val mediaId: String,
    /** Optional member-supplied chapter total override; auto metadata lives on [MediaRecord]. */
    val totalChapters: Int?,
    val createdAt: Instant,
    /** Set when an approved or direct DELETE_ITEM action archives the item; archived rows stay retained. */
    val archivedAt: Instant? = null,
)

/** Resolved club item: club-owned item fields joined with shared media metadata. */
data class BookRecord(
    val id: String,
    val mediaId: String,
    val title: String,
    val authors: List<String>,
    val totalPages: Int? = null,
    val totalChapters: Int? = null,
    /** Optional 1-based chapter start pages paired with [totalChapters]. */
    val chapterStartPages: List<Int> = emptyList(),
    val audioSeconds: Int? = null,
    val coverUrl: String? = null,
    val releaseYear: Int? = null,
    val createdAt: Instant,
    val mediaType: MediaType = MediaType.BOOK,
    val overview: String? = null,
    val totalSeasons: Int? = null,
    val totalEpisodes: Int? = null,
    val seasonEpisodeCounts: List<Int>? = null,
    val genres: List<String> = emptyList(),
    /** Provider overall rating normalized to 0.0-10.0 tenths, or null when unavailable. */
    val providerRatingTenths: Int? = null,
    val providerRatingCount: Int? = null,
) {
    val providerRating: Double? get() = providerRatingTenths?.let { it / 10.0 }
}

data class ParticipationRecord(
    val bookId: String,
    val memberId: String,
    val participation: Participation,
    val version: Int,
    /** Per-item sharing flags from the member-owned row. */
    val share: ItemShare = ItemShare(),
)

/**
 * One member-owned item row resolved with its shared media metadata.
 * Stored once per user + canonical media id, outside any club.
 */
data class MemberItemRecord(
    val media: MediaRecord,
    val participation: Participation,
    val share: ItemShare,
    val version: Int,
    /** When the member first added or started this item, used as a recency fallback. */
    val createdAt: Instant? = null,
    /** Optional personal chapter-count override for books. */
    val totalChaptersOverride: Int? = null,
)

/** One per-recipient in-app notification/activity row. */
data class NotificationRecord(
    val userId: String,
    val id: String,
    val clubId: String,
    val kind: NotificationKind,
    val actorId: String,
    val bookId: String? = null,
    val meetingId: String? = null,
    val createdAt: Instant,
    val readAt: Instant? = null,
    /** Stable idempotency key for scheduled system notifications; null for member-action rows. */
    val dedupeKey: String? = null,
)

/** One registered push device Firebase Installation ID (FID) for a member. */
data class DeviceTokenRecord(
    val userId: String,
    val token: String,
    val platform: String,
    val updatedAt: Instant,
)

/** Durable push delivery work item written atomically with its action. */
data class PushOutboxRecord(
    val id: String,
    val notificationId: String,
    val userId: String,
    val clubId: String,
    val kind: NotificationKind,
    val actorId: String,
    val bookId: String? = null,
    val meetingId: String? = null,
    val createdAt: Instant,
    val attempts: Int = 0,
    val nextAttemptAt: Instant? = null,
    val lastError: String? = null,
    /** Device tokens already delivered for this outbox item; retries skip them. */
    val deliveredTokens: Set<String> = emptySet(),
)

/** A chunk of one atomic notification action, expanded asynchronously by the outbox worker. */
data class NotificationFanoutRecord(
    val id: String,
    val clubId: String,
    val kind: NotificationKind,
    val actorId: String,
    val recipientIds: List<String>,
    val bookId: String? = null,
    val meetingId: String? = null,
    val createdAt: Instant,
)

/** Dead-letter row recorded when a push outbox item exhausts all delivery attempts. */
data class FailedPushRecord(
    val id: String,
    val notificationId: String,
    val userId: String,
    val clubId: String,
    val kind: NotificationKind,
    val actorId: String,
    val bookId: String? = null,
    val meetingId: String? = null,
    val createdAt: Instant,
    val attempts: Int,
    val lastError: String?,
    val failedAt: Instant,
)

/** Extra notification rows to write atomically with the primary action. */
data class NotificationWrites(
    val notifications: List<NotificationRecord> = emptyList(),
    val outbox: List<PushOutboxRecord> = emptyList(),
    val fanout: List<NotificationFanoutRecord> = emptyList(),
)

/** One membership edge, used to find every club that may read a member's data. */
data class MembershipRecord(
    val clubId: String,
    val membership: Membership,
)

/** A club item archived (with its linked meetings/RSVPs removed) by a member data change. */
data class ClubArchive(
    val clubId: String,
    val effect: DeleteItemEffect,
)

/** Club-owned one-off meeting row with an optimistic-concurrency version. */
data class MeetingRecord(
    val meeting: Meeting,
    val version: Int,
)

/** Club-owned recurring series row with an optimistic-concurrency version. */
data class SeriesRecord(
    val series: MeetingSeries,
    val version: Int,
)

/** A meeting row to write: [expectedVersion] 0 creates, otherwise replaces that version. */
data class MeetingWrite(
    val meeting: Meeting,
    val expectedVersion: Int,
)

/** A series row update paired with the version the caller read. */
data class SeriesUpdate(
    val series: MeetingSeries,
    val expectedVersion: Int,
)

/** Member-owned RSVP row: one per meeting and member, written only by that member. */
data class RsvpRecord(
    val meetingId: String,
    val memberId: String,
    val response: Rsvp,
)

/** Club-owned governance proposal row with its current decision and optimistic version. */
data class ProposalRecord(
    val id: String,
    val proposal: Proposal,
    val createdBy: String,
    val createdAt: Instant,
    val updatedAt: Instant,
    val version: Int,
)

/** One join request row per user + club, with its optimistic version. */
data class JoinRequestRecord(
    val request: JoinRequest,
    val version: Int,
)

/**
 * The cascade applied when a DELETE_ITEM proposal is approved (or an item is
 * archived by a revocation): archive the club item and hard-delete its linked
 * stored meetings and their RSVPs. Member-owned participations and the shared
 * media row stay untouched.
 */
data class DeleteItemEffect(
    val bookId: String,
    val archivedAt: Instant,
    /** False when the item was already archived; skips the conditional archive write. */
    val archiveBook: Boolean,
    val meetingIds: List<String>,
    val rsvpKeys: List<Pair<String, String>>,
) : ProposalEffect

/**
 * Approval archives the question row (or writes the built-in default
 * question's archived tombstone); member answers stay on participation rows.
 */
data class DeleteQuestionEffect(
    val questionId: String,
    val archivedAt: Instant,
    /** False when the question was already archived; skips the conditional archive write. */
    val archiveQuestion: Boolean,
    /** Non-null for deleting the projected default question; puts a tombstone row. */
    val tombstoneQuestion: Question? = null,
) : ProposalEffect

/**
 * Approval stops a regular meeting series, hard-deletes its future stored
 * occurrences and their RSVPs, and notifies the club. Past occurrences stay.
 */
data class DeleteSeriesEffect(
    val seriesId: String,
    val expectedVersion: Int,
    val meetingIds: List<String>,
    val rsvpKeys: List<Pair<String, String>>,
) : ProposalEffect

/** Side effects applied atomically with an approved proposal. */
sealed interface ProposalEffect

/** Approval marks the target membership KICKED; data access is unchanged. */
data class KickMemberEffect(
    val targetId: String,
    val kickedAt: Instant,
) : ProposalEffect

/**
 * Approval revokes the club's access to the target's data and archives items
 * that no other member with club-readable access still shares.
 */
data class RevokeMemberDataEffect(
    val targetId: String,
    val revokedAt: Instant,
    val archivedItems: List<DeleteItemEffect> = emptyList(),
) : ProposalEffect

/** Approval hard-deletes the club's own rows; member-owned rows stay. */
data class DeleteClubEffect(
    val clubId: String,
) : ProposalEffect

/** A proposal row update paired with the version the caller read. */
data class ProposalUpdate(
    val proposal: ProposalRecord,
    val expectedVersion: Int,
    val effects: List<ProposalEffect> = emptyList(),
)

data class ClubRecords(
    val club: ClubRecord,
    val members: List<MemberRecord>,
    val books: List<BookRecord>,
    val participations: List<ParticipationRecord>,
    val meetings: List<MeetingRecord> = emptyList(),
    val rsvps: List<RsvpRecord> = emptyList(),
    val series: List<SeriesRecord> = emptyList(),
    val proposals: List<ProposalRecord> = emptyList(),
    val questions: List<Question> = emptyList(),
    val joinRequests: List<JoinRequestRecord> = emptyList(),
)

/** Raised when a conditional participation write loses an optimistic-concurrency race. */
class VersionConflictException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/** Raised when a conditional club-creation write finds an existing club or membership row. */
class ClubConflictException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/** Raised when an invite code collides with an existing invite or its creator row vanished. */
class InviteConflictException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/** Raised when a conditional join/reactivation/leave write loses a membership race. */
class MembershipConflictException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/** Raised when a meeting or RSVP write loses a version or membership-status race. */
class MeetingConflictException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/** Raised when a proposal decision/effect write loses a version or membership-status race. */
class ProposalConflictException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/** Raised when a question write loses an existence, archive, or membership race. */
class QuestionConflictException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/** Raised when a member-data write loses an optimistic-concurrency race. */
class MemberDataConflictException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/** Raised when a direct untouched-item archive loses an item or membership race. */
class ItemConflictException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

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

    /**
     * Updates the club's stored privacy and records [memberId]'s last write at
     * [now] in one transaction. Only active members may call this through the API.
     */
    fun updateClubPrivacy(clubId: String, privacy: ClubPrivacy, memberId: String, now: Instant)

    /** Updates non-owner permissions and records the owner's last write. */
    fun updateClubPermissions(
        clubId: String,
        permissions: ClubPermissions,
        memberId: String,
        now: Instant,
    )

    /** Transfers ownership from [actorId] to an active [newOwnerId] and records the actor's write. */
    fun transferOwner(clubId: String, newOwnerId: String, actorId: String, now: Instant)

    /** Looks up one shared media row by canonical id, or null when absent. */
    fun findMedia(mediaId: String): MediaRecord?

    /** All shared media rows in the catalogue (used by offline maintenance tools). */
    fun loadAllMedia(): List<MediaRecord>

    /** Every existing club, read through the club registry (no table scan). */
    fun loadAllClubs(): List<ClubRecord>

    /**
     * Inserts [media] when absent and returns the stored row. Concurrent writers
     * racing on the same provider id all receive the same canonical row.
     */
    fun putMediaIfAbsent(media: MediaRecord): MediaRecord

    /** Overwrites an existing shared media row, used to refresh stale provider metadata. */
    fun replaceMedia(media: MediaRecord)

    /**
     * Idempotently inserts the club item at its deterministic id. Returns true
     * when this call created the row and false when the club already had it.
     * [notificationWrites] are written atomically only when the row is created.
     */
    fun addBook(
        clubId: String,
        book: BookItemRecord,
        notificationWrites: NotificationWrites = NotificationWrites(),
        memberId: String? = null,
        now: Instant? = null,
        /** Optional starter member-owned participation written only when the row does not exist yet. */
        initialParticipation: Participation? = null,
    ): Boolean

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
     * updated. When [clearPendingJoinRequest] is true an existing pending
     * `JOIN_REQUEST` row for the member is removed in the same transaction
     * (an auto-join link supersedes an outstanding request). Throws
     * [MembershipConflictException] on a concurrent race.
     */
    fun joinClub(
        clubId: String,
        member: MemberRecord,
        isNewMember: Boolean,
        notificationWrites: NotificationWrites = NotificationWrites(),
        clearPendingJoinRequest: Boolean = false,
    )

    /**
     * Atomically marks the member's membership `LEFT` with [now] as its last
     * write and mirrors `LEFT` to the `USER#` index row. When [newOwnerId] is
     * non-null the club `META` owner is atomically transferred to that active
     * member in the same transaction. Throws [MembershipConflictException] when
     * the member is not active, vanished, or a transfer condition conflicted.
     */
    fun leaveClub(
        clubId: String,
        memberId: String,
        now: Instant,
        newOwnerId: String? = null,
    )

    /**
     * Writes or updates a single join request row (expectedVersion 0 creates)
     * and writes [notificationWrites] atomically.
     */
    fun saveJoinRequest(
        clubId: String,
        request: JoinRequestRecord,
        expectedVersion: Int,
        notificationWrites: NotificationWrites = NotificationWrites(),
    )

    /**
     * Atomically approves a pending join request, writes/reactivates [member],
     * mirrors its index row, records [actorId]'s last write, and writes
     * [notificationWrites]. Throws [MembershipConflictException] on conflict.
     */
    fun approveJoinRequest(
        clubId: String,
        request: JoinRequestRecord,
        expectedVersion: Int,
        member: MemberRecord,
        isNewMember: Boolean,
        actorId: String,
        now: Instant,
        notificationWrites: NotificationWrites = NotificationWrites(),
    )

    /**
     * Atomically rejects a pending join request, records [actorId]'s last
     * write, and writes [notificationWrites]. Throws [MembershipConflictException]
     * on conflict.
     */
    fun rejectJoinRequest(
        clubId: String,
        request: JoinRequestRecord,
        expectedVersion: Int,
        actorId: String,
        now: Instant,
        notificationWrites: NotificationWrites = NotificationWrites(),
    )

    /**
     * Atomically writes [participation] to the member-owned row for
     * [memberId] + [mediaId] (expecting [expectedVersion], zero when the member
     * has no row yet), preserving [share] flags. When [recordWriteAt] is non-null
     * the caller's club membership lastWriteAt is recorded atomically too, and
     * the whole-member `memberDeletedAt` flag is cleared on all of the caller's
     * memberships in the same transaction.
     */
    fun updateParticipation(
        clubId: String,
        bookId: String,
        mediaId: String,
        memberId: String,
        expectedVersion: Int,
        participation: Participation,
        share: ItemShare = ItemShare(),
        recordWriteAt: Instant? = null,
        notificationWrites: NotificationWrites = NotificationWrites(),
    )

    /**
     * Writes a member-owned item row addressed only by user + canonical media id
     * (no club context), used by the personal library. Expects [expectedVersion]
     * (zero when the row does not exist yet), preserves the row's creation
     * timestamp and chapter override unless supplied, clears whole-member
     * `memberDeletedAt` flags so fresh data becomes club-readable again, and
     * throws [MemberDataConflictException] on a concurrent version race.
     */
    fun upsertMemberItem(
        userId: String,
        mediaId: String,
        expectedVersion: Int,
        participation: Participation,
        share: ItemShare = ItemShare(),
        now: Instant,
        totalChaptersOverride: Int? = null,
    ) {
        throw UnsupportedOperationException("Personal member-item writes are not supported")
    }

    /** All member-owned item rows for [userId], including revoked-from-club rows. */
    fun loadMemberItems(userId: String): List<MemberItemRecord>

    /** All notification/activity rows owned by [userId]. */
    fun loadNotifications(userId: String): List<NotificationRecord>

    /** Per-member notification kind preferences; missing rows use defaults. */
    fun loadNotificationPreferences(userId: String): NotificationPreferences

    /** Batch-loads per-member notification preferences; missing rows use defaults. */
    fun loadNotificationPreferencesFor(userIds: Collection<String>): Map<String, NotificationPreferences>

    /** Saves [preferences] for [userId]. */
    fun saveNotificationPreferences(userId: String, preferences: NotificationPreferences)

    /** Writes new per-recipient notification rows (tests/migrations only). */
    fun addNotifications(notifications: List<NotificationRecord>)

    /**
     * Atomically writes a scheduled system [notification] and its push [outbox]
     * row once per non-null [NotificationRecord.dedupeKey]. Returns false when
     * the same dedupe key was already written.
     */
    fun createScheduledNotification(
        notification: NotificationRecord,
        outbox: PushOutboxRecord,
    ): Boolean

    /** Registered push FIDs for [userId]. */
    fun loadDeviceTokens(userId: String): List<DeviceTokenRecord>

    /** Registers an FID for [userId]; an FID previously owned by another user moves to [userId]. */
    fun registerDeviceToken(userId: String, token: String, platform: String, now: Instant)

    /** Removes an FID from [userId]'s devices (and the global owner row when owned by [userId]). */
    fun unregisterDeviceToken(userId: String, token: String)

    /** Pending push outbox rows. */
    fun loadPushOutbox(): List<PushOutboxRecord>

    /** Push outbox rows eligible for delivery at or before [now]. */
    fun loadDuePushOutbox(now: Instant): List<PushOutboxRecord>

    /**
     * Claims [record] for delivery by [workerId] until `now + lease`; returns
     * false when another unexpired worker already owns the row.
     */
    fun claimPushOutbox(
        record: PushOutboxRecord,
        workerId: String,
        now: Instant,
        lease: Duration,
    ): Boolean

    /** Updates an existing push outbox row (retry bookkeeping), moving its due-time key if needed. */
    fun savePushOutbox(record: PushOutboxRecord, previous: PushOutboxRecord? = null)

    /** Deletes a completed push outbox row. */
    fun deletePushOutbox(record: PushOutboxRecord)

    /** Stores a dead-letter row for a push outbox item that exhausted all attempts. */
    fun recordFailedPush(record: FailedPushRecord)

    /** Permanently failed push rows, for inspection and tests. */
    fun loadFailedPushes(): List<FailedPushRecord>

    /** Pending large-club notification fan-out events. */
    fun loadNotificationFanout(): List<NotificationFanoutRecord>

    /**
     * Claims [event] for [workerId] until `now + lease`; returns false when another
     * unexpired worker already owns the event.
     */
    fun claimNotificationFanout(
        event: NotificationFanoutRecord,
        workerId: String,
        now: Instant,
        lease: Duration,
    ): Boolean

    /** Expands [event] into recipient notification/outbox rows and deletes the event. */
    fun applyNotificationFanout(event: NotificationFanoutRecord)

    /** Marks the given notification rows read at [readAt]. */
    fun markNotificationsRead(notifications: List<NotificationRecord>, readAt: Instant)

    /** Every membership edge for [userId], including former (`LEFT`/`KICKED`) ones. */
    fun listMemberships(userId: String): List<MembershipRecord>

    /**
     * Atomically applies a self-revoke to [userId]'s item row for [mediaId]:
     * sets the club revocation flag when [deletePersonally] is false, or
     * permanently removes the item row when true. Also archives the club items
     * in [archives] and records the caller's last write on active memberships.
     */
    fun revokeItem(
        userId: String,
        mediaId: String,
        deletePersonally: Boolean,
        now: Instant,
        archives: List<ClubArchive>,
    )

    /**
     * Deliberately re-shares [mediaId]: clears the item's club revocation flag
     * and whole-member revocation flags on [userId]'s membership rows.
     */
    fun shareItem(userId: String, mediaId: String, now: Instant)

    /**
     * Clears the whole-member deletion flag when [userId] starts fresh data
     * after a personal clear-all, so the new rows are readable by clubs again.
     */
    fun clearMemberDeleted(userId: String, now: Instant)

    /**
     * Atomically clears all member-owned data for [userId]. When
     * [deletePersonally] is false every item gets the club revocation flag;
     * when true every item row is removed and all memberships get
     * `memberDeletedAt`. Also archives the club items in [archives].
     */
    fun clearMemberData(
        userId: String,
        deletePersonally: Boolean,
        now: Instant,
        archives: List<ClubArchive>,
    )

    /**
     * Atomically writes a new meeting and records [now] as the caller's
     * membership last write. Throws [MeetingConflictException] when the
     * meeting id, linked book, or active membership row conflicts.
     */
    fun createMeeting(
        clubId: String,
        meeting: Meeting,
        memberId: String,
        now: Instant,
        notificationWrites: NotificationWrites = NotificationWrites(),
        rsvpResponse: Rsvp? = null,
    )

    /**
     * Atomically replaces an existing meeting when its stored version equals
     * [expectedVersion], and records [now] as the caller's membership last
     * write. Throws [MeetingConflictException] on a version or membership race.
     */
    fun updateMeeting(
        clubId: String,
        meetingId: String,
        expectedVersion: Int,
        meeting: Meeting,
        memberId: String,
        now: Instant,
        notificationWrites: NotificationWrites = NotificationWrites(),
    )

    /**
     * Atomically writes or clears [memberId]'s own RSVP for [meetingId] (null
     * clears the row) and records [now] as the member's last write. Throws
     * [MeetingConflictException] when the meeting or active membership row is
     * missing or changed concurrently.
     */
    fun setRsvp(
        clubId: String,
        meetingId: String,
        memberId: String,
        response: Rsvp?,
        now: Instant,
    )

    /** Explicit dev-only seed. Replaces the club's existing rows. */
    fun seedClub(
        club: ClubRecord,
        members: List<MemberRecord>,
        books: List<BookRecord>,
        participations: List<ParticipationRecord>,
        meetings: List<MeetingRecord> = emptyList(),
        rsvps: List<RsvpRecord> = emptyList(),
        series: List<SeriesRecord> = emptyList(),
        proposals: List<ProposalRecord> = emptyList(),
        questions: List<Question> = emptyList(),
        joinRequests: List<JoinRequestRecord> = emptyList(),
    )

    /**
     * Atomically writes a new club question row and records [now] as the
     * caller's membership last write. Throws [QuestionConflictException] when
     * the id conflicts or the member is not active.
     */
    fun createQuestion(
        clubId: String,
        question: Question,
        memberId: String,
        now: Instant,
    )

    /**
     * Atomically replaces an existing, non-archived question row and records
     * [now] as the caller's membership last write. Throws
     * [QuestionConflictException] when the question is missing/archived or the
     * member is not active.
     */
    fun updateQuestion(
        clubId: String,
        question: Question,
        memberId: String,
        now: Instant,
    )

    /**
     * Atomically writes a new proposal row and records [now] as the caller's
     * membership last write. Throws [ProposalConflictException] when the id
     * conflicts or the member is not active.
     */
    fun createProposal(
        clubId: String,
        proposal: ProposalRecord,
        memberId: String,
        now: Instant,
        effects: List<ProposalEffect> = emptyList(),
        notificationWrites: NotificationWrites = NotificationWrites(),
    )

    /**
     * Atomically replaces a proposal (expecting [ProposalUpdate.expectedVersion]),
     * applies its approved effects, and records [now] as [memberId]'s last write
     * when non-null. Throws [ProposalConflictException] on any version,
     * membership, or effect conflict.
     */
    fun updateProposal(
        clubId: String,
        update: ProposalUpdate,
        memberId: String?,
        now: Instant,
        requireOwner: Boolean = false,
        notificationWrites: NotificationWrites = NotificationWrites(),
    ) = updateProposals(clubId, listOf(update), memberId, now, requireOwner, notificationWrites)

    /** Applies proposal updates and their effects in one transaction. */
    fun updateProposals(
        clubId: String,
        updates: List<ProposalUpdate>,
        memberId: String?,
        now: Instant,
        requireOwner: Boolean = false,
        notificationWrites: NotificationWrites = NotificationWrites(),
    )

    /**
     * Atomically writes a new recurring series and records [now] as the
     * caller's membership last write. Throws [MeetingConflictException] when
     * the series id conflicts or the member is not active.
     */
    fun createSeries(
        clubId: String,
        series: MeetingSeries,
        memberId: String,
        now: Instant,
        notificationWrites: NotificationWrites = NotificationWrites(),
    )

    /**
     * Atomically replaces [seriesId] (expecting [expectedVersion]) together
     * with the stored occurrence rows in [meetingWrites] (rescheduled slots or
     * reassigned pickers) and records [now] as the caller's last write.
     * Throws [MeetingConflictException] on any version or membership race.
     */
    fun updateSeries(
        clubId: String,
        seriesId: String,
        expectedVersion: Int,
        series: MeetingSeries,
        meetingWrites: List<MeetingWrite>,
        memberId: String,
        now: Instant,
        notificationWrites: NotificationWrites = NotificationWrites(),
    )

    /**
     * Atomically deletes [seriesId] (expecting [expectedVersion]), the given
     * future occurrence rows and their RSVP rows, and records the caller's
     * last write. Throws [MeetingConflictException] on a version/membership race.
     */
    fun deleteSeries(
        clubId: String,
        seriesId: String,
        expectedVersion: Int,
        meetingIds: List<String>,
        rsvpKeys: List<Pair<String, String>>,
        memberId: String,
        now: Instant,
        notificationWrites: NotificationWrites = NotificationWrites(),
    )

    /**
     * Best-effort cleanup: deletes old meeting rows and their RSVP rows and
     * folds series rotation anchors forward. Does not record a member write.
     * Throws [MeetingConflictException] when a series version changed.
     */
    fun pruneMeetings(
        clubId: String,
        meetingIds: List<String>,
        rsvpKeys: List<Pair<String, String>>,
        seriesUpdates: List<SeriesUpdate>,
    )

    /**
     * Archives an untouched club item directly, hard-deletes its linked stored
     * meetings and RSVPs from [effect], and records [now] as [memberId]'s
     * membership last write in one transaction. Throws [ItemConflictException]
     * when the item is already archived or the member is not active.
     */
    fun deleteUntouchedItem(
        clubId: String,
        effect: DeleteItemEffect,
        memberId: String,
        now: Instant,
    )
}
