package com.flo.mediaclub.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

class VotingTest {
    private val club = setOf("ana", "ben", "cleo")
    private val target = "cleo"

    private fun clubWide() = Proposal.create(ProposalKind.DELETE_CLUB, club)

    @Test
    fun `unanimous yes approves`() {
        val proposal = clubWide()

        assertEquals(Outcome.PENDING, proposal.castVote("ana", Vote.YES).outcome)
        assertEquals(Outcome.PENDING, proposal.castVote("ana", Vote.YES).castVote("ben", Vote.YES).outcome)

        val approved = proposal
            .castVote("ana", Vote.YES)
            .castVote("ben", Vote.YES)
            .castVote("cleo", Vote.YES)

        assertEquals(Outcome.APPROVED, approved.outcome)
    }

    @Test
    fun `one no stays pending instead of rejecting`() {
        val pending = clubWide().castVote("ben", Vote.NO)

        assertEquals(Outcome.PENDING, pending.outcome)
        assertTrue(pending.isBlocking("ben"))
        assertTrue(pending.canVote("ben"))
    }

    @Test
    fun `a no after some yes votes stays pending`() {
        val pending = clubWide()
            .castVote("ana", Vote.YES)
            .castVote("ben", Vote.NO)

        assertEquals(Outcome.PENDING, pending.outcome)
        assertFalse(pending.isBlocking("ana"))
        assertTrue(pending.isBlocking("ben"))
    }

    @Test
    fun `partial yes votes stay pending`() {
        val pending = clubWide().castVote("ana", Vote.YES)

        assertEquals(Outcome.PENDING, pending.outcome)
        assertTrue(pending.canVote("ben"))
        assertTrue(pending.canVote("ana"))
        assertFalse(pending.isBlocking("ana"))
        assertTrue(pending.isBlocking("ben"))
    }

    @Test
    fun `a voter can change no to yes and approve`() {
        val approved = clubWide()
            .castVote("ana", Vote.YES)
            .castVote("ben", Vote.YES)
            .castVote("cleo", Vote.NO)
            .castVote("cleo", Vote.YES)

        assertEquals(Outcome.APPROVED, approved.outcome)
    }

    @Test
    fun `a voter can change yes to no and block approval`() {
        val pending = clubWide()
            .castVote("ana", Vote.YES)
            .castVote("ben", Vote.YES)
            .castVote("ben", Vote.NO)

        assertEquals(Outcome.PENDING, pending.outcome)
        assertTrue(pending.isBlocking("ben"))
        assertFalse(pending.isBlocking("ana"))
    }

    @Test
    fun `a voter can withdraw their vote`() {
        val withdrawn = clubWide()
            .castVote("ana", Vote.YES)
            .castVote("ben", Vote.YES)
            .withdrawVote("ana")

        assertEquals(Outcome.PENDING, withdrawn.outcome)
        assertFalse(withdrawn.votes.containsKey("ana"))
        assertTrue(withdrawn.canVote("ana"))
        assertTrue(withdrawn.isBlocking("ana"))

        val approved = withdrawn.castVote("ana", Vote.YES).castVote("cleo", Vote.YES)

        assertEquals(Outcome.APPROVED, approved.outcome)
    }

