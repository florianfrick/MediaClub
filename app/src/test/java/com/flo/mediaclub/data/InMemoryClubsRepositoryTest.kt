package com.flo.mediaclub.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InMemoryClubsRepositoryTest {
    @Test
    fun `creating a club trims the name and adds it to my clubs`() {
        val repository = InMemoryClubsRepository()
        var created: Club? = null

        repository.createClub("  Sci-Fi Circle  ") { result ->
            created = result.getOrNull()
        }

        val club = assertNotNull(created).let { created!! }
        assertEquals("Sci-Fi Circle", club.name)
        assertEquals("PRIVATE", club.privacy)
        assertTrue(club.id.startsWith("club-"))
        assertEquals(listOf(club), repository.clubs)
    }

    @Test
    fun `creating a public club stores public privacy`() {
        val repository = InMemoryClubsRepository()
        var created: Club? = null

        repository.createClub("Open Club", "PUBLIC") { result ->
            created = result.getOrNull()
        }

        assertEquals("PUBLIC", created?.privacy)
    }

    @Test
    fun `invalid club name fails without changing my clubs`() {
        val repository = InMemoryClubsRepository(
            listOf(Club("book-club", "Book Club")),
        )
        var failure: Throwable? = null

        repository.createClub("   ") { result ->
            failure = result.exceptionOrNull()
        }

        assertNotNull(failure)
        assertEquals(listOf("book-club"), repository.clubs.map { it.id })
    }

    @Test
    fun `clubs stay ordered by name after creation`() {
        val repository = InMemoryClubsRepository(
            listOf(Club("z-club", "Zeta Club")),
        )

        repository.createClub("Alpha Club") { result ->
            assertTrue(result.isSuccess)
        }

        assertEquals(listOf("Alpha Club", "Zeta Club"), repository.clubs.map { it.name })
    }

    @Test
    fun `joining with a known invite code adds the club to my clubs`() {
        val joinedClub = Club("club-joined", "Joined Club")
        val repository = InMemoryClubsRepository(
            initialClubs = listOf(Club("book-club", "Book Club")),
            inviteCodes = mapOf("ABCD2345" to joinedClub),
        )
        var joined: JoinResult? = null

        repository.joinClub(" abcd2345 ") { result ->
            joined = result.getOrNull()
        }

        assertEquals(JoinStatus.JOINED, joined?.status)
        assertEquals(joinedClub, joined?.club)
        assertEquals(listOf("Book Club", "Joined Club"), repository.clubs.map { it.name })
    }

    @Test
    fun `joining with an invalid or unknown code fails without changing my clubs`() {
        val repository = InMemoryClubsRepository(
            listOf(Club("book-club", "Book Club")),
        )
        var failure: Throwable? = null

        repository.joinClub("not-a-code") { result ->
            failure = result.exceptionOrNull()
        }
        assertNotNull(failure)

        failure = null
        repository.joinClub("ABCD2345") { result ->
            failure = result.exceptionOrNull()
        }
        assertNotNull(failure)
        assertEquals(listOf("book-club"), repository.clubs.map { it.id })
    }
}
