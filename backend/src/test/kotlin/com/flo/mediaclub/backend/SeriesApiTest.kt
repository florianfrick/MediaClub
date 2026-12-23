package com.flo.mediaclub.backend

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

class SeriesApiTest {
    private class FakeClock(var now: Instant) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
        override fun instant(): Instant = now
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val start = Instant.parse("2026-03-01T18:00:00Z")
    private val firstOccurrence = Instant.parse("2026-03-07T02:30:00Z")
    private val secondOccurrence = Instant.parse("2026-03-14T01:30:00Z")
    private val thirdOccurrence = Instant.parse("2026-03-21T01:30:00Z")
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
    fun `creating a series projects virtual occurrences with cycling pickers and no rows`() {
        val response = api.send(
            ApiRequest(
                "POST",
                "/clubs/book-club/series",
                headers("alex"),
                """{"dayOfWeek":"FRIDAY","localTime":"19:30","timeZone":"America/Denver","rotation":["alex","maya","sam"]}""",
            ),
        )

        assertEquals(201, response.status)
        val meetings = decodeMeetings(response)
        val series = meetings.series.single()
        assertEquals("FRIDAY", series.dayOfWeek)
        assertEquals("19:30", series.localTime)
        assertEquals("America/Denver", series.timeZone)
        assertEquals(listOf("alex", "maya", "sam"), series.rotation)

        val occurrences = meetings.meetings
        assertEquals(8, occurrences.size)
        assertTrue(occurrences.all { it.virtual && it.seriesId == series.id })
        assertEquals(
            listOf("alex", "maya", "sam", "alex", "maya", "sam", "alex", "maya"),
            occurrences.map { it.pickerId },
        )
        assertEquals(firstOccurrence.toString(), occurrences.first().startsAt)
        assertEquals("meeting-${series.id.removePrefix("series-")}-20260306", occurrences.first().id)
        assertEquals("ACTIVE", occurrences.first().status)
        assertTrue(occurrences.first().rsvps.isEmpty())

        // Only the series row was stored; no occurrence rows exist yet.
        val records = store.loadClub("book-club")!!
        assertEquals(1, records.series.size)
        assertTrue(records.meetings.isEmpty())
        val alex = records.members.first { it.id == "alex" }
        assertEquals(start, alex.membership.lastWriteAt)
    }

    @Test
    fun `series creation validates fields rotation membership and auth`() {
        val badBodies = listOf(
            null,
            "{}",
            """{"dayOfWeek":"FUNDAY","localTime":"19:30","timeZone":"America/Denver"}""",
            """{"dayOfWeek":"FRIDAY","localTime":"7:30pm","timeZone":"America/Denver"}""",
            """{"dayOfWeek":"FRIDAY","localTime":"19:30","timeZone":"Mars/Olympus"}""",
            """{"dayOfWeek":"FRIDAY","localTime":"19:30","timeZone":"America/Denver","rotation":["alex","alex"]}""",
            """{"dayOfWeek":"FRIDAY","localTime":"19:30","timeZone":"America/Denver","rotation":["zoe"]}""",
            """{"dayOfWeek":"FRIDAY","localTime":"19:30","timeZone":"America/Denver","rotation":[""]}""",
            """{"dayOfWeek":"FRIDAY","localTime":"19:30","timeZone":"America/Denver","extra":true}""",
        )
        badBodies.forEach { body ->
            val response = api.send(
                ApiRequest("POST", "/clubs/book-club/series", headers("alex"), body),
            )
            assertEquals("body=$body", 400, response.status)
        }

        // A former member cannot be in the rotation.
        api.send(ApiRequest("POST", "/clubs/book-club/leave", headers("sam")))
        val leftMember = api.send(
            ApiRequest(
                "POST",
                "/clubs/book-club/series",
                headers("alex"),
                """{"dayOfWeek":"FRIDAY","localTime":"19:30","timeZone":"America/Denver","rotation":["sam"]}""",
            ),
        )
        assertEquals(400, leftMember.status)

        // Left members cannot create series.
        api.send(ApiRequest("POST", "/clubs/book-club/leave", headers("maya")))
        assertEquals(
            403,
            api.send(
                ApiRequest(
                    "POST",
                    "/clubs/book-club/series",
                    headers("maya"),
                    """{"dayOfWeek":"FRIDAY","localTime":"19:30","timeZone":"America/Denver"}""",
                ),
            ).status,
        )
        assertEquals(403, api.send(ApiRequest("POST", "/clubs/book-club/series", headers("zoe"), "{}")).status)
        assertEquals(401, api.handle(ApiRequest("POST", "/clubs/book-club/series", body = "{}")).status)
        assertEquals(404, api.send(ApiRequest("POST", "/clubs/missing/series", headers("alex"), "{}")).status)
    }

