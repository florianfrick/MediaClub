package com.flo.mediaclub.domain

import java.time.Duration
import java.time.Instant

/** Rules for member display names. See `docs/decisions/0011-invites-join-leave.md`. */
object MemberNames {
    const val MAX_LENGTH = 80

    /**
     * Trims a display name. Returns null when it is absent or blank; throws
     * [IllegalArgumentException] when it is longer than [MAX_LENGTH].
     */
    fun normalize(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        require(trimmed.length <= MAX_LENGTH) {
            "Display name must be $MAX_LENGTH characters or fewer"
        }
        return trimmed
    }
}

/** Membership transitions for joining, reactivating, and self-leaving a club. */
object MembershipRules {
    fun isActive(membership: Membership): Boolean = membership.status == MembershipStatus.ACTIVE

    /**
     * Joining or rejoining makes the membership active and records [now] as the
     * last write. Permanent revocation flags are preserved; rejoining never
     * restores revoked access.
     */
    fun join(existing: Membership?, now: Instant): Membership =
        existing?.copy(status = MembershipStatus.ACTIVE, lastWriteAt = now)
            ?: Membership(status = MembershipStatus.ACTIVE, lastWriteAt = now)

    /** Self-leave marks the membership left; data and access flags are untouched. */
    fun leave(existing: Membership, now: Instant): Membership =
        existing.copy(status = MembershipStatus.LEFT, lastWriteAt = now)

    /**
     * A passed kick marks the membership kicked. Like leaving, it does not by
     * itself revoke the club's access to the member's data.
     */
    fun kick(existing: Membership, now: Instant): Membership =
        existing.copy(status = MembershipStatus.KICKED, lastWriteAt = now)

    /**
     * A passed club vote revokes the club's access to the member's data. The
     * flag is permanent for the club; a first revocation time is kept.
     */
    fun revokeData(existing: Membership, now: Instant): Membership =
        existing.copy(clubDataHiddenAt = existing.clubDataHiddenAt ?: now)
}

/** One invite link grant for a club. The code is the lookup key. */
data class Invite(
    val code: String,
    val clubId: String,
    val createdBy: String,
    val createdAt: Instant,
    val expiresAt: Instant,
)

/**
 * Invite code and link rules. Codes are 8 characters from an unambiguous
 * uppercase alphabet and are reusable until they expire. See
 * `docs/decisions/0011-invites-join-leave.md`.
 */
object Invites {
    const val CODE_LENGTH = 8
    const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    val DEFAULT_TTL: Duration = Duration.ofDays(14)
    const val LINK_PREFIX = "com.flo.mediaclub://join?code="

    /** Trims and uppercases a code, then checks its shape. */
    fun normalizeCode(raw: String): String {
        val code = raw.trim().uppercase()
        require(
            code.length == CODE_LENGTH && code.all { it in ALPHABET },
        ) { "Invalid invite code" }
        return code
    }

    fun create(
        code: String,
        clubId: String,
        createdBy: String,
        now: Instant,
        ttl: Duration = DEFAULT_TTL,
    ): Invite {
        require(clubId.isNotBlank()) { "Club id is required" }
        require(createdBy.isNotBlank()) { "Inviter id is required" }
        return Invite(
            code = normalizeCode(code),
            clubId = clubId,
            createdBy = createdBy,
            createdAt = now,
            expiresAt = now.plus(ttl),
        )
    }

    /** An invite is expired at or after [Invite.expiresAt]. */
    fun isExpired(invite: Invite, now: Instant): Boolean = !now.isBefore(invite.expiresAt)

    fun link(code: String): String = LINK_PREFIX + normalizeCode(code)
}
