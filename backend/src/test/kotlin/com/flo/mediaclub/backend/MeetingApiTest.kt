package com.flo.mediaclub.backend

import com.flo.mediaclub.domain.Meeting
import com.flo.mediaclub.domain.NotificationKind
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

class MeetingApiTest {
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
    fun `creating an unlinked meeting leaves item activity untouched and updates lastWriteAt`() {
        clock.now = start.plus(Duration.ofDays(20))
        val before = store.loadClub("book-club")!!.books.first { it.id == "book-1" }

        val response = api.send(
            ApiRequest(
                "POST",
                "/clubs/book-club/meetings",
                headers("alex"),
                """{"startsAt":"2026-04-01T18:00:00Z"}""",
            ),
        )

        assertEquals(201, response.status)
        val meetings = decodeMeetings(response)
        assertEquals("book-club", meetings.club.id)
        assertEquals("alex", meetings.currentMemberId)
        val meeting = meetings.meetings.single()
        assertEquals(Instant.parse("2026-04-01T18:00:00Z").toString(), meeting.startsAt)
        assertNull(meeting.bookId)
        assertEquals("ACTIVE", meeting.status)
        assertTrue(meeting.rsvps.isEmpty())
        assertEquals(clock.now.toString(), meeting.createdAt)
        assertEquals(clock.now.toString(), meeting.updatedAt)

        val after = store.loadClub("book-club")!!.books.first { it.id == "book-1" }
        assertEquals(before.activity, after.activity)
        val alex = store.loadClub("book-club")!!.members.first { it.id == "alex" }
        assertEquals(clock.now, alex.membership.lastWriteAt)
    }

    @Test
    fun `creating a linked meeting revives a stale book with a seven day window`() {
        clock.now = start.plus(Duration.ofDays(40))
        val stale = store.loadClub("book-club")!!.books.first { it.id == "book-1" }
        assertFalse(stale.activity.isOngoing(clock.now))

        val response = api.send(
            ApiRequest(
                "POST",
                "/clubs/book-club/meetings",
                headers("maya"),
                """{"startsAt":"2026-04-20T18:00:00Z","bookId":"book-1"}""",
            ),
        )

        assertEquals(201, response.status)
        val meeting = decodeMeetings(response).meetings.single()
        assertEquals("book-1", meeting.bookId)
        val revived = store.loadClub("book-club")!!.books.first { it.id == "book-1" }
        assertEquals(clock.now, revived.activity.lastActivityAt)
        assertEquals(Duration.ofDays(7), revived.activity.window)
        assertTrue(revived.activity.isOngoing(clock.now))
        val maya = store.loadClub("book-club")!!.members.first { it.id == "maya" }
        assertEquals(clock.now, maya.membership.lastWriteAt)
    }

