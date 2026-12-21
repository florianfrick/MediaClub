package com.flo.mediaclub.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

class SharingTest {
    private val now = Instant.parse("2026-07-01T12:00:00Z")

    @Test
    fun `member names are trimmed and bounded`() {
        assertNull(MemberNames.normalize(null))
        assertNull(MemberNames.normalize("   "))
        assertEquals("Alex", MemberNames.normalize("  Alex  "))
        val max = "a".repeat(MemberNames.MAX_LENGTH)
        assertEquals(max, MemberNames.normalize(max))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `member names longer than the limit are rejected`() {
        MemberNames.normalize("a".repeat(MemberNames.MAX_LENGTH + 1))
    }

    @Test
    fun `joining creates an active membership with no flags`() {
        val membership = MembershipRules.join(null, now)

        assertEquals(MembershipStatus.ACTIVE, membership.status)
        assertEquals(now, membership.lastWriteAt)
        assertNull(membership.clubDataHiddenAt)
        assertNull(membership.memberDeletedAt)
        assertTrue(MembershipRules.isActive(membership))
    }

    @Test
    fun `rejoining reactivates a left membership and preserves revocation flags`() {
        val hiddenAt = Instant.parse("2026-06-01T00:00:00Z")
        val deletedAt = Instant.parse("2026-06-02T00:00:00Z")
        val existing = Membership(
            status = MembershipStatus.LEFT,
            lastWriteAt = Instant.parse("2026-05-01T00:00:00Z"),
            clubDataHiddenAt = hiddenAt,
            memberDeletedAt = deletedAt,
        )

        val rejoined = MembershipRules.join(existing, now)

        assertEquals(MembershipStatus.ACTIVE, rejoined.status)
        assertEquals(now, rejoined.lastWriteAt)
        assertEquals(hiddenAt, rejoined.clubDataHiddenAt)
        assertEquals(deletedAt, rejoined.memberDeletedAt)
    }

    @Test
    fun `leaving marks the membership left and keeps access flags`() {
        val hiddenAt = Instant.parse("2026-06-01T00:00:00Z")
        val existing = Membership(status = MembershipStatus.ACTIVE, clubDataHiddenAt = hiddenAt)

        val left = MembershipRules.leave(existing, now)

        assertEquals(MembershipStatus.LEFT, left.status)
        assertEquals(now, left.lastWriteAt)
        assertEquals(hiddenAt, left.clubDataHiddenAt)
        assertFalse(MembershipRules.isActive(left))
    }

    @Test
    fun `kicking marks the membership kicked without revoking club access`() {
        val hiddenAt = Instant.parse("2026-06-01T00:00:00Z")
        val existing = Membership(
            status = MembershipStatus.ACTIVE,
            lastWriteAt = Instant.parse("2026-05-01T00:00:00Z"),
            clubDataHiddenAt = hiddenAt,
        )

        val kicked = MembershipRules.kick(existing, now)

        assertEquals(MembershipStatus.KICKED, kicked.status)
        assertEquals(now, kicked.lastWriteAt)
        assertEquals(hiddenAt, kicked.clubDataHiddenAt)
        assertFalse(MembershipRules.isActive(kicked))
    }

    @Test
    fun `revoking data sets the hidden time once and keeps the first revocation`() {
        val existing = Membership(status = MembershipStatus.ACTIVE, lastWriteAt = now)

        val revoked = MembershipRules.revokeData(existing, now)

        assertEquals(now, revoked.clubDataHiddenAt)
        assertEquals(MembershipStatus.ACTIVE, revoked.status)
        val later = Instant.parse("2026-08-01T00:00:00Z")
        assertEquals(now, MembershipRules.revokeData(revoked, later).clubDataHiddenAt)
    }

    @Test
    fun `invite codes are normalized and validated`() {
        assertEquals("ABCD2345", Invites.normalizeCode("  abcd2345 "))
        assertEquals(8, Invites.CODE_LENGTH)
        assertEquals(Invites.ALPHABET.length, Invites.ALPHABET.toSet().size)
        assertEquals(
            "com.flo.mediaclub://join?code=ABCD2345",
            Invites.link("abcd2345"),
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun `invite codes with ambiguous or short characters are rejected`() {
        Invites.normalizeCode("ABCD234")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `invite codes outside the alphabet are rejected`() {
        Invites.normalizeCode("ABCD23IO")
    }

    @Test
    fun `invites expire seventy-two hours after creation and default to request kind`() {
        val invite = Invites.create(
            code = "abcd2345",
            clubId = "club-1",
            createdBy = "alex",
            now = now,
        )

        assertEquals("ABCD2345", invite.code)
        assertEquals(now, invite.createdAt)
        assertEquals(InviteKind.REQUEST, invite.kind)
        assertEquals(now.plus(Duration.ofHours(72)), invite.expiresAt)
        assertFalse(Invites.isExpired(invite, now.plus(Duration.ofHours(72)).minusSeconds(1)))
        assertTrue(Invites.isExpired(invite, now.plus(Duration.ofHours(72))))
    }

    @Test
    fun `invites preserve their kind`() {
        val invite = Invites.create(
            code = "ABCD2345",
            clubId = "club-1",
            createdBy = "alex",
            now = now,
            kind = InviteKind.INVITE,
        )

        assertEquals(InviteKind.INVITE, invite.kind)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `invites require a club and inviter`() {
        Invites.create("ABCD2345", " ", "alex", now)
    }

    @Test
    fun `join requests approve and reject with a decider and time`() {
        val request = JoinRequest(userId = "zoe", name = "Zoe", requestedAt = now)

        val approved = JoinRequests.approve(request, "alex", now.plusSeconds(10))
        val rejected = JoinRequests.reject(request, "alex", now.plusSeconds(10))

        assertEquals(JoinRequestStatus.APPROVED, approved.status)
        assertEquals(JoinRequestStatus.PENDING, request.status)
        assertEquals(now.plusSeconds(10), approved.decidedAt)
        assertEquals("alex", approved.decidedBy)
        assertEquals(JoinRequestStatus.REJECTED, rejected.status)
        assertEquals(now.plusSeconds(10), rejected.decidedAt)
        assertEquals("alex", rejected.decidedBy)
        assertTrue(JoinRequests.canRetry(approved, now))
    }

    @Test
    fun `decided join requests cannot be decided again`() {
        val pending = JoinRequest(userId = "zoe", name = "Zoe", requestedAt = now)
        val approved = JoinRequests.approve(pending, "alex", now)
        val rejected = JoinRequests.reject(pending, "alex", now)

        assertThrows(IllegalArgumentException::class.java) {
            JoinRequests.approve(approved, "alex", now)
        }
        assertThrows(IllegalArgumentException::class.java) {
            JoinRequests.reject(rejected, "alex", now)
        }
    }

    @Test
    fun `rejected join requests may retry after seven days`() {
        val pending = JoinRequest(userId = "zoe", name = "Zoe", requestedAt = now)
        val rejected = JoinRequests.reject(pending, "alex", now)

        assertFalse(JoinRequests.canRetry(rejected, now.plus(Duration.ofDays(7)).minusSeconds(1)))
        assertTrue(JoinRequests.canRetry(rejected, now.plus(Duration.ofDays(7))))
        assertTrue(JoinRequests.canRetry(pending, now))
    }

    @Test
    fun `join requests require a user and display name`() {
        assertThrows(IllegalArgumentException::class.java) {
            JoinRequest(userId = " ", name = "Zoe", requestedAt = now)
        }
        assertThrows(IllegalArgumentException::class.java) {
            JoinRequest(userId = "zoe", name = " ", requestedAt = now)
        }
    }
}
