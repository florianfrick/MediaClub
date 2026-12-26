package com.flo.mediaclub.backend

import com.flo.mediaclub.domain.ItemActivity
import com.flo.mediaclub.domain.ItemShare
import com.flo.mediaclub.domain.Membership
import com.flo.mediaclub.domain.MembershipStatus
import com.flo.mediaclub.domain.NotificationKind
import com.flo.mediaclub.domain.NotificationPreferences
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Rsvp
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class PushNotificationsTest {
    private class FakeClock(var now: Instant) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
        override fun instant(): Instant = now
    }

    private class FakeSender(
        var result: PushSendResult = PushSendResult.Sent,
        val resultByToken: MutableMap<String, PushSendResult> = mutableMapOf(),
    ) : PushSender {
        val messages = mutableListOf<PushMessage>()
        @Synchronized
        override fun send(message: PushMessage): PushSendResult {
            messages += message
            return resultByToken[message.token] ?: result
        }
    }

    private val start = Instant.parse("2026-03-01T18:00:00Z")

    private fun setup(): Triple<InMemoryClubStore, FakeClock, ClubApi> {
        val store = InMemoryClubStore()
        DevSeed.seed(store, start)
        val clock = FakeClock(start)
        return Triple(store, clock, ClubApi(store, clock))
    }

    private fun completeAsAlex(api: ClubApi): Int = api.handle(
        ApiRequest(
            method = "POST",
            path = "/clubs/book-club/books/book-1/complete",
            authenticatedUserId = "alex",
        ),
    ).status

    @Test
    fun `action and outbox rows are written atomically and delivered once`() {
        val (store, clock, api) = setup()
        store.registerDeviceToken("maya", "token-maya", "ANDROID", start)

        assertEquals(200, completeAsAlex(api))

        val pending = store.loadPushOutbox()
        assertEquals(2, pending.size) // maya (has device) and sam (no device)
        assertTrue(pending.any { it.userId == "maya" && it.kind == NotificationKind.COMPLETED })
        val sender = FakeSender()
        val handled = PushOutboxProcessor(store, sender, clock).process()

        assertEquals(2, handled)
        assertEquals(1, sender.messages.size)
        val message = sender.messages.single()
        assertEquals("token-maya", message.token)
        assertEquals("Book Club", message.title)
        assertTrue(message.body.contains("Alex completed"))
        assertEquals("COMPLETED", message.data["kind"])
        assertTrue(store.loadPushOutbox().isEmpty())
        assertEquals(1, store.loadNotifications("maya").size)
        assertTrue(store.loadNotifications("alex").isEmpty())
    }

    @Test
    fun `push outbox claims prevent duplicate processing until the lease expires`() {
        val (store, clock, api) = setup()
        store.registerDeviceToken("maya", "token-maya", "ANDROID", start)
        assertEquals(200, completeAsAlex(api))
        val row = store.loadDuePushOutbox(start).first { it.userId == "maya" }

        assertTrue(store.claimPushOutbox(row, "worker-1", start, Duration.ofMinutes(2)))
        assertFalse(store.claimPushOutbox(row, "worker-2", start.plusSeconds(60), Duration.ofMinutes(2)))
        assertTrue(
            store.claimPushOutbox(
                row,
                "worker-2",
                start.plusSeconds(121),
                Duration.ofMinutes(2),
            ),
        )
    }

    @Test
    fun `retryable push failures back off and retry until sent`() {
        val (store, clock, api) = setup()
        store.registerDeviceToken("maya", "token-maya", "ANDROID", start)
        assertEquals(200, completeAsAlex(api))
        val sender = FakeSender(PushSendResult.Retryable("temporary failure"))

        PushOutboxProcessor(store, sender, clock).process()

        val failed = store.loadPushOutbox().single()
        assertEquals("maya", failed.userId)
        assertEquals(1, failed.attempts)
        assertEquals(start.plus(Duration.ofMinutes(1)), failed.nextAttemptAt)
        assertEquals("temporary failure", failed.lastError)
        assertEquals(1, sender.messages.size)

        clock.now = start.plusSeconds(30)
        assertEquals(0, PushOutboxProcessor(store, sender, clock).process())
        assertEquals(1, sender.messages.size)

        clock.now = start.plus(Duration.ofMinutes(2))
        sender.result = PushSendResult.Sent
        assertEquals(1, PushOutboxProcessor(store, sender, clock).process())
        assertEquals(2, sender.messages.size)
        assertTrue(store.loadPushOutbox().isEmpty())
    }

    @Test
    fun `invalid tokens are removed and the outbox row is completed`() {
        val (store, clock, api) = setup()
        store.registerDeviceToken("maya", "stale-token", "ANDROID", start)
        assertEquals(200, completeAsAlex(api))
        val sender = FakeSender(PushSendResult.InvalidToken)

        PushOutboxProcessor(store, sender, clock).process()

        assertEquals(1, sender.messages.size)
        assertTrue(store.loadDeviceTokens("maya").isEmpty())
        assertTrue(store.loadPushOutbox().isEmpty())
        assertNotNull(store.loadNotifications("maya").firstOrNull())

        // Re-registering after invalidation works.
        store.registerDeviceToken("maya", "fresh-token", "ANDROID", start)
        assertEquals("fresh-token", store.loadDeviceTokens("maya").single().token)
    }

    @Test
    fun `missing device tokens or deleted clubs clear pending push rows`() {
        val (store, clock, api) = setup()
        assertEquals(200, completeAsAlex(api))
        val sender = FakeSender()
        PushOutboxProcessor(store, sender, clock).process()
        assertTrue(sender.messages.isEmpty())
        assertTrue(store.loadPushOutbox().isEmpty())
    }

    @Test
    fun `disabled preferences create neither inbox rows nor push outbox rows`() {
        val (store, clock, api) = setup()
        store.saveNotificationPreferences("maya", NotificationPreferences(emptySet()))
        store.saveNotificationPreferences("sam", NotificationPreferences(emptySet()))
        store.registerDeviceToken("maya", "token-maya", "ANDROID", start)
        val sender = FakeSender()

        assertEquals(200, completeAsAlex(api))

        assertTrue(store.loadNotifications("maya").isEmpty())
        assertTrue(store.loadNotifications("sam").isEmpty())
        assertTrue(store.loadPushOutbox().isEmpty())
        assertEquals(0, PushOutboxProcessor(store, sender, clock).process())
        assertTrue(sender.messages.isEmpty())
    }

    @Test
    fun `meeting push includes meeting and item data`() {
        val (store, clock, api) = setup()
        store.registerDeviceToken("maya", "token-maya", "ANDROID", start)
        val created = api.handle(
            ApiRequest(
                method = "POST",
                path = "/clubs/book-club/meetings",
                body = """{"startsAt":"2026-04-01T18:00:00Z","bookId":"book-1"}""",
                authenticatedUserId = "alex",
            ),
        )
        assertEquals(201, created.status)
        val meetingId = store.loadPushOutbox()
            .first { it.userId == "maya" && it.kind == NotificationKind.MEETING_SCHEDULED }
            .meetingId
        assertNotNull(meetingId)

        val sender = FakeSender()
        assertEquals(2, PushOutboxProcessor(store, sender, clock).process())

        val message = sender.messages.single()
        assertEquals("Book Club", message.title)
        assertTrue(message.body.contains("scheduled a meeting"))
        assertEquals("MEETING_SCHEDULED", message.data["kind"])
        assertEquals("book-club", message.data["clubId"])
        assertEquals("book-1", message.data["bookId"])
        assertEquals(meetingId, message.data["meetingId"])
        assertNotNull(message.data["notificationId"])
        assertTrue(store.loadPushOutbox().isEmpty())
    }

    @Test
    fun `deleted club clears pending push rows without sending`() {
        val (store, clock, api) = setup()
        store.registerDeviceToken("maya", "token-maya", "ANDROID", start)
        assertEquals(200, completeAsAlex(api))
        val sender = FakeSender()
        val missingClubs = object : ClubStore by store {
            override fun loadClub(clubId: String): ClubRecords? = null
        }

        assertEquals(2, PushOutboxProcessor(missingClubs, sender, clock).process())

        assertTrue(sender.messages.isEmpty())
        assertTrue(store.loadPushOutbox().isEmpty())
    }

    @Test
    fun `invalid token is removed while valid token still receives push`() {
        val (store, clock, api) = setup()
        store.registerDeviceToken("maya", "stale-token", "ANDROID", start)
        store.registerDeviceToken("maya", "good-token", "ANDROID", start)
        assertEquals(200, completeAsAlex(api))
        val sender = FakeSender(
            resultByToken = mutableMapOf("stale-token" to PushSendResult.InvalidToken),
        )

        assertEquals(2, PushOutboxProcessor(store, sender, clock).process())

        assertEquals(
            setOf("stale-token", "good-token"),
            sender.messages.map { it.token }.toSet(),
        )
        assertEquals(listOf("good-token"), store.loadDeviceTokens("maya").map { it.token })
        assertTrue(store.loadPushOutbox().isEmpty())
        assertNotNull(store.loadNotifications("maya").firstOrNull())
    }

    @Test
    fun `retryable failures back off until max attempts and then stop`() {
        val (store, clock, api) = setup()
        store.registerDeviceToken("maya", "token-maya", "ANDROID", start)
        assertEquals(200, completeAsAlex(api))
        val sender = FakeSender(PushSendResult.Retryable("temporary failure"))
        var nextAttempt = start

        repeat(PushOutboxProcessor.MAX_ATTEMPTS - 1) { index ->
            clock.now = nextAttempt
            PushOutboxProcessor(store, sender, clock).process()
            val row = store.loadPushOutbox().single()
            assertEquals(index + 1, row.attempts)
            assertEquals("temporary failure", row.lastError)
            nextAttempt = row.nextAttemptAt
                ?: error("Missing nextAttemptAt after attempt ${index + 1}")
        }

        val logs = mutableListOf<String>()
        clock.now = nextAttempt
        assertEquals(
            1,
            PushOutboxProcessor(store, sender, clock, logger = { logs += it }).process(),
        )
        assertEquals(PushOutboxProcessor.MAX_ATTEMPTS, sender.messages.size)
        assertTrue(logs.single().contains("permanently"))
        val emf = Json.parseToJsonElement(logs.single()).jsonObject
        val metric = emf["_aws"]!!.jsonObject["CloudWatchMetrics"]!!.jsonArray[0].jsonObject
        assertEquals("MediaClub/Push", metric["Namespace"]!!.jsonPrimitive.content)
        assertEquals(
            "PermanentFailures",
            metric["Metrics"]!!.jsonArray[0].jsonObject["Name"]!!.jsonPrimitive.content,
        )
        assertEquals(
            "Service",
            metric["Dimensions"]!!.jsonArray[0].jsonArray[0].jsonPrimitive.content,
        )
        assertEquals("PushOutbox", emf["Service"]!!.jsonPrimitive.content)
        assertEquals("1", emf["PermanentFailures"]!!.jsonPrimitive.content)
        assertTrue(store.loadPushOutbox().isEmpty())
        val failed = store.loadFailedPushes().single()
        assertEquals(PushOutboxProcessor.MAX_ATTEMPTS, failed.attempts)
        assertEquals("temporary failure", failed.lastError)
        assertEquals("maya", failed.userId)
        assertEquals(nextAttempt, failed.failedAt)
        assertTrue(store.loadNotifications("maya").isNotEmpty())
    }

    @Test
    fun `outbox processor handles due rows concurrently`() {
        val (store, clock, api) = setup()
        store.registerDeviceToken("maya", "token-maya", "ANDROID", start)
        assertEquals(200, completeAsAlex(api))
        val sender = FakeSender()

        assertEquals(
            2,
            PushOutboxProcessor(store, sender, clock, maxConcurrency = 4).process(),
        )
        assertEquals(1, sender.messages.size)
        assertTrue(store.loadPushOutbox().isEmpty())
    }

    @Test
    fun `partial multi-device failure does not resend delivered tokens`() {
        val (store, clock, api) = setup()
        store.registerDeviceToken("maya", "good-token", "ANDROID", start)
        store.registerDeviceToken("maya", "bad-token", "ANDROID", start)
        assertEquals(200, completeAsAlex(api))
        val sender = FakeSender(
            resultByToken = mutableMapOf("bad-token" to PushSendResult.Retryable("temporary")),
        )

        PushOutboxProcessor(store, sender, clock).process()

        val failed = store.loadPushOutbox().single()
        assertEquals("maya", failed.userId)
        assertEquals(setOf("good-token"), failed.deliveredTokens)
        assertEquals(setOf("good-token", "bad-token"), sender.messages.map { it.token }.toSet())

        clock.now = start.plus(Duration.ofMinutes(2))
        sender.resultByToken.clear()
        sender.result = PushSendResult.Sent
        PushOutboxProcessor(store, sender, clock).process()

        assertTrue(store.loadPushOutbox().isEmpty())
        assertEquals(1, sender.messages.count { it.token == "good-token" })
        assertEquals(2, sender.messages.count { it.token == "bad-token" })
    }

    @Test
    fun `large club fans out overflow notifications asynchronously`() {
        val (store, clock, api) = setup()
        for (i in 1..36) {
            val id = "user-${i.toString().padStart(2, '0')}"
            store.joinClub(
                "book-club",
                MemberRecord(
                    id = id,
                    name = "User $i",
                    membership = Membership(status = MembershipStatus.ACTIVE, lastWriteAt = start),
                ),
                isNewMember = true,
            )
        }
        store.registerDeviceToken("user-36", "token-overflow", "ANDROID", start)
        assertEquals(200, completeAsAlex(api))

        assertEquals(1, store.loadNotificationFanout().size)
        assertEquals(3, store.loadNotificationFanout().single().recipientIds.size)
        assertEquals(35, store.loadPushOutbox().size)
        assertTrue(store.loadNotifications("user-36").isEmpty())
        assertEquals(1, store.loadNotifications("maya").size)

        val sender = FakeSender()
        PushOutboxProcessor(store, sender, clock).process()

        assertTrue(store.loadNotificationFanout().isEmpty())
        assertEquals(1, store.loadNotifications("user-36").size)
        assertEquals("token-overflow", sender.messages.single().token)
        assertTrue(store.loadPushOutbox().isEmpty())
    }

    @Test
    fun `large fanout overflow is split into bounded event chunks`() {
        val (store, clock, api) = setup()
        for (i in 1..540) {
            val id = "user-${i.toString().padStart(3, '0')}"
            store.joinClub(
                "book-club",
                MemberRecord(
                    id = id,
                    name = "User $i",
                    membership = Membership(status = MembershipStatus.ACTIVE, lastWriteAt = start),
                ),
                isNewMember = true,
            )
        }
        assertEquals(200, completeAsAlex(api))

        val events = store.loadNotificationFanout()
        assertEquals(listOf(500, 7), events.map { it.recipientIds.size }.sortedDescending())
        assertEquals(507, events.sumOf { it.recipientIds.size })
        assertEquals(35, store.loadPushOutbox().size)

        PushOutboxProcessor(store, FakeSender(), clock).process()

        assertTrue(store.loadNotificationFanout().isEmpty())
        assertEquals(1, store.loadNotifications("user-540").size)
        assertEquals(1, store.loadNotifications("user-034").size)
        assertTrue(store.loadPushOutbox().isEmpty())
    }

    @Test
    fun `fanout retry preserves read notifications and queued outbox state`() {
        val (store, _, api) = setup()
        for (i in 1..36) {
            val id = "user-${i.toString().padStart(2, '0')}"
            store.joinClub(
                "book-club",
                MemberRecord(
                    id = id,
                    name = "User $i",
                    membership = Membership(status = MembershipStatus.ACTIVE, lastWriteAt = start),
                ),
                isNewMember = true,
            )
        }
        assertEquals(200, completeAsAlex(api))
        val event = store.loadNotificationFanout().single()
        val recipientId = event.recipientIds.first()
        store.applyNotificationFanout(event)
        val notification = store.loadNotifications(recipientId).single()
        val readAt = start.plusSeconds(30)
        store.markNotificationsRead(listOf(notification), readAt)
        val outbox = store.loadPushOutbox().first { it.userId == recipientId }
        val updatedOutbox = outbox.copy(
            attempts = 2,
            nextAttemptAt = start.plusSeconds(120),
            lastError = "temporary",
            deliveredTokens = setOf("good-token"),
        )
        store.savePushOutbox(updatedOutbox)

        // Simulate a worker retrying the same event after a partial failure.
        store.applyNotificationFanout(event)

        assertEquals(readAt, store.loadNotifications(recipientId).single().readAt)
        assertEquals(
            updatedOutbox,
            store.loadPushOutbox().first { it.id == updatedOutbox.id },
        )
    }

    @Test
    fun `conflicting participation write leaves no notification or push rows`() {
        val (store, clock, _) = setup()
        store.registerDeviceToken("maya", "token-maya", "ANDROID", start)
        val racing = object : ClubStore by store {
            override fun updateParticipation(
                clubId: String,
                bookId: String,
                mediaId: String,
                memberId: String,
                expectedVersion: Int,
                participation: Participation,
                share: ItemShare,
                activity: ItemActivity?,
                recordWriteAt: Instant?,
                notificationWrites: NotificationWrites,
            ) {
                val current = store.loadClub(clubId)!!
                    .participations.first { it.bookId == bookId && it.memberId == memberId }
                // Simulate another writer bumping the version before our write.
                store.updateParticipation(
                    clubId = clubId,
                    bookId = bookId,
                    mediaId = mediaId,
                    memberId = memberId,
                    expectedVersion = current.version,
                    participation = current.participation,
                    share = current.share,
                    activity = activity,
                    recordWriteAt = recordWriteAt,
                )
                store.updateParticipation(
                    clubId = clubId,
                    bookId = bookId,
                    mediaId = mediaId,
                    memberId = memberId,
                    expectedVersion = expectedVersion,
                    participation = participation,
                    share = share,
                    activity = activity,
                    recordWriteAt = recordWriteAt,
                    notificationWrites = notificationWrites,
                )
            }
        }
        val racingApi = ClubApi(racing, clock)

        assertEquals(409, completeAsAlex(racingApi))
        assertTrue(store.loadNotifications("maya").isEmpty())
        assertTrue(store.loadNotifications("sam").isEmpty())
        assertTrue(store.loadPushOutbox().isEmpty())
    }

    @Test
    fun `device FID registration moves ownership to the newest member`() {
        val (store, _, api) = setup()
        fun register(userId: String, fid: String) = api.handle(
            ApiRequest(
                method = "POST",
                path = "/notifications/device-tokens",
                body = """{"fid":"$fid","platform":"ANDROID"}""",
                authenticatedUserId = userId,
            ),
        )

        assertEquals(200, register("alex", "shared-fid").status)
        assertEquals(200, register("maya", "shared-fid").status)

        assertTrue(store.loadDeviceTokens("alex").isEmpty())
        assertEquals(listOf("shared-fid"), store.loadDeviceTokens("maya").map { it.token })
    }

    @Test
    fun `series cancellation fans out early to stay within transaction item limit`() {
        val (store, clock, api) = setup()
        val extraIds = (1..20).map { "user-${it.toString().padStart(2, '0')}" }
        extraIds.forEach { id ->
            store.joinClub(
                "book-club",
                MemberRecord(
                    id = id,
                    name = "User $id",
                    membership = Membership(status = MembershipStatus.ACTIVE, lastWriteAt = start),
                ),
                isNewMember = true,
            )
        }
        val created = api.handle(
            ApiRequest(
                method = "POST",
                path = "/clubs/book-club/series",
                body = """{"dayOfWeek":"FRIDAY","localTime":"19:30","timeZone":"America/Denver","rotation":["alex","maya","sam"]}""",
                authenticatedUserId = "alex",
            ),
        )
        assertEquals(201, created.status)
        val seriesId = store.loadClub("book-club")!!.series.single().series.id
        val occurrenceIds = listOf("20260306", "20260313", "20260320").map { date ->
            "meeting-${seriesId.removePrefix("series-")}-$date"
        }
        occurrenceIds.forEach { meetingId ->
            val materialized = api.handle(
                ApiRequest(
                    method = "PUT",
                    path = "/clubs/book-club/meetings/$meetingId/rsvp",
                    body = """{"response":"YES"}""",
                    authenticatedUserId = "maya",
                ),
            )
            assertEquals(200, materialized.status)
            (listOf("alex", "sam") + extraIds).forEach { memberId ->
                store.setRsvp("book-club", meetingId, memberId, Rsvp.YES, start)
            }
        }

        val cancelled = api.handle(
            ApiRequest(
                method = "DELETE",
                path = "/clubs/book-club/series/$seriesId",
                authenticatedUserId = "alex",
            ),
        )

        assertEquals(200, cancelled.status)
        val cancelledFanout = store.loadNotificationFanout()
            .filter { it.kind == NotificationKind.MEETING_CANCELLED }
        assertEquals(1, cancelledFanout.size)
        val fanoutRecipients = cancelledFanout.single().recipientIds
        val inlineRecipients = store.loadPushOutbox()
            .filter { it.kind == NotificationKind.MEETING_CANCELLED }
            .map { it.userId }
            .toSet()
        assertEquals(22, inlineRecipients.size + fanoutRecipients.size)
        assertEquals(12, inlineRecipients.size)
        assertEquals(10, fanoutRecipients.size)
        assertTrue(inlineRecipients.intersect(fanoutRecipients.toSet()).isEmpty())
        assertTrue(
            store.loadNotifications(fanoutRecipients.first())
                .none { it.kind == NotificationKind.MEETING_CANCELLED },
        )

        PushOutboxProcessor(store, FakeSender(), clock).process()

        assertTrue(store.loadNotificationFanout().isEmpty())
        fanoutRecipients.forEach { userId ->
            assertEquals(
                1,
                store.loadNotifications(userId).count { it.kind == NotificationKind.MEETING_CANCELLED },
            )
        }
    }

    @Test
    fun `fcm response classification treats unregistered and invalid registration tokens as invalid`() {
        assertEquals(PushSendResult.Sent, classifyFcmResponse(200, "{}"))
        assertEquals(PushSendResult.InvalidToken, classifyFcmResponse(404, "{}"))
        assertEquals(
            PushSendResult.InvalidToken,
            classifyFcmResponse(400, """{"error":{"details":[{"errorCode":"UNREGISTERED"}]}}"""),
        )
        assertEquals(
            PushSendResult.InvalidToken,
            classifyFcmResponse(
                400,
                """{"error":{"code":400,"message":"The registration token is not a valid FCM registration token","status":"INVALID_ARGUMENT","details":[{"@type":"type.googleapis.com/google.firebase.fcm.v1.FcmError","errorCode":"INVALID_ARGUMENT"}]}}""",
            ),
        )
        assertEquals(
            PushSendResult.InvalidToken,
            classifyFcmResponse(
                400,
                """{"error":{"code":400,"message":"The fid is not a valid FCM registration ID","status":"INVALID_ARGUMENT"}}""",
            ),
        )

        val invalidArgument = classifyFcmResponse(
            400,
            """{"error":{"code":400,"message":"Invalid message payload","status":"INVALID_ARGUMENT"}}""",
        )
        assertTrue(invalidArgument is PushSendResult.Retryable)
        val badRequest = classifyFcmResponse(
            400,
            """{"error":{"code":400,"message":"Request contains an invalid argument.","status":"INVALID_ARGUMENT","details":[{"@type":"type.googleapis.com/google.rpc.BadRequest","fieldViolations":[{"field":"message.data.foo","description":"Invalid data key"}]}]}}""",
        )
        assertTrue(badRequest is PushSendResult.Retryable)
        assertTrue(classifyFcmResponse(401, "unauthorized") is PushSendResult.Retryable)
        assertTrue(classifyFcmResponse(500, "server error") is PushSendResult.Retryable)
    }

    @Test
    fun `fcm payload targets the registered FID instead of the deprecated token field`() {
        val body = fcmMessageBody(
            PushMessage(
                token = "fid-123",
                title = "Title",
                body = "Body",
                data = mapOf("kind" to "COMPLETED"),
            ),
        )
        val message = Json.parseToJsonElement(body).jsonObject.getValue("message").jsonObject
        assertEquals("fid-123", message.getValue("fid").jsonPrimitive.content)
        assertFalse(message.containsKey("token"))
        assertEquals("mediaclub", message.getValue("android").jsonObject
            .getValue("notification").jsonObject.getValue("channel_id").jsonPrimitive.content)
    }

    @Test
    fun `firebase service account json parses required fields`() {
        val parsed = SsmFirebaseCredentials.parseServiceAccount(
            """
            {
              "type": "service_account",
              "project_id": "mediaclub-test",
              "client_email": "firebase@mediaclub-test.iam.gserviceaccount.com",
              "private_key": "-----BEGIN PRIVATE KEY-----\nabc\n-----END PRIVATE KEY-----\n",
              "token_uri": "https://oauth2.googleapis.com/token"
            }
            """.trimIndent(),
        )
        assertEquals("mediaclub-test", parsed.projectId)
        assertEquals("firebase@mediaclub-test.iam.gserviceaccount.com", parsed.clientEmail)
        assertEquals("https://oauth2.googleapis.com/token", parsed.tokenUri)
    }

    @Test
    fun `firebase service account json defaults token uri and rejects missing fields`() {
        val parsed = SsmFirebaseCredentials.parseServiceAccount(
            """
            {
              "project_id": "mediaclub-test",
              "client_email": "firebase@mediaclub-test.iam.gserviceaccount.com",
              "private_key": "-----BEGIN PRIVATE KEY-----\nabc\n-----END PRIVATE KEY-----\n"
            }
            """.trimIndent(),
        )
        assertEquals("https://oauth2.googleapis.com/token", parsed.tokenUri)

        val error = runCatching {
            SsmFirebaseCredentials.parseServiceAccount("""{"project_id":"mediaclub-test"}""")
        }.exceptionOrNull()
        assertTrue(error is IllegalStateException)
        assertTrue(error?.message.orEmpty().contains("client_email"))
    }
}