    @Test
    fun `withdrawing without a vote is rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            clubWide().withdrawVote("ana")
        }
    }

    @Test
    fun `an ineligible member cannot vote`() {
        val proposal = clubWide()

        assertThrows(IllegalArgumentException::class.java) {
            proposal.castVote("mallory", Vote.YES)
        }
    }

    @Test
    fun `an eligible member who has not voted can cancel`() {
        val proposal = Proposal.create(
            ProposalKind.KICK_MEMBER,
            setOf("ana", "ben", "cleo", "dave"),
            targetId = "dave",
        )
            .castVote("ana", Vote.YES)
            .castVote("ben", Vote.YES)

        val rejected = proposal.cancel("cleo")

        assertEquals(Outcome.REJECTED, rejected.outcome)
        assertEquals("cleo", rejected.cancelledBy)
    }

    @Test
    fun `a member who voted no can cancel`() {
        val proposal = clubWide()
            .castVote("ana", Vote.YES)
            .castVote("ben", Vote.NO)

        val rejected = proposal.cancel("ben")

        assertEquals(Outcome.REJECTED, rejected.outcome)
        assertEquals("ben", rejected.cancelledBy)
    }

    @Test
    fun `a member who changes to no becomes able to cancel`() {
        val proposal = clubWide()
            .castVote("ana", Vote.YES)
            .castVote("ben", Vote.YES)
            .castVote("ben", Vote.NO)

        val rejected = proposal.cancel("ben")

        assertEquals(Outcome.REJECTED, rejected.outcome)
        assertEquals("ben", rejected.cancelledBy)
    }

    @Test
    fun `a yes voter cannot cancel`() {
        val proposal = clubWide().castVote("ana", Vote.YES)

        assertThrows(IllegalArgumentException::class.java) {
            proposal.cancel("ana")
        }
    }

    @Test
    fun `an ineligible member cannot cancel`() {
        val proposal = clubWide().castVote("ana", Vote.NO)

        assertThrows(IllegalArgumentException::class.java) {
            proposal.cancel("mallory")
        }
    }

    @Test
    fun `nothing is accepted once the proposal is rejected`() {
        val rejected = clubWide().castVote("ana", Vote.NO).cancel("ana")

        assertThrows(IllegalArgumentException::class.java) {
            rejected.castVote("ben", Vote.YES)
        }
        assertThrows(IllegalArgumentException::class.java) {
            rejected.withdrawVote("ana")
        }
        assertThrows(IllegalArgumentException::class.java) {
            rejected.cancel("ben")
        }
        assertThrows(IllegalArgumentException::class.java) {
            rejected.removeVoter("ben")
        }
    }

    @Test
    fun `nothing is accepted once the proposal is approved`() {
        val approved = clubWide()
            .castVote("ana", Vote.YES)
            .castVote("ben", Vote.YES)
            .castVote("cleo", Vote.YES)

        assertThrows(IllegalArgumentException::class.java) {
            approved.castVote("ana", Vote.NO)
        }
        assertThrows(IllegalArgumentException::class.java) {
            approved.withdrawVote("ana")
        }
        assertThrows(IllegalArgumentException::class.java) {
            approved.cancel("ana")
        }
        assertThrows(IllegalArgumentException::class.java) {
            approved.removeVoter("ana")
        }
    }

    @Test
    fun `a member leaving mid-vote is removed and the remaining yes votes approve`() {
        val pending = clubWide()
            .castVote("ana", Vote.YES)
            .castVote("ben", Vote.YES)

        assertEquals(Outcome.PENDING, pending.outcome)

        val approved = pending.removeVoter("cleo")

        assertEquals(Outcome.APPROVED, approved.outcome)
        assertEquals(setOf("ana", "ben"), approved.eligibleVoterIds)
        assertFalse(approved.votes.containsKey("cleo"))
    }

    @Test
    fun `removing a voter drops their no vote`() {
        val approved = clubWide()
            .castVote("ana", Vote.YES)
            .castVote("ben", Vote.YES)
            .castVote("cleo", Vote.NO)
            .removeVoter("cleo")

        assertEquals(Outcome.APPROVED, approved.outcome)
        assertEquals(setOf("ana", "ben"), approved.eligibleVoterIds)
    }

    @Test
    fun `removing a voter keeps the vote pending while others have not said yes`() {
        val pending = clubWide()
            .castVote("ana", Vote.YES)
            .removeVoter("ben")

        assertEquals(Outcome.PENDING, pending.outcome)
        assertEquals(setOf("ana", "cleo"), pending.eligibleVoterIds)

        val approved = pending.removeVoter("cleo")

        assertEquals(Outcome.APPROVED, approved.outcome)
        assertEquals(setOf("ana"), approved.eligibleVoterIds)
    }

    @Test
    fun `a kick never lets the target vote`() {
        val proposal = Proposal.create(ProposalKind.KICK_MEMBER, club, targetId = target)

        assertEquals(setOf("ana", "ben"), proposal.eligibleVoterIds)
        assertFalse(proposal.canVote(target))
        assertThrows(IllegalArgumentException::class.java) {
            proposal.castVote(target, Vote.YES)
        }
    }

    @Test
    fun `the target of a kick cannot cancel`() {
        val proposal = Proposal.create(ProposalKind.KICK_MEMBER, club, targetId = target)
            .castVote("ana", Vote.YES)

        assertThrows(IllegalArgumentException::class.java) {
            proposal.cancel(target)
        }
    }

    @Test
    fun `a kick approves without the target`() {
        val approved = Proposal.create(ProposalKind.KICK_MEMBER, club, targetId = target)
            .castVote("ana", Vote.YES)
            .castVote("ben", Vote.YES)

        assertEquals(Outcome.APPROVED, approved.outcome)
    }

    @Test
    fun `a kick requires a target`() {
        assertThrows(IllegalArgumentException::class.java) {
            Proposal.create(ProposalKind.KICK_MEMBER, club)
        }
    }

    @Test
    fun `a data revocation excludes an inactive target`() {
        val proposal = Proposal.create(
            ProposalKind.REVOKE_MEMBER_DATA,
            club,
            targetId = target,
            targetIsActive = false,
        )

        assertEquals(setOf("ana", "ben"), proposal.eligibleVoterIds)
        assertFalse(proposal.canVote(target))
    }

    @Test
    fun `a data revocation includes an active target`() {
        val proposal = Proposal.create(
            ProposalKind.REVOKE_MEMBER_DATA,
            club,
            targetId = target,
            targetIsActive = true,
        )

        assertTrue(proposal.canVote(target))
        assertEquals(club, proposal.eligibleVoterIds)
    }

    @Test
    fun `an active target's yes is required to revoke their data`() {
        val withoutTarget = Proposal.create(
            ProposalKind.REVOKE_MEMBER_DATA,
            club,
            targetId = target,
            targetIsActive = true,
        )
            .castVote("ana", Vote.YES)
            .castVote("ben", Vote.YES)

