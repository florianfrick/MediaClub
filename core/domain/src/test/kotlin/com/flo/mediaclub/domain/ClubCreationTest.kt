package com.flo.mediaclub.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

class ClubCreationTest {
    private val now = Instant.parse("2026-06-01T12:00:00Z")

    @Test
    fun `creating a club makes the creator its first active member`() {
        val bootstrap = ClubCreation.create(
            clubId = "club-1",
            rawName = "  Tuesday Readers  ",
            creatorId = "alex",
            now = now,
        )

        assertEquals("club-1", bootstrap.club.id)
        assertEquals("Tuesday Readers", bootstrap.club.name)
        assertEquals(ClubPrivacy.PRIVATE, bootstrap.club.privacy)
        assertEquals(MembershipStatus.ACTIVE, bootstrap.creatorMembership.status)
        assertEquals(now, bootstrap.creatorMembership.lastWriteAt)
        assertNull(bootstrap.creatorMembership.clubDataHiddenAt)
        assertNull(bootstrap.creatorMembership.memberDeletedAt)
    }

    @Test
    fun `privacy defaults to private but can be set explicitly`() {
        assertEquals(ClubPrivacy.PRIVATE, ClubCreation.DEFAULT_PRIVACY)

        val public = ClubCreation.create(
            clubId = "club-2",
            rawName = "Open Club",
            creatorId = "maya",
            now = now,
            privacy = ClubPrivacy.PUBLIC,
        )
        assertEquals(ClubPrivacy.PUBLIC, public.club.privacy)
    }

    @Test
    fun `name is trimmed and may be up to the maximum length`() {
        val maxName = "a".repeat(ClubCreation.MAX_NAME_LENGTH)
        assertEquals(maxName, ClubCreation.normalizeName("  $maxName  "))
        assertEquals("A  B", ClubCreation.normalizeName(" A  B "))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `blank name is rejected`() {
        ClubCreation.normalizeName("   ")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `name longer than the maximum is rejected`() {
        ClubCreation.normalizeName("a".repeat(ClubCreation.MAX_NAME_LENGTH + 1))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `blank club id is rejected`() {
        ClubCreation.create(clubId = " ", rawName = "Club", creatorId = "alex", now = now)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `blank creator id is rejected`() {
        ClubCreation.create(clubId = "club-1", rawName = "Club", creatorId = " ", now = now)
    }
}
