package com.flo.mediaclub.domain

import java.time.Duration
import java.time.Instant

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
    /** The item a DELETE_ITEM proposal is about; null for other kinds. */
    val bookId: String? = null,
    /** The question a DELETE_QUESTION proposal is about; null for other kinds. */
    val questionId: String? = null,
    /** The member who cancelled the vote, once it has been rejected. */
    val cancelledBy: String? = null,
) {
    init {
        require(kind.hasTarget == (targetId != null)) {
            "$kind ${if (kind.hasTarget) "requires a target" else "does not take a target"}"
        }
        require((kind == ProposalKind.DELETE_ITEM) == (bookId != null)) {
            "$kind ${if (kind == ProposalKind.DELETE_ITEM) "requires a book id" else "does not take a book id"}"
        }
        require(bookId == null || bookId.isNotBlank()) { "bookId must not be blank" }
        require((kind == ProposalKind.DELETE_QUESTION) == (questionId != null)) {
            "$kind ${if (kind == ProposalKind.DELETE_QUESTION) "requires a question id" else "does not take a question id"}"
        }
        require(questionId == null || questionId.isNotBlank()) {
            "questionId must not be blank"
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
     * Drops voters who left the club or stopped being active, along with their
     * votes. The outcome is derived, so if the remaining voters have all said
     * yes, the proposal passes.
     */
    fun removeVoters(voterIds: Set<String>): Proposal {
        require(outcome == Outcome.PENDING) {
            "the proposal is already ${outcome.name.lowercase()}"
        }
        if (voterIds.isEmpty()) return this
        return copy(
            eligibleVoterIds = eligibleVoterIds - voterIds,
            votes = votes - voterIds,
        )
    }

    /** Drops one voter; see [removeVoters]. */
    fun removeVoter(voterId: String): Proposal = removeVoters(setOf(voterId))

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
            bookId: String? = null,
            questionId: String? = null,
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
                bookId = bookId,
                questionId = questionId,
            )
        }
    }
}

/**
 * Who counts as an active member and which members are engaged with an item.
 * See `docs/DESIGN.md` (*Permissions*, *Active member*) and
 * `docs/decisions/0018-proposals-and-delete-item.md`.
 */
object VotingRules {
    /** A member who performed no write within this window is inactive. */
    val ACTIVE_WINDOW: Duration = Duration.ofDays(90)

    /** Active means an `ACTIVE` membership with a write within 90 days. */
    fun isActive(membership: Membership, now: Instant): Boolean =
        membership.status == MembershipStatus.ACTIVE &&
            membership.lastWriteAt?.let { now.isBefore(it.plus(ACTIVE_WINDOW)) } == true

    /**
     * A member counts as engaged with an item when they tracked progress,
     * completed it, or rated it. Hide/skip-only rows do not count.
     */
    fun isRelevantParticipation(participation: Participation?): Boolean =
        participation != null && (
            participation.progress !is Progress.Untracked ||
                participation.completed ||
                participation.rating != null
            )

    /**
     * Computes the eligible voters for an item proposal: active members who
     * also have a relevant participation in [bookId] that the club can read.
     * Data the club's access was revoked from does not make a member eligible.
     */
    fun itemEligibleVoterIds(
        members: List<Pair<String, Membership>>,
        participationByMember: Map<String, Participation>,
        now: Instant,
    ): Set<String> = members
        .filter { (memberId, membership) ->
            isActive(membership, now) &&
                Access.clubCanRead(membership, ItemShare()) &&
                isRelevantParticipation(participationByMember[memberId])
        }
        .map { it.first }
        .toSet()

    /**
     * Computes the eligible voters for a question proposal: active members who
     * also answered the question and whose data the club can still read.
     * Answers the club's access was revoked from do not make a member eligible.
     */
    fun questionEligibleVoterIds(
        members: List<Pair<String, Membership>>,
        answeredMemberIds: Set<String>,
        now: Instant,
    ): Set<String> = members
        .filter { (memberId, membership) ->
            isActive(membership, now) &&
                Access.clubCanRead(membership, ItemShare()) &&
                memberId in answeredMemberIds
        }
        .map { it.first }
        .toSet()

    /**
     * Items that [targetId] shared and that have no other club-readable
     * participant after the club's access to [targetId] is revoked. These
     * items become inactive/removed from the Club Library. [participantIdsByBook]
     * must contain only members whose data the club can read and who actually
     * share item data (progress, completion, rating, like, answers, or skip);
     * a private hide-only row is not a participant.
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
}