        assertEquals(Outcome.PENDING, withoutTarget.outcome)

        val withTarget = withoutTarget.castVote(target, Vote.YES)

        assertEquals(Outcome.APPROVED, withTarget.outcome)
    }

    @Test
    fun `an empty eligible set never approves`() {
        val proposal = Proposal.create(ProposalKind.DELETE_CLUB, emptySet())

        assertEquals(Outcome.PENDING, proposal.outcome)
        assertThrows(IllegalArgumentException::class.java) {
            proposal.castVote("ana", Vote.YES)
        }
    }

    @Test
    fun `a non-target proposal rejects a target`() {
        assertThrows(IllegalArgumentException::class.java) {
            Proposal.create(ProposalKind.DELETE_CLUB, club, targetId = target)
        }
    }

    @Test
    fun `a delete item proposal carries its book id`() {
        val proposal = Proposal.create(
            ProposalKind.DELETE_ITEM,
            setOf("ana", "ben"),
            bookId = "book-1",
        )

        assertEquals("book-1", proposal.bookId)
        assertEquals(Outcome.PENDING, proposal.outcome)
    }

    @Test
    fun `a delete item proposal requires a book id`() {
        assertThrows(IllegalArgumentException::class.java) {
            Proposal.create(ProposalKind.DELETE_ITEM, setOf("ana"))
        }
    }

    @Test
    fun `a non-item proposal rejects a book id`() {
        assertThrows(IllegalArgumentException::class.java) {
            Proposal.create(ProposalKind.DELETE_CLUB, setOf("ana"), bookId = "book-1")
        }
    }

    @Test
    fun `removing several voters at once recomputes the outcome`() {
        val approved = clubWide()
            .castVote("ana", Vote.YES)
            .removeVoters(setOf("ben", "cleo"))

        assertEquals(Outcome.APPROVED, approved.outcome)
        assertEquals(setOf("ana"), approved.eligibleVoterIds)
        assertTrue(approved.votes.keys == setOf("ana"))
    }

    @Test
    fun `removing voters from a decided proposal is rejected`() {
        val rejected = clubWide().castVote("ana", Vote.NO).cancel("ana")

        assertThrows(IllegalArgumentException::class.java) {
            rejected.removeVoters(setOf("ben"))
        }
    }

    @Test
    fun `active member requires active status and a write within ninety days`() {
        val now = Instant.parse("2026-03-01T18:00:00Z")
        val recent = Membership(lastWriteAt = now.minus(Duration.ofDays(89)))
        val edge = Membership(lastWriteAt = now.minus(VotingRules.ACTIVE_WINDOW))
        val left = Membership(
            status = MembershipStatus.LEFT,
            lastWriteAt = now.minus(Duration.ofDays(1)),
        )
        val neverWrote = Membership(lastWriteAt = null)

        assertTrue(VotingRules.isActive(recent, now))
        assertFalse(VotingRules.isActive(edge, now))
        assertFalse(VotingRules.isActive(left, now))
        assertFalse(VotingRules.isActive(neverWrote, now))
    }

    @Test
    fun `relevant participation means tracked completed or rated`() {
        assertTrue(
            VotingRules.isRelevantParticipation(
                Participation(progress = Progress.Tracked(ProgressMethod.PAGES, 10, 100)),
            ),
        )
        assertTrue(
            VotingRules.isRelevantParticipation(
                Participation(
                    progress = Progress.SeasonEpisode(1, 2, listOf(10, 10)),
                ),
            ),
        )
        assertTrue(VotingRules.isRelevantParticipation(Participation(completed = true)))
        assertTrue(
            VotingRules.isRelevantParticipation(
                Participation(rating = Rating.of(8.5)),
            ),
        )
        assertFalse(VotingRules.isRelevantParticipation(Participation()))
        assertFalse(VotingRules.isRelevantParticipation(Participation(hidden = true, skipped = true)))
        assertFalse(VotingRules.isRelevantParticipation(null))
    }

    @Test
    fun `item eligible voters are active engaged members only`() {
        val now = Instant.parse("2026-03-01T18:00:00Z")
        val members = listOf(
            "ana" to Membership(lastWriteAt = now.minus(Duration.ofDays(1))),
            "ben" to Membership(lastWriteAt = now.minus(Duration.ofDays(1))),
            "cleo" to Membership(
                status = MembershipStatus.LEFT,
                lastWriteAt = now.minus(Duration.ofDays(1)),
            ),
            "dave" to Membership(lastWriteAt = now.minus(Duration.ofDays(100))),
            "eve" to Membership(lastWriteAt = now.minus(Duration.ofDays(1))),
        )
        val participations = mapOf(
            "ana" to Participation(progress = Progress.Tracked(ProgressMethod.PAGES, 10, 100)),
            "ben" to Participation(hidden = true),
            "cleo" to Participation(completed = true),
            "dave" to Participation(completed = true),
            "eve" to Participation(rating = Rating.of(9.0)),
        )

        val eligible = VotingRules.itemEligibleVoterIds(members, participations, now)

        assertEquals(setOf("ana", "eve"), eligible)
    }

    @Test
    fun `item eligible voters exclude members whose data the club cannot read`() {
        val now = Instant.parse("2026-03-01T18:00:00Z")
        val active = Membership(lastWriteAt = now.minus(Duration.ofDays(1)))
        val revoked = active.copy(clubDataHiddenAt = now.minus(Duration.ofDays(2)))
        val members = listOf("ana" to active, "ben" to revoked)
        val participations = mapOf(
            "ana" to Participation(completed = true),
            "ben" to Participation(completed = true),
        )

        assertEquals(
            setOf("ana"),
            VotingRules.itemEligibleVoterIds(members, participations, now),
        )
    }

    @Test
    fun `items to archive on revocation are those with no other club-readable participant`() {
        val now = Instant.parse("2026-03-01T18:00:00Z")
        val active = Membership(lastWriteAt = now)
        val revoked = active.copy(clubDataHiddenAt = now)
        val left = Membership(
            status = MembershipStatus.LEFT,
            lastWriteAt = now,
            clubDataHiddenAt = now,
        )
        val memberships = mapOf(
            "maya" to revoked,
            "alex" to active,
            "sam" to left,
        )
        val participants = mapOf(
            "book-shared" to setOf("maya", "alex"),
            "book-only-maya" to setOf("maya"),
            "book-with-hidden" to setOf("maya", "sam"),
            "book-other" to setOf("alex"),
        )

        val archived = VotingRules.itemsToArchiveOnRevocation(
            targetId = "maya",
            bookIds = listOf("book-shared", "book-only-maya", "book-with-hidden", "book-other"),
            participantIdsByBook = participants,
            memberships = memberships,
        )

        assertEquals(listOf("book-only-maya", "book-with-hidden"), archived)
    }

    @Test
    fun `a delete question proposal carries its question id`() {
        val proposal = Proposal.create(
            ProposalKind.DELETE_QUESTION,
            setOf("ana", "ben"),
            questionId = "question-1",
        )

        assertEquals("question-1", proposal.questionId)
        assertNull(proposal.bookId)
        assertEquals(Outcome.PENDING, proposal.outcome)
    }

    @Test
    fun `a delete question proposal requires a question id`() {
        assertThrows(IllegalArgumentException::class.java) {
            Proposal.create(ProposalKind.DELETE_QUESTION, setOf("ana"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            Proposal.create(ProposalKind.DELETE_QUESTION, setOf("ana"), questionId = " ")
        }
    }

    @Test
    fun `a non-question proposal rejects a question id`() {
        assertThrows(IllegalArgumentException::class.java) {
            Proposal.create(
                ProposalKind.DELETE_CLUB,
                setOf("ana"),
                questionId = "question-1",
            )
        }
    }

    @Test
    fun `question eligible voters are active answerers the club can read`() {
        val now = Instant.parse("2026-03-01T18:00:00Z")
        val active = Membership(lastWriteAt = now.minus(Duration.ofDays(1)))
        val members = listOf(
            "ana" to active,
            "ben" to active,
            "cleo" to Membership(
                status = MembershipStatus.LEFT,
                lastWriteAt = now.minus(Duration.ofDays(1)),
            ),
            "dave" to Membership(lastWriteAt = now.minus(Duration.ofDays(100))),
            "eve" to active.copy(clubDataHiddenAt = now.minus(Duration.ofDays(2))),
        )
        val answered = setOf("ana", "cleo", "dave", "eve")

        val eligible = VotingRules.questionEligibleVoterIds(members, answered, now)

        assertEquals(setOf("ana"), eligible)
    }
}
