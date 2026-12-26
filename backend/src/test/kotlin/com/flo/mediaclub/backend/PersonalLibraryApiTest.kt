package com.flo.mediaclub.backend

import com.flo.mediaclub.domain.ItemShare
import com.flo.mediaclub.domain.Membership
import com.flo.mediaclub.domain.MembershipStatus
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

class PersonalLibraryApiTest {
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
    fun `personal library lists own items across clubs with completion date`() {
        val alex = decodePersonalLibrary(api.send(ApiRequest("GET", "/me/library", headers("alex"))))
        assertEquals("alex", alex.currentMemberId)
        assertEquals(listOf("hardcover:seed-2", "hardcover:seed-1"), alex.items.map { it.mediaId })
        val piranesi = alex.items[0]
        assertEquals("Piranesi", piranesi.title)
        assertTrue(piranesi.participation.completed)
        assertEquals(
            start.minus(Duration.ofDays(12)).toString(),
            piranesi.participation.completedAt,
        )
        assertNull(piranesi.clubRevokedAt)
        val leftHand = alex.items[1]
        assertEquals(ProgressDto("PAGES", 152, 304), leftHand.participation.progress)

        val maya = decodePersonalLibrary(api.send(ApiRequest("GET", "/me/library", headers("maya"))))
        assertEquals(listOf("hardcover:seed-2", "hardcover:seed-1"), maya.items.map { it.mediaId })
        assertEquals(ProgressDto("PAGES", 204, 272), maya.items[0].participation.progress)

        val sam = decodePersonalLibrary(api.send(ApiRequest("GET", "/me/library", headers("sam"))))
        assertEquals(
            listOf("hardcover:seed-2", "hardcover:seed-3"),
            sam.items.map { it.mediaId },
        )
        val nobody = decodePersonalLibrary(api.send(ApiRequest("GET", "/me/library", headers("zoe"))))
        assertTrue(nobody.items.isEmpty())

        assertEquals(401, api.send(ApiRequest("GET", "/me/library")).status)

        val library = decodeLibrary(api.send(ApiRequest("GET", "/clubs/book-club/library", headers("alex"))))
        assertEquals("hardcover:seed-1", library.books.first().mediaId)
    }

