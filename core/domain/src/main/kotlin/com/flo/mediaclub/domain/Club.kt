package com.flo.mediaclub.domain

import java.time.Instant

/** Club visibility. Public clubs show a read-only preview through request/invite links. */
enum class ClubPrivacy { PRIVATE, PUBLIC }

/** What non-owner active members may do for one destructive action. */
enum class ActionPermission { OFF, PROPOSE, DIRECT }

/** What link kinds non-owner active members may create. */
enum class LinkPermission { NONE, REQUEST, INVITE }

/**
 * Club-wide permissions for non-owner active members. Owners always act
 * directly and may create either link kind. Defaults allow proposing only and
 * creating request links.
 */
data class ClubPermissions(
    val deleteItem: ActionPermission = ActionPermission.PROPOSE,
    val deleteQuestion: ActionPermission = ActionPermission.PROPOSE,
    val deleteSeries: ActionPermission = ActionPermission.PROPOSE,
    val kickMember: ActionPermission = ActionPermission.PROPOSE,
    val revokeMemberData: ActionPermission = ActionPermission.PROPOSE,
    val deleteClub: ActionPermission = ActionPermission.PROPOSE,
    val linkPermission: LinkPermission = LinkPermission.REQUEST,
) {
    fun forKind(kind: ProposalKind): ActionPermission = when (kind) {
        ProposalKind.DELETE_ITEM -> deleteItem
        ProposalKind.DELETE_QUESTION -> deleteQuestion
        ProposalKind.DELETE_SERIES -> deleteSeries
        ProposalKind.KICK_MEMBER -> kickMember
        ProposalKind.REVOKE_MEMBER_DATA -> revokeMemberData
        ProposalKind.DELETE_CLUB -> deleteClub
    }

    fun allowsCreatingLink(kind: InviteKind): Boolean = when (kind) {
        InviteKind.REQUEST -> linkPermission != LinkPermission.NONE
        InviteKind.INVITE -> linkPermission == LinkPermission.INVITE
    }
}

data class Club(
    val id: String,
    val name: String,
    val privacy: ClubPrivacy,
    val ownerId: String = "",
    val permissions: ClubPermissions = ClubPermissions(),
)

/**
 * The result of bootstrapping a club: the club itself plus its creator's
 * membership. The creator becomes the club's single owner.
 */
data class ClubBootstrap(
    val club: Club,
    val creatorMembership: Membership,
)

/** Rules for creating a club. See `docs/DESIGN.md` and `docs/API.md`. */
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
     * Creates a club and its creator's membership. The creator becomes the
     * owner and an active member whose last write is [now].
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
                ownerId = creatorId,
            ),
            creatorMembership = Membership(
                status = MembershipStatus.ACTIVE,
                lastWriteAt = now,
            ),
        )
    }
}
