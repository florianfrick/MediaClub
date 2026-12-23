package com.flo.mediaclub.backend

import com.flo.mediaclub.domain.ActionPermission
import com.flo.mediaclub.domain.ClubPermissions
import com.flo.mediaclub.domain.ItemActivity
import com.flo.mediaclub.domain.ItemShare
import com.flo.mediaclub.domain.JoinRequestStatus
import com.flo.mediaclub.domain.LinkPermission
import com.flo.mediaclub.domain.Outcome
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
    fun `owner direct delete item archives and cascades linked meetings`() {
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

        val response = createProposal("alex", "book-1")
        assertEquals(201, response.status)
        val created = decodeProposals(response).proposals.single()
        assertEquals("DELETE_ITEM", created.kind)
        assertEquals("book-1", created.bookId)
        assertEquals("APPROVED", created.outcome)
        assertEquals("alex", created.decidedBy)
        assertEquals("alex", created.createdBy)
        assertEquals(clock.now.toString(), created.createdAt)
        assertEquals(clock.now.toString(), created.updatedAt)
        assertEquals(clock.now, store.loadClub("book-club")!!.members.first { it.id == "alex" }.membership.lastWriteAt)

        val library = decodeLibrary(api.send(ApiRequest("GET", "/clubs/book-club/library", headers("alex"))))
        assertEquals(listOf("book-2", "book-3"), library.books.map { it.id })
        val meetings = decodeMeetings(api.send(ApiRequest("GET", "/clubs/book-club/meetings", headers("alex"))))
        assertEquals(setOf(unlinked.id, otherLinked.id), meetings.meetings.map { it.id }.toSet())
        val records = store.loadClub("book-club")!!
        assertTrue(records.participations.none { it.bookId == "book-1" })
        assertTrue(store.loadMemberItems("alex").any { it.media.mediaId == "hardcover:seed-1" })
        assertTrue(store.loadMemberItems("maya").any { it.media.mediaId == "hardcover:seed-1" })
        assertTrue(records.rsvps.none { it.meetingId == linked.id })
    }

    @Test
    fun `owner direct delete question, kick, revoke, and delete club apply immediately`() {
        val question = decodeLibrary(
            api.send(
                ApiRequest(
                    "POST",
                    "/clubs/book-club/questions",
                    headers("alex"),
                    """{"prompt":"Keep this?","scope":"CLUB"}""",
                ),
            ),
        ).questions.last()
        assertEquals(200, setAnswer("alex", "book-2", question.id, "Yes").status)
        createProposalRequest("alex", """{"kind":"DELETE_QUESTION","questionId":"${question.id}"}""").let {
            val response = api.send(it)
            assertEquals(201, response.status)
            val proposal = decodeProposals(response).proposals.single()
            assertEquals("APPROVED", proposal.outcome)
            assertEquals("alex", proposal.decidedBy)
        }
        val library = decodeLibrary(api.send(ApiRequest("GET", "/clubs/book-club/library", headers("alex"))))
        assertEquals(listOf("default-one-word-review"), library.questions.map { it.id })
        assertNotNull(store.loadClub("book-club")!!.questions.first { it.id == question.id }.archivedAt)

        val kick = api.send(
            createProposalRequest("alex", """{"kind":"KICK_MEMBER","targetId":"maya"}"""),
        )
        assertEquals(201, kick.status)
        assertEquals("APPROVED", decodeProposals(kick).proposals.last().outcome)
        val maya = store.loadClub("book-club")!!.members.first { it.id == "maya" }
        assertEquals("KICKED", maya.membership.status.name)
        assertNull(maya.membership.clubDataHiddenAt)
        assertEquals(409, api.send(ApiRequest("POST", "/clubs/book-club/leave", headers("maya"))).status)

        val revoke = api.send(
            createProposalRequest("alex", """{"kind":"REVOKE_MEMBER_DATA","targetId":"sam"}"""),
        )
        assertEquals(201, revoke.status)
        assertEquals("APPROVED", decodeProposals(revoke).proposals.last().outcome)
        val updated = store.loadClub("book-club")!!
        assertEquals(clock.now, updated.members.first { it.id == "sam" }.membership.clubDataHiddenAt)
        // sam's only shared item book-3 is archived; book-2 also had sam sharing but stays because alex shares it.
        val alexLibrary = decodeLibrary(api.send(ApiRequest("GET", "/clubs/book-club/library", headers("alex"))))
        assertEquals(listOf("book-1", "book-2"), alexLibrary.books.map { it.id })

        val deleteClub = api.send(createProposalRequest("alex", """{"kind":"DELETE_CLUB"}"""))
        assertEquals(201, deleteClub.status)
        val snap = decodeProposals(deleteClub)
        assertEquals("APPROVED", snap.proposals.last().outcome)
        assertNull(store.loadClub("book-club"))
        assertEquals(404, api.send(ApiRequest("GET", "/clubs/book-club/library", headers("alex"))).status)
    }

    @Test
    fun `proposal validation rejects bad shapes and protected targets`() {
        assertEquals(400, api.send(createProposalRequest("alex", """{"kind":"DELETE_CLUB","bookId":"book-1"}""")).status)
        assertEquals(400, api.send(createProposalRequest("alex", """{"kind":"DELETE_QUESTION"}""")).status)
        assertEquals(400, api.send(createProposalRequest("alex", """{"kind":"DELETE_QUESTION","questionId":"default-one-word-review"}""")).status)
        assertEquals(400, api.send(createProposalRequest("alex", """{"kind":"UNKNOWN"}""")).status)
        assertEquals(400, api.send(createProposalRequest("alex", """{"kind":"DELETE_ITEM","bookId":"book-1","targetId":"maya"}""")).status)
        assertEquals(400, api.send(createProposalRequest("alex", """{"kind":"DELETE_ITEM"}""")).status)
        assertEquals(404, createProposal("alex", "book-missing").status)
        assertEquals(403, createProposal("zoe", "book-1").status)
        assertEquals(400, api.send(createProposalRequest("alex", """{"kind":"KICK_MEMBER","targetId":"alex"}""")).status)
        assertEquals(409, api.send(createProposalRequest("sam", """{"kind":"KICK_MEMBER","targetId":"alex"}""")).status)
        assertEquals(409, api.send(createProposalRequest("sam", """{"kind":"REVOKE_MEMBER_DATA","targetId":"alex"}""")).status)
        assertEquals(409, api.send(createProposalRequest("alex", """{"kind":"REVOKE_MEMBER_DATA","targetId":"alex"}""")).status)
    }

    @Test
    fun `non-owner proposal is visible only to creator and owner and owner approves or rejects`() {
        val createdResponse = api.send(
            createProposalRequest("sam", """{"kind":"DELETE_ITEM","bookId":"book-1"}"""),
        )
        assertEquals(201, createdResponse.status)
        val created = decodeProposals(createdResponse).proposals.single()
        assertEquals("PENDING", created.outcome)
        assertNull(created.decidedBy)
        assertEquals("sam", created.createdBy)

        // Creator and owner see it; another non-owner does not.
        assertEquals(1, decodeProposals(api.send(ApiRequest("GET", "/clubs/book-club/proposals", headers("sam")))).proposals.size)
        assertEquals(1, decodeProposals(api.send(ApiRequest("GET", "/clubs/book-club/proposals", headers("alex")))).proposals.size)
        assertTrue(decodeProposals(api.send(ApiRequest("GET", "/clubs/book-club/proposals", headers("maya")))).proposals.isEmpty())

        // Non-owner cannot approve or reject; owner can.
        assertEquals(403, api.send(ApiRequest("POST", "/clubs/book-club/proposals/${created.id}/approve", headers("maya"))).status)
        assertEquals(403, api.send(ApiRequest("POST", "/clubs/book-club/proposals/${created.id}/reject", headers("sam"))).status)
        val approvedResponse = api.send(
            ApiRequest("POST", "/clubs/book-club/proposals/${created.id}/approve", headers("alex")),
        )
        assertEquals(200, approvedResponse.status)
        val approved = decodeProposals(approvedResponse).proposals.first { it.id == created.id }
        assertEquals("APPROVED", approved.outcome)
        assertEquals("alex", approved.decidedBy)
        assertFalse(decodeLibrary(api.send(ApiRequest("GET", "/clubs/book-club/library", headers("alex")))).books.any { it.id == "book-1" })

        val secondResponse = api.send(
            createProposalRequest("sam", """{"kind":"DELETE_ITEM","bookId":"book-2"}"""),
        )
        val second = decodeProposals(secondResponse).proposals.first { it.id != created.id }
        val rejectedResponse = api.send(
            ApiRequest("POST", "/clubs/book-club/proposals/${second.id}/reject", headers("alex")),
        )
        assertEquals(200, rejectedResponse.status)
        assertEquals("REJECTED", decodeProposals(rejectedResponse).proposals.first { it.id == second.id }.outcome)
        assertTrue(store.loadClub("book-club")!!.books.any { it.id == "book-2" })
        assertEquals(409, api.send(ApiRequest("POST", "/clubs/book-club/proposals/${second.id}/approve", headers("alex"))).status)

        // Creator can cancel a pending proposal (recorded as rejected/decided by creator).
        val thirdResponse = api.send(
            createProposalRequest("sam", """{"kind":"DELETE_CLUB"}"""),
        )
        val third = decodeProposals(thirdResponse).proposals.first {
            it.kind == "DELETE_CLUB" && it.createdBy == "sam"
        }
        assertEquals(
            403,
            api.send(ApiRequest("POST", "/clubs/book-club/proposals/${third.id}/cancel", headers("maya"))).status,
        )
        val cancel = api.send(ApiRequest("POST", "/clubs/book-club/proposals/${third.id}/cancel", headers("sam")))
        assertEquals(200, cancel.status)
        val cancelled = decodeProposals(cancel).proposals.first { it.id == third.id }
        assertEquals("REJECTED", cancelled.outcome)
        assertEquals("sam", cancelled.decidedBy)
    }

    @Test
    fun `pending approval revalidates stale targets after owner transfer and direct delete`() {
        val kickResponse = api.send(
            createProposalRequest("sam", """{"kind":"KICK_MEMBER","targetId":"maya"}"""),
        )
        assertEquals(201, kickResponse.status)
        val kick = decodeProposals(kickResponse).proposals.single()
        assertEquals(
            200,
            api.send(
                ApiRequest("PUT", "/clubs/book-club/owner", headers("alex"), """{"ownerId":"maya"}"""),
            ).status,
        )
        val ownerApproval = api.send(
            ApiRequest("POST", "/clubs/book-club/proposals/${kick.id}/approve", headers("maya")),
        )
        assertEquals(409, ownerApproval.status)
        val records = store.loadClub("book-club")!!
        assertEquals("maya", records.club.ownerId)
        assertEquals("ACTIVE", records.members.first { it.id == "maya" }.membership.status.name)
        assertEquals(
            200,
            api.send(
                ApiRequest("POST", "/clubs/book-club/proposals/${kick.id}/reject", headers("maya")),
            ).status,
        )

        val itemResponse = api.send(
            createProposalRequest("sam", """{"kind":"DELETE_ITEM","bookId":"book-1"}"""),
        )
        assertEquals(201, itemResponse.status)
        val pendingItem = decodeProposals(itemResponse).proposals.first {
            it.kind == "DELETE_ITEM" && it.outcome == "PENDING"
        }
        assertEquals(201, createProposal("maya", "book-1").status)
        assertEquals(
            409,
            api.send(
                ApiRequest(
                    "POST",
                    "/clubs/book-club/proposals/${pendingItem.id}/approve",
                    headers("maya"),
                ),
            ).status,
        )
    }

    @Test
    fun `permissions control non-owner propose, direct, off and link creation`() {
        assertEquals(403, api.send(ApiRequest("PUT", "/clubs/book-club/permissions", headers("sam"), permissionsBody())).status)
        assertEquals(
            400,
            api.send(
                ApiRequest("PUT", "/clubs/book-club/permissions", headers("alex"), """{"deleteItem":"BAD"}"""),
            ).status,
        )
        assertEquals(
            400,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/permissions",
                    headers("alex"),
                    """{"deleteItem":"PROPOSE","deleteQuestion":"PROPOSE","kickMember":"PROPOSE",""" +
                        """"revokeMemberData":"PROPOSE","deleteClub":"PROPOSE","linkPermission":"REQUEST"}""",
                ),
            ).status,
        )

        val updated = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/permissions",
                headers("alex"),
                permissionsBody(
                    deleteItem = "DIRECT",
                    deleteQuestion = "OFF",
                    deleteSeries = "DIRECT",
                    kickMember = "PROPOSE",
                    linkPermission = "INVITE",
                ),
            ),
        )
        assertEquals(200, updated.status)
        val club = json.decodeFromString(ClubDto.serializer(), updated.body)
        assertEquals("DIRECT", club.permissions.deleteItem)
        assertEquals("OFF", club.permissions.deleteQuestion)
        assertEquals("DIRECT", club.permissions.deleteSeries)
        assertEquals("INVITE", club.permissions.linkPermission)
        assertEquals(clock.now, store.loadClub("book-club")!!.members.first { it.id == "alex" }.membership.lastWriteAt)

        // DIRECT applies immediately and records the non-owner decider.
        val direct = api.send(createProposalRequest("sam", """{"kind":"DELETE_ITEM","bookId":"book-3"}"""))
        assertEquals(201, direct.status)
        val directProposal = decodeProposals(direct).proposals.single()
        assertEquals("APPROVED", directProposal.outcome)
        assertEquals("sam", directProposal.decidedBy)
        assertFalse(decodeLibrary(api.send(ApiRequest("GET", "/clubs/book-club/library", headers("alex")))).books.any { it.id == "book-3" })

        // OFF rejects proposals and direct actions.
        assertEquals(403, api.send(createProposalRequest("sam", """{"kind":"DELETE_QUESTION","questionId":"question-1"}""")).status)

        // Non-owners may create both link kinds under INVITE link permission.
        val requestLink = api.send(
            ApiRequest("POST", "/clubs/book-club/invites", headers("sam"), """{"kind":"REQUEST"}"""),
        )
        assertEquals(201, requestLink.status)
        val inviteLink = api.send(
            ApiRequest("POST", "/clubs/book-club/invites", headers("sam"), """{"kind":"INVITE"}"""),
        )
        assertEquals(201, inviteLink.status)
    }

    @Test
    fun `invite links expire in 72 hours and respect link permissions`() {
        val created = api.send(
            ApiRequest("POST", "/clubs/book-club/invites", headers("sam"), """{}"""),
        )
        assertEquals(201, created.status)
        val invite = json.decodeFromString(InviteResponse.serializer(), created.body)
        assertEquals("REQUEST", invite.kind)
        assertEquals(clock.now.plus(Duration.ofHours(72)).toString(), invite.expiresAt)

        assertEquals(
            400,
            api.send(ApiRequest("POST", "/clubs/book-club/invites", headers("sam"), """{"kind":"BAD"}""")).status,
        )

        api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/permissions",
                headers("alex"),
                permissionsBody(linkPermission = "NONE"),
            ),
        )
        assertEquals(
            403,
            api.send(ApiRequest("POST", "/clubs/book-club/invites", headers("sam"), """{"kind":"REQUEST"}""")).status,
        )
        // Owners may still create either link kind.
        assertEquals(
            201,
            api.send(ApiRequest("POST", "/clubs/book-club/invites", headers("alex"), """{"kind":"INVITE"}""")).status,
        )

        api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/permissions",
                headers("alex"),
                permissionsBody(linkPermission = "REQUEST"),
            ),
        )
        assertEquals(
            403,
            api.send(ApiRequest("POST", "/clubs/book-club/invites", headers("sam"), """{"kind":"INVITE"}""")).status,
        )
        assertEquals(
            201,
            api.send(ApiRequest("POST", "/clubs/book-club/invites", headers("sam"), """{"kind":"REQUEST"}""")).status,
        )

        api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/permissions",
                headers("alex"),
                permissionsBody(linkPermission = "INVITE"),
            ),
        )
        assertEquals(
            201,
            api.send(ApiRequest("POST", "/clubs/book-club/invites", headers("sam"), """{"kind":"REQUEST"}""")).status,
        )
        assertEquals(
            201,
            api.send(ApiRequest("POST", "/clubs/book-club/invites", headers("sam"), """{"kind":"INVITE"}""")).status,
        )
    }

    @Test
    fun `request links create one join request, notify owner, and owner approves or rejects`() {
        val inviteResponse = api.send(
            ApiRequest("POST", "/clubs/book-club/invites", headers("alex"), """{"kind":"REQUEST"}"""),
        )
        val invite = json.decodeFromString(InviteResponse.serializer(), inviteResponse.body)

        val joinResponse = api.send(
            ApiRequest(
                "POST",
                "/clubs/join",
                headers("zoe"),
                """{"code":"${invite.code}","memberName":"Zoe"}""",
            ),
        )
        assertEquals(201, joinResponse.status)
        val joined = json.decodeFromString(JoinClubResponse.serializer(), joinResponse.body)
        assertEquals("REQUESTED", joined.status)
        assertNull(joined.club)
        assertTrue(store.listActiveClubs("zoe").isEmpty())

        // Duplicate request is idempotent.
        val pendingResponse = api.send(
            ApiRequest(
                "POST",
                "/clubs/join",
                headers("zoe"),
                """{"code":"${invite.code}","memberName":"Zoe"}""",
            ),
        )
        assertEquals(200, pendingResponse.status)
        assertEquals(
            "PENDING",
            json.decodeFromString(JoinClubResponse.serializer(), pendingResponse.body).status,
        )
        assertEquals(1, store.loadClub("book-club")!!.joinRequests.size)

        // Owner got a JOIN_REQUESTED notification resolving the non-member name.
        val ownerNotifications = decodeNotifications(api.send(ApiRequest("GET", "/notifications", headers("alex"))))
        val requested = ownerNotifications.notifications.single { it.kind == "JOIN_REQUESTED" }
        assertEquals("zoe", requested.actorId)
        assertEquals("Zoe", requested.actorName)

        // Only owner can list/approve/reject join requests.
        assertEquals(
            403,
            api.send(ApiRequest("GET", "/clubs/book-club/join-requests", headers("sam"))).status,
        )
        val list = api.send(ApiRequest("GET", "/clubs/book-club/join-requests", headers("alex")))
        assertEquals(200, list.status)
        val requests = json.decodeFromString(JoinRequestsResponse.serializer(), list.body).requests
        assertEquals(listOf("zoe"), requests.map { it.userId })
        assertEquals("Zoe", requests.single().name)
        assertEquals(
            403,
            api.send(ApiRequest("POST", "/clubs/book-club/join-requests/zoe/approve", headers("sam"))).status,
        )

        val approve = api.send(
            // URL-encoded path segments resolve to the stored user id.
            ApiRequest("POST", "/clubs/book-club/join-requests/%7Aoe/approve", headers("alex")),
        )
        assertEquals(200, approve.status)
        assertTrue(json.decodeFromString(JoinRequestsResponse.serializer(), approve.body).requests.isEmpty())
        assertEquals(listOf("book-club"), store.listActiveClubs("zoe").map { it.id })
        val zoeNotifications = decodeNotifications(api.send(ApiRequest("GET", "/notifications", headers("zoe"))))
        assertTrue(zoeNotifications.notifications.any { it.kind == "JOIN_REQUEST_APPROVED" })
        assertEquals(
            409,
            api.send(ApiRequest("POST", "/clubs/book-club/join-requests/zoe/approve", headers("alex"))).status,
        )

        // A second requester is rejected; notifications and 7-day retry cooldown apply.
        val otherInvite = json.decodeFromString(
            InviteResponse.serializer(),
            api.send(
                ApiRequest("POST", "/clubs/book-club/invites", headers("alex"), """{"kind":"REQUEST"}"""),
            ).body,
        )
        val secondJoin = api.send(
            ApiRequest(
                "POST",
                "/clubs/join",
                headers("raj"),
                """{"code":"${otherInvite.code}","memberName":"Raj"}""",
            ),
        )
        assertEquals(201, secondJoin.status)
        val reject = api.send(
            ApiRequest("POST", "/clubs/book-club/join-requests/raj/reject", headers("alex")),
        )
        assertEquals(200, reject.status)
        val rajNotifications = decodeNotifications(api.send(ApiRequest("GET", "/notifications", headers("raj"))))
        assertTrue(rajNotifications.notifications.any { it.kind == "JOIN_REQUEST_REJECTED" })

        val blocked = api.send(
            ApiRequest(
                "POST",
                "/clubs/join",
                headers("raj"),
                """{"code":"${otherInvite.code}","memberName":"Raj"}""",
            ),
        )
        assertEquals(409, blocked.status)
        clock.now = start.plus(Duration.ofDays(7))
        val freshInvite = json.decodeFromString(
            InviteResponse.serializer(),
            api.send(
                ApiRequest("POST", "/clubs/book-club/invites", headers("alex"), """{"kind":"REQUEST"}"""),
            ).body,
        )
        val retry = api.send(
            ApiRequest(
                "POST",
                "/clubs/join",
                headers("raj"),
                """{"code":"${freshInvite.code}","memberName":"Raj"}""",
            ),
        )
        assertEquals(201, retry.status)
        assertEquals(
            "REQUESTED",
            json.decodeFromString(JoinClubResponse.serializer(), retry.body).status,
        )
    }

    @Test
    fun `auto-join invite links join immediately and notify members`() {
        store.saveNotificationPreferences(
            "alex",
            com.flo.mediaclub.domain.NotificationPreferences(
                com.flo.mediaclub.domain.NotificationKind.entries.toSet(),
            ),
        )
        val invite = json.decodeFromString(
            InviteResponse.serializer(),
            api.send(
                ApiRequest("POST", "/clubs/book-club/invites", headers("alex"), """{"kind":"INVITE"}"""),
            ).body,
        )
        val joinedResponse = api.send(
            ApiRequest(
                "POST",
                "/clubs/join",
                headers("zoe"),
                """{"code":"${invite.code}","memberName":"Zoe"}""",
            ),
        )
        assertEquals(201, joinedResponse.status)
        val joined = json.decodeFromString(JoinClubResponse.serializer(), joinedResponse.body)
        assertEquals("JOINED", joined.status)
        assertEquals("book-club", joined.club?.id)
        assertEquals(listOf("book-club"), store.listActiveClubs("zoe").map { it.id })
        val alexNotifications = decodeNotifications(api.send(ApiRequest("GET", "/notifications", headers("alex"))))
        assertTrue(alexNotifications.notifications.any { it.kind == "MEMBER_JOINED" && it.actorName == "Zoe" })

        // Owner join link is expired after 72 hours.
        clock.now = start.plus(Duration.ofHours(72))
        val expired = api.send(
            ApiRequest(
                "POST",
                "/clubs/join",
                headers("new-user"),
                """{"code":"${invite.code}","memberName":"New"}""",
            ),
        )
        assertEquals(410, expired.status)
    }

    @Test
    fun `auto-join invite clears an existing pending join request`() {
        val requestLink = json.decodeFromString(
            InviteResponse.serializer(),
            api.send(
                ApiRequest(
                    "POST",
                    "/clubs/book-club/invites",
                    headers("alex"),
                    """{"kind":"REQUEST"}""",
                ),
            ).body,
        )
        assertEquals(
            201,
            api.send(
                ApiRequest(
                    "POST",
                    "/clubs/join",
                    headers("zoe"),
                    """{"code":"${requestLink.code}","memberName":"Zoe"}""",
                ),
            ).status,
        )
        assertEquals(
            listOf("zoe"),
            store.loadClub("book-club")!!.joinRequests
                .filter { it.request.status == JoinRequestStatus.PENDING }
                .map { it.request.userId },
        )

        val invite = json.decodeFromString(
            InviteResponse.serializer(),
            api.send(
                ApiRequest(
                    "POST",
                    "/clubs/book-club/invites",
                    headers("alex"),
                    """{"kind":"INVITE"}""",
                ),
            ).body,
        )
        val joined = api.send(
            ApiRequest(
                "POST",
                "/clubs/join",
                headers("zoe"),
                """{"code":"${invite.code}","memberName":"Zoe"}""",
            ),
        )
        assertEquals(201, joined.status)
        assertEquals("JOINED", json.decodeFromString(JoinClubResponse.serializer(), joined.body).status)
        val records = store.loadClub("book-club")!!
        assertTrue(records.members.any { it.id == "zoe" && it.membership.status.name == "ACTIVE" })
        assertTrue(records.joinRequests.none { it.request.userId == "zoe" })
        val pending = api.send(
            ApiRequest("GET", "/clubs/book-club/join-requests", headers("alex")),
        )
        assertEquals(200, pending.status)
        assertTrue(json.decodeFromString(JoinRequestsResponse.serializer(), pending.body).requests.isEmpty())
    }

    @Test
    fun `owner transfer and leave with replacement owner`() {
        assertEquals(
            403,
            api.send(ApiRequest("PUT", "/clubs/book-club/owner", headers("sam"), """{"ownerId":"maya"}""")).status,
        )
        assertEquals(
            400,
            api.send(ApiRequest("PUT", "/clubs/book-club/owner", headers("alex"), """{"ownerId":"alex"}""")).status,
        )
        assertEquals(
            404,
            api.send(ApiRequest("PUT", "/clubs/book-club/owner", headers("alex"), """{"ownerId":"zoe"}""")).status,
        )

        val transferred = api.send(
            ApiRequest("PUT", "/clubs/book-club/owner", headers("alex"), """{"ownerId":"maya"}"""),
        )
        assertEquals(200, transferred.status)
        assertEquals("maya", store.loadClub("book-club")!!.club.ownerId)
        assertEquals(clock.now, store.loadClub("book-club")!!.members.first { it.id == "alex" }.membership.lastWriteAt)

        // Old owner is no longer owner; new owner can change permissions.
        assertEquals(
            403,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/permissions",
                    headers("alex"),
                    permissionsBody(deleteItem = "OFF"),
                ),
            ).status,
        )
        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/permissions",
                    headers("maya"),
                    permissionsBody(deleteItem = "OFF"),
                ),
            ).status,
        )

        // Owner leaving must name an active replacement; non-owner cannot transfer.
        assertEquals(400, api.send(ApiRequest("POST", "/clubs/book-club/leave", headers("maya"))).status)
        assertEquals(
            400,
            api.send(ApiRequest("POST", "/clubs/book-club/leave", headers("maya"), """{"newOwnerId":"maya"}""")).status,
        )
        assertEquals(
            404,
            api.send(ApiRequest("POST", "/clubs/book-club/leave", headers("maya"), """{"newOwnerId":"zoe"}""")).status,
        )
        assertEquals(
            400,
            api.send(ApiRequest("POST", "/clubs/book-club/leave", headers("sam"), """{"newOwnerId":"alex"}""")).status,
        )
        val leftOwner = api.send(
            ApiRequest("POST", "/clubs/book-club/leave", headers("maya"), """{"newOwnerId":"sam"}"""),
        )
        assertEquals(200, leftOwner.status)
        val records = store.loadClub("book-club")!!
        assertEquals("sam", records.club.ownerId)
        assertEquals("LEFT", records.members.first { it.id == "maya" }.membership.status.name)
        assertEquals("ACTIVE", records.members.first { it.id == "sam" }.membership.status.name)
    }

    private fun permissionsBody(
        deleteItem: String = "PROPOSE",
        deleteQuestion: String = "PROPOSE",
        deleteSeries: String = "PROPOSE",
        kickMember: String = "PROPOSE",
        revokeMemberData: String = "PROPOSE",
        deleteClub: String = "PROPOSE",
        linkPermission: String = "REQUEST",
    ): String =
        """{"deleteItem":"$deleteItem","deleteQuestion":"$deleteQuestion",""" +
            """"deleteSeries":"$deleteSeries","kickMember":"$kickMember",""" +
            """"revokeMemberData":"$revokeMemberData","deleteClub":"$deleteClub",""" +
            """"linkPermission":"$linkPermission"}"""

    private fun createProposal(userId: String, bookId: String): ApiResponse =
        api.send(createProposalRequest(userId, """{"kind":"DELETE_ITEM","bookId":"$bookId"}"""))

    private fun createProposalRequest(userId: String, body: String): ApiRequest =
        ApiRequest("POST", "/clubs/book-club/proposals", headers(userId), body)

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

    private fun decodeNotifications(response: ApiResponse): NotificationsResponse =
        json.decodeFromString(NotificationsResponse.serializer(), response.body)
}
