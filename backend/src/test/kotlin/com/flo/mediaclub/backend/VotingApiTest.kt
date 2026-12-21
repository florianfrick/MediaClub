package com.flo.mediaclub.backend

import com.flo.mediaclub.domain.ItemActivity
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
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

class VotingApiTest {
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
    fun `creating a delete item proposal computes eligible voters and validates input`() {
        val response = createProposal("alex", "book-1")
        assertEquals(201, response.status)
        val created = decodeProposals(response).proposals.single()
        assertEquals("DELETE_ITEM", created.kind)
        assertEquals("book-1", created.bookId)
        assertEquals("PENDING", created.outcome)
        assertEquals(listOf("alex", "maya"), created.eligibleVoterIds)
        assertTrue(created.votes.isEmpty())
        assertNull(created.cancelledBy)
        assertEquals("alex", created.createdBy)
        assertEquals(clock.now.toString(), created.createdAt)
        assertEquals(clock.now.toString(), created.updatedAt)
        assertEquals(clock.now, store.loadClub("book-club")!!.members.first { it.id == "alex" }.membership.lastWriteAt)

        val listed = api.send(ApiRequest("GET", "/clubs/book-club/proposals", headers("sam")))
        assertEquals(200, listed.status)
        assertEquals(listOf(created.id), decodeProposals(listed).proposals.map { it.id })

        assertEquals(409, createProposal("maya", "book-1").status)
        assertEquals(400, api.send(createProposalRequest("alex", """{"kind":"DELETE_CLUB","bookId":"book-1"}""")).status)
        assertEquals(400, api.send(createProposalRequest("alex", """{"kind":"DELETE_QUESTION"}""")).status)
        assertEquals(400, api.send(createProposalRequest("alex", """{"kind":"DELETE_QUESTION","bookId":"book-1"}""")).status)
        assertEquals(400, api.send(createProposalRequest("alex", """{"kind":"UNKNOWN"}""")).status)
        assertEquals(400, api.send(createProposalRequest("alex", """{"kind":"DELETE_ITEM","bookId":"book-1","targetId":"maya"}""")).status)
        assertEquals(400, api.send(createProposalRequest("alex", """{"kind":"DELETE_ITEM"}""")).status)
        assertEquals(400, api.send(createProposalRequest("alex", """{"kind":"DELETE_ITEM","bookId":" "}""")).status)
        assertEquals(400, api.send(createProposalRequest("alex", """{"kind":"DELETE_ITEM","bookId":"book-1","extra":true}""")).status)
        assertEquals(404, createProposal("alex", "book-missing").status)
        assertEquals(403, createProposal("zoe", "book-1").status)
        assertEquals(404, api.send(ApiRequest("POST", "/clubs/missing/proposals", headers("alex"), """{"kind":"DELETE_ITEM","bookId":"book-1"}""")).status)
        assertEquals(404, api.send(ApiRequest("GET", "/clubs/book-club/proposals", headers("alex")).copy(path = "/clubs/missing/proposals")).status)
        assertEquals(401, api.send(ApiRequest("GET", "/clubs/book-club/proposals")).status)
    }

