package com.flo.mediaclub.domain

/** What a club vote decides. */
enum class ProposalKind {
    KICK_MEMBER,
    REVOKE_MEMBER_DATA,
    DELETE_ITEM,
    DELETE_QUESTION,
    DELETE_CLUB,
}

/** Strictly yes or no. Not voting is not a vote; it only blocks approval. */
enum class Vote { YES, NO }

/**
 * Lifecycle of a proposal. A vote passes only when every eligible voter has
 * said yes. Otherwise it stays open until a member who is blocking it cancels.
 */
enum class Outcome { PENDING, APPROVED, REJECTED }

/** Kinds whose proposal names the member it is about. */
val ProposalKind.hasTarget: Boolean
    get() = this == ProposalKind.KICK_MEMBER || this == ProposalKind.REVOKE_MEMBER_DATA

/**
 * A destructive action waiting for unanimous agreement.
 *
 * The eligible set is chosen when the proposal is created and never grows. It
 * shrinks when a voter leaves the club or stops being active, because a member
 * who is no longer relevant must not be able to hold a vote open.
 */
data class Proposal(
    val kind: ProposalKind,
    /** Who may vote. Fixed at creation, except for removals. */
    val eligibleVoterIds: Set<String>,
    /** Votes cast so far, at most one per member. */
    val votes: Map<String, Vote> = emptyMap(),
    /** The member a kick or data revocation is about; null for other kinds. */
    val targetId: String? = null,
    /** The member who cancelled the vote, once it has been rejected. */
    val cancelledBy: String? = null,
) {
    init {
        require(kind.hasTarget == (targetId != null)) {
            "$kind ${if (kind.hasTarget) "requires a target" else "does not take a target"}"
        }
        val ineligible = votes.keys - eligibleVoterIds
        require(ineligible.isEmpty()) {
            "votes from members who cannot vote: $ineligible"
        }
        require(cancelledBy == null || cancelledBy in eligibleVoterIds) {
            "$cancelledBy cannot cancel a vote they could not take part in"
        }
    }

    /**
     * PENDING until decided. A no vote does not reject on its own: the vote
     * stays open so the member can change their mind, and only a blocking member
     * can end it. An empty eligible set therefore never approves, which the
     * design lists as an open question ("no active members").
     */
    val outcome: Outcome
        get() = when {
            cancelledBy != null -> Outcome.REJECTED
            eligibleVoterIds.isNotEmpty() &&
                votes.keys == eligibleVoterIds &&
                votes.values.all { it == Vote.YES } -> Outcome.APPROVED
            else -> Outcome.PENDING
        }

    /** True while [voterId] may cast or change a vote. */
    fun canVote(voterId: String): Boolean =
        outcome == Outcome.PENDING && voterId in eligibleVoterIds

    /**
     * True when this member is why the vote cannot pass: they are eligible and
     * have not said yes. Only such a member may cancel.
     */
    fun isBlocking(voterId: String): Boolean =
        outcome == Outcome.PENDING &&
            voterId in eligibleVoterIds &&
            votes[voterId] != Vote.YES

    /**
     * Casts [voterId]'s vote, or replaces the one they already cast. Throws when
     * the member cannot vote or the vote is already decided.
     */
    fun castVote(voterId: String, vote: Vote): Proposal {
        require(outcome == Outcome.PENDING) {
            "the proposal is already ${outcome.name.lowercase()}"
        }
        require(voterId in eligibleVoterIds) { "$voterId is not an eligible voter" }
        return copy(votes = votes + (voterId to vote))
    }

    /** Takes back [voterId]'s vote, as if they had never voted. */
    fun withdrawVote(voterId: String): Proposal {
        require(outcome == Outcome.PENDING) {
            "the proposal is already ${outcome.name.lowercase()}"
        }
        require(voterId in votes) { "$voterId has not voted" }
        return copy(votes = votes - voterId)
    }

    /**
     * Cancels the vote. Only a member currently blocking it may do so, so a
     * member who has said yes cannot end a vote that others are still deciding.
     */
    fun cancel(voterId: String): Proposal {
        require(outcome == Outcome.PENDING) {
            "the proposal is already ${outcome.name.lowercase()}"
        }
        require(voterId in eligibleVoterIds) { "$voterId is not an eligible voter" }
        require(votes[voterId] != Vote.YES) {
            "$voterId has voted yes and is not blocking the vote"
        }
        return copy(cancelledBy = voterId)
    }

    /**
     * Drops a voter who left the club or stopped being active, along with their
     * vote. The outcome is derived, so if the remaining voters have all said
     * yes, the proposal passes.
     */
    fun removeVoter(voterId: String): Proposal {
        require(outcome == Outcome.PENDING) {
            "the proposal is already ${outcome.name.lowercase()}"
        }
        return copy(
            eligibleVoterIds = eligibleVoterIds - voterId,
            votes = votes - voterId,
        )
    }

    companion object {
        /**
         * Creates a proposal with its eligible set fixed.
         *
         * [relevantMemberIds] is the caller's set of relevant active members
         * (all active members for a club-wide action; active members who added,
         * tracked, or rated the item for an item or question). Activity is never
         * computed here. The target is then adjusted by kind: never eligible for
         * a kick, and eligible for a data revocation only while they are an
         * active, non-kicked member, because their own yes is required.
         *
         * [targetIsActive] is an input, not a lookup: callers pass true only for
         * a member who is active and not kicked.
         */
        fun create(
            kind: ProposalKind,
            relevantMemberIds: Set<String>,
            targetId: String? = null,
            targetIsActive: Boolean = false,
        ): Proposal {
            val eligible = when {
                kind == ProposalKind.KICK_MEMBER && targetId != null ->
                    relevantMemberIds - targetId
                kind == ProposalKind.REVOKE_MEMBER_DATA && targetIsActive ->
                    relevantMemberIds + setOfNotNull(targetId)
                kind == ProposalKind.REVOKE_MEMBER_DATA && targetId != null ->
                    relevantMemberIds - targetId
                else -> relevantMemberIds
            }

            return Proposal(
                kind = kind,
                eligibleVoterIds = eligible,
                targetId = targetId,
            )
        }
    }
}
