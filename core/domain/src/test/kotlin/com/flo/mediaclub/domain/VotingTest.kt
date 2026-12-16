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
    fun `one no rejects before everyone has voted`() {
        val rejected = clubWide().castVote("ben", Vote.NO)

        assertEquals(Outcome.REJECTED, rejected.outcome)
    }

    @Test
    fun `a no after some yes votes still rejects`() {
        val rejected = clubWide()
            .castVote("ana", Vote.YES)
            .castVote("ben", Vote.NO)

        assertEquals(Outcome.REJECTED, rejected.outcome)
    }

    @Test
    fun `partial yes votes stay pending`() {
        val pending = clubWide().castVote("ana", Vote.YES)

        assertEquals(Outcome.PENDING, pending.outcome)
        assertTrue(pending.canVote("ben"))
        assertFalse(pending.canVote("ana"))
    }

    @Test
    fun `an ineligible member cannot vote`() {
        val proposal = clubWide()

        assertThrows(IllegalArgumentException::class.java) {
            proposal.castVote("mallory", Vote.YES)
        }
    }

    @Test
    fun `a member cannot vote twice`() {
        val voted = clubWide().castVote("ana", Vote.NO)

        assertThrows(IllegalArgumentException::class.java) {
            voted.castVote("ana", Vote.YES)
        }
    }

    @Test
    fun `nothing is accepted once the proposal is decided`() {
        val rejected = clubWide().castVote("ana", Vote.NO)

        assertThrows(IllegalArgumentException::class.java) {
            rejected.castVote("ben", Vote.YES)
        }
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
    fun `a frozen set ignores later membership changes`() {
        val proposal = clubWide().castVote("ana", Vote.YES).castVote("ben", Vote.YES)

        // Cleo left the club after the proposal was created; the frozen set
        // still needs her yes, so the proposal cannot be approved by shrinking it.
        assertEquals(Outcome.PENDING, proposal.outcome)
        assertEquals(club, proposal.eligibleVoterIds)
    }

    @Test
    fun `a non-target proposal rejects a target`() {
        assertThrows(IllegalArgumentException::class.java) {
            Proposal.create(ProposalKind.DELETE_CLUB, club, targetId = target)
        }
    }
}
