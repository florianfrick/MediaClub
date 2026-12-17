package com.flo.mediaclub.backend

import com.flo.mediaclub.domain.ItemActivity
import com.flo.mediaclub.domain.Membership
import com.flo.mediaclub.domain.MembershipStatus
import com.flo.mediaclub.domain.Participation
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class ClubApiTest {
    private class FakeClock(var now: Instant) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
        override fun instant(): Instant = now
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val start = Instant.parse("2026-03-01T18:00:00Z")
    private lateinit var clock: FakeClock
    private lateinit var store: InMemoryClubStore
    private lateinit var api: ClubApi

    @Before
    fun setUp() {
        clock = FakeClock(start)
        store = InMemoryClubStore()
        DevSeed.seed(store, start)
        api = ClubApi(store, clock)
    }

    @Test
    fun `library returns club members current member and seeded books`() {
        val response = api.send(getLibrary("alex"))

        assertEquals(200, response.status)
        val library = decodeLibrary(response)
        assertEquals("book-club", library.club.id)
        assertEquals("Book Club", library.club.name)
        assertEquals("PRIVATE", library.club.privacy)
        assertEquals(listOf("alex", "maya", "sam"), library.members.map { it.id })
        assertEquals("alex", library.currentMemberId)
        assertEquals(listOf("book-1", "book-2", "book-3"), library.books.map { it.id })

        val first = library.books[0]
        assertEquals("The Left Hand of Darkness", first.title)
        assertEquals("Ursula K. Le Guin", first.author)
        assertEquals(304, first.totalPages)
        assertEquals(20, first.totalChapters)
        assertEquals(start.minus(Duration.ofDays(2)).toString(), first.activity.lastActivityAt)
        assertEquals(30, first.activity.windowDays)
        val alexFirst = first.participation.getValue("alex")
        assertEquals(ProgressDto("PAGES", 152, 304), alexFirst.progress)
        assertFalse(alexFirst.completed)
        assertTrue(alexFirst.completionDates.isEmpty())
        assertEquals(ProgressDto("CHAPTERS", 5, 20), first.participation.getValue("maya").progress)
        assertNull(first.participation["sam"])

        val second = library.books[1]
        assertEquals(7, second.activity.windowDays)
        assertEquals(start.minus(Duration.ofDays(10)).toString(), second.activity.lastActivityAt)
        val alexSecond = second.participation.getValue("alex")
        assertEquals(ProgressDto("PAGES", 272, 272), alexSecond.progress)
        assertTrue(alexSecond.completed)
        assertTrue(alexSecond.hasCompletedBefore)
        assertEquals(
            listOf(start.minus(Duration.ofDays(12)).toString()),
            alexSecond.completionDates,
        )
        assertEquals(ProgressDto("PAGES", 204, 272), second.participation.getValue("maya").progress)
        assertEquals(
            ProgressDto("CHAPTERS", 40, 44),
            second.participation.getValue("sam").progress,
        )

        val third = library.books[2]
        assertEquals(7, third.activity.windowDays)
        assertEquals(
            ProgressDto("PAGES", 100, 496),
            third.participation.getValue("sam").progress,
        )
        assertFalse(third.participation.containsKey("alex"))
    }

    @Test
    fun `adding a book starts a thirty day activity window`() {
        val response = api.send(
            ApiRequest(
                method = "POST",
                path = "/clubs/book-club/books",
                headers = headers("alex"),
                body = """{"title":"  New Book  ","author":"  Some Author  ","totalPages":320,"totalChapters":12}""",
            ),
        )

        assertEquals(201, response.status)
        val library = decodeLibrary(response)
        assertEquals(4, library.books.size)
        val added = library.books.last()
        assertTrue(added.id.startsWith("book-"))
        assertEquals("New Book", added.title)
        assertEquals("Some Author", added.author)
        assertEquals(320, added.totalPages)
        assertEquals(12, added.totalChapters)
        assertEquals(start.toString(), added.activity.lastActivityAt)
        assertEquals(30, added.activity.windowDays)
        assertTrue(added.participation.isEmpty())

        val fetched = decodeLibrary(api.send(getLibrary("alex")))
        assertEquals(4, fetched.books.size)
        assertNotNull(fetched.books.firstOrNull { it.id == added.id })
    }

    @Test
    fun `editing progress refreshes the activity window to seven days`() {
        clock.now = start.plus(Duration.ofDays(20))
        val response = api.send(
            ApiRequest(
                method = "PUT",
                path = "/clubs/book-club/books/book-1/progress",
                headers = headers("alex"),
                body = """{"method":"PAGES","current":200,"total":304}""",
            ),
        )

        assertEquals(200, response.status)
        val library = decodeLibrary(response)
        val book = library.books.first { it.id == "book-1" }
        assertEquals(clock.now.toString(), book.activity.lastActivityAt)
        assertEquals(7, book.activity.windowDays)
        val alex = book.participation.getValue("alex")
        assertEquals(ProgressDto("PAGES", 200, 304), alex.progress)
        assertFalse(alex.completed)
        assertTrue(alex.completionDates.isEmpty())
        assertEquals(ProgressDto("CHAPTERS", 5, 20), book.participation.getValue("maya").progress)
    }

    @Test
    fun `marking complete fills progress appends a date and refreshes the window`() {
        clock.now = start.plus(Duration.ofDays(5))
        val response = api.send(
            ApiRequest(
                method = "POST",
                path = "/clubs/book-club/books/book-1/complete",
                headers = headers("alex"),
            ),
        )

        assertEquals(200, response.status)
        val library = decodeLibrary(response)
        val book = library.books.first { it.id == "book-1" }
        assertEquals(clock.now.toString(), book.activity.lastActivityAt)
        assertEquals(7, book.activity.windowDays)
        val alex = book.participation.getValue("alex")
        assertEquals(ProgressDto("PAGES", 304, 304), alex.progress)
        assertTrue(alex.completed)
        assertTrue(alex.hasCompletedBefore)
        assertEquals(listOf(clock.now.toString()), alex.completionDates)

        val persisted = store.loadClub("book-club")!!
        val record = persisted.participations.first {
            it.bookId == "book-1" && it.memberId == "alex"
        }
        assertEquals(listOf(clock.now), record.participation.completionDates)
        assertEquals(2, record.version)
    }

    @Test
    fun `editing below one hundred percent clears completion and keeps read history`() {
        val completedAt = start.plus(Duration.ofDays(1))
        clock.now = completedAt
        api.send(
            ApiRequest(
                method = "POST",
                path = "/clubs/book-club/books/book-1/complete",
                headers = headers("alex"),
            ),
        )

        val editAt = completedAt.plus(Duration.ofDays(1))
        clock.now = editAt
        val response = api.send(
            ApiRequest(
                method = "PUT",
                path = "/clubs/book-club/books/book-1/progress",
                headers = headers("alex"),
                body = """{"method":"PAGES","current":100,"total":304}""",
            ),
        )

        assertEquals(200, response.status)
        val library = decodeLibrary(response)
        val book = library.books.first { it.id == "book-1" }
        assertEquals(editAt.toString(), book.activity.lastActivityAt)
        assertEquals(7, book.activity.windowDays)
        val alex = book.participation.getValue("alex")
        assertEquals(ProgressDto("PAGES", 100, 304), alex.progress)
        assertFalse(alex.completed)
        assertTrue(alex.hasCompletedBefore)
        assertEquals(listOf(completedAt.toString()), alex.completionDates)
    }

    @Test
    fun `editing to full after completion keeps it complete`() {
        clock.now = start.plus(Duration.ofDays(1))
        api.send(
            ApiRequest(
                method = "POST",
                path = "/clubs/book-club/books/book-1/complete",
                headers = headers("alex"),
            ),
        )

        val response = api.send(
            ApiRequest(
                method = "PUT",
                path = "/clubs/book-club/books/book-1/progress",
                headers = headers("alex"),
                body = """{"method":"PAGES","current":304,"total":304}""",
            ),
        )

        assertEquals(200, response.status)
        val alex = decodeLibrary(response).books.first { it.id == "book-1" }
            .participation.getValue("alex")
        assertTrue(alex.completed)
        assertEquals(ProgressDto("PAGES", 304, 304), alex.progress)
        assertEquals(1, alex.completionDates.size)
    }

    @Test
    fun `marking an already completed book again is a conflict`() {
        clock.now = start.plus(Duration.ofDays(1))
        val path = "/clubs/book-club/books/book-1/complete"
        val first = api.send(ApiRequest("POST", path, headers("alex")))
        assertEquals(200, first.status)

        val second = api.send(ApiRequest("POST", path, headers("alex")))

        assertEquals(409, second.status)
        assertTrue(decodeError(second).isNotBlank())
    }

    @Test
    fun `invalid input returns bad request`() {
        val badBooks = listOf(
            """{"author":"Someone"}""",
            """{"title":"   ","author":"Someone"}""",
            """{"title":"A","author":""}""",
            """{"title":"A","author":"B","totalPages":0}""",
            """{"title":"A","author":"B","totalChapters":-2}""",
            """{"title":""",
        )
        badBooks.forEach { body ->
            val response = api.send(
                ApiRequest("POST", "/clubs/book-club/books", headers("alex"), body),
            )
            assertEquals("body=$body", 400, response.status)
            assertTrue(decodeError(response).isNotBlank())
        }

        val badProgress = listOf(
            """{"method":"PAGES","current":305,"total":304}""",
            """{"method":"PAGES","current":-1,"total":304}""",
            """{"method":"PAGES","current":10,"total":0}""",
            """{"method":"AUDIO","current":10,"total":100}""",
            """{"method":"PAGES","current":10}""",
            """not json""",
        )
        badProgress.forEach { body ->
            val response = api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/books/book-1/progress",
                    headers("alex"),
                    body,
                ),
            )
            assertEquals("body=$body", 400, response.status)
            assertTrue(decodeError(response).isNotBlank())
        }

        val missingBody = api.send(
            ApiRequest("POST", "/clubs/book-club/books", headers("alex"), null),
        )
        assertEquals(400, missingBody.status)

        val missingProgressBody = api.send(
            ApiRequest("PUT", "/clubs/book-club/books/book-1/progress", headers("alex"), null),
        )
        assertEquals(400, missingProgressBody.status)
    }

    @Test
    fun `my clubs lists only clubs where the caller has an active membership`() {
        val seeded = decodeClubs(api.send(ApiRequest("GET", "/clubs", headers("alex"))))
        assertEquals(listOf("book-club"), seeded.clubs.map { it.id })
        assertEquals("Book Club", seeded.clubs.single().name)
        assertEquals("PRIVATE", seeded.clubs.single().privacy)

        val maya = decodeClubs(api.send(ApiRequest("GET", "/clubs", headers("maya"))))
        assertEquals(listOf("book-club"), maya.clubs.map { it.id })

        val stranger = api.send(ApiRequest("GET", "/clubs", headers("zoe")))
        assertEquals(200, stranger.status)
        assertTrue(decodeClubs(stranger).clubs.isEmpty())

        store.seedClub(
            club = ClubRecord("left-club", "Left Club"),
            members = listOf(
                MemberRecord("alex", "Alex", Membership(status = MembershipStatus.LEFT)),
            ),
            books = emptyList(),
            participations = emptyList(),
        )
        val afterLeft = decodeClubs(api.send(ApiRequest("GET", "/clubs", headers("alex"))))
        assertEquals(listOf("book-club"), afterLeft.clubs.map { it.id })
    }

    @Test
    fun `creating a club writes the club and creator membership and opens an empty library`() {
        val response = api.send(
            ApiRequest(
                method = "POST",
                path = "/clubs",
                headers = headers("zoe"),
                body = """{"name":"  Sci-Fi Circle  "}""",
            ),
        )

        assertEquals(201, response.status)
        val created = json.decodeFromString(ClubDto.serializer(), response.body)
        assertTrue(created.id.startsWith("club-"))
        assertEquals("Sci-Fi Circle", created.name)
        assertEquals("PRIVATE", created.privacy)

        val records = store.loadClub(created.id)!!
        assertEquals("Sci-Fi Circle", records.club.name)
        assertEquals("PRIVATE", records.club.privacy.name)
        val creator = records.members.single()
        assertEquals("zoe", creator.id)
        assertEquals(MembershipStatus.ACTIVE, creator.membership.status)
        assertEquals(start, creator.membership.lastWriteAt)
        assertNull(creator.membership.clubDataHiddenAt)
        assertNull(creator.membership.memberDeletedAt)
        assertTrue(records.books.isEmpty())

        val myClubs = decodeClubs(api.send(ApiRequest("GET", "/clubs", headers("zoe"))))
        assertEquals(listOf(created.id), myClubs.clubs.map { it.id })
        assertEquals("Sci-Fi Circle", myClubs.clubs.single().name)

        val library = decodeLibrary(api.send(getLibrary("zoe", clubId = created.id)))
        assertEquals(created.id, library.club.id)
        assertEquals("Sci-Fi Circle", library.club.name)
        assertEquals("PRIVATE", library.club.privacy)
        assertEquals(listOf("zoe"), library.members.map { it.id })
        assertEquals("zoe", library.currentMemberId)
        assertTrue(library.books.isEmpty())

        val added = api.send(
            ApiRequest(
                method = "POST",
                path = "/clubs/${created.id}/books",
                headers = headers("zoe"),
                body = """{"title":"Dune","author":"Frank Herbert"}""",
            ),
        )
        assertEquals(201, added.status)
        assertEquals(listOf("Dune"), decodeLibrary(added).books.map { it.title })

        // Another user cannot see or join the new club through the member routes.
        assertEquals(403, api.send(getLibrary("alex", clubId = created.id)).status)
        assertTrue(decodeClubs(api.send(ApiRequest("GET", "/clubs", headers("alex")))).clubs.none {
            it.id == created.id
        })
    }

    @Test
    fun `my clubs are ordered by name then id`() {
        val first = api.send(
            ApiRequest("POST", "/clubs", headers("zoe"), """{"name":"Zeta Club"}"""),
        )
        val second = api.send(
            ApiRequest("POST", "/clubs", headers("zoe"), """{"name":"Alpha Club"}"""),
        )
        assertEquals(201, first.status)
        assertEquals(201, second.status)

        val clubs = decodeClubs(api.send(ApiRequest("GET", "/clubs", headers("zoe")))).clubs
        assertEquals(listOf("Alpha Club", "Zeta Club"), clubs.map { it.name })
    }

    @Test
    fun `invalid club creation payloads are rejected`() {
        val badBodies = listOf(
            null,
            "",
            "not json",
            """{}""",
            """{"name":""}""",
            """{"name":"   "}""",
            """{"name":"${"a".repeat(81)}"}""",
            """{"name":"Club","privacy":"PUBLIC"}""",
        )
        badBodies.forEach { body ->
            val response = api.send(ApiRequest("POST", "/clubs", headers("zoe"), body))
            assertEquals("body=$body", 400, response.status)
            assertTrue(decodeError(response).isNotBlank())
        }
        assertTrue(store.listActiveClubs("zoe").isEmpty())

        val maxName = "a".repeat(80)
        val accepted = api.send(
            ApiRequest("POST", "/clubs", headers("zoe"), """{"name":"$maxName"}"""),
        )
        assertEquals(201, accepted.status)
        assertEquals(maxName, json.decodeFromString(ClubDto.serializer(), accepted.body).name)
    }

    @Test
    fun `club routes require an authenticated identity`() {
        assertEquals(401, api.handle(ApiRequest("GET", "/clubs")).status)
        assertEquals(
            401,
            api.handle(ApiRequest("POST", "/clubs", headers("zoe"), """{"name":"Club"}""")).status,
        )
    }

    @Test
    fun `club creation conflict returns conflict`() {
        val conflicting = object : ClubStore by store {
            override fun createClub(club: ClubRecord, creator: MemberRecord) {
                throw ClubConflictException("already exists")
            }
        }
        val conflictingApi = ClubApi(conflicting, clock)

        val response = conflictingApi.send(
            ApiRequest("POST", "/clubs", headers("zoe"), """{"name":"Club"}"""),
        )

        assertEquals(409, response.status)
        assertTrue(decodeError(response).isNotBlank())
    }

    @Test
    fun `missing header unknown club unknown book and unknown member are rejected`() {
        assertEquals(401, api.send(getLibrary("alex", withHeader = false)).status)
        assertEquals(401, api.send(getLibrary("   ")).status)
        assertEquals(404, api.send(getLibrary("alex", clubId = "missing-club")).status)
        assertEquals(403, api.send(getLibrary("zoe")).status)

        val unknownBookProgress = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/nope/progress",
                headers("alex"),
                """{"method":"PAGES","current":10,"total":100}""",
            ),
        )
        assertEquals(404, unknownBookProgress.status)

        val unknownBookComplete = api.send(
            ApiRequest("POST", "/clubs/book-club/books/nope/complete", headers("alex")),
        )
        assertEquals(404, unknownBookComplete.status)

        assertEquals(
            404,
            api.send(ApiRequest("GET", "/clubs/book-club/unknown", headers("alex"))).status,
        )
    }

    @Test
    fun `only the owning member writes their participation`() {
        val response = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/book-1/progress",
                headers("maya"),
                """{"method":"PAGES","current":250,"total":304}""",
            ),
        )

        assertEquals(200, response.status)
        val book = decodeLibrary(response).books.first { it.id == "book-1" }
        assertEquals("maya", decodeLibrary(response).currentMemberId)
        assertEquals(ProgressDto("PAGES", 250, 304), book.participation.getValue("maya").progress)
        assertEquals(ProgressDto("PAGES", 152, 304), book.participation.getValue("alex").progress)

        val spoofed = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/book-1/progress",
                headers("maya"),
                """{"method":"PAGES","current":300,"total":304,"memberId":"alex"}""",
            ),
        )
        assertEquals(400, spoofed.status)
        val after = store.loadClub("book-club")!!
        val alex = after.participations.first { it.bookId == "book-1" && it.memberId == "alex" }
        assertEquals(152, (alex.participation.progress as com.flo.mediaclub.domain.Progress.Tracked).current)
    }

    @Test
    fun `local dev header resolves identity through the local transport only`() {
        val request = getLibrary("alex")
        val response = api.send(request)
        assertEquals(200, response.status)
        assertEquals("alex", decodeLibrary(response).currentMemberId)

        val headerOnly = api.handle(request)
        assertEquals(401, headerOnly.status)
        assertTrue(decodeError(headerOnly).contains("Authentication"))
    }

    @Test
    fun `deployed mode rejects dev header and trusts only resolved identity`() {
        val devHeader = headers("alex")
        val rejected = api.handle(
            ApiRequest(
                method = "GET",
                path = "/clubs/book-club/library",
                headers = devHeader,
            ),
        )
        assertEquals(401, rejected.status)

        val resolved = api.handle(
            ApiRequest(
                method = "GET",
                path = "/clubs/book-club/library",
                headers = devHeader,
                authenticatedUserId = "maya",
            ),
        )
        assertEquals(200, resolved.status)
        assertEquals("maya", decodeLibrary(resolved).currentMemberId)

        val blankIdentity = api.handle(
            ApiRequest(
                method = "GET",
                path = "/clubs/book-club/library",
                authenticatedUserId = "   ",
            ),
        )
        assertEquals(401, blankIdentity.status)
    }

    @Test
    fun `version conflict returns conflict`() {
        val racing = object : ClubStore by store {
            override fun updateParticipation(
                clubId: String,
                bookId: String,
                memberId: String,
                expectedVersion: Int,
                participation: Participation,
                activity: ItemActivity,
                newCompletionDate: Instant?,
            ) {
                val current = store.loadClub(clubId)!!
                    .participations.first { it.bookId == bookId && it.memberId == memberId }
                // Simulate another writer bumping the version between our read and write.
                store.updateParticipation(
                    clubId = clubId,
                    bookId = bookId,
                    memberId = memberId,
                    expectedVersion = current.version,
                    participation = current.participation,
                    activity = activity,
                    newCompletionDate = null,
                )
                store.updateParticipation(
                    clubId = clubId,
                    bookId = bookId,
                    memberId = memberId,
                    expectedVersion = expectedVersion,
                    participation = participation,
                    activity = activity,
                    newCompletionDate = newCompletionDate,
                )
            }
        }
        val racingApi = ClubApi(racing, clock)

        val response = racingApi.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/book-1/progress",
                headers("alex"),
                """{"method":"PAGES","current":200,"total":304}""",
            ),
        )

        assertEquals(409, response.status)
        assertTrue(decodeError(response).contains("concurrently"))
    }

    /** Mimics the local HTTP transport: resolves the dev-only identity header. */
    private fun ClubApi.send(request: ApiRequest): ApiResponse =
        handle(request.copy(authenticatedUserId = DevIdentity.fromHeaders(request.headers)))

    private fun getLibrary(
        userId: String,
        clubId: String = "book-club",
        withHeader: Boolean = true,
    ): ApiRequest = ApiRequest(
        method = "GET",
        path = "/clubs/$clubId/library",
        headers = if (withHeader) headers(userId) else emptyMap(),
    )

    private fun headers(userId: String): Map<String, String> = mapOf(
        DevIdentity.HEADER_USER_ID to userId,
    )

    private fun decodeLibrary(response: ApiResponse): LibraryResponse =
        json.decodeFromString(LibraryResponse.serializer(), response.body)

    private fun decodeClubs(response: ApiResponse): ClubsResponse =
        json.decodeFromString(ClubsResponse.serializer(), response.body)

    private fun decodeError(response: ApiResponse): String =
        json.decodeFromString(ErrorResponse.serializer(), response.body).error
}
