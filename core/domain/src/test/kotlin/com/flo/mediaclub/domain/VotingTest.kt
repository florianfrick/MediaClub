package com.flo.mediaclub.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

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
}