    @Test
    fun `unanimous yes approves archives the item and cascades only linked meetings`() {
        val linked = createMeeting("alex", """{"startsAt":"2026-04-01T18:00:00Z","bookId":"book-1"}""")
            .meetings.first { it.startsAt == "2026-04-01T18:00:00Z" }
        val unlinked = createMeeting("alex", """{"startsAt":"2026-04-02T18:00:00Z"}""")
            .meetings.first { it.startsAt == "2026-04-02T18:00:00Z" }
        val otherLinked = createMeeting("alex", """{"startsAt":"2026-04-03T18:00:00Z","bookId":"book-2"}""")
            .meetings.first { it.startsAt == "2026-04-03T18:00:00Z" }
        val rsvp = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/meetings/${linked.id}/rsvp",
                headers("alex"),
                """{"response":"YES"}""",
            ),
        )
        assertEquals(200, rsvp.status)

        val proposal = decodeProposals(createProposal("alex", "book-1")).proposals.single()
        val first = vote("alex", proposal.id, """"YES"""")
        assertEquals(200, first.status)
        val pending = decodeProposals(first).proposals.single()
        assertEquals("PENDING", pending.outcome)
        assertEquals(mapOf("alex" to "YES"), pending.votes)

        val second = vote("maya", proposal.id, """"YES"""")
        assertEquals(200, second.status)
        val approved = decodeProposals(second).proposals.single()
        assertEquals("APPROVED", approved.outcome)
        assertEquals(mapOf("alex" to "YES", "maya" to "YES"), approved.votes)

        val library = decodeLibrary(api.send(ApiRequest("GET", "/clubs/book-club/library", headers("alex"))))
        assertEquals(listOf("book-2", "book-3"), library.books.map { it.id })
        assertTrue(library.books.none { it.id == "book-1" })

        val meetings = decodeMeetings(api.send(ApiRequest("GET", "/clubs/book-club/meetings", headers("alex"))))
        assertEquals(
            setOf(unlinked.id, otherLinked.id),
            meetings.meetings.map { it.id }.toSet(),
        )
        assertTrue(meetings.meetings.none { it.bookId == "book-1" })

        val records = store.loadClub("book-club")!!
        assertTrue(records.books.none { it.id == "book-1" })
        assertTrue(records.participations.none { it.bookId == "book-1" })
        assertTrue(store.loadMemberItems("alex").any { it.media.mediaId == "hardcover:seed-1" })
        assertTrue(store.loadMemberItems("maya").any { it.media.mediaId == "hardcover:seed-1" })
        assertTrue(records.rsvps.none { it.meetingId == linked.id })

        assertEquals(409, vote("alex", proposal.id, """"NO"""").status)
        assertEquals(409, api.send(ApiRequest("POST", "/clubs/book-club/proposals/${proposal.id}/cancel", headers("maya"))).status)
    }

    @Test
    fun `a voter can withdraw or change a vote and a blocking voter can cancel`() {
        val proposal = decodeProposals(createProposal("alex", "book-1")).proposals.single()

        assertEquals(409, vote("alex", proposal.id, "null").status)
        assertEquals(200, vote("alex", proposal.id, """"YES"""").status)
        val withdrawn = decodeProposals(vote("alex", proposal.id, "null")).proposals.single()
        assertEquals("PENDING", withdrawn.outcome)
        assertTrue(withdrawn.votes.isEmpty())
        assertEquals(409, vote("alex", proposal.id, "null").status)

        assertEquals(200, vote("alex", proposal.id, """"YES"""").status)
        assertEquals(409, api.send(ApiRequest("POST", "/clubs/book-club/proposals/${proposal.id}/cancel", headers("alex"))).status)
        assertEquals(200, vote("alex", proposal.id, """"NO"""").status)
        assertEquals(200, vote("alex", proposal.id, """"YES"""").status)
        assertEquals(409, api.send(ApiRequest("POST", "/clubs/book-club/proposals/${proposal.id}/cancel", headers("alex"))).status)

        val rejectedResponse = api.send(
            ApiRequest("POST", "/clubs/book-club/proposals/${proposal.id}/cancel", headers("maya")),
        )
        assertEquals(200, rejectedResponse.status)
        val rejected = decodeProposals(rejectedResponse).proposals.single()
        assertEquals("REJECTED", rejected.outcome)
        assertEquals("maya", rejected.cancelledBy)
        assertEquals(clock.now, store.loadClub("book-club")!!.members.first { it.id == "maya" }.membership.lastWriteAt)
        assertTrue(store.loadClub("book-club")!!.books.any { it.id == "book-1" })

        assertEquals(409, api.send(ApiRequest("POST", "/clubs/book-club/proposals/${proposal.id}/cancel", headers("maya"))).status)
        assertEquals(409, vote("maya", proposal.id, """"NO"""").status)
    }

    @Test
    fun `ineligible members cannot vote or cancel and malformed votes are rejected`() {
        val proposal = decodeProposals(createProposal("alex", "book-1")).proposals.single()

        assertEquals(403, vote("sam", proposal.id, """"YES"""").status)
        assertEquals(403, api.send(ApiRequest("POST", "/clubs/book-club/proposals/${proposal.id}/cancel", headers("sam"))).status)
        assertEquals(403, vote("zoe", proposal.id, """"YES"""").status)
        assertEquals(404, vote("alex", "proposal-missing", """"YES"""").status)
        assertEquals(404, api.send(ApiRequest("POST", "/clubs/book-club/proposals/proposal-missing/cancel", headers("alex"))).status)
        assertEquals(400, vote("alex", proposal.id, """"MAYBE"""").status)
        assertEquals(400, vote("alex", proposal.id, """"yes"""").status)
        assertEquals(400, vote("alex", proposal.id, "true").status)
        assertEquals(400, vote("alex", proposal.id, """"YES"""", extra = ""","memberId":"maya"""").status)
        assertEquals(400, api.send(ApiRequest("PUT", "/clubs/book-club/proposals/${proposal.id}/vote", headers("alex"))).status)

        val cancel = api.send(ApiRequest("POST", "/clubs/book-club/proposals/${proposal.id}/cancel", headers("alex")))
        assertEquals(200, cancel.status)
        assertEquals("alex", decodeProposals(cancel).proposals.single().cancelledBy)
    }

    @Test
    fun `only engaged active members are eligible for an item`() {
        val proposal = decodeProposals(createProposal("alex", "book-3")).proposals.single()
        assertEquals(listOf("sam"), proposal.eligibleVoterIds)

        assertEquals(403, vote("alex", proposal.id, """"YES"""").status)
        val approved = decodeProposals(vote("sam", proposal.id, """"YES"""")).proposals.single()
        assertEquals("APPROVED", approved.outcome)
        val library = decodeLibrary(api.send(ApiRequest("GET", "/clubs/book-club/library", headers("alex"))))
        assertFalse(library.books.any { it.id == "book-3" })
    }

    @Test
    fun `a member leaving is removed from a pending proposal and remaining yes votes approve`() {
        val linked = createMeeting("alex", """{"startsAt":"2026-04-01T18:00:00Z","bookId":"book-1"}""")
            .meetings.first { it.startsAt == "2026-04-01T18:00:00Z" }
        val proposal = decodeProposals(createProposal("alex", "book-1")).proposals.single()
        assertEquals(200, vote("alex", proposal.id, """"YES"""").status)

        clock.now = start.plus(Duration.ofHours(1))
        val leave = api.send(ApiRequest("POST", "/clubs/book-club/leave", headers("maya")))
        assertEquals(200, leave.status)

        val proposalsAfterLeave = decodeProposals(
            api.send(ApiRequest("GET", "/clubs/book-club/proposals", headers("alex"))),
        )
        val after = proposalsAfterLeave.proposals.single()
        assertEquals("APPROVED", after.outcome)
        assertEquals(listOf("alex"), after.eligibleVoterIds)
        assertEquals(mapOf("alex" to "YES"), after.votes)
        assertEquals("LEFT", proposalsAfterLeave.members.first { it.id == "maya" }.status)
        val libraryAfterLeave = decodeLibrary(
            api.send(ApiRequest("GET", "/clubs/book-club/library", headers("alex"))),
        )
        assertEquals("LEFT", libraryAfterLeave.members.first { it.id == "maya" }.status)
        val meetingsAfterLeave = decodeMeetings(
            api.send(ApiRequest("GET", "/clubs/book-club/meetings", headers("alex"))),
        )
        assertEquals("LEFT", meetingsAfterLeave.members.first { it.id == "maya" }.status)

        val records = store.loadClub("book-club")!!
        assertTrue(records.books.none { it.id == "book-1" })
        assertTrue(records.meetings.none { it.meeting.id == linked.id })
        assertEquals(clock.now, records.members.first { it.id == "maya" }.membership.lastWriteAt)
    }

    @Test
    fun `untouched items can be deleted directly while shared items still need a proposal`() {
        val records = store.loadClub("book-club")!!
        store.seedClub(
            club = records.club,
            members = records.members,
            books = records.books + listOf(
                BookRecord(
                    id = "book-untouched",
                    mediaId = "hardcover:seed-untouched",
                    title = "Untouched",
                    authors = listOf("Someone"),
                    totalPages = 100,
                    totalChapters = 10,
                    releaseYear = 2000,
                    activity = ItemActivity(lastActivityAt = start.minus(Duration.ofDays(1))),
                    createdAt = start,
                ),
                BookRecord(
                    id = "book-revoked-only",
                    mediaId = "hardcover:seed-revoked-only",
                    title = "Revoked Only",
                    authors = listOf("Someone"),
                    totalPages = 100,
                    totalChapters = 10,
                    releaseYear = 2000,
                    activity = ItemActivity(lastActivityAt = start.minus(Duration.ofDays(1))),
                    createdAt = start,
                ),
            ),
            participations = records.participations + listOf(
                ParticipationRecord(
                    bookId = "book-untouched",
                    memberId = "alex",
                    participation = Participation(hidden = true),
                    version = 1,
                ),
                ParticipationRecord(
                    bookId = "book-revoked-only",
                    memberId = "maya",
                    participation = Participation(completed = true, hasCompletedBefore = true),
                    version = 1,
                    share = com.flo.mediaclub.domain.ItemShare(clubHiddenAt = start),
                ),
            ),
            meetings = records.meetings,
            rsvps = records.rsvps,
            series = records.series,
            proposals = records.proposals,
            questions = records.questions,
        )
        val linked = createMeeting(
            "alex",
            """{"startsAt":"2026-04-05T18:00:00Z","bookId":"book-untouched"}""",
        ).meetings.first { it.bookId == "book-untouched" }
        val unlinked = createMeeting(
            "alex",
            """{"startsAt":"2026-04-06T18:00:00Z"}""",
        ).meetings.first { it.startsAt == "2026-04-06T18:00:00Z" }
        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/meetings/${linked.id}/rsvp",
                    headers("alex"),
                    """{"response":"YES"}""",
                ),
            ).status,
        )
        assertEquals(403, api.send(
            ApiRequest("DELETE", "/clubs/book-club/books/book-1", headers("zoe")),
        ).status)
        assertEquals(404, api.send(
            ApiRequest("DELETE", "/clubs/book-club/books/missing", headers("alex")),
        ).status)
        assertEquals(409, api.send(
            ApiRequest("DELETE", "/clubs/book-club/books/book-1", headers("alex")),
        ).status)

        clock.now = start.plus(Duration.ofHours(2))
        val response = api.send(
            ApiRequest("DELETE", "/clubs/book-club/books/book-untouched", headers("alex")),
        )
        assertEquals(200, response.status)
        val library = decodeLibrary(response)
        assertFalse(library.books.any { it.id == "book-untouched" })
        assertTrue(library.books.any { it.id == "book-1" })
        val updated = store.loadClub("book-club")!!
        assertTrue(updated.books.none { it.id == "book-untouched" })
        assertTrue(updated.meetings.none { it.meeting.id == linked.id })
        assertTrue(updated.meetings.any { it.meeting.id == unlinked.id })
        assertTrue(updated.rsvps.none { it.meetingId == linked.id })
        assertEquals(clock.now, updated.members.first { it.id == "alex" }.membership.lastWriteAt)
        assertEquals(404, api.send(
            ApiRequest("DELETE", "/clubs/book-club/books/book-untouched", headers("alex")),
        ).status)

        val revokedOnly = api.send(
            ApiRequest("DELETE", "/clubs/book-club/books/book-revoked-only", headers("alex")),
        )
        assertEquals(200, revokedOnly.status)
        assertFalse(decodeLibrary(revokedOnly).books.any { it.id == "book-revoked-only" })

        // A former member's club-readable data still blocks direct deletion.
        assertEquals(200, api.send(ApiRequest("POST", "/clubs/book-club/leave", headers("sam"))).status)
        assertEquals(409, api.send(
            ApiRequest("DELETE", "/clubs/book-club/books/book-3", headers("alex")),
        ).status)
        assertEquals(403, api.send(
            ApiRequest("DELETE", "/clubs/book-club/books/book-3", headers("sam")),
        ).status)
    }

    @Test
    fun `inactive voters are pruned on read and remaining yes votes approve`() {
        val proposal = decodeProposals(createProposal("alex", "book-1")).proposals.single()
        assertEquals(200, vote("alex", proposal.id, """"YES"""").status)

        clock.now = start.plus(Duration.ofDays(91))
        // Alex refreshes their activity with a meeting write; Maya stays inactive.
        val meeting = api.send(
            ApiRequest(
                "POST",
                "/clubs/book-club/meetings",
                headers("alex"),
                """{"startsAt":"2026-06-01T18:00:00Z"}""",
            ),
        )
        assertEquals(201, meeting.status)

        val after = decodeProposals(api.send(ApiRequest("GET", "/clubs/book-club/proposals", headers("alex"))))
            .proposals.single()
        assertEquals("APPROVED", after.outcome)
        assertEquals(listOf("alex"), after.eligibleVoterIds)
        assertEquals(mapOf("alex" to "YES"), after.votes)
        val library = decodeLibrary(api.send(ApiRequest("GET", "/clubs/book-club/library", headers("alex"))))
        assertFalse(library.books.any { it.id == "book-1" })
    }

    @Test
    fun `kick member proposal excludes the target and marks them kicked on unanimous approval`() {
        val deleteItem = decodeProposals(createProposal("alex", "book-1")).proposals.single()
        assertEquals(200, vote("alex", deleteItem.id, """"YES"""").status)

        val response = api.send(
            createProposalRequest("alex", """{"kind":"KICK_MEMBER","targetId":"maya"}"""),
        )
        assertEquals(201, response.status)
        val kick = decodeProposals(response).proposals.first { it.kind == "KICK_MEMBER" }
        assertEquals("maya", kick.targetId)
        assertNull(kick.bookId)
        assertEquals("PENDING", kick.outcome)
        assertEquals(listOf("alex", "sam"), kick.eligibleVoterIds)
        assertEquals("alex", kick.createdBy)

        assertEquals(400, api.send(createProposalRequest("alex", """{"kind":"KICK_MEMBER","targetId":"alex"}""")).status)
        assertEquals(400, api.send(createProposalRequest("alex", """{"kind":"KICK_MEMBER"}""")).status)
        assertEquals(400, api.send(createProposalRequest("alex", """{"kind":"KICK_MEMBER","targetId":" "}""")).status)
        assertEquals(400, api.send(createProposalRequest("alex", """{"kind":"KICK_MEMBER","targetId":"maya","bookId":"book-1"}""")).status)
        assertEquals(404, api.send(createProposalRequest("alex", """{"kind":"KICK_MEMBER","targetId":"zoe"}""")).status)
        assertEquals(409, api.send(createProposalRequest("sam", """{"kind":"KICK_MEMBER","targetId":"maya"}""")).status)

        assertEquals(403, vote("maya", kick.id, """"YES"""").status)
        assertEquals(403, api.send(ApiRequest("POST", "/clubs/book-club/proposals/${kick.id}/cancel", headers("maya"))).status)
        assertEquals(200, vote("alex", kick.id, """"YES"""").status)
        val approvedResponse = vote("sam", kick.id, """"YES"""")
        assertEquals(200, approvedResponse.status)
        val approvedSnapshot = decodeProposals(approvedResponse)
        val approved = approvedSnapshot.proposals.first { it.id == kick.id }
        assertEquals("APPROVED", approved.outcome)

        val records = store.loadClub("book-club")!!
        val maya = records.members.first { it.id == "maya" }
        assertEquals("KICKED", maya.membership.status.name)
        assertEquals("KICKED", approvedSnapshot.members.first { it.id == "maya" }.status)
        assertEquals(clock.now, maya.membership.lastWriteAt)
        assertNull(maya.membership.clubDataHiddenAt)
        assertTrue(records.participations.any { it.memberId == "maya" })

        assertEquals(409, api.send(ApiRequest("POST", "/clubs/book-club/leave", headers("maya"))).status)
        assertEquals(409, api.send(createProposalRequest("alex", """{"kind":"KICK_MEMBER","targetId":"maya"}""")).status)
        val clubs = json.decodeFromString(
            ClubsResponse.serializer(),
            api.send(ApiRequest("GET", "/clubs", headers("maya"))).body,
        )
        assertTrue(clubs.clubs.isEmpty())

        // The kicked member is pruned from the pending item proposal, which now passes.
        val after = decodeProposals(api.send(ApiRequest("GET", "/clubs/book-club/proposals", headers("alex"))))
            .proposals.first { it.id == deleteItem.id }
        assertEquals("APPROVED", after.outcome)
        assertEquals(listOf("alex"), after.eligibleVoterIds)
        assertFalse(store.loadClub("book-club")!!.books.any { it.id == "book-1" })
    }

    @Test
    fun `revoking a member's data needs their own yes and archives only items nobody else shares`() {
        val records = store.loadClub("book-club")!!
        store.seedClub(
            club = records.club,
            members = records.members,
            books = records.books + BookRecord(
                id = "book-4",
                mediaId = "hardcover:seed-4",
                title = "Maya Only",
                authors = listOf("Someone"),
                totalPages = 100,
                totalChapters = 10,
                releaseYear = 2000,
                activity = ItemActivity(lastActivityAt = start.minus(Duration.ofDays(1))),
                createdAt = start,
            ),
            participations = records.participations + ParticipationRecord(
                bookId = "book-4",
                memberId = "maya",
                participation = Participation(
                    progress = Progress.Tracked(ProgressMethod.PAGES, 10, 100),
                ),
                version = 1,
            ),
        )

        val response = api.send(
            createProposalRequest("alex", """{"kind":"REVOKE_MEMBER_DATA","targetId":"maya"}"""),
        )
        assertEquals(201, response.status)
        val proposal = decodeProposals(response).proposals.single()
        assertEquals("REVOKE_MEMBER_DATA", proposal.kind)
        assertEquals("maya", proposal.targetId)
        assertNull(proposal.bookId)
        assertEquals(listOf("alex", "maya", "sam"), proposal.eligibleVoterIds)

        assertEquals(400, api.send(createProposalRequest("alex", """{"kind":"REVOKE_MEMBER_DATA"}""")).status)
        assertEquals(400, api.send(createProposalRequest("alex", """{"kind":"REVOKE_MEMBER_DATA","targetId":"maya","bookId":"book-1"}""")).status)
        assertEquals(404, api.send(createProposalRequest("alex", """{"kind":"REVOKE_MEMBER_DATA","targetId":"zoe"}""")).status)
        assertEquals(409, api.send(createProposalRequest("sam", """{"kind":"REVOKE_MEMBER_DATA","targetId":"maya"}""")).status)

        assertEquals(200, vote("alex", proposal.id, """"YES"""").status)
        assertEquals(200, vote("sam", proposal.id, """"YES"""").status)
        val waiting = decodeProposals(api.send(ApiRequest("GET", "/clubs/book-club/proposals", headers("alex"))))
            .proposals.single()
        assertEquals("PENDING", waiting.outcome)

        val approved = decodeProposals(vote("maya", proposal.id, """"YES""""))
            .proposals.single()
        assertEquals("APPROVED", approved.outcome)

        val updated = store.loadClub("book-club")!!
        val maya = updated.members.first { it.id == "maya" }
        assertEquals(clock.now, maya.membership.clubDataHiddenAt)
        assertEquals("ACTIVE", maya.membership.status.name)
        assertTrue(updated.participations.any { it.memberId == "maya" && it.bookId == "book-1" })
        // Maya's book-4 was archived from the club, but her member-owned row stays.
        assertTrue(updated.participations.none { it.bookId == "book-4" })
        assertTrue(store.loadMemberItems("maya").any { it.media.mediaId == "hardcover:seed-4" })

        val alexLibrary = decodeLibrary(api.send(ApiRequest("GET", "/clubs/book-club/library", headers("alex"))))
        assertEquals(listOf("book-1", "book-2", "book-3"), alexLibrary.books.map { it.id })
        val book1 = alexLibrary.books.first { it.id == "book-1" }
        assertEquals(setOf("alex"), book1.participation.keys)
        val mayaLibrary = decodeLibrary(api.send(ApiRequest("GET", "/clubs/book-club/library", headers("maya"))))
        // Maya still sees her own rows and other members' club-readable rows.
        assertEquals(setOf("alex", "maya"), mayaLibrary.books.first { it.id == "book-1" }.participation.keys)

        assertEquals(409, api.send(createProposalRequest("alex", """{"kind":"REVOKE_MEMBER_DATA","targetId":"maya"}""")).status)

        // A revoked member no longer counts toward item proposal eligibility.
        val deleteBook1 = decodeProposals(createProposal("alex", "book-1"))
            .proposals.single { it.kind == "DELETE_ITEM" }
        assertEquals(listOf("alex"), deleteBook1.eligibleVoterIds)
    }

    @Test
    fun `revoking member data archives items kept alive only by another member's private hide`() {
        val records = store.loadClub("book-club")!!
        store.seedClub(
            club = records.club,
            members = records.members,
            books = records.books + BookRecord(
                id = "book-hide-only",
                mediaId = "hardcover:seed-hide-only",
                title = "Maya Only Hide",
                authors = listOf("Someone"),
                totalPages = 100,
                totalChapters = 10,
                releaseYear = 2000,
                activity = ItemActivity(lastActivityAt = start.minus(Duration.ofDays(1))),
                createdAt = start,
            ),
            participations = records.participations + listOf(
                ParticipationRecord(
                    bookId = "book-hide-only",
                    memberId = "maya",
                    participation = Participation(
                        progress = Progress.Tracked(ProgressMethod.PAGES, 10, 100),
                    ),
                    version = 1,
                ),
                ParticipationRecord(
                    bookId = "book-hide-only",
                    memberId = "alex",
                    participation = Participation(hidden = true),
                    version = 1,
                ),
            ),
        )

        val created = decodeProposals(
            api.send(
                createProposalRequest("alex", """{"kind":"REVOKE_MEMBER_DATA","targetId":"maya"}"""),
            ),
        ).proposals.single()
        assertEquals(200, vote("alex", created.id, """"YES"""").status)
        assertEquals(200, vote("sam", created.id, """"YES"""").status)
        val approved = decodeProposals(vote("maya", created.id, """"YES""""))
            .proposals.single()
        assertEquals("APPROVED", approved.outcome)

        val library = decodeLibrary(api.send(ApiRequest("GET", "/clubs/book-club/library", headers("alex"))))
        assertFalse(library.books.any { it.id == "book-hide-only" })
    }

    @Test
    fun `revoking a member who left does not need their vote and archives items only they shared`() {
        assertEquals(200, api.send(ApiRequest("POST", "/clubs/book-club/leave", headers("sam"))).status)

        val response = api.send(
            createProposalRequest("alex", """{"kind":"REVOKE_MEMBER_DATA","targetId":"sam"}"""),
        )
        assertEquals(201, response.status)
        val proposal = decodeProposals(response).proposals.single()
        assertEquals(listOf("alex", "maya"), proposal.eligibleVoterIds)

        assertEquals(200, vote("alex", proposal.id, """"YES"""").status)
        val approved = decodeProposals(vote("maya", proposal.id, """"YES""""))
            .proposals.single()
        assertEquals("APPROVED", approved.outcome)

        val updated = store.loadClub("book-club")!!
        assertEquals(clock.now, updated.members.first { it.id == "sam" }.membership.clubDataHiddenAt)
        val alexLibrary = decodeLibrary(api.send(ApiRequest("GET", "/clubs/book-club/library", headers("alex"))))
        assertEquals(listOf("book-1", "book-2"), alexLibrary.books.map { it.id })
    }

    @Test
    fun `delete club proposal needs unanimous active yes and hard-deletes club-owned rows`() {
        val response = api.send(createProposalRequest("alex", """{"kind":"DELETE_CLUB"}"""))
        assertEquals(201, response.status)
        val proposal = decodeProposals(response).proposals.single()
        assertEquals("DELETE_CLUB", proposal.kind)
        assertNull(proposal.bookId)
        assertNull(proposal.targetId)
        assertEquals(listOf("alex", "maya", "sam"), proposal.eligibleVoterIds)

        assertEquals(400, api.send(createProposalRequest("alex", """{"kind":"DELETE_CLUB","bookId":"book-1"}""")).status)
        assertEquals(400, api.send(createProposalRequest("alex", """{"kind":"DELETE_CLUB","targetId":"maya"}""")).status)
        assertEquals(409, api.send(createProposalRequest("sam", """{"kind":"DELETE_CLUB"}""")).status)

        assertEquals(200, vote("alex", proposal.id, """"YES"""").status)
        assertEquals(200, vote("maya", proposal.id, """"YES"""").status)
        val approvedResponse = vote("sam", proposal.id, """"YES"""")
        assertEquals(200, approvedResponse.status)
        val approved = decodeProposals(approvedResponse).proposals.single()
        assertEquals("APPROVED", approved.outcome)
        assertEquals(mapOf("alex" to "YES", "maya" to "YES", "sam" to "YES"), approved.votes)

        assertNull(store.loadClub("book-club"))
        assertTrue(store.listActiveClubs("alex").isEmpty())
        assertEquals(404, api.send(ApiRequest("GET", "/clubs/book-club/library", headers("alex"))).status)
        assertEquals(404, api.send(ApiRequest("GET", "/clubs/book-club/proposals", headers("alex"))).status)
        assertEquals(404, api.send(ApiRequest("GET", "/clubs/book-club/meetings", headers("alex"))).status)
        assertEquals(
            404,
            api.send(createProposalRequest("alex", """{"kind":"DELETE_CLUB"}""")).status,
        )
    }

    @Test
    fun `delete question proposal needs active answerers and archives the question on unanimous yes`() {
        val createdQuestion = decodeLibrary(
            api.send(
                ApiRequest(
                    "POST",
                    "/clubs/book-club/questions",
                    headers("alex"),
                    """{"prompt":"Keep this?","scope":"CLUB"}""",
                ),
            ),
        ).questions.last()

        // Alex and Maya answer it; Sam is active but does not answer it.
        assertEquals(200, setAnswer("alex", "book-2", createdQuestion.id, "Yes").status)
        assertEquals(
            200,
            api.send(ApiRequest("POST", "/clubs/book-club/books/book-2/complete", headers("maya"))).status,
        )
        assertEquals(200, setAnswer("maya", "book-2", createdQuestion.id, "Maybe").status)

        val response = api.send(
            createProposalRequest(
                "alex",
                """{"kind":"DELETE_QUESTION","questionId":"${createdQuestion.id}"}""",
            ),
        )
        assertEquals(201, response.status)
        val proposal = decodeProposals(response).proposals.single()
        assertEquals("DELETE_QUESTION", proposal.kind)
        assertEquals(createdQuestion.id, proposal.questionId)
        assertNull(proposal.bookId)
        assertNull(proposal.targetId)
        assertEquals("PENDING", proposal.outcome)
        assertEquals(listOf("alex", "maya"), proposal.eligibleVoterIds)
        assertEquals("alex", proposal.createdBy)

        assertEquals(400, api.send(createProposalRequest("alex", """{"kind":"DELETE_QUESTION"}""")).status)
        assertEquals(400, api.send(createProposalRequest("alex", """{"kind":"DELETE_QUESTION","questionId":" "}""")).status)
        assertEquals(400, api.send(createProposalRequest("alex", """{"kind":"DELETE_QUESTION","questionId":"default-one-word-review"}""")).status)
        assertEquals(400, api.send(createProposalRequest("alex", """{"kind":"DELETE_QUESTION","questionId":"${createdQuestion.id}","bookId":"book-1"}""")).status)
        assertEquals(400, api.send(createProposalRequest("alex", """{"kind":"DELETE_QUESTION","questionId":"${createdQuestion.id}","targetId":"maya"}""")).status)
        assertEquals(404, api.send(createProposalRequest("alex", """{"kind":"DELETE_QUESTION","questionId":"question-missing"}""")).status)
        assertEquals(400, api.send(createProposalRequest("alex", """{"kind":"DELETE_CLUB","questionId":"${createdQuestion.id}"}""")).status)
        assertEquals(400, api.send(createProposalRequest("alex", """{"kind":"DELETE_ITEM","bookId":"book-1","questionId":"${createdQuestion.id}"}""")).status)
        assertEquals(409, api.send(createProposalRequest("maya", """{"kind":"DELETE_QUESTION","questionId":"${createdQuestion.id}"}""")).status)

        assertEquals(403, vote("sam", proposal.id, """"YES"""").status)
        assertEquals(200, vote("alex", proposal.id, """"YES"""").status)
        val approved = decodeProposals(vote("maya", proposal.id, """"YES"""")).proposals.single()
        assertEquals("APPROVED", approved.outcome)

        val library = decodeLibrary(api.send(ApiRequest("GET", "/clubs/book-club/library", headers("alex"))))
        assertEquals(listOf("default-one-word-review"), library.questions.map { it.id })
        val records = store.loadClub("book-club")!!
        val archived = records.questions.first { it.id == createdQuestion.id }
        assertNotNull(archived.archivedAt)
        // Answers stay on the member-owned participation rows.
        assertTrue(
            records.participations.any {
                it.memberId == "alex" && it.participation.answers[createdQuestion.id] == "Yes"
            },
        )
        assertTrue(
            records.participations.any {
                it.memberId == "maya" && it.participation.answers[createdQuestion.id] == "Maybe"
            },
        )

        // Archived questions cannot be edited, answered, or proposed for deletion again.
        assertEquals(
            404,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/questions/${createdQuestion.id}",
                    headers("alex"),
                    """{"prompt":"New"}""",
                ),
            ).status,
        )
        assertEquals(404, setAnswer("maya", "book-2", createdQuestion.id, "Again").status)
        assertEquals(
            404,
            api.send(
                createProposalRequest(
                    "alex",
                    """{"kind":"DELETE_QUESTION","questionId":"${createdQuestion.id}"}""",
                ),
            ).status,
        )
    }

    @Test
    fun `a question answerer who leaves is pruned and remaining yes votes approve deletion`() {
        val createdQuestion = decodeLibrary(
            api.send(
                ApiRequest(
                    "POST",
                    "/clubs/book-club/questions",
                    headers("alex"),
                    """{"prompt":"Delete me?","scope":"CLUB"}""",
                ),
            ),
        ).questions.last()
        assertEquals(200, setAnswer("alex", "book-2", createdQuestion.id, "Yes").status)
        assertEquals(
            200,
            api.send(ApiRequest("POST", "/clubs/book-club/books/book-2/complete", headers("maya"))).status,
        )
        assertEquals(200, setAnswer("maya", "book-2", createdQuestion.id, "No").status)

        val proposal = decodeProposals(
            api.send(
                createProposalRequest(
                    "alex",
                    """{"kind":"DELETE_QUESTION","questionId":"${createdQuestion.id}"}""",
                ),
            ),
        ).proposals.single()
        assertEquals(listOf("alex", "maya"), proposal.eligibleVoterIds)
        assertEquals(200, vote("alex", proposal.id, """"YES"""").status)

        clock.now = start.plus(Duration.ofHours(1))
        assertEquals(200, api.send(ApiRequest("POST", "/clubs/book-club/leave", headers("maya"))).status)
        val after = decodeProposals(
            api.send(ApiRequest("GET", "/clubs/book-club/proposals", headers("alex"))),
        ).proposals.single()
        assertEquals("APPROVED", after.outcome)
        assertEquals(listOf("alex"), after.eligibleVoterIds)
        assertNotNull(store.loadClub("book-club")!!.questions.first { it.id == createdQuestion.id }.archivedAt)
    }

    private fun createProposal(userId: String, bookId: String): ApiResponse =
        api.send(createProposalRequest(userId, """{"kind":"DELETE_ITEM","bookId":"$bookId"}"""))

    private fun createProposalRequest(userId: String, body: String): ApiRequest =
        ApiRequest("POST", "/clubs/book-club/proposals", headers(userId), body)

    private fun vote(
        userId: String,
        proposalId: String,
        voteJson: String,
        extra: String = "",
    ): ApiResponse = api.send(
        ApiRequest(
            "PUT",
            "/clubs/book-club/proposals/$proposalId/vote",
            headers(userId),
            """{"vote":$voteJson$extra}""",
        ),
    )

    private fun setAnswer(
        userId: String,
        bookId: String,
        questionId: String,
        answer: String,
    ): ApiResponse = api.send(
        ApiRequest(
            "PUT",
            "/clubs/book-club/books/$bookId/answers/$questionId",
            headers(userId),
            """{"answer":"$answer"}""",
        ),
    )

    private fun createMeeting(userId: String, body: String): MeetingsResponse =
        decodeMeetings(
            api.send(ApiRequest("POST", "/clubs/book-club/meetings", headers(userId), body)),
        )

    private fun ClubApi.send(request: ApiRequest): ApiResponse =
        handle(request.copy(authenticatedUserId = DevIdentity.fromHeaders(request.headers)))

    private fun headers(userId: String): Map<String, String> = mapOf(
        DevIdentity.HEADER_USER_ID to userId,
    )

    private fun decodeProposals(response: ApiResponse): ProposalsResponse =
        json.decodeFromString(ProposalsResponse.serializer(), response.body)

    private fun decodeLibrary(response: ApiResponse): LibraryResponse =
        json.decodeFromString(LibraryResponse.serializer(), response.body)

    private fun decodeMeetings(response: ApiResponse): MeetingsResponse =
        json.decodeFromString(MeetingsResponse.serializer(), response.body)
}
