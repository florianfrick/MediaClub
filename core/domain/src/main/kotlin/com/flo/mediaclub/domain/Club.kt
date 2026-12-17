package com.flo.mediaclub.domain

import java.time.Instant

/** Club visibility. Public clubs are read-only for viewers; joining needs an invite. */
enum class ClubPrivacy { PRIVATE, PUBLIC }

data class Club(
    val id: String,
    val name: String,
    val privacy: ClubPrivacy,
)

/**
 * The result of bootstrapping a club: the club itself plus its creator's
 * membership. There is no club-owner role; the creator is simply the first
 * active member.
 */
data class ClubBootstrap(
    val club: Club,
    val creatorMembership: Membership,
)

/** Rules for creating a club. See `docs/decisions/0010-club-creation.md`. */
object ClubCreation {
    const val MAX_NAME_LENGTH = 80

    /** Clubs start private because public read access is not implemented yet. */
    val DEFAULT_PRIVACY: ClubPrivacy = ClubPrivacy.PRIVATE

    /**
     * Trims the name and checks it is 1..[MAX_NAME_LENGTH] characters. Throws
     * [IllegalArgumentException] with a user-facing message when invalid.
     */
    fun normalizeName(raw: String): String {
        val name = raw.trim()
        require(name.isNotEmpty()) { "Club name is required" }
        require(name.length <= MAX_NAME_LENGTH) {
            "Club name must be $MAX_NAME_LENGTH characters or fewer"
        }
        return name
    }

    /**
     * Creates a club and its creator's membership. The creator becomes an
     * active member whose last write is [now], with no access flags set.
     */
    fun create(
        clubId: String,
        rawName: String,
        creatorId: String,
        now: Instant,
        privacy: ClubPrivacy = DEFAULT_PRIVACY,
    ): ClubBootstrap {
        require(clubId.isNotBlank()) { "Club id is required" }
        require(creatorId.isNotBlank()) { "Creator id is required" }
        return ClubBootstrap(
            club = Club(
                id = clubId,
                name = normalizeName(rawName),
                privacy = privacy,
            ),
            creatorMembership = Membership(
                status = MembershipStatus.ACTIVE,
                lastWriteAt = now,
            ),
        )
    }
}