    @Test
    fun `same canonical item in two clubs shares one row and one club write does not refresh the other club activity`() {
        seedOtherClub(
            books = listOf(
                seedBook("other-1", "hardcover:seed-1", "The Left Hand of Darkness", start.minus(Duration.ofDays(5))),
                seedBook("other-2", "hardcover:seed-2", "Piranesi", start.minus(Duration.ofDays(5))),
            ),
            members = listOf("alex", "maya"),
            participations = emptyList(),
        )

        val otherBefore = decodeLibrary(
            api.send(ApiRequest("GET", "/clubs/other-club/library", headers("alex"))),
        )
        assertEquals(
            ProgressDto("PAGES", 152, 304),
            otherBefore.books.first { it.id == "other-1" }.participation.getValue("alex").progress,
        )

        val now = start.plusSeconds(3600)
        clock.now = now
        val updated = api.send(
            ApiRequest(
                "PUT",
                "/clubs/other-club/books/other-1/progress",
                headers("alex"),
                """{"method":"PAGES","current":200,"total":304}""",
            ),
        )
        assertEquals(200, updated.status)

        // One member-owned row per user + canonical media id.
        assertEquals(
            1,
            store.loadMemberItems("alex").count { it.media.mediaId == "hardcover:seed-1" },
        )

        // The other club sees the new progress, but its own item activity window is untouched.
        val bookClub = decodeLibrary(
            api.send(ApiRequest("GET", "/clubs/book-club/library", headers("alex"))),
        )
        val book1 = bookClub.books.first { it.id == "book-1" }
        assertEquals(
            ProgressDto("PAGES", 200, 304),
            book1.participation.getValue("alex").progress,
        )

        val otherAfter = decodeLibrary(
            api.send(ApiRequest("GET", "/clubs/other-club/library", headers("alex"))),
        )
        val other1 = otherAfter.books.first { it.id == "other-1" }

        // Ratings and default answers are shared across clubs; another club's custom question answers are not.
        val question = decodeLibrary(
            api.send(
                ApiRequest(
                    "POST",
                    "/clubs/book-club/questions",
                    headers("alex"),
                    """{"prompt":"What did you think?","scope":"CLUB"}""",
                ),
            ),
        ).questions.last()
        val rating = api.send(
            ApiRequest(
                "PUT",
                "/clubs/other-club/books/other-2/rating",
                headers("alex"),
                """{"rating":8.5}""",
            ),
        )
        assertEquals(200, rating.status)
        val answer = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/book-2/answers/${question.id}",
                headers("alex"),
                """{"answer":"Loved it"}""",
            ),
        )
        assertEquals(200, answer.status)
        val defaultAnswer = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/book-2/answers/default-one-word-review",
                headers("alex"),
                """{"answer":"Great"}""",
            ),
        )
        assertEquals(200, defaultAnswer.status)

        val bookClubAfter = decodeLibrary(
            api.send(ApiRequest("GET", "/clubs/book-club/library", headers("alex"))),
        )
        val book2 = bookClubAfter.books.first { it.id == "book-2" }
        val alexBook2 = book2.participation.getValue("alex")
        assertEquals(8.5, alexBook2.rating!!, 0.0001)
        assertEquals(
            mapOf("default-one-word-review" to "Great", question.id to "Loved it"),
            alexBook2.answers,
        )

        val otherFinal = decodeLibrary(
            api.send(ApiRequest("GET", "/clubs/other-club/library", headers("alex"))),
        )
        val alexOther2 = otherFinal.books.first { it.id == "other-2" }.participation.getValue("alex")
        assertEquals(8.5, alexOther2.rating!!, 0.0001)
        assertEquals(mapOf("default-one-word-review" to "Great"), alexOther2.answers)
    }

    @Test
    fun `self revoking an item from the club view keeps personal data hides it from all clubs and respects rejoin and re-share`() {
        seedOtherClub(
            books = listOf(
                seedBook("other-1", "hardcover:seed-1", "The Left Hand of Darkness", start.minus(Duration.ofDays(5))),
            ),
            members = listOf("alex", "maya"),
            participations = emptyList(),
        )
        val now = start.plusSeconds(3600)
        clock.now = now

        val revoked = api.send(
            ApiRequest(
                "POST",
                "/me/items/hardcover:seed-1/revoke",
                headers("alex"),
                """{"scope":"CLUB"}""",
            ),
        )
        assertEquals(200, revoked.status)
        val personal = decodePersonalLibrary(revoked)
        assertEquals(
            listOf("hardcover:seed-2", "hardcover:seed-1"),
            personal.items.map { it.mediaId },
        )
        assertEquals(
            now.toString(),
            personal.items.first { it.mediaId == "hardcover:seed-1" }.clubRevokedAt,
        )
        assertNull(personal.items.first { it.mediaId == "hardcover:seed-2" }.clubRevokedAt)

        // Other members no longer see Alex's row in any club.
        val bookClubMaya = decodeLibrary(
            api.send(ApiRequest("GET", "/clubs/book-club/library", headers("maya"))),
        )
        val book1Maya = bookClubMaya.books.first { it.id == "book-1" }
        assertEquals(setOf("maya"), book1Maya.participation.keys)
        assertEquals(
            setOf("alex", "maya", "sam"),
            bookClubMaya.books.first { it.id == "book-2" }.participation.keys,
        )
        val otherMaya = decodeLibrary(
            api.send(ApiRequest("GET", "/clubs/other-club/library", headers("maya"))),
        )
        assertFalse(otherMaya.books.first().participation.containsKey("alex"))

        // Alex still sees their own data in the club view and the personal library.
        val bookClubAlex = decodeLibrary(
            api.send(ApiRequest("GET", "/clubs/book-club/library", headers("alex"))),
        )
        assertEquals(
            ProgressDto("PAGES", 152, 304),
            bookClubAlex.books.first { it.id == "book-1" }.participation.getValue("alex").progress,
        )

        // Leaving and rejoining never restores revoked access.
        assertEquals(
            200,
            api.send(
                ApiRequest("PUT", "/clubs/book-club/owner", headers("alex"), """{"ownerId":"maya"}"""),
            ).status,
        )
        assertEquals(200, api.send(ApiRequest("POST", "/clubs/book-club/leave", headers("alex"))).status)
        val inviteResponse = api.send(ApiRequest("POST", "/clubs/book-club/invites", headers("maya"), """{"kind":"INVITE"}"""))
        assertEquals(201, inviteResponse.status)
        val invite = json.decodeFromString(InviteResponse.serializer(), inviteResponse.body)
        val joined = api.send(
            ApiRequest("POST", "/clubs/join", headers("alex"), """{"code":"${invite.code}"}"""),
        )
        assertEquals(200, joined.status)
        val afterRejoinMaya = decodeLibrary(
            api.send(ApiRequest("GET", "/clubs/book-club/library", headers("maya"))),
        )
        assertFalse(afterRejoinMaya.books.first { it.id == "book-1" }.participation.containsKey("alex"))

        // Deliberate re-share clears the item flag.
        val shared = api.send(
            ApiRequest("POST", "/me/items/hardcover:seed-1/share", headers("alex")),
        )
        assertEquals(200, shared.status)
        val sharedLibrary = decodePersonalLibrary(shared)
        assertNull(sharedLibrary.items.first { it.mediaId == "hardcover:seed-1" }.clubRevokedAt)
        val afterShareMaya = decodeLibrary(
            api.send(ApiRequest("GET", "/clubs/book-club/library", headers("maya"))),
        )
        assertEquals(
            setOf("alex", "maya"),
            afterShareMaya.books.first { it.id == "book-1" }.participation.keys,
        )
        val afterShareOtherMaya = decodeLibrary(
            api.send(ApiRequest("GET", "/clubs/other-club/library", headers("maya"))),
        )
        assertTrue(afterShareOtherMaya.books.first().participation.containsKey("alex"))
    }

    @Test
    fun `self revoke validates payload and unknown items`() {
        assertEquals(
            401,
            api.send(ApiRequest("POST", "/me/items/hardcover:seed-1/revoke", body = """{"scope":"CLUB"}""")).status,
        )
        assertEquals(
            400,
            api.send(
                ApiRequest("POST", "/me/items/hardcover:seed-1/revoke", headers("alex"), """{"scope":"ALL"}"""),
            ).status,
        )
        assertEquals(
            400,
            api.send(ApiRequest("POST", "/me/items/hardcover:seed-1/revoke", headers("alex"))).status,
        )
        assertEquals(
            400,
            api.send(
                ApiRequest("POST", "/me/items/hardcover:seed-1/revoke", headers("alex"), """{"scope":"CLUB","x":1}"""),
            ).status,
        )
        assertEquals(
            404,
            api.send(
                ApiRequest("POST", "/me/items/hardcover:missing/revoke", headers("alex"), """{"scope":"CLUB"}"""),
            ).status,
        )
        assertEquals(
            404,
            api.send(ApiRequest("POST", "/me/items/hardcover:missing/share", headers("alex"))).status,
        )
    }

    @Test
    fun `revoking an item from the club archives the club item only when no other member shares data`() {
        val now = start.plusSeconds(3600)
        clock.now = now
        val meeting = api.send(
            ApiRequest(
                "POST",
                "/clubs/book-club/meetings",
                headers("sam"),
                """{"startsAt":"2026-04-01T18:00:00Z","bookId":"book-3"}""",
            ),
        )
        assertEquals(201, meeting.status)

        val revoked = api.send(
            ApiRequest(
                "POST",
                "/me/items/hardcover:seed-3/revoke",
                headers("sam"),
                """{"scope":"CLUB"}""",
            ),
        )
        assertEquals(200, revoked.status)
        val samItems = decodePersonalLibrary(revoked).items
        assertTrue(samItems.any { it.mediaId == "hardcover:seed-3" && it.clubRevokedAt == now.toString() })

        // Sam was the only sharer of book-3, so it is archived along with its linked meeting.
        val library = decodeLibrary(api.send(ApiRequest("GET", "/clubs/book-club/library", headers("alex"))))
        assertEquals(listOf("book-1", "book-2"), library.books.map { it.id })
        assertTrue(store.loadClub("book-club")!!.meetings.none { it.meeting.bookId == "book-3" })

        // Book-1 still has another sharer (Maya), so revoking it keeps the item.
        val alexRevoked = api.send(
            ApiRequest(
                "POST",
                "/me/items/hardcover:seed-1/revoke",
                headers("alex"),
                """{"scope":"CLUB"}""",
            ),
        )
        assertEquals(200, alexRevoked.status)
        val afterAlex = decodeLibrary(api.send(ApiRequest("GET", "/clubs/book-club/library", headers("maya"))))
        assertEquals(listOf("book-1", "book-2"), afterAlex.books.map { it.id })
        assertEquals(setOf("maya"), afterAlex.books.first { it.id == "book-1" }.participation.keys)
    }

    @Test
    fun `hide-only rows do not count as sharing when deciding archive`() {
        seedOtherClub(
            books = listOf(
                seedBook("other-9", "hardcover:seed-9", "Shared Or Not", start.minus(Duration.ofDays(5))),
            ),
            members = listOf("alex", "maya"),
            participations = listOf(
                ParticipationRecord(
                    bookId = "other-9",
                    memberId = "maya",
                    participation = Participation(
                        progress = Progress.Tracked(ProgressMethod.PAGES, 10, 100),
                    ),
                    version = 1,
                ),
                ParticipationRecord(
                    bookId = "other-9",
                    memberId = "alex",
                    participation = Participation(hidden = true),
                    version = 1,
                ),
            ),
        )
        val revoked = api.send(
            ApiRequest(
                "POST",
                "/me/items/hardcover:seed-9/revoke",
                headers("maya"),
                """{"scope":"CLUB"}""",
            ),
        )
        assertEquals(200, revoked.status)
        val other = decodeLibrary(api.send(ApiRequest("GET", "/clubs/other-club/library", headers("alex"))))
        assertTrue(other.books.isEmpty())

        val alexPersonal = decodePersonalLibrary(api.send(ApiRequest("GET", "/me/library", headers("alex"))))
        assertTrue(alexPersonal.items.any { it.mediaId == "hardcover:seed-9" })
        val mayaPersonal = decodePersonalLibrary(revoked)
        assertEquals(
            "The Left Hand of Darkness",
            mayaPersonal.items.first { it.mediaId == "hardcover:seed-1" }.title,
        )
        assertTrue(mayaPersonal.items.any { it.mediaId == "hardcover:seed-9" })
    }

    @Test
    fun `revoking an item personally deletes its row everywhere and archives sole-shared club items`() {
        val now = start.plusSeconds(3600)
        clock.now = now
        val revoked = api.send(
            ApiRequest(
                "POST",
                "/me/items/hardcover:seed-2/revoke",
                headers("alex"),
                """{"scope":"PERSONAL"}""",
            ),
        )
        assertEquals(200, revoked.status)
        assertEquals(listOf("hardcover:seed-1"), decodePersonalLibrary(revoked).items.map { it.mediaId })
        assertTrue(store.loadMemberItems("alex").none { it.media.mediaId == "hardcover:seed-2" })

        val bookClub = decodeLibrary(api.send(ApiRequest("GET", "/clubs/book-club/library", headers("maya"))))
        val book2 = bookClub.books.first { it.id == "book-2" }
        assertEquals(setOf("maya", "sam"), book2.participation.keys)

        // Sam's book-3 has no other sharer, so deleting it personally archives the club item.
        val samDeleted = api.send(
            ApiRequest(
                "POST",
                "/me/items/hardcover:seed-3/revoke",
                headers("sam"),
                """{"scope":"PERSONAL"}""",
            ),
        )
        assertEquals(200, samDeleted.status)
        assertEquals(
            listOf("hardcover:seed-2"),
            decodePersonalLibrary(samDeleted).items.map { it.mediaId },
        )
        val after = decodeLibrary(api.send(ApiRequest("GET", "/clubs/book-club/library", headers("alex"))))
        assertEquals(listOf("book-1", "book-2"), after.books.map { it.id })
        assertTrue(store.loadMemberItems("sam").none { it.media.mediaId == "hardcover:seed-3" })
    }

    @Test
    fun `clear all from the club view keeps personal data and revokes every club`() {
        seedOtherClub(
            books = listOf(
                seedBook("other-1", "hardcover:seed-1", "The Left Hand of Darkness", start.minus(Duration.ofDays(5))),
            ),
            members = listOf("alex"),
            participations = emptyList(),
        )
        val now = start.plusSeconds(3600)
        clock.now = now

        val cleared = api.send(
            ApiRequest("POST", "/me/clear", headers("alex"), """{"scope":"CLUB"}"""),
        )
        assertEquals(200, cleared.status)
        val personal = decodePersonalLibrary(cleared)
        assertEquals(listOf("hardcover:seed-2", "hardcover:seed-1"), personal.items.map { it.mediaId })
        assertTrue(personal.items.all { it.clubRevokedAt == now.toString() })

        val bookClub = decodeLibrary(api.send(ApiRequest("GET", "/clubs/book-club/library", headers("maya"))))
        assertEquals(setOf("maya"), bookClub.books.first { it.id == "book-1" }.participation.keys)
        assertEquals(
            setOf("maya", "sam"),
            bookClub.books.first { it.id == "book-2" }.participation.keys,
        )

        // In the other club Alex was the only sharer, so the item was archived.
        val other = decodeLibrary(api.send(ApiRequest("GET", "/clubs/other-club/library", headers("alex"))))
        assertTrue(other.books.isEmpty())
        assertTrue(store.loadMemberItems("alex").isNotEmpty())

        // Re-sharing one item restores it in clubs that still have the item.
        val shared = api.send(ApiRequest("POST", "/me/items/hardcover:seed-1/share", headers("alex")))
        assertEquals(200, shared.status)
        val sharedPersonal = decodePersonalLibrary(shared)
        assertNull(sharedPersonal.items.first { it.mediaId == "hardcover:seed-1" }.clubRevokedAt)
        assertEquals(
            now.toString(),
            sharedPersonal.items.first { it.mediaId == "hardcover:seed-2" }.clubRevokedAt,
        )
        val mayaAgain = decodeLibrary(api.send(ApiRequest("GET", "/clubs/book-club/library", headers("maya"))))
        assertEquals(
            setOf("alex", "maya"),
            mayaAgain.books.first { it.id == "book-1" }.participation.keys,
        )
        assertEquals(
            setOf("maya", "sam"),
            mayaAgain.books.first { it.id == "book-2" }.participation.keys,
        )
        // Archived club items are not unarchived by re-sharing.
        val otherAgain = decodeLibrary(api.send(ApiRequest("GET", "/clubs/other-club/library", headers("alex"))))
        assertTrue(otherAgain.books.isEmpty())
    }

    @Test
    fun `clear all personally removes rows and marks memberships deleted permanently`() {
        val now = start.plusSeconds(3600)
        clock.now = now
        val cleared = api.send(
            ApiRequest("POST", "/me/clear", headers("alex"), """{"scope":"PERSONAL"}"""),
        )
        assertEquals(200, cleared.status)
        assertTrue(decodePersonalLibrary(cleared).items.isEmpty())
        assertTrue(store.loadMemberItems("alex").isEmpty())
        assertEquals(
            now,
            store.loadClub("book-club")!!.members.first { it.id == "alex" }.membership.memberDeletedAt,
        )

        val mayaView = decodeLibrary(api.send(ApiRequest("GET", "/clubs/book-club/library", headers("maya"))))
        assertEquals(setOf("maya"), mayaView.books.first { it.id == "book-1" }.participation.keys)
        assertEquals(
            setOf("maya", "sam"),
            mayaView.books.first { it.id == "book-2" }.participation.keys,
        )

        // Rejoining preserves memberDeletedAt and never restores the deleted data.
        val invite = json.decodeFromString(
            InviteResponse.serializer(),
            api.send(ApiRequest("POST", "/clubs/book-club/invites", headers("alex"), """{"kind":"INVITE"}""")).body,
        )
        val joined = api.send(
            ApiRequest("POST", "/clubs/join", headers("alex"), """{"code":"${invite.code}"}"""),
        )
        assertEquals(200, joined.status)
        val rejoinMembership = store.loadClub("book-club")!!
            .members.first { it.id == "alex" }.membership
        assertEquals(MembershipStatus.ACTIVE, rejoinMembership.status)
        assertEquals(now, rejoinMembership.memberDeletedAt)
        assertTrue(
            decodePersonalLibrary(api.send(ApiRequest("GET", "/me/library", headers("alex")))).items.isEmpty(),
        )
        assertEquals(
            404,
            api.send(ApiRequest("POST", "/me/items/hardcover:seed-1/share", headers("alex"))).status,
        )
    }

    @Test
    fun `fresh member data after personal clear-all is readable by clubs again`() {
        val now = start.plusSeconds(3600)
        clock.now = now
        assertEquals(
            200,
            api.send(ApiRequest("POST", "/me/clear", headers("alex"), """{"scope":"PERSONAL"}""")).status,
        )
        assertNotNull(
            store.loadClub("book-club")!!.members.first { it.id == "alex" }.membership.memberDeletedAt,
        )

        val written = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/book-1/progress",
                headers("alex"),
                """{"method":"PAGES","current":10,"total":304}""",
            ),
        )
        assertEquals(200, written.status)
        assertNull(
            store.loadClub("book-club")!!.members.first { it.id == "alex" }.membership.memberDeletedAt,
        )

        val mayaView = decodeLibrary(api.send(ApiRequest("GET", "/clubs/book-club/library", headers("maya"))))
        assertEquals(
            ProgressDto("PAGES", 10, 304),
            mayaView.books.first { it.id == "book-1" }.participation.getValue("alex").progress,
        )
        val alexPersonal = decodePersonalLibrary(api.send(ApiRequest("GET", "/me/library", headers("alex"))))
        assertTrue(alexPersonal.items.any { it.mediaId == "hardcover:seed-1" })
    }

    @Test
    fun `clear validates scope and authentication`() {
        assertEquals(
            401,
            api.send(ApiRequest("POST", "/me/clear", body = """{"scope":"CLUB"}""")).status,
        )
        assertEquals(
            400,
            api.send(ApiRequest("POST", "/me/clear", headers("alex"), """{"scope":"EVERYTHING"}""")).status,
        )
        assertEquals(
            400,
            api.send(ApiRequest("POST", "/me/clear", headers("alex"))).status,
        )
    }

    @Test
    fun `leaving retains member data and former members can view their retained data`() {
        assertEquals(
            200,
            api.send(ApiRequest("POST", "/clubs/book-club/leave", headers("sam"))).status,
        )
        val samView = decodeLibrary(api.send(ApiRequest("GET", "/clubs/book-club/library", headers("sam"))))
        assertEquals(
            ProgressDto("CHAPTERS", 40, 44),
            samView.books.first { it.id == "book-2" }.participation.getValue("sam").progress,
        )
        assertEquals(
            ProgressDto("PAGES", 100, 496),
            samView.books.first { it.id == "book-3" }.participation.getValue("sam").progress,
        )
        assertEquals(
            listOf("hardcover:seed-2", "hardcover:seed-3"),
            decodePersonalLibrary(api.send(ApiRequest("GET", "/me/library", headers("sam"))))
                .items.map { it.mediaId },
        )

        val alexView = decodeLibrary(api.send(ApiRequest("GET", "/clubs/book-club/library", headers("alex"))))
        assertTrue(alexView.books.first { it.id == "book-3" }.participation.containsKey("sam"))

        // A per-item revocation before leaving survives rejoining.
        val now = start.plusSeconds(3600)
        clock.now = now
        assertEquals(
            200,
            api.send(
                ApiRequest("POST", "/me/items/hardcover:seed-2/revoke", headers("sam"), """{"scope":"CLUB"}"""),
            ).status,
        )
        val invite = json.decodeFromString(
            InviteResponse.serializer(),
            api.send(ApiRequest("POST", "/clubs/book-club/invites", headers("alex"), """{"kind":"INVITE"}""")).body,
        )
        assertEquals(
            200,
            api.send(ApiRequest("POST", "/clubs/join", headers("sam"), """{"code":"${invite.code}"}""")).status,
        )
        val afterRejoin = decodeLibrary(api.send(ApiRequest("GET", "/clubs/book-club/library", headers("alex"))))
        assertEquals(
            setOf("alex", "maya"),
            afterRejoin.books.first { it.id == "book-2" }.participation.keys,
        )
        assertTrue(afterRejoin.books.first { it.id == "book-3" }.participation.containsKey("sam"))
        assertEquals(
            2,
            store.loadMemberItems("sam").count { it.media.mediaId in setOf("hardcover:seed-2", "hardcover:seed-3") },
        )
    }

    @Test
    fun `deliberate re-share after a club data revocation clears the whole-member flag`() {
        val revokeResponse = api.send(
            ApiRequest(
                "POST",
                "/clubs/book-club/proposals",
                headers("alex"),
                """{"kind":"REVOKE_MEMBER_DATA","targetId":"maya"}""",
            ),
        )
        assertEquals(201, revokeResponse.status)
        assertEquals("APPROVED", decodeProposals(revokeResponse).proposals.single().outcome)
        val hiddenMembership = store.loadClub("book-club")!!
            .members.first { it.id == "maya" }.membership
        assertNotNull(hiddenMembership.clubDataHiddenAt)
        val before = decodeLibrary(api.send(ApiRequest("GET", "/clubs/book-club/library", headers("alex"))))
        assertEquals(setOf("alex"), before.books.first { it.id == "book-1" }.participation.keys)

        val shared = api.send(
            ApiRequest("POST", "/me/items/hardcover:seed-1/share", headers("maya")),
        )
        assertEquals(200, shared.status)
        assertNull(
            store.loadClub("book-club")!!.members.first { it.id == "maya" }.membership.clubDataHiddenAt,
        )
        val after = decodeLibrary(api.send(ApiRequest("GET", "/clubs/book-club/library", headers("alex"))))
        assertEquals(
            setOf("alex", "maya"),
            after.books.first { it.id == "book-1" }.participation.keys,
        )
    }

    @Test
    fun `personal writes update the shared member row and are visible to clubs`() {
        val now = start.plusSeconds(600)
        clock.now = now
        val response = api.send(
            ApiRequest(
                "PUT",
                "/me/items/hardcover%3Aseed-1/progress",
                headers("alex"),
                """{"method":"PAGES","current":220,"total":304}""",
            ),
        )
        assertEquals(200, response.status)
        val personal = decodePersonalLibrary(response)
        val item = personal.items.first { it.mediaId == "hardcover:seed-1" }
        assertEquals(ProgressDto("PAGES", 220, 304), item.participation.progress)
        assertEquals(now.toString(), item.participation.lastReadingActivityAt)

        val club = decodeLibrary(api.send(ApiRequest("GET", "/clubs/book-club/library", headers("alex"))))
        val alex = club.books.first { it.id == "book-1" }.participation.getValue("alex")
        assertEquals(ProgressDto("PAGES", 220, 304), alex.progress)
        assertEquals(now.toString(), alex.lastReadingActivityAt)

        val completed = api.send(
            ApiRequest("POST", "/me/items/hardcover%3Aseed-1/complete", headers("alex")),
        )
        assertEquals(200, completed.status)
        val rated = api.send(
            ApiRequest(
                "PUT",
                "/me/items/hardcover%3Aseed-1/rating",
                headers("alex"),
                """{"rating":9.0}""",
            ),
        )
        assertEquals(200, rated.status)
        val liked = api.send(
            ApiRequest(
                "PUT",
                "/me/items/hardcover%3Aseed-1/liked",
                headers("alex"),
                """{"liked":true}""",
            ),
        )
        assertEquals(200, liked.status)
        val updated = decodePersonalLibrary(liked).items.first { it.mediaId == "hardcover:seed-1" }
        assertTrue(updated.participation.completed)
        assertEquals(9.0, updated.participation.rating!!, 0.0)
        assertTrue(updated.participation.liked)
        assertEquals(now.toString(), updated.participation.completedAt)

        val skipped = api.send(
            ApiRequest(
                "PUT",
                "/me/items/hardcover%3Aseed-1/skipped",
                headers("alex"),
                """{"skipped":true}""",
            ),
        )
        assertEquals(409, skipped.status)
    }

    @Test
    fun `personal library adds a book with provider rating and starter progress`() {
        val provider = object : BookMetadataProvider {
            override fun search(query: String): List<BookMetadata> = emptyList()

            override fun fetchBook(providerId: String): BookMetadata? =
                if (providerId == "999") {
                    BookMetadata(
                        providerId = "999",
                        title = "Personal Only",
                        authors = listOf("Solo Author"),
                        totalPages = 200,
                        providerRatingTenths = 84,
                        providerRatingCount = 321,
                    )
                } else {
                    null
                }
        }
        val personalApi = ClubApi(store, clock, metadataProvider = provider)
        val added = personalApi.send(
            ApiRequest(
                "POST",
                "/me/books",
                headers("zoe"),
                """{"hardcoverId":"999"}""",
            ),
        )
        assertEquals(201, added.status)
        val item = decodePersonalLibrary(added).items.single()
        assertEquals("hardcover:999", item.mediaId)
        assertEquals(8.4, item.providerRating!!, 0.0)
        assertEquals(321, item.providerRatingCount)
        assertEquals(start.toString(), item.createdAt)
        assertEquals(ProgressDto("PAGES", 0, 200), item.participation.progress)
        assertEquals(start.toString(), item.participation.lastReadingActivityAt)

        val duplicate = personalApi.send(
            ApiRequest("POST", "/me/books", headers("zoe"), """{"hardcoverId":"999"}"""),
        )
        assertEquals(200, duplicate.status)
        assertEquals(1, store.loadMemberItems("zoe").size)
    }

    private fun seedOtherClub(
        books: List<BookRecord>,
        members: List<String>,
        participations: List<ParticipationRecord>,
    ) {
        store.seedClub(
            club = ClubRecord("other-club", "Other Club"),
            members = members.map { id ->
                MemberRecord(
                    id = id,
                    name = id.replaceFirstChar { it.uppercase() },
                    membership = Membership(status = MembershipStatus.ACTIVE, lastWriteAt = start),
                )
            },
            books = books,
            participations = participations,
        )
    }

    private fun seedBook(
        id: String,
        mediaId: String,
        title: String,
        lastActivityAt: Instant,
    ): BookRecord = BookRecord(
        id = id,
        mediaId = mediaId,
        title = title,
        authors = listOf("Author"),
        totalPages = 300,
        createdAt = start.minus(Duration.ofDays(30)),
    )

    private fun headers(userId: String): Map<String, String> = mapOf(
        DevIdentity.HEADER_USER_ID to userId,
    )

    private fun ClubApi.send(request: ApiRequest): ApiResponse =
        handle(request.copy(authenticatedUserId = DevIdentity.fromHeaders(request.headers)))

    private fun decodePersonalLibrary(response: ApiResponse): PersonalLibraryResponse =
        json.decodeFromString(PersonalLibraryResponse.serializer(), response.body)

    private fun decodeLibrary(response: ApiResponse): LibraryResponse =
        json.decodeFromString(LibraryResponse.serializer(), response.body)

    private fun decodeProposals(response: ApiResponse): ProposalsResponse =
        json.decodeFromString(ProposalsResponse.serializer(), response.body)
}
