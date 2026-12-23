package com.flo.mediaclub.domain

/** Destructive club actions that may be proposed or performed directly. */
enum class ProposalKind {
    KICK_MEMBER,
    REVOKE_MEMBER_DATA,
    DELETE_ITEM,
    DELETE_QUESTION,
    DELETE_SERIES,
    DELETE_CLUB,
}

/** Lifecycle of a proposal: pending owner approval, approved, or rejected/cancelled. */
enum class Outcome { PENDING, APPROVED, REJECTED }

/** Kinds whose proposal names the target it is about (a member or series). */
val ProposalKind.hasTarget: Boolean
    get() = this == ProposalKind.KICK_MEMBER ||
        this == ProposalKind.REVOKE_MEMBER_DATA ||
        this == ProposalKind.DELETE_SERIES

/**
 * A proposed destructive action. Non-owner proposals are visible only to their
 * creator and the club owner; the owner approves or rejects them. Direct actions
 * by the owner (or a member granted DIRECT permission) are recorded approved
 * immediately.
 */
data class Proposal(
    val kind: ProposalKind,
    val targetId: String? = null,
    val bookId: String? = null,
    val questionId: String? = null,
    val outcome: Outcome = Outcome.PENDING,
    /** Member who approved, rejected, cancelled, or performed this directly. */
    val decidedBy: String? = null,
) {
    init {
        require(kind.hasTarget == (targetId != null)) {
            "$kind ${if (kind.hasTarget) "requires a target" else "does not take a target"}"
        }
        require((kind == ProposalKind.DELETE_ITEM) == (bookId != null)) {
            "$kind ${if (kind == ProposalKind.DELETE_ITEM) "requires a book id" else "does not take a book id"}"
        }
        require(targetId == null || targetId.isNotBlank()) { "targetId must not be blank" }
        require(bookId == null || bookId.isNotBlank()) { "bookId must not be blank" }
        require((kind == ProposalKind.DELETE_QUESTION) == (questionId != null)) {
            "$kind ${if (kind == ProposalKind.DELETE_QUESTION) "requires a question id" else "does not take a question id"}"
        }
        require(questionId == null || questionId.isNotBlank()) {
            "questionId must not be blank"
        }
        require(decidedBy == null || decidedBy.isNotBlank()) { "decidedBy must not be blank" }
    }

    fun approve(actorId: String): Proposal {
        require(outcome == Outcome.PENDING) { "the proposal is already ${outcome.name.lowercase()}" }
        return copy(outcome = Outcome.APPROVED, decidedBy = actorId)
    }

    fun reject(actorId: String): Proposal {
        require(outcome == Outcome.PENDING) { "the proposal is already ${outcome.name.lowercase()}" }
        return copy(outcome = Outcome.REJECTED, decidedBy = actorId)
    }
}

/** Applies club permission rules for non-owner members. */
object ProposalPermissions {
    fun allows(
        isOwner: Boolean,
        permissions: ClubPermissions,
        kind: ProposalKind,
        required: ActionPermission,
    ): Boolean {
        if (isOwner) return true
        val granted = permissions.forKind(kind)
        return when (required) {
            ActionPermission.OFF -> granted == ActionPermission.OFF
            ActionPermission.PROPOSE -> granted != ActionPermission.OFF
            ActionPermission.DIRECT -> granted == ActionPermission.DIRECT
        }
    }
}

/**
 * Items that [targetId] shared and that have no other club-readable
 * participant after the club's access to [targetId] is revoked. These items
 * become inactive/removed from the Club Library. [participantIdsByBook] must
 * contain only members whose data the club can read and who actually share
 * item data (progress, completion, rating, like, answers, or skip); a private
 * hide-only row is not a participant.
 */
fun itemsToArchiveOnRevocation(
    targetId: String,
    bookIds: List<String>,
    participantIdsByBook: Map<String, Set<String>>,
    memberships: Map<String, Membership>,
): List<String> = bookIds.filter { bookId ->
    val participants = participantIdsByBook[bookId].orEmpty()
    targetId in participants && participants.none { other ->
        other != targetId &&
            memberships[other]?.let { Access.clubCanRead(it, ItemShare()) } == true
    }
}
