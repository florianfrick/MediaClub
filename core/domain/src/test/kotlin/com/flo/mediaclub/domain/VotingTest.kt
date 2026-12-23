package com.flo.mediaclub.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class VotingTest {
    private val now = Instant.parse("2026-03-01T18:00:00Z")

    @Test
    fun `a pending proposal can be approved by an actor`() {
        val proposal = Proposal(ProposalKind.DELETE_CLUB)

        val approved = proposal.approve("alex")

        assertEquals(Outcome.PENDING, proposal.outcome)
        assertNull(proposal.decidedBy)
        assertEquals(Outcome.APPROVED, approved.outcome)
        assertEquals("alex", approved.decidedBy)
    }

    @Test
    fun `a pending proposal can be rejected by an actor`() {
        val rejected = Proposal(ProposalKind.DELETE_CLUB).reject("alex")

        assertEquals(Outcome.REJECTED, rejected.outcome)
        assertEquals("alex", rejected.decidedBy)
    }

    @Test
    fun `a decided proposal cannot be decided again`() {
        val approved = Proposal(ProposalKind.DELETE_CLUB).approve("alex")
        val rejected = Proposal(ProposalKind.DELETE_CLUB).reject("alex")

        assertThrows(IllegalArgumentException::class.java) { approved.approve("maya") }
        assertThrows(IllegalArgumentException::class.java) { approved.reject("maya") }
        assertThrows(IllegalArgumentException::class.java) { rejected.approve("maya") }
        assertThrows(IllegalArgumentException::class.java) { rejected.reject("maya") }
    }

    @Test
    fun `target kinds require a target and non-target kinds reject one`() {
        assertThrows(IllegalArgumentException::class.java) {
            Proposal(ProposalKind.KICK_MEMBER)
        }
        assertThrows(IllegalArgumentException::class.java) {
            Proposal(ProposalKind.KICK_MEMBER, targetId = " ")
        }
        assertThrows(IllegalArgumentException::class.java) {
            Proposal(ProposalKind.REVOKE_MEMBER_DATA)
        }
        assertThrows(IllegalArgumentException::class.java) {
            Proposal(ProposalKind.DELETE_SERIES)
        }
        assertThrows(IllegalArgumentException::class.java) {
            Proposal(ProposalKind.DELETE_SERIES, targetId = " ")
        }
        assertThrows(IllegalArgumentException::class.java) {
            Proposal(ProposalKind.DELETE_CLUB, targetId = "maya")
        }
        assertEquals("maya", Proposal(ProposalKind.KICK_MEMBER, targetId = "maya").targetId)
        assertEquals("series-1", Proposal(ProposalKind.DELETE_SERIES, targetId = "series-1").targetId)
    }

    @Test
    fun `book and question ids belong only to their kinds`() {
        assertEquals(
            "book-1",
            Proposal(ProposalKind.DELETE_ITEM, bookId = "book-1").bookId,
        )
        assertThrows(IllegalArgumentException::class.java) {
            Proposal(ProposalKind.DELETE_ITEM)
        }
        assertThrows(IllegalArgumentException::class.java) {
            Proposal(ProposalKind.DELETE_ITEM, bookId = " ")
        }
        assertThrows(IllegalArgumentException::class.java) {
            Proposal(ProposalKind.DELETE_CLUB, bookId = "book-1")
        }
        assertEquals(
            "question-1",
            Proposal(ProposalKind.DELETE_QUESTION, questionId = "question-1").questionId,
        )
        assertThrows(IllegalArgumentException::class.java) {
            Proposal(ProposalKind.DELETE_QUESTION)
        }
        assertThrows(IllegalArgumentException::class.java) {
            Proposal(ProposalKind.DELETE_QUESTION, questionId = " ")
        }
        assertThrows(IllegalArgumentException::class.java) {
            Proposal(ProposalKind.DELETE_CLUB, questionId = "question-1")
        }
    }

    @Test
    fun `decidedBy must not be blank`() {
        assertThrows(IllegalArgumentException::class.java) {
            Proposal(ProposalKind.DELETE_CLUB, decidedBy = " ")
        }
    }

    @Test
    fun `owners always have every permission including direct actions`() {
        val allOff = ClubPermissions(
            deleteItem = ActionPermission.OFF,
            deleteQuestion = ActionPermission.OFF,
            deleteSeries = ActionPermission.OFF,
            kickMember = ActionPermission.OFF,
            revokeMemberData = ActionPermission.OFF,
            deleteClub = ActionPermission.OFF,
        )
        ProposalKind.values().forEach { kind ->
            ActionPermission.values().forEach { required ->
                assertTrue(ProposalPermissions.allows(true, allOff, kind, required))
            }
        }
    }

    @Test
    fun `non-owner permission gates direct and propose levels`() {
        val permissions = ClubPermissions(
            deleteItem = ActionPermission.OFF,
            deleteQuestion = ActionPermission.PROPOSE,
            kickMember = ActionPermission.DIRECT,
        )

        assertFalse(
            ProposalPermissions.allows(
                false, permissions, ProposalKind.DELETE_ITEM, ActionPermission.PROPOSE,
            ),
        )
        assertFalse(
            ProposalPermissions.allows(
                false, permissions, ProposalKind.DELETE_ITEM, ActionPermission.DIRECT,
            ),
        )
        assertTrue(
            ProposalPermissions.allows(
                false, permissions, ProposalKind.DELETE_ITEM, ActionPermission.OFF,
            ),
        )

        assertTrue(
            ProposalPermissions.allows(
                false, permissions, ProposalKind.DELETE_QUESTION, ActionPermission.PROPOSE,
            ),
        )
        assertFalse(
            ProposalPermissions.allows(
                false, permissions, ProposalKind.DELETE_QUESTION, ActionPermission.DIRECT,
            ),
        )

        assertTrue(
            ProposalPermissions.allows(
                false, permissions, ProposalKind.KICK_MEMBER, ActionPermission.PROPOSE,
            ),
        )
        assertTrue(
            ProposalPermissions.allows(
                false, permissions, ProposalKind.KICK_MEMBER, ActionPermission.DIRECT,
            ),
        )
        assertFalse(
            ProposalPermissions.allows(
                false, permissions, ProposalKind.KICK_MEMBER, ActionPermission.OFF,
            ),
        )
        val seriesPermissions = ClubPermissions(
            deleteSeries = ActionPermission.PROPOSE,
        )
        assertTrue(
            ProposalPermissions.allows(
                false, seriesPermissions, ProposalKind.DELETE_SERIES, ActionPermission.PROPOSE,
            ),
        )
        assertFalse(
            ProposalPermissions.allows(
                false, seriesPermissions, ProposalKind.DELETE_SERIES, ActionPermission.DIRECT,
            ),
        )
        assertFalse(
            ProposalPermissions.allows(
                false,
                ClubPermissions(deleteSeries = ActionPermission.OFF),
                ProposalKind.DELETE_SERIES,
                ActionPermission.PROPOSE,
            ),
        )
    }

    @Test
    fun `club permissions map kinds and default to propose with request links`() {
        val defaults = ClubPermissions()

        assertEquals(ActionPermission.PROPOSE, defaults.deleteItem)
        assertEquals(ActionPermission.PROPOSE, defaults.deleteQuestion)
        assertEquals(ActionPermission.PROPOSE, defaults.deleteSeries)
        assertEquals(ActionPermission.PROPOSE, defaults.kickMember)
        assertEquals(ActionPermission.PROPOSE, defaults.revokeMemberData)
        assertEquals(ActionPermission.PROPOSE, defaults.deleteClub)
        assertEquals(LinkPermission.REQUEST, defaults.linkPermission)
        assertEquals(ActionPermission.PROPOSE, defaults.forKind(ProposalKind.DELETE_ITEM))
        assertEquals(ActionPermission.PROPOSE, defaults.forKind(ProposalKind.DELETE_QUESTION))
        assertEquals(ActionPermission.PROPOSE, defaults.forKind(ProposalKind.DELETE_SERIES))
        assertEquals(ActionPermission.PROPOSE, defaults.forKind(ProposalKind.KICK_MEMBER))
        assertEquals(ActionPermission.PROPOSE, defaults.forKind(ProposalKind.REVOKE_MEMBER_DATA))
        assertEquals(ActionPermission.PROPOSE, defaults.forKind(ProposalKind.DELETE_CLUB))
    }

    @Test
    fun `link permissions gate request and invite link creation`() {
        val none = ClubPermissions(linkPermission = LinkPermission.NONE)
        val request = ClubPermissions(linkPermission = LinkPermission.REQUEST)
        val invite = ClubPermissions(linkPermission = LinkPermission.INVITE)

        assertFalse(none.allowsCreatingLink(InviteKind.REQUEST))
        assertFalse(none.allowsCreatingLink(InviteKind.INVITE))

        assertTrue(request.allowsCreatingLink(InviteKind.REQUEST))
        assertFalse(request.allowsCreatingLink(InviteKind.INVITE))

        assertTrue(invite.allowsCreatingLink(InviteKind.REQUEST))
        assertTrue(invite.allowsCreatingLink(InviteKind.INVITE))
    }

    @Test
    fun `items to archive on revocation are those with no other club-readable participant`() {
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

        val archived = itemsToArchiveOnRevocation(
            targetId = "maya",
            bookIds = listOf("book-shared", "book-only-maya", "book-with-hidden", "book-other"),
            participantIdsByBook = participants,
            memberships = memberships,
        )

        assertEquals(listOf("book-only-maya", "book-with-hidden"), archived)
    }
}