    @Test
    fun `rsvp no advances rotation and defers members while cancel holds`() {
        val seriesId = createSeries()
        val occ1 = occurrenceId(seriesId, "20260306")
        val occ2 = occurrenceId(seriesId, "20260313")
        val occ3 = occurrenceId(seriesId, "20260320")
        val occ4 = occurrenceId(seriesId, "20260327")

        // Picker alex responds NO: maya picks occ1, alex is deferred to occ2.
        val deferredResponse = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/meetings/$occ1/rsvp",
                headers("alex"),
                """{"response":"NO"}""",
            ),
        )
        assertEquals(200, deferredResponse.status)
        assertFalse(deferredResponse.body.contains("skippedBy"))
        val deferred = decodeMeetings(deferredResponse)
        val storedFirst = deferred.meetings.first { it.id == occ1 }
        assertFalse(storedFirst.virtual)
        assertEquals("ACTIVE", storedFirst.status)
        assertEquals("maya", storedFirst.pickerId)
        assertEquals(mapOf("alex" to "NO"), storedFirst.rsvps)
        assertEquals("alex", deferred.meetings.first { it.id == occ2 }.pickerId)
        assertEquals("sam", deferred.meetings.first { it.id == occ3 }.pickerId)
        assertNotNull(store.loadClub("book-club")!!.meetings.firstOrNull { it.meeting.id == occ1 })
        assertEquals(
            listOf(RsvpRecord(occ1, "alex", com.flo.mediaclub.domain.Rsvp.NO)),
            store.loadClub("book-club")!!.rsvps.filter { it.meetingId == occ1 },
        )

        // Clearing the response resumes normal rotation: alex picks occ1, maya is next.
        val cleared = decodeMeetings(
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/meetings/$occ1/rsvp",
                    headers("alex"),
                    """{"response":null}""",
                ),
            ),
        )
        assertEquals("ACTIVE", cleared.meetings.first { it.id == occ1 }.status)
        assertEquals("alex", cleared.meetings.first { it.id == occ1 }.pickerId)
        assertEquals("maya", cleared.meetings.first { it.id == occ2 }.pickerId)
        assertTrue(cleared.meetings.first { it.id == occ1 }.rsvps.isEmpty())

        // Multiple members respond NO on occ1: sam picks occ1, then alex, maya, sam.
        api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/meetings/$occ1/rsvp",
                headers("alex"),
                """{"response":"NO"}""",
            ),
        )
        val twoNo = decodeMeetings(
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/meetings/$occ1/rsvp",
                    headers("maya"),
                    """{"response":"NO"}""",
                ),
            ),
        )
        assertEquals(mapOf("alex" to "NO", "maya" to "NO"), twoNo.meetings.first { it.id == occ1 }.rsvps)
        assertEquals("sam", twoNo.meetings.first { it.id == occ1 }.pickerId)
        assertEquals("alex", twoNo.meetings.first { it.id == occ2 }.pickerId)
        assertEquals("maya", twoNo.meetings.first { it.id == occ3 }.pickerId)
        assertEquals("sam", twoNo.meetings.first { it.id == occ4 }.pickerId)

        // Cancel never advances the rotation: alex picks occ2, so occ3 stays alex.
        val canceled = decodeMeetings(
            api.send(ApiRequest("POST", "/clubs/book-club/meetings/$occ2/cancel", headers("sam"))),
        )
        assertEquals("CANCELED", canceled.meetings.first { it.id == occ2 }.status)
        assertEquals("alex", canceled.meetings.first { it.id == occ2 }.pickerId)
        assertEquals("alex", canceled.meetings.first { it.id == occ3 }.pickerId)
        assertEquals("maya", canceled.meetings.first { it.id == occ4 }.pickerId)

        // Every rotation member responds NO on occ3: no picker (not the stale
        // stored picker), queue holds, so alex still picks occ4.
        api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/meetings/$occ3/rsvp",
                headers("alex"),
                """{"response":"NO"}""",
            ),
        )
        api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/meetings/$occ3/rsvp",
                headers("maya"),
                """{"response":"NO"}""",
            ),
        )
        val allNo = decodeMeetings(
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/meetings/$occ3/rsvp",
                    headers("sam"),
                    """{"response":"NO"}""",
                ),
            ),
        )
        val allNoOccurrence = allNo.meetings.first { it.id == occ3 }
        assertFalse(allNoOccurrence.virtual)
        assertEquals("ACTIVE", allNoOccurrence.status)
        assertNull(allNoOccurrence.pickerId)
        assertEquals(
            mapOf("alex" to "NO", "maya" to "NO", "sam" to "NO"),
            allNoOccurrence.rsvps,
        )
        assertEquals("alex", allNo.meetings.first { it.id == occ4 }.pickerId)
    }

    @Test
    fun `rsvp and edit materialize a projected occurrence without refreshing activity`() {
        val seriesId = createSeries()
        val occ1 = occurrenceId(seriesId, "20260306")
        val bookBefore = store.loadClub("book-club")!!.books.first { it.id == "book-2" }.activity

        val rsvpResponse = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/meetings/$occ1/rsvp",
                headers("maya"),
                """{"response":"YES"}""",
            ),
        )
        assertEquals(200, rsvpResponse.status)
        val rsvpMeetings = decodeMeetings(rsvpResponse)
        val materialized = rsvpMeetings.meetings.first { it.id == occ1 }
        assertFalse(materialized.virtual)
        assertEquals("YES", materialized.rsvps["maya"])
        assertEquals("alex", materialized.pickerId)
        assertEquals(clock.now, store.loadClub("book-club")!!.members.first { it.id == "maya" }.membership.lastWriteAt)

        // Editing a projected occurrence with a book override keeps the slot and
        // never refreshes the linked book's activity.
        clock.now = start.plusSeconds(3600)
        val occ2 = occurrenceId(seriesId, "20260313")
        val editResponse = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/meetings/$occ2",
                headers("alex"),
                """{"startsAt":"2026-03-13T20:00:00Z","bookId":"book-2"}""",
            ),
        )
        assertEquals(200, editResponse.status)
        val edited = decodeMeetings(editResponse).meetings.first { it.id == occ2 }
        assertFalse(edited.virtual)
        assertEquals(Instant.parse("2026-03-13T20:00:00Z").toString(), edited.startsAt)
        assertEquals("book-2", edited.bookId)
        assertEquals("maya", edited.pickerId)
        assertEquals(
            bookBefore,
            store.loadClub("book-club")!!.books.first { it.id == "book-2" }.activity,
        )

        // Clearing a response on a projected occurrence changes nothing and stores no row.
        val occ3 = occurrenceId(seriesId, "20260320")
        val noOp = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/meetings/$occ3/rsvp",
                headers("alex"),
                """{"response":null}""",
            ),
        )
        assertEquals(200, noOp.status)
        assertTrue(decodeMeetings(noOp).meetings.first { it.id == occ3 }.virtual)
        assertNull(store.loadClub("book-club")!!.meetings.firstOrNull { it.meeting.id == occ3 })
    }

    @Test
    fun `calendar range projects future months logically and materializes on far future rsvp`() {
        val seriesId = createSeries()
        val rangeFrom = Instant.parse("2026-11-01T00:00:00Z")
        val rangeTo = Instant.parse("2026-12-01T00:00:00Z")

        // A one-off inside and outside the range.
        api.send(
            ApiRequest(
                "POST",
                "/clubs/book-club/meetings",
                headers("alex"),
                """{"startsAt":"2026-11-15T18:00:00Z"}""",
            ),
        )
        val response = api.send(getMeetingsInRange("alex", rangeFrom, rangeTo))
        assertEquals(200, response.status)
        val listed = decodeMeetings(response)
        val occurrences = listed.meetings.filter { it.seriesId == seriesId }
        assertEquals(
            listOf(
                "2026-11-07T02:30:00Z",
                "2026-11-14T02:30:00Z",
                "2026-11-21T02:30:00Z",
                "2026-11-28T02:30:00Z",
            ),
            occurrences.map { it.startsAt },
        )
        assertTrue(occurrences.all { it.virtual })
        assertEquals(listOf("sam", "alex", "maya", "sam"), occurrences.map { it.pickerId })
        // The one-off in range is included; nothing outside the range is.
        val oneOff = listed.meetings.single { it.seriesId == null }
        assertEquals("2026-11-15T18:00:00Z", oneOff.startsAt)
        assertEquals(5, listed.meetings.size)
        // Projecting months ahead still stores no occurrence rows.
        assertTrue(store.loadClub("book-club")!!.meetings.none { it.meeting.seriesId == seriesId })

        // RSVP NO on a far-future projected occurrence materializes it by id and
        // advances that occurrence's picker: sam is deferred, alex picks Nov 6.
        val nov6 = occurrenceId(seriesId, "20261106")
        val rsvp = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/meetings/$nov6/rsvp",
                headers("sam"),
                """{"response":"NO"}""",
            ),
        )
        assertEquals(200, rsvp.status)
        val afterRsvp = decodeMeetings(rsvp).meetings.first { it.id == nov6 }
        assertFalse(afterRsvp.virtual)
        assertEquals("2026-11-07T02:30:00Z", afterRsvp.startsAt)
        assertEquals("alex", afterRsvp.pickerId)
        assertEquals(mapOf("sam" to "NO"), afterRsvp.rsvps)
        assertNotNull(store.loadClub("book-club")!!.meetings.firstOrNull { it.meeting.id == nov6 })
        val laterRange = decodeMeetings(
            api.send(getMeetingsInRange("alex", rangeFrom, rangeTo)),
        )
        assertEquals("alex", laterRange.meetings.first { it.id == nov6 }.pickerId)
        assertEquals("sam", laterRange.meetings.first { it.id == occurrenceId(seriesId, "20261113") }.pickerId)

        // Range validation.
        val badQueries = listOf(
            "from=$rangeFrom",
            "to=$rangeTo",
            "from=not-a-time&to=$rangeTo",
            "from=$rangeTo&to=$rangeFrom",
            "from=2026-11-01T00:00:00Z&to=2027-12-01T00:00:00Z",
            "from=2037-01-01T00:00:00Z&to=2037-02-01T00:00:00Z",
        )
        badQueries.forEach { query ->
            val bad = api.send(
                ApiRequest(
                    method = "GET",
                    path = "/clubs/book-club/meetings",
                    headers = headers("alex"),
                    rawQuery = query,
                ),
            )
            assertEquals("query=$query", 400, bad.status)
        }
    }

    @Test
    fun `series schedule edit reschedules future stored occurrences and rotation edit reassigns future pickers`() {
        val seriesId = createSeries()
        val occ1 = occurrenceId(seriesId, "20260306")
        val occ2 = occurrenceId(seriesId, "20260313")

        // Materialize occ1 linked to a book and occ2 with sam responding NO (non-picker).
        api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/meetings/$occ1",
                headers("alex"),
                """{"startsAt":"$firstOccurrence","bookId":"book-1"}""",
            ),
        )
        api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/meetings/$occ2/rsvp",
                headers("sam"),
                """{"response":"NO"}""",
            ),
        )
        clock.now = start.plusSeconds(120)

        // Switch Fridays to Thursdays. Next Thursday Mar 5 19:30 MST = Mar 6 02:30Z.
        val thursdayEdit = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/series/$seriesId",
                headers("alex"),
                """{"dayOfWeek":"THURSDAY"}""",
            ),
        )
        assertEquals(200, thursdayEdit.status)
        val afterSchedule = decodeMeetings(thursdayEdit)
        assertEquals("THURSDAY", afterSchedule.series.single().dayOfWeek)
        val movedFirst = afterSchedule.meetings.first { it.id == occ1 }
        val movedSecond = afterSchedule.meetings.first { it.id == occ2 }
        assertEquals(Instant.parse("2026-03-06T02:30:00Z").toString(), movedFirst.startsAt)
        assertEquals(Instant.parse("2026-03-13T01:30:00Z").toString(), movedSecond.startsAt)
        assertEquals("book-1", movedFirst.bookId)
        assertEquals("ACTIVE", movedSecond.status)
        assertTrue(
            afterSchedule.meetings.filter { it.seriesId == seriesId }
                .all { Instant.parse(it.startsAt).atZone(ZoneId.of("America/Denver")).dayOfWeek.value == 4 },
        )
        // Rotation order preserved: occ1 alex; occ2 maya (sam responded NO, so
        // sam is deferred while maya picks) and occ3 sam.
        assertEquals("alex", movedFirst.pickerId)
        assertEquals("maya", movedSecond.pickerId)
        assertEquals("sam", afterSchedule.meetings.first { it.id == occurrenceId(seriesId, "20260319") }.pickerId)

        // Change the rotation: future pickers restart with the new order.
        clock.now = start.plusSeconds(180)
        val rotationEdit = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/series/$seriesId",
                headers("alex"),
                """{"rotation":["sam","alex"]}""",
            ),
        )
        assertEquals(200, rotationEdit.status)
        val afterRotation = decodeMeetings(rotationEdit)
        assertEquals(listOf("sam", "alex"), afterRotation.series.single().rotation)
        val reassignedFirst = afterRotation.meetings.first { it.id == occ1 }
        val reassignedSecond = afterRotation.meetings.first { it.id == occ2 }
        assertEquals("sam", reassignedFirst.pickerId)
        // occ2 had RSVP NO from sam, who is in the new rotation, so alex picks it.
        assertEquals("alex", reassignedSecond.pickerId)
        assertEquals("sam", afterRotation.meetings.first { it.id == occurrenceId(seriesId, "20260319") }.pickerId)
        // Stored future rows were updated in place.
        val records = store.loadClub("book-club")!!
        assertEquals("sam", records.meetings.first { it.meeting.id == occ1 }.meeting.pickerId)
        assertEquals("alex", records.meetings.first { it.meeting.id == occ2 }.meeting.pickerId)
    }

    @Test
    fun `series update and delete validate inputs and remove future stored rows`() {
        val seriesId = createSeries()
        val occ1 = occurrenceId(seriesId, "20260306")
        api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/meetings/$occ1/rsvp",
                headers("maya"),
                """{"response":"YES"}""",
            ),
        )

        assertEquals(
            400,
            api.send(ApiRequest("PUT", "/clubs/book-club/series/$seriesId", headers("alex"), "{}")).status,
        )
        assertEquals(
            400,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/series/$seriesId",
                    headers("alex"),
                    """{"dayOfWeek":"FUNDAY"}""",
                ),
            ).status,
        )
        assertEquals(
            400,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/series/$seriesId",
                    headers("alex"),
                    """{"rotation":["zoe"]}""",
                ),
            ).status,
        )
        assertEquals(
            404,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/series/nope",
                    headers("alex"),
                    """{"dayOfWeek":"THURSDAY"}""",
                ),
            ).status,
        )

        // Deleting the series removes it, future stored occurrences, and their RSVPs.
        val deleted = api.send(ApiRequest("DELETE", "/clubs/book-club/series/$seriesId", headers("alex")))
        assertEquals(200, deleted.status)
        val afterDelete = decodeMeetings(deleted)
        assertTrue(afterDelete.series.isEmpty())
        assertTrue(afterDelete.meetings.none { it.seriesId == seriesId })
        val records = store.loadClub("book-club")!!
        assertTrue(records.series.isEmpty())
        assertTrue(records.meetings.isEmpty())
        assertTrue(records.rsvps.isEmpty())

        assertEquals(
            404,
            api.send(ApiRequest("DELETE", "/clubs/book-club/series/$seriesId", headers("alex"))).status,
        )
    }

    @Test
    fun `series deletion route requires direct permission and emits cancellation notifications`() {
        val seriesId = createSeries()
        val occ1 = occurrenceId(seriesId, "20260306")
        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/meetings/$occ1/rsvp",
                    headers("maya"),
                    """{"response":"YES"}""",
                ),
            ).status,
        )
        // The default non-owner permission is PROPOSE, so the direct route is blocked.
        assertEquals(
            403,
            api.send(ApiRequest("DELETE", "/clubs/book-club/series/$seriesId", headers("sam"))).status,
        )
        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/permissions",
                    headers("alex"),
                    permissionsBody(deleteSeries = "OFF"),
                ),
            ).status,
        )
        assertEquals(
            403,
            api.send(ApiRequest("DELETE", "/clubs/book-club/series/$seriesId", headers("sam"))).status,
        )
        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/permissions",
                    headers("alex"),
                    permissionsBody(deleteSeries = "DIRECT"),
                ),
            ).status,
        )
        val deleted = api.send(ApiRequest("DELETE", "/clubs/book-club/series/$seriesId", headers("sam")))
        assertEquals(200, deleted.status)
        assertTrue(decodeMeetings(deleted).series.isEmpty())
        val records = store.loadClub("book-club")!!
        assertTrue(records.meetings.none { it.meeting.seriesId == seriesId })
        assertTrue(records.rsvps.none { it.meetingId == occ1 })
        assertTrue(
            store.loadNotifications("maya").any {
                it.kind == com.flo.mediaclub.domain.NotificationKind.MEETING_CANCELLED &&
                    it.actorId == "sam"
            },
        )
    }

    @Test
    fun `series deletion proposals require approval, reject duplicates, and clean up on approval`() {
        val seriesId = createSeries()
        val occ1 = occurrenceId(seriesId, "20260306")
        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/meetings/$occ1/rsvp",
                    headers("maya"),
                    """{"response":"YES"}""",
                ),
            ).status,
        )
        val base = "/clubs/book-club/proposals"
        fun createProposal(userId: String, body: String): ApiResponse =
            api.send(ApiRequest("POST", base, headers(userId), body))

        assertEquals(400, createProposal("sam", """{"kind":"DELETE_SERIES"}""").status)
        assertEquals(
            400,
            createProposal("sam", """{"kind":"DELETE_SERIES","targetId":"$seriesId","bookId":"book-1"}""").status,
        )
        assertEquals(
            400,
            createProposal(
                "sam",
                """{"kind":"DELETE_SERIES","targetId":"$seriesId","questionId":"question-1"}""",
            ).status,
        )
        assertEquals(
            404,
            createProposal("sam", """{"kind":"DELETE_SERIES","targetId":"series-missing"}""").status,
        )

        val created = createProposal(
            "sam",
            """{"kind":"DELETE_SERIES","targetId":"$seriesId"}""",
        )
        assertEquals(201, created.status)
        val pending = decodeProposals(created).proposals.single()
        assertEquals("DELETE_SERIES", pending.kind)
        assertEquals(seriesId, pending.targetId)
        assertEquals("PENDING", pending.outcome)
        assertTrue(store.loadClub("book-club")!!.series.any { it.series.id == seriesId })
        assertEquals(
            409,
            createProposal("maya", """{"kind":"DELETE_SERIES","targetId":"$seriesId"}""").status,
        )

        // The creator can cancel; a pending proposal does not delete the series.
        assertEquals(
            200,
            api.send(
                ApiRequest("POST", "$base/${pending.id}/cancel", headers("sam")),
            ).status,
        )
        assertTrue(store.loadClub("book-club")!!.series.any { it.series.id == seriesId })

        val second = decodeProposals(
            createProposal("sam", """{"kind":"DELETE_SERIES","targetId":"$seriesId"}"""),
        ).proposals.last {
            it.kind == "DELETE_SERIES" && it.targetId == seriesId && it.outcome == "PENDING"
        }
        val approved = api.send(
            ApiRequest("POST", "$base/${second.id}/approve", headers("alex")),
        )
        assertEquals(approved.body, 200, approved.status)
        val after = store.loadClub("book-club")!!
        assertTrue(after.series.none { it.series.id == seriesId })
        assertTrue(after.meetings.none { it.meeting.seriesId == seriesId })
        assertTrue(after.rsvps.none { it.meetingId == occ1 })
        assertTrue(
            store.loadNotifications("maya").any {
                it.kind == com.flo.mediaclub.domain.NotificationKind.MEETING_CANCELLED &&
                    it.actorId == "alex"
            },
        )

        // Stale proposal approval is a conflict once the series is gone.
        val staleSeriesId = createSeries()
        val stale = decodeProposals(
            createProposal("sam", """{"kind":"DELETE_SERIES","targetId":"$staleSeriesId"}"""),
        ).proposals.last {
            it.kind == "DELETE_SERIES" && it.targetId == staleSeriesId && it.outcome == "PENDING"
        }
        assertEquals(
            200,
            api.send(ApiRequest("DELETE", "/clubs/book-club/series/$staleSeriesId", headers("alex"))).status,
        )
        assertEquals(
            409,
            api.send(ApiRequest("POST", "$base/${stale.id}/approve", headers("alex"))).status,
        )

        // Owner direct proposal applies immediately and notifies other members.
        val directSeriesId = createSeries()
        val direct = createProposal(
            "alex",
            """{"kind":"DELETE_SERIES","targetId":"$directSeriesId"}""",
        )
        assertEquals(201, direct.status)
        assertEquals(
            "APPROVED",
            decodeProposals(direct).proposals.last {
                it.kind == "DELETE_SERIES" && it.targetId == directSeriesId
            }.outcome,
        )
        assertTrue(
            store.loadClub("book-club")!!.series.none { it.series.id == directSeriesId },
        )
        assertTrue(
            store.loadNotifications("maya").any {
                it.kind == com.flo.mediaclub.domain.NotificationKind.MEETING_CANCELLED &&
                    it.actorId == "alex"
            },
        )
    }

    @Test
    fun `series delete permission off blocks proposals and direct route blocks unknown series`() {
        assertEquals(
            404,
            api.send(ApiRequest("DELETE", "/clubs/book-club/series/series-missing", headers("alex"))).status,
        )
        val seriesId = createSeries()
        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/permissions",
                    headers("alex"),
                    permissionsBody(deleteSeries = "OFF"),
                ),
            ).status,
        )
        assertEquals(
            403,
            api.send(ApiRequest("DELETE", "/clubs/book-club/series/$seriesId", headers("sam"))).status,
        )
        assertEquals(
            403,
            api.send(
                ApiRequest(
                    "POST",
                    "/clubs/book-club/proposals",
                    headers("sam"),
                    """{"kind":"DELETE_SERIES","targetId":"$seriesId"}""",
                ),
            ).status,
        )
    }

    private fun permissionsBody(
        deleteSeries: String = "PROPOSE",
    ): String =
        """{"deleteItem":"PROPOSE","deleteQuestion":"PROPOSE","deleteSeries":"$deleteSeries",""" +
            """"kickMember":"PROPOSE","revokeMemberData":"PROPOSE","deleteClub":"PROPOSE","linkPermission":"REQUEST"}"""

    private fun decodeProposals(response: ApiResponse): ProposalsResponse =
        json.decodeFromString(ProposalsResponse.serializer(), response.body)

    @Test
    fun `date-only series projects materializes and updates hasTime including hasTime-only edits`() {
        val created = api.send(
            ApiRequest(
                "POST",
                "/clubs/book-club/series",
                headers("alex"),
                """{"dayOfWeek":"FRIDAY","timeZone":"America/Denver","hasTime":false}""",
            ),
        )
        assertEquals(201, created.status)
        val dateSeries = decodeMeetings(created).series.first { !it.hasTime }
        assertFalse(dateSeries.hasTime)
        assertEquals("00:00", dateSeries.localTime)
        val occ = decodeMeetings(created).meetings
            .first { it.seriesId == dateSeries.id && it.virtual }
        assertFalse(occ.hasTime)
        // Friday Mar 6 2026, 00:00 MST (UTC-7) = 07:00Z.
        assertEquals("2026-03-06T07:00:00Z", occ.startsAt)

        // Materializing keeps date-only.
        val rsvp = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/meetings/${occ.id}/rsvp",
                headers("maya"),
                """{"response":"YES"}""",
            ),
        )
        assertEquals(200, rsvp.status)
        val materialized = decodeMeetings(rsvp).meetings.first { it.id == occ.id }
        assertFalse(materialized.virtual)
        assertFalse(materialized.hasTime)

        // A timed series switched to date-only via a hasTime-only update reschedules
        // its stored future occurrence and keeps it date-only.
        val timedCreate = api.send(
            ApiRequest(
                "POST",
                "/clubs/book-club/series",
                headers("alex"),
                """{"dayOfWeek":"FRIDAY","localTime":"19:30","timeZone":"America/Denver","rotation":["alex","maya","sam"]}""",
            ),
        )
        assertEquals(201, timedCreate.status)
        val seriesId = decodeMeetings(timedCreate).series.first { it.hasTime }.id
        val timedOcc1 = occurrenceId(seriesId, "20260306")
        api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/meetings/$timedOcc1/rsvp",
                headers("maya"),
                """{"response":"YES"}""",
            ),
        )
        val switched = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/series/$seriesId",
                headers("alex"),
                """{"hasTime":false}""",
            ),
        )
        assertEquals(200, switched.status)
        val switchedSeries = decodeMeetings(switched).series.first { it.id == seriesId }
        assertFalse(switchedSeries.hasTime)
        assertEquals("00:00", switchedSeries.localTime)
        val switchedRow = decodeMeetings(switched).meetings.first { it.id == timedOcc1 }
        assertFalse(switchedRow.virtual)
        assertFalse(switchedRow.hasTime)
        assertEquals("2026-03-06T07:00:00Z", switchedRow.startsAt)
        val virtualAfter = decodeMeetings(switched).meetings
            .first { it.seriesId == seriesId && it.virtual }
        assertFalse(virtualAfter.hasTime)

        // Editing a date-only regular occurrence keeps its series-timezone date.
        val editedOcc = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/meetings/$timedOcc1",
                headers("maya"),
                """{"startsAt":"2026-03-06T07:00:00Z","bookId":"book-1","hasTime":false}""",
            ),
        )
        assertEquals(200, editedOcc.status)
        val editedOccRow = decodeMeetings(editedOcc).meetings.first { it.id == timedOcc1 }
        assertFalse(editedOccRow.hasTime)
        assertEquals("book-1", editedOccRow.bookId)
        assertEquals("2026-03-06T07:00:00Z", editedOccRow.startsAt)

        // A date-only series occurrence must be midnight in the series timezone.
        val invalidDateOnly = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/meetings/$timedOcc1",
                headers("maya"),
                """{"startsAt":"2026-03-07T18:00:00Z","hasTime":false}""",
            ),
        )
        assertEquals(400, invalidDateOnly.status)
        assertEquals(
            "2026-03-06T07:00:00Z",
            decodeMeetings(api.send(ApiRequest("GET", "/clubs/book-club/meetings", headers("alex"))))
                .meetings.first { it.id == timedOcc1 }.startsAt,
        )

        // Switching back to timed with a time restores timed occurrences.
        val timedAgain = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/series/$seriesId",
                headers("alex"),
                """{"hasTime":true,"localTime":"19:30"}""",
            ),
        )
        assertEquals(200, timedAgain.status)
        val restoredSeries = decodeMeetings(timedAgain).series.first { it.id == seriesId }
        assertTrue(restoredSeries.hasTime)
        assertEquals("19:30", restoredSeries.localTime)
        val restoredRow = decodeMeetings(timedAgain).meetings.first { it.id == timedOcc1 }
        assertTrue(restoredRow.hasTime)
        assertEquals("2026-03-07T02:30:00Z", restoredRow.startsAt)
    }

    @Test
    fun `listing meetings prunes rows older than the grace period and folds rotation`() {
        val seriesId = createSeries()
        val occ1 = occurrenceId(seriesId, "20260306")
        val occ2 = occurrenceId(seriesId, "20260313")
        // Picker alex responds NO to their own first occurrence (deferred); maya
        // responds YES so the occurrence carries two RSVP rows.
        api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/meetings/$occ1/rsvp",
                headers("alex"),
                """{"response":"NO"}""",
            ),
        )
        api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/meetings/$occ1/rsvp",
                headers("maya"),
                """{"response":"YES"}""",
            ),
        )
        // A one-off meeting far in the past is pruned too.
        val oneOff = decodeMeetings(
            api.send(
                ApiRequest(
                    "POST",
                    "/clubs/book-club/meetings",
                    headers("alex"),
                    """{"startsAt":"2026-03-02T18:00:00Z"}""",
                ),
            ),
        ).meetings.single { it.seriesId == null && it.startsAt == "2026-03-02T18:00:00Z" }

        // Eight days after the first occurrence: cutoff is one day after it, so
        // the first occurrence is old enough to prune; the second is already past.
        clock.now = firstOccurrence.plus(Duration.ofDays(8))
        val response = api.send(getMeetings("alex"))
        assertEquals(200, response.status)
        val meetings = decodeMeetings(response).meetings
        assertTrue(meetings.none { it.id == occ1 })
        assertTrue(meetings.none { it.id == occ2 })
        assertTrue(meetings.none { it.id == oneOff.id })
        // occ1 had alex's RSVP NO: maya picked it and alex was deferred to the
        // second occurrence; folding that keeps sam as the third occurrence's picker.
        val next = meetings.first { it.id == occurrenceId(seriesId, "20260320") }
        assertTrue(next.virtual)
        assertEquals(thirdOccurrence.toString(), next.startsAt)
        assertEquals("sam", next.pickerId)
        val records = store.loadClub("book-club")!!
        assertTrue(records.meetings.none { it.meeting.id == occ1 })
        assertTrue(records.meetings.none { it.meeting.id == oneOff.id })
        assertTrue(records.rsvps.none { it.meetingId == occ1 })
        val folded = records.series.single().series
        assertEquals(secondOccurrence, folded.rotationStartSlot)
        assertEquals(listOf("alex", "sam", "maya"), folded.rotationOrder)
    }

    @Test
    fun `cleanup keeps recent occurrences after a rotation edit and prunes them after the grace period`() {
        val seriesId = createSeries()
        val occ1 = occurrenceId(seriesId, "20260306")
        api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/meetings/$occ1/rsvp",
                headers("maya"),
                """{"response":"YES"}""",
            ),
        )

        // Three days after the first occurrence, still inside the 7-day grace
        // period, a rotation edit moves the series anchor to the next occurrence.
        clock.now = firstOccurrence.plus(Duration.ofDays(3))
        val rotationEdit = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/series/$seriesId",
                headers("alex"),
                """{"rotation":["maya","sam","alex"]}""",
            ),
        )
        assertEquals(200, rotationEdit.status)
        val listed = decodeMeetings(api.send(getMeetings("alex")))
        val kept = listed.meetings.firstOrNull { it.id == occ1 }
        assertNotNull(kept)
        assertEquals("YES", kept!!.rsvps["maya"])
        assertTrue(store.loadClub("book-club")!!.meetings.any { it.meeting.id == occ1 })

        // Past the grace period the old occurrence and its RSVP are pruned.
        clock.now = firstOccurrence.plus(Duration.ofDays(8))
        val afterGrace = decodeMeetings(api.send(getMeetings("alex")))
        assertTrue(afterGrace.meetings.none { it.id == occ1 })
        val records = store.loadClub("book-club")!!
        assertTrue(records.meetings.none { it.meeting.id == occ1 })
        assertTrue(records.rsvps.none { it.meetingId == occ1 })
    }


    @Test
    fun `start date and monthly recurrence create and update series`() {
        val response = api.send(
            ApiRequest(
                "POST",
                "/clubs/book-club/series",
                headers("alex"),
                """{"startDate":"2026-03-20","frequency":"MONTHLY","localTime":"19:30","timeZone":"America/Denver","rotation":["alex","maya"]}""",
            ),
        )
        assertEquals(201, response.status)
        val meetings = decodeMeetings(response)
        val series = meetings.series.single()
        assertEquals("FRIDAY", series.dayOfWeek)
        assertEquals("2026-03-20", series.startDate)
        assertEquals("MONTHLY", series.frequency)
        val occurrences = meetings.meetings
        // Third Fridays: Mar 20 and Apr 17 2026 (19:30 MDT = 01:30Z next day).
        assertEquals(
            listOf("2026-03-21T01:30:00Z", "2026-04-18T01:30:00Z"),
            occurrences.map { it.startsAt },
        )
        assertEquals(listOf("alex", "maya"), occurrences.map { it.pickerId })

        // Switch the same series to weekly: Fridays starting from the next one.
        val updated = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/series/${series.id}",
                headers("alex"),
                """{"frequency":"WEEKLY","startDate":"2026-03-06"}""",
            ),
        )
        assertEquals(200, updated.status)
        val weekly = decodeMeetings(updated).series.single()
        assertEquals("WEEKLY", weekly.frequency)
        assertEquals("2026-03-06", weekly.startDate)
        assertEquals(
            listOf("2026-03-07T02:30:00Z", "2026-03-14T01:30:00Z"),
            decodeMeetings(updated).meetings.filter { it.seriesId == series.id }.take(2).map { it.startsAt },
        )

        val invalidBodies = listOf(
            """{"startDate":"20-03-2026","localTime":"19:30","timeZone":"America/Denver"}""",
            """{"startDate":"2026-03-20","frequency":"DAILY","localTime":"19:30","timeZone":"America/Denver"}""",
            """{"dayOfWeek":"FRIDAY","frequency":"MONTHLY","localTime":"19:30","timeZone":"America/Denver"}""",
            """{"startDate":"2026-03-20","dayOfWeek":"THURSDAY","localTime":"19:30","timeZone":"America/Denver"}""",
        )
        invalidBodies.forEach { body ->
            val bad = api.send(
                ApiRequest("POST", "/clubs/book-club/series", headers("alex"), body),
            )
            assertEquals("body=$body", 400, bad.status)
        }
    }

    private fun createSeries(): String {
        val response = api.send(
            ApiRequest(
                "POST",
                "/clubs/book-club/series",
                headers("alex"),
                """{"dayOfWeek":"FRIDAY","localTime":"19:30","timeZone":"America/Denver","rotation":["alex","maya","sam"]}""",
            ),
        )
        assertEquals(201, response.status)
        return decodeMeetings(response).series.single().id
    }

    private fun occurrenceId(seriesId: String, date: String): String =
        "meeting-${seriesId.removePrefix("series-")}-$date"

    private fun ClubApi.send(request: ApiRequest): ApiResponse =
        handle(request.copy(authenticatedUserId = DevIdentity.fromHeaders(request.headers)))

    private fun getMeetings(userId: String, clubId: String = "book-club"): ApiRequest =
        ApiRequest("GET", "/clubs/$clubId/meetings", headers(userId))

    private fun getMeetingsInRange(userId: String, from: Instant, to: Instant): ApiRequest =
        ApiRequest(
            method = "GET",
            path = "/clubs/book-club/meetings",
            headers = headers(userId),
            rawQuery = "from=$from&to=$to",
        )

    private fun headers(userId: String): Map<String, String> = mapOf(
        DevIdentity.HEADER_USER_ID to userId,
    )

    private fun decodeMeetings(response: ApiResponse): MeetingsResponse =
        json.decodeFromString(MeetingsResponse.serializer(), response.body)
}
