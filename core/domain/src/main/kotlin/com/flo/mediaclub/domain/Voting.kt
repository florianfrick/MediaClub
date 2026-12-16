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

/** Lifecycle of a proposal. The backend finalizes; this type only derives the state. */
enum class Outcome { PENDING, APPROVED, REJECTED }

/** Kinds whose proposal names the member it is about. */
val ProposalKind.hasTarget: Boolean
    get() = this == ProposalKind.KICK_MEMBER || this == ProposalKind.REVOKE_MEMBER_DATA

/**
 * A destructive action waiting for unanimous agreement.
 *
 * The eligible set is chosen when the proposal is created and frozen from then
 * on: it is never recomputed from who is active now, so a member leaving
 * mid-vote cannot unlock an approval that was already blocked.
 */
data class Proposal(
    val kind: ProposalKind,
    /** Who may vote, frozen at creation. */
    val eligibleVoterIds: Set<String>,
    /** Votes cast so far, at most one per member. */
    val votes: Map<String, Vote> = emptyMap(),
    /** The member a kick or data revocation is about; null for other kinds. */
    val targetId: String? = null,
) {
    init {
        require(kind.hasTarget == (targetId != null)) {
            "$kind ${if (kind.hasTarget) "requires a target" else "does not take a target"}"
        }
        val ineligible = votes.keys - eligibleVoterIds
        require(ineligible.isEmpty()) {
            "votes from members who cannot vote: $ineligible"
        }
    }

    /**
     * PENDING until decided. One NO rejects immediately; approval needs every
     * eligible voter, so silence blocks rather than approves. An empty eligible
     * set therefore never approves, which the design lists as an open question
     * ("no active members").
     */
    val outcome: Outcome
        get() = when {
            votes.containsValue(Vote.NO) -> Outcome.REJECTED
            eligibleVoterIds.isNotEmpty() &&
                votes.keys == eligibleVoterIds &&
                votes.values.all { it == Vote.YES } -> Outcome.APPROVED
            else -> Outcome.PENDING
        }

    /** True while [voterId] may still make their single vote. */
    fun canVote(voterId: String): Boolean =
        outcome == Outcome.PENDING &&
            voterId in eligibleVoterIds &&
            voterId !in votes

    /**
     * Casts [vote] for [voterId] and returns the updated proposal.
     *
     * Throws when the member is not eligible, has already voted, or the
     * proposal is already decided. Votes cannot currently be changed or
     * withdrawn; that is an assumption to revisit when the UI exists.
     */
    fun castVote(voterId: String, vote: Vote): Proposal {
        require(outcome == Outcome.PENDING) {
            "the proposal is already ${outcome.name.lowercase()}"
        }
        require(voterId in eligibleVoterIds) { "$voterId is not an eligible voter" }
        require(voterId !in votes) { "$voterId has already voted" }
        return copy(votes = votes + (voterId to vote))
    }

    companion object {
        /**
         * Creates a proposal with its eligible set frozen.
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
