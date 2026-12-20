package com.flo.mediaclub.backend

import com.flo.mediaclub.domain.Membership
import com.flo.mediaclub.domain.MembershipStatus
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import software.amazon.awssdk.services.dynamodb.DynamoDbClient
import software.amazon.awssdk.services.dynamodb.model.AttributeValue
import software.amazon.awssdk.services.dynamodb.model.DeleteTableRequest
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest
import software.amazon.awssdk.services.dynamodb.model.QueryRequest
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

/**
 * Runs the DynamoDB store and the API against a real DynamoDB Local table.
 *
 * `./gradlew build` still works without Docker: when no DynamoDB Local endpoint
 * is reachable these tests are skipped. Start `docker run -d -p 8000:8000
 * amazon/dynamodb-local` to run them locally, or set
 * `MEDIACLUB_REQUIRE_DYNAMO_INTEGRATION=1` (as CI does) to fail instead of
 * skipping when the endpoint is missing.
 */
class DynamoClubStoreIntegrationTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val start = Instant.parse("2026-03-01T18:00:00Z")
    private val metadata = object : BookMetadataProvider {
        override fun search(query: String): List<BookMetadata> = emptyList()

        override fun fetchBook(providerId: String): BookMetadata? = when (providerId) {
            "101" -> BookMetadata(
                providerId = "101",
                title = "Dune",
                authors = listOf("Frank Herbert"),
                totalPages = 320,
                audioSeconds = 3600,
                coverUrl = "https://example.com/dune.jpg",
                releaseYear = 1965,
            )
            else -> null
        }
    }

    private lateinit var client: DynamoDbClient
    private lateinit var tableName: String
    private lateinit var store: DynamoClubStore
    private lateinit var api: ClubApi

    @Before
    fun setUp() {
        val endpoint = System.getenv("DYNAMODB_ENDPOINT")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: BackendConfig.DEFAULT_ENDPOINT
        val required = System.getenv("MEDIACLUB_REQUIRE_DYNAMO_INTEGRATION") == "1"
        if (!isReachable(endpoint)) {
            if (required) {
                throw AssertionError(
                    "DynamoDB Local is required at $endpoint but is not reachable.",
                )
            }
            assumeTrue("Skipping DynamoDB integration tests: no DynamoDB Local at $endpoint", false)
        }
        tableName = "mediaclub-it-${UUID.randomUUID().toString().replace("-", "").take(12)}"
        val config = BackendConfig(
            dynamoEndpoint = endpoint,
            region = "us-east-1",
            tableName = tableName,
        )
        client = DynamoSetup.createClient(config)
        DynamoSetup.ensureTable(client, tableName)
        store = DynamoClubStore(client, tableName)
        api = ClubApi(store, Clock.fixed(start, ZoneOffset.UTC), metadata)
    }

    @After
    fun tearDown() {
        if (::client.isInitialized) {
            runCatching {
                client.deleteTable(DeleteTableRequest.builder().tableName(tableName).build())
            }
            client.close()
        }
    }

    @Test
    fun `dev seed library round trips through real DynamoDB rows`() {
        DevSeed.seed(store, start)

        val response = send("GET", "/clubs/book-club/library", "alex")
        assertEquals(200, response.status)
        val library = json.decodeFromString(LibraryResponse.serializer(), response.body)
        assertEquals("Book Club", library.club.name)
        assertEquals(listOf("alex", "maya", "sam"), library.members.map { it.id })
        assertEquals(listOf("book-1", "book-2", "book-3"), library.books.map { it.id })
        val second = library.books[1]
        assertEquals(ProgressDto("PAGES", 272, 272), second.participation.getValue("alex").progress)
        assertTrue(second.participation.getValue("alex").completed)
        assertEquals(ProgressDto("CHAPTERS", 5, 20), library.books[0].participation.getValue("maya").progress)

        assertEquals(3, rawQuery("CLUB#book-club", "MEMBER#").size)
        assertEquals(1, rawQuery("USER#alex", "MEMBERSHIP#book-club").size)
        assertEquals(1, rawQuery("MEDIA#hardcover:seed-1", "META").size)
        assertEquals(1, rawQuery("CLUB#book-club", "BOOK#book-1").size)
    }

    @Test
    fun `leave and rejoin keep one membership row and one index row with member data retained`() {
        val created = send("POST", "/clubs", "alex", """{"name":"Integration Club","memberName":"Alex"}""")
        assertEquals(201, created.status)
        val club = json.decodeFromString(ClubDto.serializer(), created.body)
        val clubId = club.id

        val inviteResponse = send(
            "POST",
            "/clubs/$clubId/invites",
            "alex",
            """{"memberName":"Alex"}""",
        )
        assertEquals(201, inviteResponse.status)
        val invite = json.decodeFromString(InviteResponse.serializer(), inviteResponse.body)

        val joined = send(
            "POST",
            "/clubs/join",
            "maya",
            """{"code":"${invite.code}","memberName":"Maya"}""",
        )
        assertEquals(201, joined.status)

        val added = send(
            "POST",
            "/clubs/$clubId/books",
            "alex",
            """{"hardcoverId":"101","totalChapters":12}""",
        )
        assertEquals(201, added.status)
        val bookId = json.decodeFromString(LibraryResponse.serializer(), added.body).books.single().id

        assertEquals(
            200,
            send(
                "PUT",
                "/clubs/$clubId/books/$bookId/progress",
                "maya",
                """{"method":"PAGES","current":50,"total":320}""",
            ).status,
        )
        assertEquals(200, send("POST", "/clubs/$clubId/books/$bookId/complete", "maya").status)
        assertEquals(
            200,
            send(
                "PUT",
                "/clubs/$clubId/books/$bookId/rating",
                "maya",
                """{"rating":8.5}""",
            ).status,
        )
        assertEquals(1, rawQuery("USER#maya", "ITEM#hardcover:101").size)
        assertEquals(1, rawQuery("MEDIA#hardcover:101", "META").size)

        assertEquals(200, send("POST", "/clubs/$clubId/leave", "maya").status)
        assertEquals("LEFT", rawQuery("CLUB#$clubId", "MEMBER#maya").single().string("membershipStatus"))
        assertEquals("LEFT", rawQuery("USER#maya", "MEMBERSHIP#$clubId").single().string("status"))
        assertEquals(2, rawQuery("CLUB#$clubId", "MEMBER#").size)
        assertEquals(1, rawQuery("USER#maya", "MEMBERSHIP#").size)

        val rejoined = send(
            "POST",
            "/clubs/join",
            "maya",
            """{"code":"${invite.code}","memberName":"Maya"}""",
        )
        assertEquals(200, rejoined.status)
        assertEquals("ACTIVE", rawQuery("CLUB#$clubId", "MEMBER#maya").single().string("membershipStatus"))
        assertEquals("ACTIVE", rawQuery("USER#maya", "MEMBERSHIP#$clubId").single().string("status"))
        assertEquals(2, rawQuery("CLUB#$clubId", "MEMBER#").size)
        assertEquals(1, rawQuery("USER#maya", "MEMBERSHIP#").size)
        assertEquals(1, rawQuery("USER#maya", "ITEM#hardcover:101").size)
        assertEquals(1, rawQuery("MEDIA#hardcover:101", "META").size)

        val library = json.decodeFromString(
            LibraryResponse.serializer(),
            send("GET", "/clubs/$clubId/library", "alex").body,
        )
        val maya = library.books.single().participation.getValue("maya")
        assertTrue(maya.completed)
        assertEquals(8.5, maya.rating)
        assertEquals(1, maya.completionDates.size)
        assertEquals(12, library.books.single().totalChapters)
    }

    @Test
    fun `delete club approved vote removes club rows and retains member-owned rows on real table`() {
        val created = send("POST", "/clubs", "alex", """{"name":"Delete Club","memberName":"Alex"}""")
        val clubId = json.decodeFromString(ClubDto.serializer(), created.body).id
        val invite = json.decodeFromString(
            InviteResponse.serializer(),
            send("POST", "/clubs/$clubId/invites", "alex", """{"memberName":"Alex"}""").body,
        )
        assertEquals(
            201,
            send("POST", "/clubs/join", "maya", """{"code":"${invite.code}","memberName":"Maya"}""").status,
        )
        val added = send("POST", "/clubs/$clubId/books", "alex", """{"hardcoverId":"101"}""")
        val bookId = json.decodeFromString(LibraryResponse.serializer(), added.body).books.single().id
        assertEquals(
            200,
            send(
                "PUT",
                "/clubs/$clubId/books/$bookId/progress",
                "maya",
                """{"method":"PAGES","current":10,"total":320}""",
            ).status,
        )
        // Meeting notifications are enabled by default for maya; this also writes
        // a push outbox row atomically with the meeting.
        assertEquals(
            201,
            send(
                "POST",
                "/clubs/$clubId/meetings",
                "alex",
                """{"startsAt":"2026-04-01T18:00:00Z","bookId":"$bookId"}""",
            ).status,
        )
        assertTrue(store.loadNotifications("maya").isNotEmpty())
        assertTrue(store.loadPushOutbox().any { it.userId == "maya" })

        val proposal = json.decodeFromString(
            ProposalsResponse.serializer(),
            send("POST", "/clubs/$clubId/proposals", "alex", """{"kind":"DELETE_CLUB"}""").body,
        ).proposals.single()
        assertEquals(
            200,
            send("PUT", "/clubs/$clubId/proposals/${proposal.id}/vote", "alex", """{"vote":"YES"}""").status,
        )
        val approved = json.decodeFromString(
            ProposalsResponse.serializer(),
            send("PUT", "/clubs/$clubId/proposals/${proposal.id}/vote", "maya", """{"vote":"YES"}""").body,
        ).proposals.single()
        assertEquals("APPROVED", approved.outcome)

        assertNull(store.loadClub(clubId))
        assertEquals(0, rawQuery("CLUB#$clubId", "META").size)
        assertEquals(0, rawQuery("CLUB#$clubId", "BOOK#").size)
        assertEquals(0, rawQuery("CLUB#$clubId", "MEETING#").size)
        assertEquals(0, rawQuery("CLUB#$clubId", "PROPOSAL#").size)
        assertEquals(0, rawQuery("CLUB#$clubId", "VOTE#").size)
        assertEquals(0, rawQuery("INVITE#${invite.code}", "META").size)
        // Retained club membership/RSVP rows and member-owned data stay.
        assertEquals(2, rawQuery("CLUB#$clubId", "MEMBER#").size)
        assertEquals(1, rawQuery("USER#maya", "ITEM#hardcover:101").size)
        assertEquals(1, rawQuery("USER#maya", "MEMBERSHIP#$clubId").size)
        assertEquals(1, rawQuery("MEDIA#hardcover:101", "META").size)
    }

    @Test
    fun `conditional member data versions and device token moves work on real DynamoDB`() {
        store.createClub(
            ClubRecord("conditional-club", "Conditional Club"),
            MemberRecord(
                id = "alex",
                name = "Alex",
                membership = Membership(status = MembershipStatus.ACTIVE, lastWriteAt = start),
            ),
        )
        val participation = Participation(progress = Progress.Tracked(ProgressMethod.PAGES, 10, 100))
        store.updateParticipation(
            clubId = "conditional-club",
            bookId = "book-1",
            mediaId = "hardcover:101",
            memberId = "alex",
            expectedVersion = 0,
            participation = participation,
            activity = null,
            newCompletionDate = null,
        )
        store.updateParticipation(
            clubId = "conditional-club",
            bookId = "book-1",
            mediaId = "hardcover:101",
            memberId = "alex",
            expectedVersion = 1,
            participation = participation.copy(
                progress = Progress.Tracked(ProgressMethod.PAGES, 20, 100),
            ),
            activity = null,
            newCompletionDate = null,
        )
        assertThrows(VersionConflictException::class.java) {
            store.updateParticipation(
                clubId = "conditional-club",
                bookId = "book-1",
                mediaId = "hardcover:101",
                memberId = "alex",
                expectedVersion = 1,
                participation = participation,
                activity = null,
                newCompletionDate = null,
            )
        }
        val item = rawGet("USER#alex", "ITEM#hardcover:101")
        assertEquals("2", item["version"]?.n())
        assertNotNull(rawGet("USER#alex", "ITEM#hardcover:101"))

        store.registerDeviceToken("alex", "token-1", "ANDROID", start)
        assertEquals(listOf("token-1"), store.loadDeviceTokens("alex").map { it.token })
        store.registerDeviceToken("maya", "token-1", "ANDROID", start.plusSeconds(1))
        assertTrue(store.loadDeviceTokens("alex").isEmpty())
        assertEquals("maya", store.loadDeviceTokens("maya").single().userId)
        assertEquals("maya", rawGet("DEVICE#token-1", "META").string("userId"))
        assertEquals(0, rawQuery("USER#alex", "DEVICE#token-1").size)
        store.unregisterDeviceToken("maya", "token-1")
        assertTrue(store.loadDeviceTokens("maya").isEmpty())
        assertNull(rawGet("DEVICE#token-1", "META").string("userId"))
        assertTrue(rawQuery("USER#maya", "DEVICE#token-1").isEmpty())
    }

    @Test
    fun `large club action fans out notification batches and expands idempotently on real table`() {
        val memberCount = 60
        val members = (0 until memberCount).map { index ->
            MemberRecord(
                id = "member-$index",
                name = "Member $index",
                membership = Membership(status = MembershipStatus.ACTIVE, lastWriteAt = start),
            )
        }
        store.seedClub(
            club = ClubRecord("fanout-club", "Fanout Club"),
            members = members,
            books = emptyList(),
            participations = emptyList(),
        )

        val response = send(
            "POST",
            "/clubs/fanout-club/meetings",
            "member-0",
            """{"startsAt":"2026-04-02T18:00:00Z"}""",
        )
        assertEquals(201, response.status)

        val events = store.loadNotificationFanout()
        assertTrue(events.isNotEmpty())
        val overflowRecipients = events.flatMap { it.recipientIds }
        assertTrue(overflowRecipients.isNotEmpty())
        assertTrue(overflowRecipients.size < memberCount - 1)
        // Inline recipients + fanout recipients cover every other active member.
        val inlineRecipients = members.drop(1).map { it.id }.filter { it !in overflowRecipients }
        assertTrue(inlineRecipients.isNotEmpty())
        assertEquals(memberCount - 1, inlineRecipients.size + overflowRecipients.size)

        val event = events.first()
        store.applyNotificationFanout(event)
        assertTrue(store.loadNotificationFanout().none { it.id == event.id })
        val firstRecipient = event.recipientIds.first()
        assertEquals(1, store.loadNotifications(firstRecipient).size)
        assertTrue(store.loadPushOutbox().any { it.userId == firstRecipient })
        val outboxCount = store.loadPushOutbox().size
        assertEquals(memberCount - 1, outboxCount)

        // Re-applying the same event is idempotent and does not duplicate rows.
        store.applyNotificationFanout(event)
        assertEquals(1, store.loadNotifications(firstRecipient).size)
        assertEquals(outboxCount, store.loadPushOutbox().size)
    }

    private fun send(method: String, path: String, userId: String, body: String? = null): ApiResponse =
        api.handle(
            ApiRequest(
                method = method,
                path = path,
                body = body,
                authenticatedUserId = userId,
            ),
        )

    private fun rawQuery(pk: String, skPrefix: String?): List<Map<String, AttributeValue>> {
        val items = mutableListOf<Map<String, AttributeValue>>()
        var startKey: Map<String, AttributeValue>? = null
        do {
            val builder = QueryRequest.builder()
                .tableName(tableName)
                .consistentRead(true)
                .expressionAttributeValues(
                    if (skPrefix == null) {
                        mapOf(":pk" to s(pk))
                    } else {
                        mapOf(":pk" to s(pk), ":prefix" to s(skPrefix))
                    },
                )
            if (skPrefix == null) {
                builder.keyConditionExpression("PK = :pk")
            } else {
                builder.keyConditionExpression("PK = :pk AND begins_with(SK, :prefix)")
            }
            startKey?.let { builder.exclusiveStartKey(it) }
            val response = client.query(builder.build())
            items += response.items()
            startKey = response.lastEvaluatedKey()?.takeIf { it.isNotEmpty() }
        } while (startKey != null)
        return items
    }

    private fun rawGet(pk: String, sk: String): Map<String, AttributeValue> =
        client.getItem(
            GetItemRequest.builder()
                .tableName(tableName)
                .key(mapOf("PK" to s(pk), "SK" to s(sk)))
                .consistentRead(true)
                .build(),
        ).item().orEmpty()

    private fun isReachable(endpoint: String): Boolean = try {
        val uri = URI.create(endpoint)
        val host = uri.host ?: "localhost"
        val port = if (uri.port > 0) uri.port else 8000
        Socket().use { socket ->
            socket.connect(InetSocketAddress(host, port), 500)
        }
        true
    } catch (_: Exception) {
        false
    }

    private fun s(value: String): AttributeValue =
        AttributeValue.builder().s(value).build()

    private fun Map<String, AttributeValue>.string(name: String): String? = this[name]?.s()
}
