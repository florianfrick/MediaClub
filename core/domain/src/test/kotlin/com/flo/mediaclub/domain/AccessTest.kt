package com.flo.mediaclub.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class AccessTest {
    private val revokedAt = Instant.parse("2026-05-01T12:00:00Z")
    private val active = Membership()
    private val shared = ItemShare()

    @Test
    fun `a member's data is readable by the club by default`() {
        assertTrue(Access.clubCanRead(active, shared))
        assertTrue(Access.ownerCanRead(active, shared))
    }

    @Test
    fun `a club revocation hides data from the club but leaves the owner's copy`() {
        val membership = active.copy(clubDataHiddenAt = revokedAt)

        assertFalse(Access.clubCanRead(membership, shared))
        assertTrue(Access.ownerCanRead(membership, shared))
    }

    @Test
    fun `deleting everything personally hides it from the club too`() {
        val membership = active.copy(memberDeletedAt = revokedAt)

        assertFalse(Access.clubCanRead(membership, shared))
        assertFalse(Access.ownerCanRead(membership, shared))
    }

    @Test
    fun `revoking one item hides only that item from the club`() {
        val item = shared.copy(clubHiddenAt = revokedAt)

        assertFalse(Access.clubCanRead(active, item))
        assertTrue(Access.ownerCanRead(active, item))
    }

    @Test
    fun `deleting one item personally hides it from its owner`() {
        val item = shared.copy(personalDeletedAt = revokedAt)

        assertFalse(Access.clubCanRead(active, item))
        assertFalse(Access.ownerCanRead(active, item))
    }

    @Test
    fun `leaving a club does not revoke club access`() {
        val left = active.copy(status = MembershipStatus.LEFT)

        assertTrue(Access.clubCanRead(left, shared))
    }

    @Test
    fun `being kicked does not revoke club access`() {
        val kicked = active.copy(status = MembershipStatus.KICKED)

        assertTrue(Access.clubCanRead(kicked, shared))
    }
}