    @Test
    fun `multiple meetings per club and book and edits never refresh or rewind activity`() {
        val t1 = start.plus(Duration.ofDays(40))
        clock.now = t1
        val first = decodeMeetings(
            api.send(
                ApiRequest(
                    "POST",
                    "/clubs/book-club/meetings",
                    headers("alex"),
                    """{"startsAt":"2026-05-01T18:00:00Z","bookId":"book-1"}""",
                ),
            ),
        ).meetings.single()
        val refreshedAt = store.loadClub("book-club")!!.books.first { it.id == "book-1" }
            .activity.lastActivityAt
        assertEquals(t1, refreshedAt)

        val t2 = t1.plus(Duration.ofDays(1))
        clock.now = t2
        val second = decodeMeetings(
            api.send(
                ApiRequest(
                    "POST",
                    "/clubs/book-club/meetings",
                    headers("maya"),
                    """{"startsAt":"2026-05-02T18:00:00Z","bookId":"book-1"}""",
                ),
            ),
        )
        assertEquals(2, second.meetings.size)
        assertEquals(listOf("2026-05-01T18:00:00Z", "2026-05-02T18:00:00Z"), second.meetings.map { it.startsAt })
        assertEquals(
            t2,
            store.loadClub("book-club")!!.books.first { it.id == "book-1" }.activity.lastActivityAt,
        )

        // Unlinking an existing linked meeting edits it but never rewinds the reset.
        val t3 = t2.plus(Duration.ofDays(1))
        clock.now = t3
        val edited = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/meetings/${first.id}",
                headers("sam"),
                """{"startsAt":"2026-05-03T20:30:00Z"}""",
            ),
        )
        assertEquals(200, edited.status)
        val updated = decodeMeetings(edited).meetings.first { it.id == first.id }
        assertNull(updated.bookId)
        assertEquals(Instant.parse("2026-05-03T20:30:00Z").toString(), updated.startsAt)
        assertEquals(
            t2,
            store.loadClub("book-club")!!.books.first { it.id == "book-1" }.activity.lastActivityAt,
        )
        val sam = store.loadClub("book-club")!!.members.first { it.id == "sam" }
        assertEquals(t3, sam.membership.lastWriteAt)

        // Creating an unlinked meeting resets nothing; editing it to add a link also resets nothing.
        val book2Before = store.loadClub("book-club")!!.books.first { it.id == "book-2" }.activity
        val t4 = t3.plus(Duration.ofDays(1))
        clock.now = t4
        val unlinked = decodeMeetings(
            api.send(
                ApiRequest(
                    "POST",
                    "/clubs/book-club/meetings",
                    headers("alex"),
                    """{"startsAt":"2026-05-04T18:00:00Z"}""",
                ),
            ),
        ).meetings.first { it.bookId == null && it.id != first.id && it.id != second.meetings.first().id }
        assertEquals(
            book2Before,
            store.loadClub("book-club")!!.books.first { it.id == "book-2" }.activity,
        )

        val t5 = t4.plus(Duration.ofDays(1))
        clock.now = t5
        val linkedOnEdit = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/meetings/${unlinked.id}",
                headers("alex"),
                """{"startsAt":"2026-05-05T18:00:00Z","bookId":"book-2"}""",
            ),
        )
        assertEquals(200, linkedOnEdit.status)
        assertEquals(
            "book-2",
            decodeMeetings(linkedOnEdit).meetings.first { it.id == unlinked.id }.bookId,
        )
        assertEquals(
            book2Before,
            store.loadClub("book-club")!!.books.first { it.id == "book-2" }.activity,
        )
    }

    @Test
    fun `date-only meeting round trips and edits preserve or change hasTime`() {
        val response = api.send(
            ApiRequest(
                "POST",
                "/clubs/book-club/meetings",
                headers("alex"),
                """{"startsAt":"2026-04-01T00:00:00Z","bookId":"book-1","hasTime":false}""",
            ),
        )
        assertEquals(201, response.status)
        val meeting = decodeMeetings(response).meetings.single()
        assertFalse(meeting.hasTime)
        assertEquals("2026-04-01T00:00:00Z", meeting.startsAt)
        assertEquals("book-1", meeting.bookId)

        assertEquals(
            400,
            api.send(
                ApiRequest(
                    "POST",
                    "/clubs/book-club/meetings",
                    headers("alex"),
                    """{"startsAt":"2026-04-01T18:00:00Z","hasTime":false}""",
                ),
            ).status,
        )

        // Omitting hasTime keeps the existing date-only flag.
        val editedDate = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/meetings/${meeting.id}",
                headers("alex"),
                """{"startsAt":"2026-04-02T00:00:00Z","bookId":"book-1"}""",
            ),
        )
        assertEquals(200, editedDate.status)
        val kept = decodeMeetings(editedDate).meetings.single()
        assertFalse(kept.hasTime)
        assertEquals("2026-04-02T00:00:00Z", kept.startsAt)

        // Explicit hasTime true makes it a timed meeting.
        val timed = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/meetings/${meeting.id}",
                headers("alex"),
                """{"startsAt":"2026-04-03T18:00:00Z","bookId":"book-1","hasTime":true}""",
            ),
        )
        assertEquals(200, timed.status)
        assertTrue(decodeMeetings(timed).meetings.single().hasTime)

        // A date-only edit with a non-midnight UTC instant is rejected.
        assertEquals(
            400,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/meetings/${meeting.id}",
                    headers("alex"),
                    """{"startsAt":"2026-04-04T18:00:00Z","hasTime":false}""",
                ),
            ).status,
        )
    }

    @Test
    fun `cancel is terminal and keeps the meeting visible`() {
        val created = decodeMeetings(
            api.send(
                ApiRequest(
                    "POST",
                    "/clubs/book-club/meetings",
                    headers("alex"),
                    """{"startsAt":"2026-04-01T18:00:00Z","bookId":"book-1"}""",
                ),
            ),
        ).meetings.single()

        clock.now = start.plus(Duration.ofHours(3))
        val canceled = api.send(
            ApiRequest("POST", "/clubs/book-club/meetings/${created.id}/cancel", headers("sam")),
        )
        assertEquals(200, canceled.status)
        val canceledMeeting = decodeMeetings(canceled).meetings.single()
        assertEquals("CANCELED", canceledMeeting.status)
        assertEquals("book-1", canceledMeeting.bookId)
        assertEquals(clock.now.toString(), canceledMeeting.updatedAt)
        assertEquals(
            clock.now,
            store.loadClub("book-club")!!.members.first { it.id == "sam" }.membership.lastWriteAt,
        )

        // Cancel is idempotent and the meeting stays visible without side effects.
        clock.now = start.plus(Duration.ofHours(4))
        val canceledAgain = api.send(
            ApiRequest("POST", "/clubs/book-club/meetings/${created.id}/cancel", headers("sam")),
        )
        assertEquals(200, canceledAgain.status)
        val canceledAgainMeeting = decodeMeetings(canceledAgain).meetings.single()
        assertEquals("CANCELED", canceledAgainMeeting.status)
        assertEquals(start.plus(Duration.ofHours(3)).toString(), canceledAgainMeeting.updatedAt)
        assertEquals(
            1,
            store.loadNotifications("alex").count { it.kind == NotificationKind.MEETING_CANCELLED },
        )

        assertEquals(
            409,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/meetings/${created.id}",
                    headers("alex"),
                    """{"startsAt":"2026-04-02T18:00:00Z"}""",
                ),
            ).status,
        )
        assertEquals(
            409,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/meetings/${created.id}/rsvp",
                    headers("alex"),
                    """{"response":"YES"}""",
                ),
            ).status,
        )
    }

    @Test
    fun `rsvp is strictly yes or no per member and absence is normal`() {
        val meeting = decodeMeetings(
            api.send(
                ApiRequest(
                    "POST",
                    "/clubs/book-club/meetings",
                    headers("alex"),
                    """{"startsAt":"2026-04-01T18:00:00Z"}""",
                ),
            ),
        ).meetings.single()
        assertEquals(emptyMap<String, String>(), meeting.rsvps)

        clock.now = start.plus(Duration.ofMinutes(10))
        val set = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/meetings/${meeting.id}/rsvp",
                headers("alex"),
                """{"response":"YES"}""",
            ),
        )
        assertEquals(200, set.status)
        assertEquals(mapOf("alex" to "YES"), decodeMeetings(set).meetings.single().rsvps)
        assertEquals(
            clock.now,
            store.loadClub("book-club")!!.members.first { it.id == "alex" }.membership.lastWriteAt,
        )

        clock.now = start.plus(Duration.ofMinutes(20))
        val maya = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/meetings/${meeting.id}/rsvp",
                headers("maya"),
                """{"response":"NO"}""",
            ),
        )
        assertEquals(mapOf("alex" to "YES", "maya" to "NO"), decodeMeetings(maya).meetings.single().rsvps)

        val samView = decodeMeetings(api.send(getMeetings("sam")))
        assertEquals(mapOf("alex" to "YES", "maya" to "NO"), samView.meetings.single().rsvps)
        assertFalse(samView.meetings.single().rsvps.containsKey("sam"))

        val changed = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/meetings/${meeting.id}/rsvp",
                headers("alex"),
                """{"response":"NO"}""",
            ),
        )
        assertEquals(mapOf("alex" to "NO", "maya" to "NO"), decodeMeetings(changed).meetings.single().rsvps)

        val cleared = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/meetings/${meeting.id}/rsvp",
                headers("alex"),
                """{"response":null}""",
            ),
        )
        assertEquals(200, cleared.status)
        assertEquals(mapOf("maya" to "NO"), decodeMeetings(cleared).meetings.single().rsvps)

        // Clearing when no response exists is still a normal member write.
        clock.now = start.plus(Duration.ofMinutes(30))
        val samCleared = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/meetings/${meeting.id}/rsvp",
                headers("sam"),
                """{"response":null}""",
            ),
        )
        assertEquals(200, samCleared.status)
        assertEquals(
            clock.now,
            store.loadClub("book-club")!!.members.first { it.id == "sam" }.membership.lastWriteAt,
        )
    }

    @Test
    fun `meeting validation and membership errors use the existing status conventions`() {
        val badCreateBodies = listOf(
            null,
            "",
            "not json",
            """{}""",
            """{"startsAt":""}""",
            """{"startsAt":"not-a-time"}""",
            """{"startsAt":"2026-04-01"}""",
            """{"startsAt":"2026-04-01T18:00:00Z","bookId":"   "}""",
            """{"startsAt":"2026-04-01T18:00:00Z","memberId":"maya"}""",
        )
        badCreateBodies.forEach { body ->
            val response = api.send(
                ApiRequest("POST", "/clubs/book-club/meetings", headers("alex"), body),
            )
            assertEquals("body=$body", 400, response.status)
            assertTrue(decodeError(response).isNotBlank())
        }

        assertEquals(
            404,
            api.send(
                ApiRequest(
                    "POST",
                    "/clubs/book-club/meetings",
                    headers("alex"),
                    """{"startsAt":"2026-04-01T18:00:00Z","bookId":"nope"}""",
                ),
            ).status,
        )
        assertEquals(
            403,
            api.send(
                ApiRequest(
                    "POST",
                    "/clubs/book-club/meetings",
                    headers("zoe"),
                    """{"startsAt":"2026-04-01T18:00:00Z"}""",
                ),
            ).status,
        )
        assertEquals(
            401,
            api.handle(
                ApiRequest(
                    "POST",
                    "/clubs/book-club/meetings",
                    headers("alex"),
                    """{"startsAt":"2026-04-01T18:00:00Z"}""",
                ),
            ).status,
        )
        assertEquals(404, api.send(getMeetings("alex", clubId = "missing")).status)
        assertEquals(403, api.send(getMeetings("zoe")).status)

        val created = decodeMeetings(
            api.send(
                ApiRequest(
                    "POST",
                    "/clubs/book-club/meetings",
                    headers("alex"),
                    """{"startsAt":"2026-04-01T18:00:00Z"}""",
                ),
            ),
        ).meetings.single()

        val badEditBodies = listOf(
            null,
            """{}""",
            """{"startsAt":"nope"}""",
            """{"startsAt":"2026-04-02T18:00:00Z","bookId":""}""",
            """{"startsAt":"2026-04-02T18:00:00Z","status":"CANCELED"}""",
        )
        badEditBodies.forEach { body ->
            val response = api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/meetings/${created.id}",
                    headers("alex"),
                    body,
                ),
            )
            assertEquals("body=$body", 400, response.status)
        }
        assertEquals(
            404,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/meetings/nope",
                    headers("alex"),
                    """{"startsAt":"2026-04-02T18:00:00Z"}""",
                ),
            ).status,
        )
        assertEquals(
            404,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/meetings/${created.id}",
                    headers("alex"),
                    """{"startsAt":"2026-04-02T18:00:00Z","bookId":"nope"}""",
                ),
            ).status,
        )

        val badRsvpBodies = listOf(
            null,
            "not json",
            """{}""",
            """{"response":""}""",
            """{"response":"yes"}""",
            """{"response":"MAYBE"}""",
            """{"response":1}""",
            """{"response":true}""",
            """{"response":"YES","memberId":"maya"}""",
        )
        badRsvpBodies.forEach { body ->
            val response = api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/meetings/${created.id}/rsvp",
                    headers("alex"),
                    body,
                ),
            )
            assertEquals("body=$body", 400, response.status)
        }
        assertEquals(
            404,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/meetings/nope/rsvp",
                    headers("alex"),
                    """{"response":"YES"}""",
                ),
            ).status,
        )
        assertEquals(
            403,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/meetings/${created.id}/rsvp",
                    headers("zoe"),
                    """{"response":"YES"}""",
                ),
            ).status,
        )

        // Leaving the club blocks writes but the former member can still read meetings.
        assertEquals(200, api.send(ApiRequest("POST", "/clubs/book-club/leave", headers("maya"))).status)
        assertEquals(200, api.send(getMeetings("maya")).status)
        assertEquals(
            403,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/meetings/${created.id}/rsvp",
                    headers("maya"),
                    """{"response":"YES"}""",
                ),
            ).status,
        )
        assertEquals(
            403,
            api.send(
                ApiRequest(
                    "POST",
                    "/clubs/book-club/meetings",
                    headers("maya"),
                    """{"startsAt":"2026-04-03T18:00:00Z"}""",
                ),
            ).status,
        )
        // The old meeting skip route is gone; RSVP NO is the way to decline.
        assertEquals(
            404,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/meetings/${created.id}/skipped",
                    headers("alex"),
                    """{"skipped":true}""",
                ),
            ).status,
        )
        assertEquals(
            403,
            api.send(
                ApiRequest("POST", "/clubs/book-club/meetings/${created.id}/cancel", headers("maya")),
            ).status,
        )
    }

    @Test
    fun `meeting version conflict returns conflict`() {
        val created = decodeMeetings(
            api.send(
                ApiRequest(
                    "POST",
                    "/clubs/book-club/meetings",
                    headers("alex"),
                    """{"startsAt":"2026-04-01T18:00:00Z"}""",
                ),
            ),
        ).meetings.single()
        val racing = object : ClubStore by store {
            override fun updateMeeting(
                clubId: String,
                meetingId: String,
                expectedVersion: Int,
                meeting: Meeting,
                memberId: String,
                now: Instant,
                notificationWrites: NotificationWrites,
            ) {
                val current = store.loadClub(clubId)!!.meetings.first { it.meeting.id == meetingId }
                store.updateMeeting(
                    clubId,
                    meetingId,
                    current.version,
                    current.meeting,
                    memberId,
                    now,
                )
                store.updateMeeting(
                    clubId,
                    meetingId,
                    expectedVersion,
                    meeting,
                    memberId,
                    now,
                    notificationWrites,
                )
            }
        }
        val racingApi = ClubApi(racing, clock)

        val response = racingApi.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/meetings/${created.id}",
                headers("alex"),
                """{"startsAt":"2026-04-02T18:00:00Z"}""",
            ),
        )

        assertEquals(409, response.status)
        assertTrue(decodeError(response).contains("concurrently"))
        assertNotNull(store.loadClub("book-club")!!.meetings.first { it.meeting.id == created.id })
    }

    private fun ClubApi.send(request: ApiRequest): ApiResponse =
        handle(request.copy(authenticatedUserId = DevIdentity.fromHeaders(request.headers)))

    private fun getMeetings(userId: String, clubId: String = "book-club"): ApiRequest =
        ApiRequest("GET", "/clubs/$clubId/meetings", headers(userId))

    private fun headers(userId: String): Map<String, String> = mapOf(
        DevIdentity.HEADER_USER_ID to userId,
    )

    private fun decodeMeetings(response: ApiResponse): MeetingsResponse =
        json.decodeFromString(MeetingsResponse.serializer(), response.body)

    private fun decodeError(response: ApiResponse): String =
        json.decodeFromString(ErrorResponse.serializer(), response.body).error
}
