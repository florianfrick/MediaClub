package com.flo.mediaclub.backend

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class DevSeedTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `default seed keeps alex maya and sam`() {
        val store = InMemoryClubStore()
        DevSeed.seed(store, Instant.parse("2026-03-01T18:00:00Z"))
        val club = store.loadClub(DevSeed.CLUB_ID)!!
        assertEquals(listOf("alex", "maya", "sam"), club.members.map { it.id })
        assertTrue(club.participations.all { it.memberId in setOf("alex", "maya", "sam") })
        assertTrue(
            club.books.all { book ->
                book.totalChapters != null &&
                    book.chapterStartPages.size == book.totalChapters &&
                    book.chapterStartPages.zipWithNext().all { (first, second) -> first < second }
            },
        )
    }

    @Test
    fun `member id map remaps seeded members and participations`() {
        val store = InMemoryClubStore()
        DevSeed.seed(
            store,
            Instant.parse("2026-03-01T18:00:00Z"),
            mapOf(
                "alex" to "sub-alex",
                "maya" to "sub-maya",
                "sam" to "sub-sam",
            ),
        )
        val club = store.loadClub(DevSeed.CLUB_ID)!!
        assertEquals(listOf("sub-alex", "sub-maya", "sub-sam"), club.members.map { it.id })
        assertEquals(listOf("Alex", "Maya", "Sam"), club.members.map { it.name })
        assertTrue(club.participations.isNotEmpty())
        assertTrue(club.participations.all { it.memberId.startsWith("sub-") })

        val api = ClubApi(store)
        val response = api.handle(
            ApiRequest(
                method = "GET",
                path = "/clubs/${DevSeed.CLUB_ID}/library",
                authenticatedUserId = "sub-alex",
            ),
        )
        assertEquals(200, response.status)
        val library = json.decodeFromString(LibraryResponse.serializer(), response.body)
        assertEquals("sub-alex", library.currentMemberId)
        assertTrue(library.books.first().participation.containsKey("sub-alex"))
    }

    @Test
    fun `parses DEV_SEED_MEMBER_IDS pairs`() {
        assertEquals(
            mapOf("alex" to "sub-1", "maya" to "sub-2"),
            DevSeed.parseMemberIdMap(" alex = sub-1 , maya=sub-2 "),
        )
        assertEquals(emptyMap<String, String>(), DevSeed.parseMemberIdMap(null))
        assertEquals(emptyMap<String, String>(), DevSeed.parseMemberIdMap("   "))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects duplicate mapped user ids`() {
        DevSeed.parseMemberIdMap("alex=same,maya=same")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects unknown seeded member keys`() {
        DevSeed.parseMemberIdMap("zoe=sub-1")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects malformed entries`() {
        DevSeed.parseMemberIdMap("alex")
    }

    @Test
    fun `parses seed target and defaults to local`() {
        assertEquals(SeedTarget.LOCAL, parseSeedTarget(null))
        assertEquals(SeedTarget.LOCAL, parseSeedTarget("  "))
        assertEquals(SeedTarget.LOCAL, parseSeedTarget("local"))
        assertEquals(SeedTarget.AWS, parseSeedTarget(" AWS "))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects unknown seed target instead of falling back to local`() {
        parseSeedTarget("awss")
    }
}
