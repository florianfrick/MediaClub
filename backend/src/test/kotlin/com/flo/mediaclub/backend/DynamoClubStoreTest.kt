package com.flo.mediaclub.backend

import com.flo.mediaclub.domain.ClubPermissions
import com.flo.mediaclub.domain.ClubPrivacy
import com.flo.mediaclub.domain.ItemShare
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.Meeting
import com.flo.mediaclub.domain.MeetingSeries
import com.flo.mediaclub.domain.MeetingStatus
import com.flo.mediaclub.domain.Membership
import com.flo.mediaclub.domain.MembershipStatus
import com.flo.mediaclub.domain.ActionPermission
import com.flo.mediaclub.domain.JoinRequest
import com.flo.mediaclub.domain.JoinRequestStatus
import com.flo.mediaclub.domain.LinkPermission
import com.flo.mediaclub.domain.NotificationKind
import com.flo.mediaclub.domain.NotificationPreferences
import com.flo.mediaclub.domain.Outcome
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import com.flo.mediaclub.domain.Proposal
import com.flo.mediaclub.domain.ProposalKind
import com.flo.mediaclub.domain.Question
import com.flo.mediaclub.domain.QuestionScope
import com.flo.mediaclub.domain.ReadingEvent
import com.flo.mediaclub.domain.Rsvp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import software.amazon.awssdk.services.dynamodb.DynamoDbClient
import software.amazon.awssdk.services.dynamodb.model.AttributeValue
import software.amazon.awssdk.services.dynamodb.model.DynamoDbException
import software.amazon.awssdk.services.dynamodb.model.BatchGetItemRequest
import software.amazon.awssdk.services.dynamodb.model.BatchGetItemResponse
import software.amazon.awssdk.services.dynamodb.model.BatchWriteItemRequest
import software.amazon.awssdk.services.dynamodb.model.BatchWriteItemResponse
import software.amazon.awssdk.services.dynamodb.model.CancellationReason
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException
import software.amazon.awssdk.services.dynamodb.model.DeleteItemRequest
import software.amazon.awssdk.services.dynamodb.model.DeleteItemResponse
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest
import software.amazon.awssdk.services.dynamodb.model.GetItemResponse
import software.amazon.awssdk.services.dynamodb.model.KeysAndAttributes
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest
import software.amazon.awssdk.services.dynamodb.model.PutItemResponse
import software.amazon.awssdk.services.dynamodb.model.QueryRequest
import software.amazon.awssdk.services.dynamodb.model.QueryResponse
import software.amazon.awssdk.services.dynamodb.model.ScanRequest
import software.amazon.awssdk.services.dynamodb.model.ScanResponse
import software.amazon.awssdk.services.dynamodb.model.TransactWriteItemsRequest
import software.amazon.awssdk.services.dynamodb.model.TransactWriteItemsResponse
import software.amazon.awssdk.services.dynamodb.model.TransactionCanceledException
import software.amazon.awssdk.services.dynamodb.model.UpdateItemRequest
import software.amazon.awssdk.services.dynamodb.model.UpdateItemResponse
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Proxy
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

class DynamoClubStoreTest {
    private val tableName = "MediaClub"
    private val start = Instant.parse("2026-03-01T18:00:00Z")

    @Test
    fun `loadClub skips legacy manual rows and uses consistent reads`() {
        val fake = FakeDynamoClient()
        fake.putRaw(clubRow("test"))
        fake.putRaw(
            bookRow("test", "legacy-book", mediaId = null) + mapOf(
                "title" to s("Legacy Manual"),
                "author" to s("Someone"),
                "totalPages" to n(200),
            ),
        )
        fake.putRaw(bookRow("test", "book-hardcover-1", mediaId = "hardcover:1", totalChapters = 24))
        fake.putRaw(mediaRow("hardcover:1", title = "Dune"))
        val store = DynamoClubStore(fake.client, tableName)

        val records = store.loadClub("test")!!

        assertEquals(listOf("book-hardcover-1"), records.books.map { it.id })
        val book = records.books.single()
        assertEquals("Dune", book.title)
        assertEquals(listOf("Frank Herbert"), book.authors)
        assertEquals(412, book.totalPages)
        assertEquals(24, book.totalChapters)
        assertEquals(75600, book.audioSeconds)
        assertEquals("https://example.com/dune.jpg", book.coverUrl)
        assertEquals(1965, book.releaseYear)
        assertTrue(fake.queries.isNotEmpty())
        assertTrue(fake.queries.all { it.consistentRead() == true })
        assertTrue(fake.batchRequests.isNotEmpty())
        assertTrue(
            fake.batchRequests.all { request ->
                request.requestItems().values.all { it.consistentRead() == true }
            },
        )
    }

    @Test
    fun `updateClubPrivacy updates club meta and member last write atomically`() {
        val fake = FakeDynamoClient()
        fake.putRaw(clubRow("test"))
        fake.putRaw(memberRow("test", "alex"))
        val store = DynamoClubStore(fake.client, tableName)
        val now = start.plusSeconds(60)

        store.updateClubPrivacy("test", ClubPrivacy.PUBLIC, "alex", now)

        val records = store.loadClub("test")!!
        assertEquals(ClubPrivacy.PUBLIC, records.club.privacy)
        assertEquals(now, records.members.single().membership.lastWriteAt)
    }

    @Test
    fun `notifications are stored loaded and marked read`() {
        val fake = FakeDynamoClient()
        val store = DynamoClubStore(fake.client, tableName)
        val first = NotificationRecord(
            userId = "alex",
            id = "notification-1",
            clubId = "test",
            kind = NotificationKind.COMPLETED,
            actorId = "maya",
            bookId = "book-1",
            createdAt = start,
        )
        val second = NotificationRecord(
            userId = "alex",
            id = "notification-2",
            clubId = "test",
            kind = NotificationKind.MEETING_SCHEDULED,
            actorId = "maya",
            meetingId = "meeting-1",
            createdAt = start.plusSeconds(1),
        )

        store.addNotifications(listOf(first, second))

        assertEquals(listOf("notification-2", "notification-1"), store.loadNotifications("alex").map { it.id })
        assertTrue(store.loadNotifications("maya").isEmpty())

        val readAt = start.plusSeconds(5)
        store.markNotificationsRead(listOf(first), readAt)

        val loaded = store.loadNotifications("alex")
        assertEquals(readAt, loaded.first { it.id == "notification-1" }.readAt)
        assertNull(loaded.first { it.id == "notification-2" }.readAt)
    }

    @Test
    fun `scheduled notifications dedupe atomically and scheduled key round trips`() {
        val fake = FakeDynamoClient()
        fake.putRaw(clubRow("test"))
        fake.putRaw(clubRow("other"))
        fake.putRaw(clubIndexRow("test"))
        fake.putRaw(clubIndexRow("other"))
        val store = DynamoClubStore(fake.client, tableName)
        assertEquals(listOf("other", "test"), store.loadAllClubs().map { it.id })
        assertTrue(fake.scans.isEmpty())

        val notification = NotificationRecord(
            userId = "alex",
            id = "notification-scheduled-1",
            clubId = "test",
            kind = NotificationKind.MEETING_REMINDER,
            actorId = "system",
            meetingId = "meeting-1",
            createdAt = start,
            dedupeKey = "MEETING_REMINDER:test:meeting-1:alex",
        )
        val outbox = PushOutboxRecord(
            id = "push-scheduled-1",
            notificationId = notification.id,
            userId = "alex",
            clubId = "test",
            kind = notification.kind,
            actorId = "system",
            meetingId = "meeting-1",
            createdAt = start,
        )

        assertTrue(store.createScheduledNotification(notification, outbox))
        assertFalse(
            store.createScheduledNotification(
                notification.copy(id = "notification-scheduled-2"),
                outbox.copy(id = "push-scheduled-2", notificationId = "notification-scheduled-2"),
            ),
        )
        val loaded = store.loadNotifications("alex").single()
        assertTrue(loaded == notification)
        assertEquals(outbox, store.loadPushOutbox().single())
    }

    @Test
    fun `device tokens move owners and push outbox round trips`() {
        val fake = FakeDynamoClient()
        val store = DynamoClubStore(fake.client, tableName)

        store.registerDeviceToken("alex", "token-1", "ANDROID", start)
        assertEquals(listOf("token-1"), store.loadDeviceTokens("alex").map { it.token })

        store.registerDeviceToken("maya", "token-1", "ANDROID", start.plusSeconds(1))
        assertTrue(store.loadDeviceTokens("alex").isEmpty())
        assertEquals("maya", store.loadDeviceTokens("maya").single().userId)

        store.unregisterDeviceToken("maya", "token-1")
        assertTrue(store.loadDeviceTokens("maya").isEmpty())

        val outbox = PushOutboxRecord(
            id = "outbox-1",
            notificationId = "notification-1",
            userId = "maya",
            clubId = "test",
            kind = NotificationKind.COMPLETED,
            actorId = "alex",
            bookId = "book-1",
            createdAt = start,
        )
        store.savePushOutbox(outbox)
        assertEquals(listOf(outbox), store.loadPushOutbox())
        assertTrue(store.claimPushOutbox(outbox, "worker-1", start, Duration.ofMinutes(2)))
        assertFalse(store.claimPushOutbox(outbox, "worker-2", start.plusSeconds(60), Duration.ofMinutes(2)))
        assertTrue(
            store.claimPushOutbox(
                outbox,
                "worker-2",
                start.plusSeconds(121),
                Duration.ofMinutes(2),
            ),
        )

        store.savePushOutbox(
            outbox.copy(
                attempts = 1,
                nextAttemptAt = start.plusSeconds(60),
                lastError = "oops",
                deliveredTokens = setOf("token-1"),
            ),
            previous = outbox,
        )
        val retried = store.loadPushOutbox().single()
        assertEquals(1, retried.attempts)
        assertEquals(start.plusSeconds(60), retried.nextAttemptAt)
        assertEquals("oops", retried.lastError)
        assertEquals(setOf("token-1"), retried.deliveredTokens)
        assertTrue(store.loadDuePushOutbox(start).isEmpty())
        assertEquals(listOf(retried), store.loadDuePushOutbox(start.plusSeconds(60)))

        store.deletePushOutbox(retried)
        assertTrue(store.loadPushOutbox().isEmpty())
    }

    @Test
    fun `device token unregister retries when owner moves concurrently`() {
        val fake = FakeDynamoClient()
        val store = DynamoClubStore(fake.client, tableName)
        store.registerDeviceToken("alex", "shared-token", "ANDROID", start)
        fake.beforeTransact = {
            fake.beforeTransact = null
            store.registerDeviceToken("maya", "shared-token", "ANDROID", start.plusSeconds(1))
        }

        store.unregisterDeviceToken("alex", "shared-token")

        assertTrue(store.loadDeviceTokens("alex").isEmpty())
        assertEquals("maya", store.loadDeviceTokens("maya").single().userId)
        assertEquals("maya", fake.items["DEVICE#shared-token|META"]?.get("userId")?.s())
    }

    @Test
    fun `device token registration retries and keeps newest owner`() {
        val fake = FakeDynamoClient()
        val store = DynamoClubStore(fake.client, tableName)
        store.registerDeviceToken("alex", "shared-token", "ANDROID", start)
        fake.beforeTransact = {
            fake.beforeTransact = null
            store.registerDeviceToken("sam", "shared-token", "ANDROID", start.plusSeconds(1))
        }

        store.registerDeviceToken("maya", "shared-token", "ANDROID", start.plusSeconds(2))

        assertTrue(store.loadDeviceTokens("alex").isEmpty())
        assertTrue(store.loadDeviceTokens("sam").isEmpty())
        assertEquals(listOf("shared-token"), store.loadDeviceTokens("maya").map { it.token })
        assertEquals("maya", fake.items["DEVICE#shared-token|META"]?.get("userId")?.s())
    }

    @Test
    fun `addBook transaction only treats conditional failure as duplicate`() {
        val fake = FakeDynamoClient()
        val store = DynamoClubStore(fake.client, tableName)
        val notification = NotificationRecord(
            userId = "maya",
            id = "notification-1",
            clubId = "test",
            kind = NotificationKind.COMPLETED,
            actorId = "alex",
            createdAt = start,
        )
        val writes = NotificationWrites(notifications = listOf(notification))
        val book = BookItemRecord(
            id = "book-hardcover-1",
            mediaId = "hardcover:1",
            totalChapters = null,
            createdAt = start,
        )

        assertTrue(store.addBook("test", book, writes))
        assertFalse(store.addBook("test", book, writes))
        assertTrue(fake.items.containsKey("CLUB#test|BOOK#book-hardcover-1"))
        assertTrue(fake.items.containsKey("USER#maya|NOTIFICATION#$start#notification-1"))

        fake.forcedTransactCancelCode = "TransactionConflict"
        assertThrows(TransactionCanceledException::class.java) {
            store.addBook(
                "test",
                book.copy(id = "book-hardcover-2"),
                writes.copy(notifications = listOf(notification.copy(id = "notification-2"))),
            )
        }
        assertFalse(fake.items.containsKey("CLUB#test|BOOK#book-hardcover-2"))
        assertFalse(fake.items.containsKey("USER#maya|NOTIFICATION#$start#notification-2"))
    }

    @Test
    fun `addBook writes starter member participation atomically`() {
        val fake = FakeDynamoClient()
        fake.putRaw(clubRow("test"))
        fake.putRaw(memberRow("test", "alex"))
        fake.putRaw(mediaRow("hardcover:101"))
        val store = DynamoClubStore(fake.client, tableName)
        val starter = Participation(
            progress = Progress.Tracked(ProgressMethod.PAGES, 0, 320),
            lastReadingActivityAt = start,
            readingHistory = listOf(ReadingEvent(start, 0, false)),
        )

        assertTrue(
            store.addBook(
                clubId = "test",
                book = BookItemRecord(
                    id = "book-hardcover-101",
                    mediaId = "hardcover:101",
                    totalChapters = null,
                    createdAt = start,
                ),
                memberId = "alex",
                now = start,
                initialParticipation = starter,
            ),
        )

        assertTrue(fake.items.containsKey("CLUB#test|BOOK#book-hardcover-101"))
        val row = fake.items["USER#alex|ITEM#hardcover:101"]!!
        assertEquals("0", row["current"]?.n())
        assertEquals("320", row["total"]?.n())
        assertEquals(start.toString(), row["lastReadingActivityAt"]?.s())
        assertEquals(listOf("${start.toEpochMilli()}:0:0"), row["readingHistory"]?.l()?.map { it.s() })
        assertTrue(fake.items.containsKey("CLUB#test|MEMBER#alex"))
        assertEquals(starter, store.loadMemberItems("alex").single().participation)
    }

    @Test
    fun `notification preferences default and round trip per user`() {
        val fake = FakeDynamoClient()
        val store = DynamoClubStore(fake.client, tableName)

        assertEquals(NotificationPreferences(), store.loadNotificationPreferences("alex"))

        val updated = NotificationPreferences(
            setOf(NotificationKind.COMPLETED, NotificationKind.MEETING_CANCELLED),
        )
        store.saveNotificationPreferences("alex", updated)

        assertEquals(updated, store.loadNotificationPreferences("alex"))
        assertEquals(NotificationPreferences(), store.loadNotificationPreferences("maya"))
        assertEquals(
            mapOf("alex" to updated, "maya" to NotificationPreferences()),
            store.loadNotificationPreferencesFor(listOf("alex", "maya")),
        )
    }

    @Test
    fun `notification fanout events round trip and expand into recipient rows`() {
        val fake = FakeDynamoClient()
        val store = DynamoClubStore(fake.client, tableName)
        val event = NotificationFanoutRecord(
            id = "fanout-1",
            clubId = "test",
            kind = NotificationKind.COMPLETED,
            actorId = "alex",
            recipientIds = listOf("maya", "sam"),
            bookId = "book-1",
            createdAt = start,
        )

        val book = BookItemRecord(
            id = "book-hardcover-1",
            mediaId = "hardcover:1",
            totalChapters = null,
            createdAt = start,
        )
        assertTrue(store.addBook("test", book, NotificationWrites(fanout = listOf(event))))
        assertEquals(listOf(event), store.loadNotificationFanout())
        store.applyNotificationFanout(event)

        assertTrue(store.loadNotificationFanout().isEmpty())
        assertEquals(
            listOf("notification-fanout-1-maya"),
            store.loadNotifications("maya").map { it.id },
        )
        assertEquals(
            listOf("notification-fanout-1-sam"),
            store.loadNotifications("sam").map { it.id },
        )
        val outbox = store.loadDuePushOutbox(start)
        assertEquals(setOf("push-fanout-1-maya", "push-fanout-1-sam"), outbox.map { it.id }.toSet())
        assertEquals(1, fake.batchWriteRequests.size)
        assertEquals(4, fake.batchWriteRequests.single().requestItems().values.single().size)
    }

    @Test
    fun `fanout expansion is idempotent and preserves existing row state`() {
        val fake = FakeDynamoClient()
        val store = DynamoClubStore(fake.client, tableName)
        val event = NotificationFanoutRecord(
            id = "fanout-retry",
            clubId = "test",
            kind = NotificationKind.MEETING_CANCELLED,
            actorId = "alex",
            recipientIds = listOf("maya", "sam"),
            bookId = "book-1",
            createdAt = start,
        )
        val mayaNotification = NotificationRecord(
            userId = "maya",
            id = "notification-fanout-retry-maya",
            clubId = "test",
            kind = NotificationKind.MEETING_CANCELLED,
            actorId = "alex",
            bookId = "book-1",
            createdAt = start,
        )
        store.addNotifications(listOf(mayaNotification))
        store.markNotificationsRead(
            listOf(mayaNotification),
            start.plusSeconds(30),
        )
        val mayaOutbox = PushOutboxRecord(
            id = "push-fanout-retry-maya",
            notificationId = mayaNotification.id,
            userId = "maya",
            clubId = "test",
            kind = NotificationKind.MEETING_CANCELLED,
            actorId = "alex",
            bookId = "book-1",
            createdAt = start,
            lastError = "existing row",
        )
        store.savePushOutbox(mayaOutbox)

        store.applyNotificationFanout(event)

        assertEquals(
            start.plusSeconds(30),
            store.loadNotifications("maya").single().readAt,
        )
        assertEquals(mayaOutbox, store.loadPushOutbox().first { it.id == mayaOutbox.id })
        assertEquals(1, store.loadNotifications("sam").size)
        assertEquals(
            "push-fanout-retry-sam",
            store.loadPushOutbox().first { it.userId == "sam" }.id,
        )
        // Existing keys were skipped; only Sam's notification + outbox were written.
        assertEquals(2, fake.batchWriteRequests.single().requestItems().values.single().size)
    }

    @Test
    fun `fanout claim prevents concurrent expansion until the lease expires`() {
        val fake = FakeDynamoClient()
        val store = DynamoClubStore(fake.client, tableName)
        val event = NotificationFanoutRecord(
            id = "fanout-claim",
            clubId = "test",
            kind = NotificationKind.COMPLETED,
            actorId = "alex",
            recipientIds = listOf("maya"),
            createdAt = start,
        )
        val book = BookItemRecord(
            id = "book-hardcover-1",
            mediaId = "hardcover:1",
            totalChapters = null,
            createdAt = start,
        )
        assertTrue(store.addBook("test", book, NotificationWrites(fanout = listOf(event))))

        assertTrue(
            store.claimNotificationFanout(
                event,
                "worker-1",
                start,
                Duration.ofMinutes(2),
            ),
        )
        assertFalse(
            store.claimNotificationFanout(
                event,
                "worker-2",
                start.plusSeconds(30),
                Duration.ofMinutes(2),
            ),
        )
        assertFalse(
            store.claimNotificationFanout(
                event,
                "worker-1",
                start.plusSeconds(120),
                Duration.ofMinutes(2),
            ),
        )
        assertTrue(
            store.claimNotificationFanout(
                event,
                "worker-2",
                start.plusSeconds(121),
                Duration.ofMinutes(2),
            ),
        )
    }

    @Test
    fun `failed push dead-letter rows round trip`() {
        val fake = FakeDynamoClient()
        val store = DynamoClubStore(fake.client, tableName)
        val failed = FailedPushRecord(
            id = "push-failed-1",
            notificationId = "notification-1",
            userId = "maya",
            clubId = "test",
            kind = NotificationKind.MEETING_SCHEDULED,
            actorId = "alex",
            meetingId = "meeting-1",
            createdAt = start,
            attempts = 5,
            lastError = "temporary failure",
            failedAt = start.plusSeconds(600),
        )

        store.recordFailedPush(failed)
        store.recordFailedPush(failed.copy(lastError = "updated failure"))

        assertEquals(listOf(failed.copy(lastError = "updated failure")), store.loadFailedPushes())
        assertTrue(fake.items.containsKey("PUSH_FAILURE|FAILED#push-failed-1"))
    }

    @Test
    fun `fanout expansion batches writes and retries unprocessed items`() {
        val fake = FakeDynamoClient()
        fake.unprocessedFirstBatchWrite = true
        val store = DynamoClubStore(fake.client, tableName)
        val recipients = (1..30).map { "user-$it" }
        val event = NotificationFanoutRecord(
            id = "fanout-many",
            clubId = "test",
            kind = NotificationKind.MEETING_CANCELLED,
            actorId = "alex",
            recipientIds = recipients,
            createdAt = start,
        )

        store.applyNotificationFanout(event)

        // 60 writes in batches of 25, with the first batch returned unprocessed once.
        assertEquals(4, fake.batchWriteRequests.size)
        assertTrue(
            fake.batchWriteRequests.all {
                it.requestItems().values.single().size <= 25
            },
        )
        val outbox = store.loadDuePushOutbox(start)
        recipients.forEach { userId ->
            assertEquals(
                listOf("notification-fanout-many-$userId"),
                store.loadNotifications(userId).map { it.id },
            )
            assertEquals(
                listOf("push-fanout-many-$userId"),
                outbox.filter { it.userId == userId }.map { it.id },
            )
        }
        assertEquals(30, fake.items.keys.count { it.contains("|NOTIFICATION#") })
        assertEquals(30, fake.items.keys.count { it.startsWith("OUTBOX|PUSH#") })
    }

    @Test
    fun `loadClub parses movie media type and overview and defaults legacy rows to books`() {
        val fake = FakeDynamoClient()
        fake.putRaw(clubRow("test"))
        fake.putRaw(bookRow("test", "movie-tmdb-550", mediaId = "tmdb_movie:550"))
        fake.putRaw(
            mediaRow(
                "tmdb_movie:550",
                title = "Fight Club",
                mediaType = "MOVIE",
                overview = "A ticking-time-bomb insomniac.",
                provider = "TMDB_MOVIE",
                authors = emptyList(),
            ),
        )
        fake.putRaw(bookRow("test", "book-hardcover-1", mediaId = "hardcover:1"))
        fake.putRaw(mediaRow("hardcover:1", title = "Dune"))
        val store = DynamoClubStore(fake.client, tableName)

        val records = store.loadClub("test")!!
        val movie = records.books.single { it.id == "movie-tmdb-550" }
        assertEquals(com.flo.mediaclub.domain.MediaType.MOVIE, movie.mediaType)
        assertEquals("A ticking-time-bomb insomniac.", movie.overview)
        assertEquals("Fight Club", movie.title)
        val book = records.books.single { it.id == "book-hardcover-1" }
        assertEquals(com.flo.mediaclub.domain.MediaType.BOOK, book.mediaType)
        assertNull(book.overview)
    }

    @Test
    fun `loadClub fails clearly when a book references missing media`() {
        val fake = FakeDynamoClient()
        fake.putRaw(clubRow("test"))
        fake.putRaw(bookRow("test", "book-hardcover-9", mediaId = "hardcover:9"))
        val store = DynamoClubStore(fake.client, tableName)

        val error = assertThrows(IllegalStateException::class.java) {
            store.loadClub("test")
        }

        assertTrue(error.message.orEmpty().contains("missing media"))
        assertTrue(error.message.orEmpty().contains("hardcover:9"))
    }

    @Test
    fun `loadClub fails clearly on malformed stored rows`() {
        val badMedia = FakeDynamoClient()
        badMedia.putRaw(clubRow("test"))
        badMedia.putRaw(bookRow("test", "book-hardcover-1", mediaId = "hardcover:1"))
        badMedia.putRaw(mediaRow("hardcover:1").filterKeys { it != "title" })
        val mediaError = assertThrows(IllegalStateException::class.java) {
            DynamoClubStore(badMedia.client, tableName).loadClub("test")
        }
        assertTrue(mediaError.message.orEmpty().contains("Malformed MEDIA row"))
        assertTrue(mediaError.message.orEmpty().contains("title"))

        val badBook = FakeDynamoClient()
        badBook.putRaw(clubRow("test"))
        badBook.putRaw(
            bookRow(
                "test",
                "book-hardcover-1",
                mediaId = "hardcover:1",
                createdAt = "not-a-timestamp",
            ),
        )
        badBook.putRaw(mediaRow("hardcover:1"))
        val bookError = assertThrows(IllegalStateException::class.java) {
            DynamoClubStore(badBook.client, tableName).loadClub("test")
        }
        assertTrue(bookError.message.orEmpty().contains("Malformed BOOK row"))
        assertTrue(bookError.message.orEmpty().contains("createdAt"))
    }

    @Test
    fun `putMediaIfAbsent resolves a conditional conflict to the canonical existing row`() {
        val fake = FakeDynamoClient()
        fake.putRaw(mediaRow("hardcover:1", title = "Existing Title"))
        val store = DynamoClubStore(fake.client, tableName)
        val incoming = MediaRecord(
            provider = MediaRecord.PROVIDER_HARDCOVER,
            providerId = "1",
            title = "Racing Title",
            authors = listOf("Other Author"),
            totalPages = 1,
            audioSeconds = null,
            coverUrl = null,
            releaseYear = null,
            fetchedAt = start.plusSeconds(60),
        )

        val stored = store.putMediaIfAbsent(incoming)

        assertEquals("Existing Title", stored.title)
        assertEquals("hardcover:1", stored.mediaId)
        assertEquals(1, fake.conditionalFailures)
        assertTrue(fake.getRequests.single().consistentRead() == true)
        val persisted = fake.items.values.single { it["PK"]?.s() == "MEDIA#hardcover:1" }
        assertEquals("Existing Title", persisted["title"]?.s())

        val book = BookItemRecord(
            id = "book-hardcover-1",
            mediaId = "hardcover:1",
            totalChapters = 10,
            createdAt = start,
        )
        assertTrue(store.addBook("test", book))
        assertFalse(store.addBook("test", book))
    }

    @Test
    fun `loadClub resolves provider chapter metadata and keeps manual override over it`() {
        val fake = FakeDynamoClient()
        fake.putRaw(clubRow("test"))
        fake.putRaw(bookRow("test", "book-hardcover-1", mediaId = "hardcover:1"))
        fake.putRaw(
            mediaRow("hardcover:1") + mapOf(
                "totalChapters" to n(2),
                "chapterStartPages" to AttributeValue.builder().l(listOf(n(1), n(50))).build(),
            ),
        )
        fake.putRaw(
            bookRow(
                "test",
                "book-hardcover-2",
                mediaId = "hardcover:2",
                totalChapters = 3,
            ),
        )
        fake.putRaw(
            mediaRow("hardcover:2", title = "Manual") + mapOf(
                "totalChapters" to n(2),
                "chapterStartPages" to AttributeValue.builder().l(listOf(n(1), n(50))).build(),
            ),
        )
        val store = DynamoClubStore(fake.client, tableName)

        val records = store.loadClub("test")!!

        val auto = records.books.first { it.id == "book-hardcover-1" }
        assertEquals(2, auto.totalChapters)
        assertEquals(listOf(1, 50), auto.chapterStartPages)
        val manual = records.books.first { it.id == "book-hardcover-2" }
        assertEquals(3, manual.totalChapters)
        assertTrue(manual.chapterStartPages.isEmpty())
    }

    @Test
    fun `media rows persist chapter metadata and legacy rows default to none`() {
        val fake = FakeDynamoClient()
        fake.putRaw(clubRow("test"))
        fake.putRaw(bookRow("test", "book-hardcover-1", mediaId = "hardcover:1"))
        val store = DynamoClubStore(fake.client, tableName)
        store.putMediaIfAbsent(
            MediaRecord(
                provider = MediaRecord.PROVIDER_HARDCOVER,
                providerId = "1",
                title = "Dune",
                authors = listOf("Frank Herbert"),
                totalPages = 412,
                audioSeconds = null,
                coverUrl = null,
                releaseYear = 1965,
                fetchedAt = start,
                totalChapters = 2,
                chapterStartPages = listOf(1, 50),
                providerRatingTenths = 84,
                providerRatingCount = 1234,
            ),
        )

        val stored = store.loadClub("test")!!.books.single()
        assertEquals(2, stored.totalChapters)
        assertEquals(84, stored.providerRatingTenths)
        assertEquals(1234, stored.providerRatingCount)
        assertEquals(listOf(1, 50), stored.chapterStartPages)
        val persisted = fake.items.values.single { it["PK"]?.s() == "MEDIA#hardcover:1" }
        assertEquals(2, persisted["totalChapters"]?.n()?.toInt())
        assertEquals(84, persisted["providerRatingTenths"]?.n()?.toInt())
        assertEquals(1234, persisted["providerRatingCount"]?.n()?.toInt())
        assertEquals(listOf("1", "50"), persisted["chapterStartPages"]?.l()?.map { it.n() })
        val found = store.findMedia("hardcover:1")!!
        assertEquals(2, found.totalChapters)
        assertEquals(84, found.providerRatingTenths)
        assertEquals(1234, found.providerRatingCount)
        assertEquals(listOf(1, 50), found.chapterStartPages)
        assertEquals(listOf("hardcover:1"), store.loadAllMedia().map { it.mediaId })
    }

    @Test
    fun `loadClub retries unprocessed batch read keys instead of dropping books`() {
        val fake = FakeDynamoClient()
        fake.unprocessedFirstBatch = true
        fake.putRaw(clubRow("test"))
        fake.putRaw(bookRow("test", "book-hardcover-1", mediaId = "hardcover:1"))
        fake.putRaw(mediaRow("hardcover:1"))
        val store = DynamoClubStore(fake.client, tableName)

        val records = store.loadClub("test")!!

        assertEquals(listOf("book-hardcover-1"), records.books.map { it.id })
        assertEquals(2, fake.batchRequests.size)
        assertTrue(
            fake.batchRequests.all { request ->
                request.requestItems().values.all { it.consistentRead() == true }
            },
        )
    }

    @Test
    fun `loadClub parses meeting and rsvp rows`() {
        val fake = FakeDynamoClient()
        fake.putRaw(clubRow("test"))
        fake.putRaw(
            mapOf(
                "PK" to s("CLUB#test"),
                "SK" to s("MEETING#meeting-2"),
                "entity" to s("MEETING"),
                "meetingId" to s("meeting-2"),
                "startsAt" to s(start.plusSeconds(3600).toString()),
                "bookId" to s("book-1"),
                "status" to s("SKIPPED"),
                "createdAt" to s(start.toString()),
                "updatedAt" to s(start.plusSeconds(60).toString()),
                "version" to n(2),
            ),
        )
        fake.putRaw(
            mapOf(
                "PK" to s("CLUB#test"),
                "SK" to s("MEETING#meeting-1"),
                "entity" to s("MEETING"),
                "meetingId" to s("meeting-1"),
                "startsAt" to s(start.toString()),
                "status" to s("ACTIVE"),
                "createdAt" to s(start.toString()),
                "updatedAt" to s(start.toString()),
                "version" to n(1),
            ),
        )
        fake.putRaw(
            mapOf(
                "PK" to s("CLUB#test"),
                "SK" to s("RSVP#meeting-1#alex"),
                "entity" to s("RSVP"),
                "meetingId" to s("meeting-1"),
                "memberId" to s("alex"),
                "response" to s("YES"),
            ),
        )
        fake.putRaw(
            mapOf(
                "PK" to s("CLUB#test"),
                "SK" to s("RSVP#meeting-1#maya"),
                "entity" to s("RSVP"),
                "meetingId" to s("meeting-1"),
                "memberId" to s("maya"),
                "response" to s("NO"),
            ),
        )

        val records = DynamoClubStore(fake.client, tableName).loadClub("test")!!

        assertEquals(listOf("meeting-1", "meeting-2"), records.meetings.map { it.meeting.id })
        val first = records.meetings[0]
        assertEquals(Instant.parse(start.toString()), first.meeting.startsAt)
        assertEquals(null, first.meeting.bookId)
        assertEquals(MeetingStatus.ACTIVE, first.meeting.status)
        assertEquals(1, first.version)
        val second = records.meetings[1]
        assertEquals("book-1", second.meeting.bookId)
        // Legacy SKIPPED rows (meeting skip was replaced by RSVP NO) load as ACTIVE.
        assertEquals(MeetingStatus.ACTIVE, second.meeting.status)
        assertEquals(start.plusSeconds(60), second.meeting.updatedAt)
        assertEquals(2, second.version)
        assertEquals(
            listOf(
                RsvpRecord("meeting-1", "alex", Rsvp.YES),
                RsvpRecord("meeting-1", "maya", Rsvp.NO),
            ),
            records.rsvps,
        )
    }

    @Test
    fun `legacy meeting and series rows without hasTime load as timed`() {
        val fake = FakeDynamoClient()
        fake.putRaw(clubRow("test"))
        fake.putRaw(
            mapOf(
                "PK" to s("CLUB#test"),
                "SK" to s("MEETING#meeting-legacy"),
                "entity" to s("MEETING"),
                "meetingId" to s("meeting-legacy"),
                "startsAt" to s(start.toString()),
                "status" to s("ACTIVE"),
                "createdAt" to s(start.toString()),
                "updatedAt" to s(start.toString()),
                "version" to n(1),
            ),
        )
        fake.putRaw(
            mapOf(
                "PK" to s("CLUB#test"),
                "SK" to s("SERIES#series-legacy"),
                "entity" to s("SERIES"),
                "seriesId" to s("series-legacy"),
                "dayOfWeek" to s("FRIDAY"),
                "localTime" to s("19:30"),
                "timeZone" to s("America/Denver"),
                "rotationStartSlot" to s(start.toString()),
                "createdAt" to s(start.toString()),
                "updatedAt" to s(start.toString()),
                "version" to n(1),
            ),
        )

        val records = DynamoClubStore(fake.client, tableName).loadClub("test")!!

        assertTrue(records.meetings.single().meeting.hasTime)
        val legacySeries = records.series.single().series
        assertTrue(legacySeries.hasTime)
        assertEquals(com.flo.mediaclub.domain.SeriesFrequency.WEEKLY, legacySeries.frequency)
        assertEquals(java.time.LocalDate.of(2026, 3, 1), legacySeries.startDate)
    }

    @Test
    fun `createMeeting writes meeting linked activity and member lastWriteAt atomically`() {
        val fake = FakeDynamoClient()
        fake.putRaw(clubRow("test"))
        fake.putRaw(bookRow("test", "book-1", mediaId = "hardcover:1"))
        fake.putRaw(mediaRow("hardcover:1"))
        fake.putRaw(
            mapOf(
                "PK" to s("CLUB#test"),
                "SK" to s("MEMBER#alex"),
                "entity" to s("MEMBER"),
                "memberId" to s("alex"),
                "name" to s("Alex"),
                "membershipStatus" to s("ACTIVE"),
                "lastWriteAt" to s(start.minusSeconds(60).toString()),
            ),
        )
        val store = DynamoClubStore(fake.client, tableName)
        val now = start.plus(Duration.ofDays(40))
        val meeting = Meeting(
            id = "meeting-1",
            startsAt = now.plusSeconds(3600),
            bookId = "book-1",
            status = MeetingStatus.ACTIVE,
            createdAt = now,
            updatedAt = now,
        )

        store.createMeeting(
            clubId = "test",
            meeting = meeting,
            memberId = "alex",
            now = now,
        )

        val transaction = fake.transactRequests.single()
        assertEquals(2, transaction.transactItems().size)
        val meetingRow = fake.items["CLUB#test|MEETING#meeting-1"]!!
        assertEquals("book-1", meetingRow["bookId"]?.s())
        assertEquals("ACTIVE", meetingRow["status"]?.s())
        assertEquals("1", meetingRow["version"]?.n())
        val memberRow = fake.items["CLUB#test|MEMBER#alex"]!!
        assertEquals(now.toString(), memberRow["lastWriteAt"]?.s())

        fake.transactRequests.clear()
        val unlinked = meeting.copy(id = "meeting-2", bookId = null)
        store.createMeeting("test", unlinked, memberId = "alex", now = now)
        assertEquals(2, fake.transactRequests.single().transactItems().size)

        // A non-active member cancels the transaction and surfaces a conflict.
        fake.putRaw(
            mapOf(
                "PK" to s("CLUB#test"),
                "SK" to s("MEMBER#maya"),
                "entity" to s("MEMBER"),
                "memberId" to s("maya"),
                "name" to s("Maya"),
                "membershipStatus" to s("LEFT"),
            ),
        )
        assertThrows(MeetingConflictException::class.java) {
            store.createMeeting(
                "test",
                meeting.copy(id = "meeting-3"),
                memberId = "maya",
                now = now,
            )
        }
    }

    @Test
    fun `updateMeeting enforces version and setRsvp writes or deletes member rows`() {
        val fake = FakeDynamoClient()
        fake.putRaw(clubRow("test"))
        fake.putRaw(
            mapOf(
                "PK" to s("CLUB#test"),
                "SK" to s("MEMBER#alex"),
                "entity" to s("MEMBER"),
                "memberId" to s("alex"),
                "name" to s("Alex"),
                "membershipStatus" to s("ACTIVE"),
            ),
        )
        fake.putRaw(
            mapOf(
                "PK" to s("CLUB#test"),
                "SK" to s("MEETING#meeting-1"),
                "entity" to s("MEETING"),
                "meetingId" to s("meeting-1"),
                "startsAt" to s(start.toString()),
                "status" to s("ACTIVE"),
                "createdAt" to s(start.toString()),
                "updatedAt" to s(start.toString()),
                "version" to n(1),
            ),
        )
        val store = DynamoClubStore(fake.client, tableName)
        val now = start.plusSeconds(300)
        val updated = Meeting(
            id = "meeting-1",
            startsAt = start,
            bookId = null,
            status = MeetingStatus.CANCELED,
            createdAt = start,
            updatedAt = now,
        )

        store.updateMeeting("test", "meeting-1", 1, updated, "alex", now)
        val row = fake.items["CLUB#test|MEETING#meeting-1"]!!
        assertEquals("CANCELED", row["status"]?.s())
        assertEquals("2", row["version"]?.n())
        assertEquals(now.toString(), fake.items["CLUB#test|MEMBER#alex"]!!["lastWriteAt"]?.s())

        assertThrows(MeetingConflictException::class.java) {
            store.updateMeeting("test", "meeting-1", 1, updated, "alex", now)
        }

        store.setRsvp("test", "meeting-1", "alex", Rsvp.YES, now)
        assertEquals("YES", fake.items["CLUB#test|RSVP#meeting-1#alex"]!!["response"]?.s())
        store.setRsvp("test", "meeting-1", "alex", null, now)
        assertFalse(fake.items.containsKey("CLUB#test|RSVP#meeting-1#alex"))
        assertThrows(MeetingConflictException::class.java) {
            store.setRsvp("test", "meeting-missing", "alex", Rsvp.NO, now)
        }
    }

    @Test
    fun `series rows round trip and series writes use versioned transactions`() {
        val fake = FakeDynamoClient()
        fake.putRaw(clubRow("test"))
        fake.putRaw(
            mapOf(
                "PK" to s("CLUB#test"),
                "SK" to s("MEMBER#alex"),
                "entity" to s("MEMBER"),
                "memberId" to s("alex"),
                "name" to s("Alex"),
                "membershipStatus" to s("ACTIVE"),
            ),
        )
        val store = DynamoClubStore(fake.client, tableName)
        val series = MeetingSeries(
            id = "series-1",
            dayOfWeek = DayOfWeek.FRIDAY,
            localTime = LocalTime.of(19, 30),
            timeZone = ZoneId.of("America/Denver"),
            rotation = listOf("alex", "maya"),
            rotationOrder = listOf("maya", "alex"),
            rotationStartSlot = start.plusSeconds(3600),
            createdAt = start,
            updatedAt = start,
        )

        store.createSeries("test", series, "alex", start)
        val row = fake.items["CLUB#test|SERIES#series-1"]!!
        assertEquals("FRIDAY", row["dayOfWeek"]?.s())
        assertEquals("19:30", row["localTime"]?.s())
        assertEquals("America/Denver", row["timeZone"]?.s())
        assertEquals(listOf("alex", "maya"), row["rotation"]?.l()?.map { it.s() })
        assertEquals("1", row["version"]?.n())
        assertEquals(start.toString(), fake.items["CLUB#test|MEMBER#alex"]!!["lastWriteAt"]?.s())
        val loaded = store.loadClub("test")!!.series.single()
        assertEquals(series, loaded.series)
        assertEquals(1, loaded.version)

        val updatedSeries = series.copy(dayOfWeek = DayOfWeek.THURSDAY, updatedAt = start.plusSeconds(60))
        val meeting = Meeting(
            id = "meeting-x",
            startsAt = start.plusSeconds(7200),
            createdAt = start,
            updatedAt = start,
            seriesId = "series-1",
            occurrenceSlot = start.plusSeconds(7200),
            pickerId = "alex",
        )
        store.updateSeries(
            "test",
            "series-1",
            1,
            updatedSeries,
            listOf(MeetingWrite(meeting, 0)),
            "alex",
            start.plusSeconds(60),
        )
        val after = store.loadClub("test")!!
        assertEquals(DayOfWeek.THURSDAY, after.series.single().series.dayOfWeek)
        assertEquals(2, after.series.single().version)
        val storedMeeting = after.meetings.single().meeting
        assertEquals("alex", storedMeeting.pickerId)
        assertEquals("series-1", storedMeeting.seriesId)
        assertEquals(meeting.occurrenceSlot, storedMeeting.occurrenceSlot)
        assertEquals(start.plusSeconds(60).toString(), fake.items["CLUB#test|MEMBER#alex"]!!["lastWriteAt"]?.s())

        assertThrows(MeetingConflictException::class.java) {
            store.updateSeries("test", "series-1", 1, updatedSeries, emptyList(), "alex", start)
        }

        val folded = updatedSeries.copy(rotationStartSlot = start.plusSeconds(9000))
        store.pruneMeetings("test", listOf("meeting-x"), emptyList(), listOf(SeriesUpdate(folded, 2)))
        val pruned = store.loadClub("test")!!
        assertTrue(pruned.meetings.isEmpty())
        assertEquals(folded.rotationStartSlot, pruned.series.single().series.rotationStartSlot)
        assertEquals(3, pruned.series.single().version)

        store.deleteSeries("test", "series-1", 3, emptyList(), emptyList(), "alex", start.plusSeconds(120))
        assertTrue(store.loadClub("test")!!.series.isEmpty())
        assertFalse(fake.items.containsKey("CLUB#test|SERIES#series-1"))
    }

    @Test
    fun `proposal rows round trip and approval archives the item cascading linked meetings`() {
        val fake = FakeDynamoClient()
        fake.putRaw(clubRow("test"))
        fake.putRaw(memberRow("test", "alex"))
        fake.putRaw(bookRow("test", "book-1", mediaId = "hardcover:1"))
        fake.putRaw(mediaRow("hardcover:1"))
        fake.putRaw(
            mapOf(
                "PK" to s("USER#alex"),
                "SK" to s("ITEM#hardcover:1"),
                "entity" to s("MEMBER_ITEM"),
                "userId" to s("alex"),
                "mediaId" to s("hardcover:1"),
                "progressMethod" to s(ProgressMethod.PAGES.name),
                "current" to n(10),
                "total" to n(100),
                "completed" to AttributeValue.builder().bool(false).build(),
                "version" to n(1),
            ),
        )
        fake.putRaw(
            mapOf(
                "PK" to s("CLUB#test"),
                "SK" to s("MEETING#meeting-linked"),
                "entity" to s("MEETING"),
                "meetingId" to s("meeting-linked"),
                "startsAt" to s(start.plusSeconds(3600).toString()),
                "bookId" to s("book-1"),
                "status" to s("ACTIVE"),
                "createdAt" to s(start.toString()),
                "updatedAt" to s(start.toString()),
                "version" to n(1),
            ),
        )
        fake.putRaw(
            mapOf(
                "PK" to s("CLUB#test"),
                "SK" to s("MEETING#meeting-other"),
                "entity" to s("MEETING"),
                "meetingId" to s("meeting-other"),
                "startsAt" to s(start.plusSeconds(7200).toString()),
                "status" to s("ACTIVE"),
                "createdAt" to s(start.toString()),
                "updatedAt" to s(start.toString()),
                "version" to n(1),
            ),
        )
        fake.putRaw(
            mapOf(
                "PK" to s("CLUB#test"),
                "SK" to s("RSVP#meeting-linked#alex"),
                "entity" to s("RSVP"),
                "meetingId" to s("meeting-linked"),
                "memberId" to s("alex"),
                "response" to s("YES"),
            ),
        )
        val store = DynamoClubStore(fake.client, tableName)
        val now = start.plusSeconds(300)
        val proposal = Proposal(ProposalKind.DELETE_ITEM, bookId = "book-1")
        val record = ProposalRecord(
            id = "proposal-1",
            proposal = proposal,
            createdBy = "alex",
            createdAt = now,
            updatedAt = now,
            version = 1,
        )

        store.createProposal("test", record, "alex", now)
        val proposalRow = fake.items["CLUB#test|PROPOSAL#proposal-1"]!!
        assertEquals("DELETE_ITEM", proposalRow["kind"]?.s())
        assertEquals("book-1", proposalRow["bookId"]?.s())
        assertNull(proposalRow["eligibleVoterIds"])
        assertEquals("PENDING", proposalRow["outcome"]?.s())
        assertEquals("1", proposalRow["version"]?.n())
        assertEquals(now.toString(), fake.items["CLUB#test|MEMBER#alex"]!!["lastWriteAt"]?.s())

        val loaded = store.loadClub("test")!!
        assertEquals(listOf("proposal-1"), loaded.proposals.map { it.id })
        assertEquals(Outcome.PENDING, loaded.proposals.single().proposal.outcome)

        val approved = proposal.approve("alex")
        val effect = DeleteItemEffect(
            bookId = "book-1",
            archivedAt = now.plusSeconds(60),
            archiveBook = true,
            meetingIds = listOf("meeting-linked"),
            rsvpKeys = listOf("meeting-linked" to "alex"),
        )
        store.updateProposals(
            "test",
            listOf(
                ProposalUpdate(
                    proposal = record.copy(
                        proposal = approved,
                        updatedAt = now.plusSeconds(60),
                        version = 2,
                    ),
                    expectedVersion = 1,
                    effects = listOf(effect),
                ),
            ),
            memberId = "alex",
            now = now.plusSeconds(60),
        )

        val updatedRow = fake.items["CLUB#test|PROPOSAL#proposal-1"]!!
        assertEquals("2", updatedRow["version"]?.n())
        assertEquals("APPROVED", updatedRow["outcome"]?.s())
        assertEquals("alex", updatedRow["decidedBy"]?.s())
        val archivedRow = fake.items["CLUB#test|BOOK#book-1"]!!
        assertEquals(now.plusSeconds(60).toString(), archivedRow["archivedAt"]?.s())
        assertFalse(fake.items.containsKey("CLUB#test|MEETING#meeting-linked"))
        assertFalse(fake.items.containsKey("CLUB#test|RSVP#meeting-linked#alex"))
        assertTrue(fake.items.containsKey("CLUB#test|MEETING#meeting-other"))
        assertTrue(fake.items.containsKey("USER#alex|ITEM#hardcover:1"))
        assertTrue(fake.items.containsKey("MEDIA#hardcover:1|META"))
        assertEquals(now.plusSeconds(60).toString(), fake.items["CLUB#test|MEMBER#alex"]!!["lastWriteAt"]?.s())

        val after = store.loadClub("test")!!
        assertTrue(after.books.isEmpty())
        assertEquals(Outcome.APPROVED, after.proposals.single().proposal.outcome)
        assertEquals("alex", after.proposals.single().proposal.decidedBy)
        assertEquals(2, after.proposals.single().version)
        assertEquals(listOf("meeting-other"), after.meetings.map { it.meeting.id })
        assertTrue(after.rsvps.isEmpty())
        assertTrue(after.participations.isEmpty())

        assertThrows(ProposalConflictException::class.java) {
            store.updateProposals(
                "test",
                listOf(
                    ProposalUpdate(
                        proposal = record.copy(proposal = approved, version = 2),
                        expectedVersion = 1,
                    ),
                ),
                memberId = "alex",
                now = now.plusSeconds(120),
            )
        }
    }
    @Test
    fun `delete question proposal round trips and archives the question row`() {
        val fake = FakeDynamoClient()
        fake.putRaw(clubRow("test"))
        fake.putRaw(memberRow("test", "alex"))
        fake.putRaw(
            mapOf(
                "PK" to s("CLUB#test"),
                "SK" to s("QUESTION#question-1"),
                "entity" to s("QUESTION"),
                "questionId" to s("question-1"),
                "prompt" to s("Keep this?"),
                "scope" to s("CLUB"),
                "createdBy" to s("alex"),
                "createdAt" to s(start.toString()),
                "updatedAt" to s(start.toString()),
                "default" to AttributeValue.builder().bool(false).build(),
            ),
        )
        val store = DynamoClubStore(fake.client, tableName)
        val now = start.plusSeconds(120)
        val proposal = Proposal(ProposalKind.DELETE_QUESTION, questionId = "question-1")
        val record = ProposalRecord(
            id = "proposal-q",
            proposal = proposal,
            createdBy = "alex",
            createdAt = now,
            updatedAt = now,
            version = 1,
        )

        store.createProposal("test", record, "alex", now)
        val row = fake.items["CLUB#test|PROPOSAL#proposal-q"]!!
        assertEquals("DELETE_QUESTION", row["kind"]?.s())
        assertEquals("question-1", row["questionId"]?.s())
        val loaded = store.loadClub("test")!!
        assertEquals("question-1", loaded.proposals.single().proposal.questionId)

        val approved = proposal.approve("alex")
        store.updateProposals(
            "test",
            listOf(
                ProposalUpdate(
                    proposal = record.copy(
                        proposal = approved,
                        updatedAt = now.plusSeconds(60),
                        version = 2,
                    ),
                    expectedVersion = 1,
                    effects = listOf(
                        DeleteQuestionEffect(
                            questionId = "question-1",
                            archivedAt = now.plusSeconds(60),
                            archiveQuestion = true,
                        ),
                    ),
                ),
            ),
            memberId = "alex",
            now = now.plusSeconds(60),
        )

        assertEquals(
            now.plusSeconds(60).toString(),
            fake.items["CLUB#test|QUESTION#question-1"]!!["archivedAt"]?.s(),
        )
        val after = store.loadClub("test")!!
        assertEquals(Outcome.APPROVED, after.proposals.single().proposal.outcome)
        assertEquals(
            now.plusSeconds(60),
            after.questions.first { it.id == "question-1" }.archivedAt,
        )
    }

    @Test
    fun `delete question proposal writes a tombstone row for the default question`() {
        val fake = FakeDynamoClient()
        fake.putRaw(clubRow("test"))
        fake.putRaw(memberRow("test", "alex"))
        val store = DynamoClubStore(fake.client, tableName)
        val now = start.plusSeconds(120)
        val proposal = Proposal(
            ProposalKind.DELETE_QUESTION,
            questionId = "default-one-word-review",
        )
        val record = ProposalRecord(
            id = "proposal-default-q",
            proposal = proposal,
            createdBy = "alex",
            createdAt = now,
            updatedAt = now,
            version = 1,
        )
        store.createProposal("test", record, "alex", now)
        val tombstoneAt = now.plusSeconds(60)
        store.updateProposals(
            "test",
            listOf(
                ProposalUpdate(
                    proposal = record.copy(
                        proposal = proposal.approve("alex"),
                        updatedAt = tombstoneAt,
                        version = 2,
                    ),
                    expectedVersion = 1,
                    effects = listOf(
                        DeleteQuestionEffect(
                            questionId = "default-one-word-review",
                            archivedAt = tombstoneAt,
                            archiveQuestion = false,
                            tombstoneQuestion = com.flo.mediaclub.domain.Questions.defaultQuestion
                                .copy(archivedAt = tombstoneAt),
                        ),
                    ),
                ),
            ),
            memberId = "alex",
            now = tombstoneAt,
        )
        val row = fake.items["CLUB#test|QUESTION#default-one-word-review"]!!
        assertEquals("default-one-word-review", row["questionId"]?.s())
        assertEquals(tombstoneAt.toString(), row["archivedAt"]?.s())
        assertEquals(true, row["default"]?.bool())
        val after = store.loadClub("test")!!
        assertEquals(
            tombstoneAt,
            after.questions.single { it.id == "default-one-word-review" }.archivedAt,
        )
    }
    @Test
    fun `updateProposals applies delete series effect transactionally`() {
        val fake = FakeDynamoClient()
        fake.putRaw(clubRow("test"))
        fake.putRaw(memberRow("test", "alex"))
        val store = DynamoClubStore(fake.client, tableName)
        val series = MeetingSeries(
            id = "series-1",
            dayOfWeek = DayOfWeek.FRIDAY,
            localTime = LocalTime.of(19, 30),
            timeZone = ZoneId.of("America/Denver"),
            rotation = listOf("alex"),
            rotationOrder = listOf("alex"),
            rotationStartSlot = start.plusSeconds(3600),
            createdAt = start,
            updatedAt = start,
        )
        store.createSeries("test", series, "alex", start)
        fake.putRaw(
            mapOf(
                "PK" to s("CLUB#test"),
                "SK" to s("MEETING#meeting-future"),
                "entity" to s("MEETING"),
                "meetingId" to s("meeting-future"),
                "startsAt" to s(start.plusSeconds(7200).toString()),
                "status" to s("ACTIVE"),
                "seriesId" to s("series-1"),
                "createdAt" to s(start.toString()),
                "updatedAt" to s(start.toString()),
                "version" to n(1),
            ),
        )
        fake.putRaw(
            mapOf(
                "PK" to s("CLUB#test"),
                "SK" to s("RSVP#meeting-future#maya"),
                "entity" to s("RSVP"),
                "meetingId" to s("meeting-future"),
                "memberId" to s("maya"),
                "response" to s("YES"),
            ),
        )
        val now = start.plusSeconds(120)
        val proposal = Proposal(ProposalKind.DELETE_SERIES, targetId = "series-1")
        val record = ProposalRecord(
            id = "proposal-series",
            proposal = proposal,
            createdBy = "alex",
            createdAt = now,
            updatedAt = now,
            version = 1,
        )
        store.createProposal("test", record, "alex", now)
        val row = fake.items["CLUB#test|PROPOSAL#proposal-series"]!!
        assertEquals("DELETE_SERIES", row["kind"]?.s())
        assertEquals("series-1", row["targetId"]?.s())

        store.updateProposals(
            "test",
            listOf(
                ProposalUpdate(
                    proposal = record.copy(
                        proposal = proposal.approve("alex"),
                        updatedAt = now.plusSeconds(60),
                        version = 2,
                    ),
                    expectedVersion = 1,
                    effects = listOf(
                        DeleteSeriesEffect(
                            seriesId = "series-1",
                            expectedVersion = 1,
                            meetingIds = listOf("meeting-future"),
                            rsvpKeys = listOf("meeting-future" to "maya"),
                        ),
                    ),
                ),
            ),
            memberId = "alex",
            now = now.plusSeconds(60),
        )
        val after = store.loadClub("test")!!
        assertTrue(after.series.isEmpty())
        assertTrue(after.meetings.isEmpty())
        assertTrue(after.rsvps.isEmpty())
        assertEquals(Outcome.APPROVED, after.proposals.single().proposal.outcome)

        // A stale expected series version rolls back the whole proposal update.
        val staleFake = FakeDynamoClient()
        staleFake.putRaw(clubRow("test"))
        staleFake.putRaw(memberRow("test", "alex"))
        val staleStore = DynamoClubStore(staleFake.client, tableName)
        staleStore.createProposal("test", record, "alex", now)
        assertThrows(ProposalConflictException::class.java) {
            staleStore.updateProposals(
                "test",
                listOf(
                    ProposalUpdate(
                        proposal = record.copy(
                            proposal = proposal.approve("alex"),
                            updatedAt = now.plusSeconds(60),
                            version = 2,
                        ),
                        expectedVersion = 1,
                        effects = listOf(
                            DeleteSeriesEffect(
                                seriesId = "series-missing",
                                expectedVersion = 1,
                                meetingIds = emptyList(),
                                rsvpKeys = emptyList(),
                            ),
                        ),
                    ),
                ),
                memberId = "alex",
                now = now.plusSeconds(60),
            )
        }
        assertEquals(1, staleStore.loadClub("test")!!.proposals.single().version)
    }

    @Test
    fun `updateProposals applies kick and revoke effects and delete club keeps member-owned rows`() {
        val fake = FakeDynamoClient()
        fake.putRaw(clubRow("test"))
        fake.putRaw(clubIndexRow("test"))
        fake.putRaw(clubRow("other"))
        fake.putRaw(clubIndexRow("other"))
        fake.putRaw(memberRow("test", "alex"))
        fake.putRaw(memberRow("test", "maya"))
        fake.putRaw(memberRow("test", "sam"))
        val flaggedAt = start.minusSeconds(120).toString()
        fake.putRaw(
            mapOf(
                "PK" to s("USER#maya"),
                "SK" to s("MEMBERSHIP#test"),
                "entity" to s("MEMBERSHIP_INDEX"),
                "clubId" to s("test"),
                "userId" to s("maya"),
                "status" to s("ACTIVE"),
                "clubDataHiddenAt" to s(flaggedAt),
                "memberDeletedAt" to s(flaggedAt),
            ),
        )
        fake.putRaw(
            mapOf(
                "PK" to s("USER#alex"),
                "SK" to s("MEMBERSHIP#test"),
                "entity" to s("MEMBERSHIP_INDEX"),
                "clubId" to s("test"),
                "userId" to s("alex"),
                "status" to s("ACTIVE"),
            ),
        )
        fake.putRaw(
            mapOf(
                "PK" to s("USER#sam"),
                "SK" to s("MEMBERSHIP#test"),
                "entity" to s("MEMBERSHIP_INDEX"),
                "clubId" to s("test"),
                "userId" to s("sam"),
                "status" to s("ACTIVE"),
            ),
        )
        fake.putRaw(proposalRow("test", "kick-1", "KICK_MEMBER", targetId = "maya"))
        fake.putRaw(mapOf("PK" to s("CLUB#test"), "SK" to s("BOOK#book-1"), "entity" to s("BOOK"), "bookId" to s("book-1")))
        fake.putRaw(mapOf("PK" to s("CLUB#test"), "SK" to s("MEETING#m1"), "entity" to s("MEETING")))
        fake.putRaw(mapOf("PK" to s("CLUB#test"), "SK" to s("RSVP#m1#alex"), "entity" to s("RSVP")))
        fake.putRaw(mapOf("PK" to s("CLUB#test"), "SK" to s("RSVP#m2#maya"), "entity" to s("RSVP")))
        fake.putRaw(mapOf("PK" to s("USER#alex"), "SK" to s("ITEM#hardcover:1"), "entity" to s("MEMBER_ITEM"), "mediaId" to s("hardcover:1")))
        fake.putRaw(mapOf("PK" to s("CLUB#test"), "SK" to s("QUESTION#question-1"), "entity" to s("QUESTION")))
        fake.putRaw(mapOf("PK" to s("INVITE#ABCD2345"), "SK" to s("META"), "entity" to s("INVITE"), "clubId" to s("test")))
        fake.putRaw(mapOf("PK" to s("INVITE#WXYZ2345"), "SK" to s("META"), "entity" to s("INVITE"), "clubId" to s("other")))
        fake.putRaw(mediaRow("hardcover:1"))

        val store = DynamoClubStore(fake.client, tableName)
        val now = start.plusSeconds(300)

        val kick = Proposal(ProposalKind.KICK_MEMBER, targetId = "maya").approve("alex")
        val kickRecord = ProposalRecord("kick-1", kick, "alex", start, start, version = 1)
        store.updateProposals(
            "test",
            listOf(
                ProposalUpdate(
                    proposal = kickRecord.copy(updatedAt = now, version = 2),
                    expectedVersion = 1,
                    effects = listOf(KickMemberEffect("maya", now)),
                ),
            ),
            memberId = "alex",
            now = now,
        )

        val mayaRow = fake.items["CLUB#test|MEMBER#maya"]!!
        assertEquals("KICKED", mayaRow["membershipStatus"]?.s())
        assertEquals(now.toString(), mayaRow["lastWriteAt"]?.s())
        assertNull(mayaRow["clubDataHiddenAt"])
        val mayaIndex = fake.items["USER#maya|MEMBERSHIP#test"]!!
        assertEquals("KICKED", mayaIndex["status"]?.s())
        assertEquals(now.toString(), mayaIndex["lastWriteAt"]?.s())
        assertEquals(flaggedAt, mayaIndex["clubDataHiddenAt"]?.s())
        assertEquals(flaggedAt, mayaIndex["memberDeletedAt"]?.s())
        assertEquals(now.toString(), fake.items["CLUB#test|MEMBER#alex"]!!["lastWriteAt"]?.s())
        assertEquals("2", fake.items["CLUB#test|PROPOSAL#kick-1"]!!["version"]?.n())

        fake.putRaw(proposalRow("test", "revoke-1", "REVOKE_MEMBER_DATA", targetId = "sam"))
        val revoke = Proposal(ProposalKind.REVOKE_MEMBER_DATA, targetId = "sam").approve("alex")
        val revokeRecord = ProposalRecord("revoke-1", revoke, "alex", now, now, version = 1)
        val archive = DeleteItemEffect(
            bookId = "book-1",
            archivedAt = now,
            archiveBook = true,
            meetingIds = listOf("m1"),
            rsvpKeys = listOf("m1" to "alex"),
        )
        store.updateProposals(
            "test",
            listOf(
                ProposalUpdate(
                    proposal = revokeRecord.copy(updatedAt = now, version = 2),
                    expectedVersion = 1,
                    effects = listOf(RevokeMemberDataEffect("sam", now, listOf(archive))),
                ),
            ),
            memberId = null,
            now = now,
        )

        assertEquals(now.toString(), fake.items["CLUB#test|MEMBER#sam"]!!["clubDataHiddenAt"]?.s())
        assertEquals(now.toString(), fake.items["USER#sam|MEMBERSHIP#test"]!!["clubDataHiddenAt"]?.s())
        assertEquals(now.toString(), fake.items["CLUB#test|BOOK#book-1"]!!["archivedAt"]?.s())
        assertFalse(fake.items.containsKey("CLUB#test|MEETING#m1"))
        assertFalse(fake.items.containsKey("CLUB#test|RSVP#m1#alex"))
        assertTrue(fake.items.containsKey("USER#alex|ITEM#hardcover:1"))
        assertEquals("ACTIVE", fake.items["CLUB#test|MEMBER#alex"]!!["membershipStatus"]?.s())

        assertThrows(ProposalConflictException::class.java) {
            store.updateProposals(
                "test",
                listOf(
                    ProposalUpdate(
                        proposal = revokeRecord.copy(updatedAt = now, version = 3),
                        expectedVersion = 2,
                        effects = listOf(RevokeMemberDataEffect("sam", now, emptyList())),
                    ),
                ),
                memberId = null,
                now = now,
            )
        }

        repeat(120) { index ->
            fake.putRaw(
                mapOf(
                    "PK" to s("CLUB#test"),
                    "SK" to s("MEETING#bulk-$index"),
                    "entity" to s("MEETING"),
                ),
            )
        }

        fake.putRaw(proposalRow("test", "delete-1", "DELETE_CLUB"))
        val deleteClub = Proposal(ProposalKind.DELETE_CLUB).approve("maya")
        val deleteRecord = ProposalRecord("delete-1", deleteClub, "maya", now, now, version = 1)
        store.updateProposals(
            "test",
            listOf(
                ProposalUpdate(
                    proposal = deleteRecord.copy(updatedAt = now, version = 2),
                    expectedVersion = 1,
                    effects = listOf(DeleteClubEffect("test")),
                ),
            ),
            memberId = null,
            now = now,
        )

        assertTrue(fake.transactRequests.last().transactItems().size <= 100)
        assertFalse(fake.items.containsKey("CLUB_INDEX|CLUB#test"))
        assertTrue(fake.items.containsKey("CLUB_INDEX|CLUB#other"))
        assertEquals(listOf("other"), store.loadAllClubs().map { it.id })
        assertFalse(fake.items.keys.any { it.startsWith("CLUB#test|MEETING#bulk-") })
        assertFalse(fake.items.containsKey("CLUB#test|META"))
        assertFalse(fake.items.containsKey("CLUB#test|BOOK#book-1"))
        assertFalse(fake.items.containsKey("CLUB#test|PROPOSAL#kick-1"))
        assertFalse(fake.items.containsKey("CLUB#test|PROPOSAL#revoke-1"))
        assertFalse(fake.items.containsKey("CLUB#test|PROPOSAL#delete-1"))
        assertFalse(fake.items.containsKey("CLUB#test|MEETING#m1"))
        assertFalse(fake.items.containsKey("CLUB#test|QUESTION#question-1"))
        assertFalse(fake.items.containsKey("INVITE#ABCD2345|META"))
        assertTrue(fake.items.containsKey("INVITE#WXYZ2345|META"))
        assertTrue(fake.items.containsKey("CLUB#test|MEMBER#alex"))
        assertTrue(fake.items.containsKey("CLUB#test|MEMBER#maya"))
        assertTrue(fake.items.containsKey("USER#alex|ITEM#hardcover:1"))
        assertTrue(fake.items.containsKey("CLUB#test|RSVP#m2#maya"))
        assertTrue(fake.items.containsKey("USER#maya|MEMBERSHIP#test"))
        assertTrue(fake.items.containsKey("MEDIA#hardcover:1|META"))
    }
    @Test
    fun `leave with a new owner transfers ownership and marks the member left`() {
        val fake = FakeDynamoClient()
        fake.putRaw(clubRow("test"))
        fake.putRaw(memberRow("test", "alex"))
        fake.putRaw(memberRow("test", "maya"))
        fake.putRaw(
            mapOf(
                "PK" to s("USER#alex"),
                "SK" to s("MEMBERSHIP#test"),
                "entity" to s("MEMBERSHIP_INDEX"),
                "clubId" to s("test"),
                "userId" to s("alex"),
                "status" to s("ACTIVE"),
            ),
        )
        fake.putRaw(
            mapOf(
                "PK" to s("USER#maya"),
                "SK" to s("MEMBERSHIP#test"),
                "entity" to s("MEMBERSHIP_INDEX"),
                "clubId" to s("test"),
                "userId" to s("maya"),
                "status" to s("ACTIVE"),
            ),
        )
        val store = DynamoClubStore(fake.client, tableName)
        val now = start.plusSeconds(300)

        store.leaveClub("test", "alex", now, newOwnerId = "maya")

        assertEquals("maya", fake.items["CLUB#test|META"]!!["ownerId"]?.s())
        val member = fake.items["CLUB#test|MEMBER#alex"]!!
        assertEquals("LEFT", member["membershipStatus"]?.s())
        assertEquals(now.toString(), member["lastWriteAt"]?.s())
        val index = fake.items["USER#alex|MEMBERSHIP#test"]!!
        assertEquals("LEFT", index["status"]?.s())
        assertEquals(now.toString(), index["lastWriteAt"]?.s())
    }
    @Test
    fun `participation writes clear member deleted flags atomically across memberships`() {
        val fake = FakeDynamoClient()
        fake.putRaw(clubRow("test"))
        fake.putRaw(clubRow("other"))
        val flaggedAt = start.minusSeconds(60).toString()
        listOf("test", "other").forEach { clubId ->
            fake.putRaw(
                memberRow(clubId, "alex") + mapOf(
                    "clubDataHiddenAt" to s(flaggedAt),
                    "memberDeletedAt" to s(flaggedAt),
                ),
            )
            fake.putRaw(
                mapOf(
                    "PK" to s("USER#alex"),
                    "SK" to s("MEMBERSHIP#$clubId"),
                    "entity" to s("MEMBERSHIP_INDEX"),
                    "clubId" to s(clubId),
                    "userId" to s("alex"),
                    "status" to s("ACTIVE"),
                    "lastWriteAt" to s(flaggedAt),
                    "clubDataHiddenAt" to s(flaggedAt),
                    "memberDeletedAt" to s(flaggedAt),
                ),
            )
        }
        fake.putRaw(bookRow("test", "book-1", mediaId = "hardcover:1"))
        fake.putRaw(mediaRow("hardcover:1"))
        val store = DynamoClubStore(fake.client, tableName)
        val now = start.plusSeconds(300)

        store.updateParticipation(
            clubId = "test",
            bookId = "book-1",
            mediaId = "hardcover:1",
            memberId = "alex",
            expectedVersion = 0,
            participation = Participation(progress = Progress.Tracked(ProgressMethod.PAGES, 10, 100)),
            share = ItemShare(),
            recordWriteAt = now,
        )

        val membershipRows = listOf(
            "CLUB#test|MEMBER#alex",
            "CLUB#other|MEMBER#alex",
            "USER#alex|MEMBERSHIP#test",
            "USER#alex|MEMBERSHIP#other",
        )
        membershipRows.forEach { key ->
            val row = fake.items.getValue(key)
            assertNull(row["memberDeletedAt"])
            assertEquals(flaggedAt, row["clubDataHiddenAt"]?.s())
            assertEquals(now.toString(), row["lastWriteAt"]?.s())
        }
    }

    @Test
    fun `failed participation write keeps member deleted flags`() {
        val fake = FakeDynamoClient()
        fake.putRaw(clubRow("test"))
        val flaggedAt = start.minusSeconds(60).toString()
        fake.putRaw(
            memberRow("test", "alex") + mapOf("memberDeletedAt" to s(flaggedAt)),
        )
        fake.putRaw(
            mapOf(
                "PK" to s("USER#alex"),
                "SK" to s("MEMBERSHIP#test"),
                "entity" to s("MEMBERSHIP_INDEX"),
                "clubId" to s("test"),
                "userId" to s("alex"),
                "status" to s("ACTIVE"),
                "memberDeletedAt" to s(flaggedAt),
            ),
        )
        fake.putRaw(bookRow("test", "book-1", mediaId = "hardcover:1"))
        fake.putRaw(mediaRow("hardcover:1"))
        val store = DynamoClubStore(fake.client, tableName)
        fake.forcedTransactCancelCode = "TransactionConflict"

        assertThrows(VersionConflictException::class.java) {
            store.updateParticipation(
                clubId = "test",
                bookId = "book-1",
                mediaId = "hardcover:1",
                memberId = "alex",
                expectedVersion = 0,
                participation = Participation(progress = Progress.Tracked(ProgressMethod.PAGES, 10, 100)),
                share = ItemShare(),
                recordWriteAt = start.plusSeconds(300),
            )
        }

        assertEquals(flaggedAt, fake.items["CLUB#test|MEMBER#alex"]!!["memberDeletedAt"]?.s())
        assertEquals(flaggedAt, fake.items["USER#alex|MEMBERSHIP#test"]!!["memberDeletedAt"]?.s())
    }

    @Test
    fun `question rows round trip and writes record member lastWriteAt atomically`() {
        val fake = FakeDynamoClient()
        fake.putRaw(clubRow("test"))
        fake.putRaw(memberRow("test", "alex"))
        val store = DynamoClubStore(fake.client, tableName)
        val now = start.plusSeconds(60)
        val question = Question(
            id = "question-1",
            prompt = "What did you think?",
            scope = QuestionScope.CLUB,
            createdBy = "alex",
            createdAt = now,
            updatedAt = now,
        )

        store.createQuestion("test", question, "alex", now)

        val row = fake.items["CLUB#test|QUESTION#question-1"]!!
        assertEquals("QUESTION", row["entity"]?.s())
        assertEquals("question-1", row["questionId"]?.s())
        assertEquals("What did you think?", row["prompt"]?.s())
        assertEquals("CLUB", row["scope"]?.s())
        assertEquals("alex", row["createdBy"]?.s())
        assertEquals(now.toString(), row["createdAt"]?.s())
        assertEquals(now.toString(), row["updatedAt"]?.s())
        assertEquals(false, row["default"]?.bool())
        assertEquals(now.toString(), fake.items["CLUB#test|MEMBER#alex"]!!["lastWriteAt"]?.s())
        assertEquals(listOf(question), store.loadClub("test")!!.questions)

        val itemQuestion = Question(
            id = "question-2",
            prompt = "Favorite chapter?",
            scope = QuestionScope.ITEM,
            bookId = "book-1",
            createdBy = "alex",
            createdAt = now.plusSeconds(10),
            updatedAt = now.plusSeconds(10),
        )
        store.createQuestion("test", itemQuestion, "alex", now.plusSeconds(10))
        assertEquals("book-1", fake.items["CLUB#test|QUESTION#question-2"]!!["bookId"]?.s())
        assertNull(fake.items["CLUB#test|QUESTION#question-2"]!!["mediaType"])
        assertThrows(QuestionConflictException::class.java) {
            store.createQuestion("test", itemQuestion, "alex", now.plusSeconds(20))
        }

        val mediaQuestion = Question(
            id = "question-media",
            prompt = "Best episode?",
            scope = QuestionScope.MEDIA_TYPE,
            mediaType = MediaType.TV,
            createdBy = "alex",
            createdAt = now.plusSeconds(15),
            updatedAt = now.plusSeconds(15),
        )
        store.createQuestion("test", mediaQuestion, "alex", now.plusSeconds(15))
        assertEquals("TV", fake.items["CLUB#test|QUESTION#question-media"]!!["mediaType"]?.s())

        val edited = question.copy(prompt = "Edited", updatedAt = now.plusSeconds(30))
        store.updateQuestion("test", edited, "alex", now.plusSeconds(30))
        assertEquals("Edited", fake.items["CLUB#test|QUESTION#question-1"]!!["prompt"]?.s())
        assertEquals(
            now.plusSeconds(30).toString(),
            fake.items["CLUB#test|MEMBER#alex"]!!["lastWriteAt"]?.s(),
        )
        val loaded = store.loadClub("test")!!.questions
        assertEquals(listOf("question-1", "question-2", "question-media"), loaded.map { it.id })
        assertEquals("Edited", loaded.first().prompt)
        assertEquals("book-1", loaded[1].bookId)
        assertEquals(MediaType.TV, loaded.last().mediaType)
        assertNull(loaded.last().bookId)
        assertThrows(QuestionConflictException::class.java) {
            store.updateQuestion("test", question.copy(id = "question-missing"), "alex", now)
        }

        fake.putRaw(
            mapOf(
                "PK" to s("CLUB#test"),
                "SK" to s("QUESTION#question-3"),
                "entity" to s("QUESTION"),
                "questionId" to s("question-3"),
                "prompt" to s("Archived"),
                "scope" to s("CLUB"),
                "createdBy" to s("alex"),
                "createdAt" to s(now.toString()),
                "updatedAt" to s(now.toString()),
                "archivedAt" to s(now.toString()),
                "default" to AttributeValue.builder().bool(false).build(),
            ),
        )
        assertThrows(QuestionConflictException::class.java) {
            store.updateQuestion(
                "test",
                question.copy(id = "question-3", prompt = "Nope"),
                "alex",
                now.plusSeconds(40),
            )
        }
        assertEquals("Archived", store.loadClub("test")!!.questions.first { it.id == "question-3" }.prompt)

        // A non-active member cancels the transaction and surfaces a conflict.
        fake.putRaw(
            mapOf(
                "PK" to s("CLUB#test"),
                "SK" to s("MEMBER#maya"),
                "entity" to s("MEMBER"),
                "memberId" to s("maya"),
                "name" to s("Maya"),
                "membershipStatus" to s("LEFT"),
            ),
        )
        assertThrows(QuestionConflictException::class.java) {
            store.createQuestion(
                "test",
                question.copy(id = "question-4"),
                "maya",
                now.plusSeconds(50),
            )
        }
    }

    @Test
    fun `participation reading activity history round trips on the member item row`() {
        val fake = FakeDynamoClient()
        fake.putRaw(clubRow("test"))
        fake.putRaw(bookRow("test", "book-1", mediaId = "hardcover:1"))
        fake.putRaw(mediaRow("hardcover:1"))
        fake.putRaw(memberRow("test", "alex"))
        val store = DynamoClubStore(fake.client, tableName)
        val t1 = start.plusSeconds(60)
        val t2 = start.plusSeconds(120)
        val participation = Participation(
            progress = Progress.Tracked(ProgressMethod.PAGES, 100, 100),
            completed = true,
            completedAt = t2,
            lastReadingActivityAt = t2,
            readingHistory = listOf(
                ReadingEvent(t1, 50, false),
                ReadingEvent(t2, 100, true),
            ),
        )

        store.updateParticipation(
            clubId = "test",
            bookId = "book-1",
            mediaId = "hardcover:1",
            memberId = "alex",
            expectedVersion = 0,
            participation = participation,
            recordWriteAt = t2,
        )

        val row = fake.items["USER#alex|ITEM#hardcover:1"]!!
        assertEquals(t2.toString(), row["lastReadingActivityAt"]?.s())
        assertEquals(
            listOf(
                "${t1.toEpochMilli()}:50:0",
                "${t2.toEpochMilli()}:100:1",
            ),
            row["readingHistory"]?.l()?.map { it.s() },
        )
        val loaded = store.loadClub("test")!!.participations.single().participation
        assertEquals(t2, loaded.lastReadingActivityAt)
        assertEquals(participation.readingHistory, loaded.readingHistory)
        assertEquals(
            participation,
            store.loadMemberItems("alex").single().participation,
        )
    }

    @Test
    fun `participation answers map round trips and legacy per-club rows are ignored`() {
        val fake = FakeDynamoClient()
        fake.putRaw(clubRow("test"))
        fake.putRaw(bookRow("test", "book-1", mediaId = "hardcover:1"))
        fake.putRaw(mediaRow("hardcover:1"))
        fake.putRaw(memberRow("test", "alex"))
        fake.putRaw(memberRow("test", "maya"))
        val store = DynamoClubStore(fake.client, tableName)
        val now = start.plusSeconds(120)
        val answered = Participation(
            progress = Progress.Tracked(ProgressMethod.PAGES, 100, 100),
            completed = true,
            completedAt = start,
            answers = mapOf("default-one-word-review" to "Great"),
        )

        store.updateParticipation(
            clubId = "test",
            bookId = "book-1",
            mediaId = "hardcover:1",
            memberId = "alex",
            expectedVersion = 0,
            participation = answered,
            recordWriteAt = now,
        )

        val row = fake.items["USER#alex|ITEM#hardcover:1"]!!
        assertEquals(
            mapOf("default-one-word-review" to "Great"),
            row["answers"]?.m()?.mapValues { it.value.s() },
        )
        assertEquals(now.toString(), fake.items["CLUB#test|MEMBER#alex"]!!["lastWriteAt"]?.s())
        val loaded = store.loadClub("test")!!.participations.single()
        assertEquals(mapOf("default-one-word-review" to "Great"), loaded.participation.answers)

        // Clearing all answers omits the map; the row still loads as empty.
        store.updateParticipation(
            clubId = "test",
            bookId = "book-1",
            mediaId = "hardcover:1",
            memberId = "alex",
            expectedVersion = 1,
            participation = answered.copy(answers = emptyMap()),
        )
        assertNull(fake.items["USER#alex|ITEM#hardcover:1"]!!["answers"])
        assertTrue(store.loadClub("test")!!.participations.single().participation.answers.isEmpty())

        // Legacy per-club participation rows are ignored on read and never joined.
        fake.putRaw(
            mapOf(
                "PK" to s("CLUB#test"),
                "SK" to s("PARTICIPATION#book-1#maya"),
                "entity" to s("PARTICIPATION"),
                "bookId" to s("book-1"),
                "memberId" to s("maya"),
                "completed" to AttributeValue.builder().bool(true).build(),
                "hasCompletedBefore" to AttributeValue.builder().bool(true).build(),
                "version" to n(1),
            ),
        )
        val participations = store.loadClub("test")!!.participations
        assertEquals(listOf("alex"), participations.map { it.memberId })
        assertTrue(store.loadMemberItems("maya").isEmpty())
    }

    @Test
    fun `combined tv season episode progress and metadata round trip through dynamo rows`() {
        val fake = FakeDynamoClient()
        val counts = listOf(7, 13, 13, 13, 16)
        fake.putRaw(clubRow("test"))
        fake.putRaw(bookRow("test", "tv-tmdb-1396", mediaId = "tmdb_tv:1396"))
        fake.putRaw(
            mediaRow(
                "tmdb_tv:1396",
                title = "Breaking Bad",
                mediaType = "TV",
                provider = "TMDB_TV",
                authors = emptyList(),
            ) + mapOf(
                "totalSeasons" to n(5),
                "totalEpisodes" to n(62),
                "seasonEpisodeCounts" to AttributeValue.builder()
                    .l(counts.map { n(it) })
                    .build(),
                "genres" to AttributeValue.builder().l(listOf(s("Drama"), s("Crime"))).build(),
            ),
        )
        fake.putRaw(memberRow("test", "alex"))
        val store = DynamoClubStore(fake.client, tableName)
        val progress = Progress.SeasonEpisode(currentSeason = 2, currentEpisode = 5, counts)

        store.updateParticipation(
            clubId = "test",
            bookId = "tv-tmdb-1396",
            mediaId = "tmdb_tv:1396",
            memberId = "alex",
            expectedVersion = 0,
            participation = Participation(progress = progress),
            recordWriteAt = start,
        )

        val row = fake.items["USER#alex|ITEM#tmdb_tv:1396"]!!
        assertEquals("SEASON_EPISODE", row["progressMethod"]?.s())
        assertEquals("2", row["currentSeason"]?.n())
        assertEquals("5", row["currentEpisode"]?.n())
        assertEquals(counts, row["seasonEpisodeCounts"]?.l()?.map { it.n()!!.toInt() })
        assertNull(row["current"])
        assertNull(row["total"])

        val club = store.loadClub("test")!!
        val show = club.books.single()
        assertEquals(5, show.totalSeasons)
        assertEquals(62, show.totalEpisodes)
        assertEquals(counts, show.seasonEpisodeCounts)
        assertEquals(listOf("Drama", "Crime"), show.genres)
        assertEquals(progress, club.participations.single().participation.progress)
    }

    @Test
    fun `malformed stored season episode progress loads as untracked`() {
        val fake = FakeDynamoClient()
        fake.putRaw(clubRow("test"))
        fake.putRaw(bookRow("test", "tv-tmdb-1396", mediaId = "tmdb_tv:1396"))
        fake.putRaw(
            mediaRow(
                "tmdb_tv:1396",
                title = "Breaking Bad",
                mediaType = "TV",
                provider = "TMDB_TV",
                authors = emptyList(),
            ),
        )
        fake.putRaw(
            mapOf(
                "PK" to s("USER#alex"),
                "SK" to s("ITEM#tmdb_tv:1396"),
                "entity" to s("MEMBER_ITEM"),
                "userId" to s("alex"),
                "mediaId" to s("tmdb_tv:1396"),
                "progressMethod" to s(ProgressMethod.SEASON_EPISODE.name),
                "currentSeason" to n(9),
                "currentEpisode" to n(1),
                "seasonEpisodeCounts" to AttributeValue.builder().l(listOf(n(5))).build(),
                "completed" to AttributeValue.builder().bool(false).build(),
                "version" to n(1),
            ),
        )
        val store = DynamoClubStore(fake.client, tableName)

        val item = store.loadMemberItems("alex").single()

        assertEquals(Progress.Untracked, item.participation.progress)
    }

    @Test
    fun `participation liked flag round trips only when true and legacy rows are ignored`() {
        val fake = FakeDynamoClient()
        fake.putRaw(clubRow("test"))
        fake.putRaw(bookRow("test", "book-1", mediaId = "hardcover:1"))
        fake.putRaw(mediaRow("hardcover:1"))
        fake.putRaw(memberRow("test", "alex"))
        fake.putRaw(memberRow("test", "maya"))
        val store = DynamoClubStore(fake.client, tableName)
        val now = start.plusSeconds(120)
        val liked = Participation(
            progress = Progress.Tracked(ProgressMethod.WATCHED, 1, 1),
            completed = true,
            completedAt = start,
            liked = true,
        )

        store.updateParticipation(
            clubId = "test",
            bookId = "book-1",
            mediaId = "hardcover:1",
            memberId = "alex",
            expectedVersion = 0,
            participation = liked,
            recordWriteAt = now,
        )

        val row = fake.items["USER#alex|ITEM#hardcover:1"]!!
        assertEquals(true, row["liked"]?.bool())
        assertTrue(store.loadClub("test")!!.participations.single().participation.liked)

        // Neutral false omits the attribute; the row still loads as not liked.
        store.updateParticipation(
            clubId = "test",
            bookId = "book-1",
            mediaId = "hardcover:1",
            memberId = "alex",
            expectedVersion = 1,
            participation = liked.copy(liked = false),
        )
        assertNull(fake.items["USER#alex|ITEM#hardcover:1"]!!["liked"])
        assertFalse(store.loadClub("test")!!.participations.single().participation.liked)

        // Legacy per-club rows with a liked flag do not appear in the club view.
        fake.putRaw(
            mapOf(
                "PK" to s("CLUB#test"),
                "SK" to s("PARTICIPATION#book-1#maya"),
                "entity" to s("PARTICIPATION"),
                "bookId" to s("book-1"),
                "memberId" to s("maya"),
                "completed" to AttributeValue.builder().bool(true).build(),
                "hasCompletedBefore" to AttributeValue.builder().bool(true).build(),
                "liked" to AttributeValue.builder().bool(true).build(),
                "version" to n(1),
            ),
        )
        assertEquals(
            listOf("alex"),
            store.loadClub("test")!!.participations.map { it.memberId },
        )
    }

    @Test
    fun `member item rows live once across clubs and revoke share clear round trip`() {
        val fake = FakeDynamoClient()
        listOf("test", "other").forEach { clubId ->
            fake.putRaw(clubRow(clubId))
            fake.putRaw(memberRow(clubId, "alex"))
            fake.putRaw(
                mapOf(
                    "PK" to s("USER#alex"),
                    "SK" to s("MEMBERSHIP#$clubId"),
                    "entity" to s("MEMBERSHIP_INDEX"),
                    "clubId" to s(clubId),
                    "userId" to s("alex"),
                    "status" to s("ACTIVE"),
                    "lastWriteAt" to s(start.toString()),
                ),
            )
        }
        fake.putRaw(mediaRow("hardcover:1"))
        fake.putRaw(
            bookRow(
                "test",
                "book-1",
                mediaId = "hardcover:1",
            ),
        )
        fake.putRaw(
            bookRow(
                "other",
                "book-2",
                mediaId = "hardcover:1",
            ),
        )
        fake.putRaw(
            mapOf(
                "PK" to s("CLUB#test"),
                "SK" to s("MEETING#m1"),
                "entity" to s("MEETING"),
                "meetingId" to s("m1"),
                "startsAt" to s(start.plusSeconds(3600).toString()),
                "bookId" to s("book-1"),
                "status" to s("ACTIVE"),
                "createdAt" to s(start.toString()),
                "updatedAt" to s(start.toString()),
                "version" to n(1),
            ),
        )
        fake.putRaw(
            mapOf(
                "PK" to s("CLUB#test"),
                "SK" to s("RSVP#m1#alex"),
                "entity" to s("RSVP"),
                "meetingId" to s("m1"),
                "memberId" to s("alex"),
                "response" to s("YES"),
            ),
        )
        val store = DynamoClubStore(fake.client, tableName)

        val t1 = start.plusSeconds(60)
        store.updateParticipation(
            clubId = "test",
            bookId = "book-1",
            mediaId = "hardcover:1",
            memberId = "alex",
            expectedVersion = 0,
            participation = Participation(
                progress = Progress.Tracked(ProgressMethod.PAGES, 40, 100),
            ),
            share = ItemShare(),
            recordWriteAt = t1,
        )
        assertEquals("1", fake.items["USER#alex|ITEM#hardcover:1"]!!["version"]?.n())
        assertEquals(1, fake.items.keys.count { it.startsWith("USER#alex|ITEM#") })
        assertEquals(
            Progress.Tracked(ProgressMethod.PAGES, 40, 100),
            store.loadClub("other")!!.participations.single().participation.progress,
        )

        val t2 = start.plusSeconds(120)
        store.updateParticipation(
            clubId = "other",
            bookId = "book-2",
            mediaId = "hardcover:1",
            memberId = "alex",
            expectedVersion = 1,
            participation = Participation(
                progress = Progress.Tracked(ProgressMethod.PAGES, 100, 100),
                completed = true,
                completedAt = t2,
            ),
            share = ItemShare(),
            recordWriteAt = t2,
        )
        assertEquals("2", fake.items["USER#alex|ITEM#hardcover:1"]!!["version"]?.n())
        assertEquals(t2.toString(), fake.items["USER#alex|ITEM#hardcover:1"]!!["completedAt"]?.s())
        val testParticipation = store.loadClub("test")!!.participations.single()
        assertTrue(testParticipation.participation.completed)
        assertEquals(t2, testParticipation.participation.completedAt)
        val memberItems = store.loadMemberItems("alex")
        assertEquals(1, memberItems.size)
        assertEquals("hardcover:1", memberItems.single().media.mediaId)
        assertEquals(2, memberItems.single().version)
        assertEquals(listOf("other", "test"), store.listMemberships("alex").map { it.clubId })

        val t3 = start.plusSeconds(180)
        val effect = DeleteItemEffect(
            bookId = "book-1",
            archivedAt = t3,
            archiveBook = true,
            meetingIds = listOf("m1"),
            rsvpKeys = listOf("m1" to "alex"),
        )
        store.revokeItem(
            userId = "alex",
            mediaId = "hardcover:1",
            deletePersonally = false,
            now = t3,
            archives = listOf(ClubArchive("test", effect)),
        )
        val revokedItem = fake.items["USER#alex|ITEM#hardcover:1"]!!
        assertEquals(t3.toString(), revokedItem["clubDeletedAt"]?.s())
        assertEquals("3", revokedItem["version"]?.n())
        assertEquals(t3.toString(), fake.items["CLUB#test|BOOK#book-1"]!!["archivedAt"]?.s())
        assertNull(fake.items["CLUB#other|BOOK#book-2"]!!["archivedAt"])
        assertFalse(fake.items.containsKey("CLUB#test|MEETING#m1"))
        assertFalse(fake.items.containsKey("CLUB#test|RSVP#m1#alex"))
        assertEquals(t3.toString(), fake.items["CLUB#test|MEMBER#alex"]!!["lastWriteAt"]?.s())
        assertEquals(t3.toString(), fake.items["CLUB#other|MEMBER#alex"]!!["lastWriteAt"]?.s())
        assertTrue(store.loadClub("test")!!.books.isEmpty())
        val otherRecord = store.loadClub("other")!!.participations.single()
        assertEquals(t3, otherRecord.share.clubHiddenAt)
        assertEquals(t3, store.loadMemberItems("alex").single().share.clubHiddenAt)

        val membershipRows = listOf(
            "CLUB#test|MEMBER#alex",
            "CLUB#other|MEMBER#alex",
            "USER#alex|MEMBERSHIP#test",
            "USER#alex|MEMBERSHIP#other",
        )
        membershipRows.forEach { key ->
            fake.items.getValue(key)["clubDataHiddenAt"] = s(t3.toString())
            fake.items.getValue(key)["memberDeletedAt"] = s(t3.toString())
        }
        val t4 = start.plusSeconds(240)
        store.shareItem("alex", "hardcover:1", t4)
        val sharedItem = fake.items["USER#alex|ITEM#hardcover:1"]!!
        assertNull(sharedItem["clubDeletedAt"])
        assertEquals("4", sharedItem["version"]?.n())
        membershipRows.forEach { key ->
            val row = fake.items.getValue(key)
            assertNull(row["clubDataHiddenAt"])
            assertNull(row["memberDeletedAt"])
            assertEquals(t4.toString(), row["lastWriteAt"]?.s())
        }
        assertNull(store.loadMemberItems("alex").single().share.clubHiddenAt)

        val t5 = start.plusSeconds(300)
        store.revokeItem(
            userId = "alex",
            mediaId = "hardcover:1",
            deletePersonally = true,
            now = t5,
            archives = emptyList(),
        )
        assertFalse(fake.items.containsKey("USER#alex|ITEM#hardcover:1"))
        assertTrue(store.loadMemberItems("alex").isEmpty())
        assertTrue(store.loadClub("other")!!.participations.isEmpty())
        assertEquals(t5.toString(), fake.items["CLUB#other|MEMBER#alex"]!!["lastWriteAt"]?.s())

        store.updateParticipation(
            clubId = "other",
            bookId = "book-2",
            mediaId = "hardcover:1",
            memberId = "alex",
            expectedVersion = 0,
            participation = Participation(
                progress = Progress.Tracked(ProgressMethod.PAGES, 10, 100),
            ),
            share = ItemShare(),
        )
        val t7 = start.plusSeconds(420)
        store.clearMemberData("alex", deletePersonally = false, now = t7, archives = emptyList())
        assertEquals(t7.toString(), fake.items["USER#alex|ITEM#hardcover:1"]!!["clubDeletedAt"]?.s())
        assertEquals("2", fake.items["USER#alex|ITEM#hardcover:1"]!!["version"]?.n())

        val t8 = start.plusSeconds(480)
        store.clearMemberData("alex", deletePersonally = true, now = t8, archives = emptyList())
        assertFalse(fake.items.containsKey("USER#alex|ITEM#hardcover:1"))
        membershipRows.forEach { key ->
            val row = fake.items.getValue(key)
            assertEquals(t8.toString(), row["memberDeletedAt"]?.s())
            assertEquals(t8.toString(), row["lastWriteAt"]?.s())
        }
        assertTrue(store.loadMemberItems("alex").isEmpty())

        val t9 = start.plusSeconds(540)
        store.clearMemberDeleted("alex", t9)
        membershipRows.forEach { key ->
            val row = fake.items.getValue(key)
            assertNull(row["memberDeletedAt"])
            assertEquals(t9.toString(), row["lastWriteAt"]?.s())
        }
    }

    @Test
    fun `direct untouched item deletion updates rows transactionally`() {
        val fake = FakeDynamoClient()
        fake.putRaw(clubRow("test"))
        fake.putRaw(memberRow("test", "alex"))
        fake.putRaw(bookRow("test", "book-1", mediaId = "hardcover:1"))
        fake.putRaw(bookRow("test", "book-2", mediaId = "hardcover:2"))
        fake.putRaw(
            mapOf(
                "PK" to s("CLUB#test"),
                "SK" to s("MEETING#m1"),
                "entity" to s("MEETING"),
                "meetingId" to s("m1"),
                "bookId" to s("book-2"),
                "startsAt" to s(start.toString()),
                "status" to s("ACTIVE"),
                "hasTime" to AttributeValue.builder().bool(true).build(),
                "createdAt" to s(start.toString()),
                "updatedAt" to s(start.toString()),
                "version" to n(1),
            ),
        )
        fake.putRaw(
            mapOf(
                "PK" to s("CLUB#test"),
                "SK" to s("RSVP#m1#alex"),
                "entity" to s("RSVP"),
                "meetingId" to s("m1"),
                "memberId" to s("alex"),
                "response" to s("YES"),
            ),
        )
        val store = DynamoClubStore(fake.client, tableName)
        val completedAt = start.plusSeconds(60)

        store.updateParticipation(
            clubId = "test",
            bookId = "book-1",
            mediaId = "hardcover:1",
            memberId = "alex",
            expectedVersion = 0,
            participation = Participation(
                progress = Progress.Tracked(ProgressMethod.PAGES, 100, 100),
                completed = true,
                completedAt = completedAt,
            ),
            share = ItemShare(),
            recordWriteAt = completedAt,
        )
        assertEquals(completedAt.toString(), fake.items["USER#alex|ITEM#hardcover:1"]!!["completedAt"]?.s())
        assertFalse(fake.items.keys.any { it.startsWith("USER#alex|COMPLETION#") })

        val archivedAt = start.plusSeconds(180)
        store.deleteUntouchedItem(
            clubId = "test",
            effect = DeleteItemEffect(
                bookId = "book-2",
                archivedAt = archivedAt,
                archiveBook = true,
                meetingIds = listOf("m1"),
                rsvpKeys = listOf("m1" to "alex"),
            ),
            memberId = "alex",
            now = archivedAt,
        )
        assertEquals(archivedAt.toString(), fake.items["CLUB#test|BOOK#book-2"]!!["archivedAt"]?.s())
        assertFalse(fake.items.containsKey("CLUB#test|MEETING#m1"))
        assertFalse(fake.items.containsKey("CLUB#test|RSVP#m1#alex"))
        assertEquals(archivedAt.toString(), fake.items["CLUB#test|MEMBER#alex"]!!["lastWriteAt"]?.s())
    }

    @Test
    fun `updateClubPermissions and transferOwner persist meta and last writes`() {
        val fake = FakeDynamoClient()
        fake.putRaw(clubRow("test"))
        fake.putRaw(memberRow("test", "alex"))
        fake.putRaw(memberRow("test", "maya"))
        val store = DynamoClubStore(fake.client, tableName)
        val now = start.plusSeconds(90)
        val permissions = ClubPermissions(
            deleteItem = ActionPermission.DIRECT,
            deleteQuestion = ActionPermission.OFF,
            deleteSeries = ActionPermission.DIRECT,
            kickMember = ActionPermission.PROPOSE,
            revokeMemberData = ActionPermission.PROPOSE,
            deleteClub = ActionPermission.OFF,
            linkPermission = LinkPermission.INVITE,
        )

        store.updateClubPermissions("test", permissions, "alex", now)

        val meta = fake.items["CLUB#test|META"]!!
        assertEquals("DIRECT", meta["permDeleteItem"]?.s())
        assertEquals("OFF", meta["permDeleteQuestion"]?.s())
        assertEquals("DIRECT", meta["permDeleteSeries"]?.s())
        assertEquals("INVITE", meta["permLink"]?.s())
        assertEquals(now.toString(), fake.items["CLUB#test|MEMBER#alex"]!!["lastWriteAt"]?.s())
        assertEquals(permissions, store.loadClub("test")!!.club.permissions)

        val later = now.plusSeconds(30)
        store.transferOwner("test", "maya", "alex", later)

        assertEquals("maya", fake.items["CLUB#test|META"]!!["ownerId"]?.s())
        assertEquals(later.toString(), fake.items["CLUB#test|MEMBER#alex"]!!["lastWriteAt"]?.s())
        assertEquals("maya", store.loadClub("test")!!.club.ownerId)
    }

    @Test
    fun `saveJoinRequest writes notifications and approveJoinRequest activates the member`() {
        val fake = FakeDynamoClient()
        fake.putRaw(clubRow("test"))
        fake.putRaw(memberRow("test", "alex"))
        val store = DynamoClubStore(fake.client, tableName)
        val now = start.plusSeconds(120)
        val pending = JoinRequest(
            userId = "zoe",
            name = "Zoe",
            status = JoinRequestStatus.PENDING,
            requestedAt = now,
        )
        val ownerNotification = NotificationRecord(
            userId = "alex",
            id = "notification-request",
            clubId = "test",
            kind = NotificationKind.JOIN_REQUESTED,
            actorId = "zoe",
            createdAt = now,
        )
        val ownerOutbox = PushOutboxRecord(
            id = "push-request",
            notificationId = ownerNotification.id,
            userId = "alex",
            clubId = "test",
            kind = NotificationKind.JOIN_REQUESTED,
            actorId = "zoe",
            createdAt = now,
        )

        store.saveJoinRequest(
            clubId = "test",
            request = JoinRequestRecord(pending, version = 0),
            expectedVersion = 0,
            notificationWrites = NotificationWrites(
                notifications = listOf(ownerNotification),
                outbox = listOf(ownerOutbox),
            ),
        )

        val requestRow = fake.items["CLUB#test|JOIN_REQUEST#zoe"]!!
        assertEquals("PENDING", requestRow["status"]?.s())
        assertEquals("Zoe", requestRow["name"]?.s())
        assertEquals("1", requestRow["version"]?.n())
        assertEquals(listOf(ownerNotification), store.loadNotifications("alex"))
        assertEquals(listOf(ownerOutbox), store.loadPushOutbox())
        assertEquals(listOf(pending), store.loadClub("test")!!.joinRequests.map { it.request })

        val approvedAt = now.plusSeconds(60)
        val approved = pending.copy(
            status = JoinRequestStatus.APPROVED,
            decidedAt = approvedAt,
            decidedBy = "alex",
        )
        val requesterNotification = NotificationRecord(
            userId = "zoe",
            id = "notification-approved",
            clubId = "test",
            kind = NotificationKind.JOIN_REQUEST_APPROVED,
            actorId = "alex",
            createdAt = approvedAt,
        )
        val requesterOutbox = PushOutboxRecord(
            id = "push-approved",
            notificationId = requesterNotification.id,
            userId = "zoe",
            clubId = "test",
            kind = NotificationKind.JOIN_REQUEST_APPROVED,
            actorId = "alex",
            createdAt = approvedAt,
        )
        store.approveJoinRequest(
            clubId = "test",
            request = JoinRequestRecord(approved, version = 1),
            expectedVersion = 1,
            member = MemberRecord(
                id = "zoe",
                name = "Zoe",
                membership = Membership(status = MembershipStatus.ACTIVE, lastWriteAt = approvedAt),
            ),
            isNewMember = true,
            actorId = "alex",
            now = approvedAt,
            notificationWrites = NotificationWrites(
                notifications = listOf(requesterNotification),
                outbox = listOf(requesterOutbox),
            ),
        )

        assertEquals("APPROVED", fake.items["CLUB#test|JOIN_REQUEST#zoe"]!!["status"]?.s())
        assertEquals("alex", fake.items["CLUB#test|JOIN_REQUEST#zoe"]!!["decidedBy"]?.s())
        assertEquals("2", fake.items["CLUB#test|JOIN_REQUEST#zoe"]!!["version"]?.n())
        assertEquals("ACTIVE", fake.items["CLUB#test|MEMBER#zoe"]!!["membershipStatus"]?.s())
        assertEquals("ACTIVE", fake.items["USER#zoe|MEMBERSHIP#test"]!!["status"]?.s())
        assertEquals(approvedAt.toString(), fake.items["CLUB#test|MEMBER#alex"]!!["lastWriteAt"]?.s())
        assertEquals(listOf(requesterNotification), store.loadNotifications("zoe"))
        assertTrue(store.loadPushOutbox().any { it.id == requesterOutbox.id })
        assertEquals(JoinRequestStatus.APPROVED, store.loadClub("test")!!.joinRequests.single().request.status)
    }

    @Test
    fun `joinClub with clearPendingJoinRequest deletes the pending request transactionally`() {
        val fake = FakeDynamoClient()
        fake.putRaw(clubRow("test"))
        fake.putRaw(memberRow("test", "alex"))
        fake.putRaw(
            mapOf(
                "PK" to s("CLUB#test"),
                "SK" to s("JOIN_REQUEST#zoe"),
                "entity" to s("JOIN_REQUEST"),
                "userId" to s("zoe"),
                "name" to s("Zoe"),
                "status" to s("PENDING"),
                "requestedAt" to s(start.toString()),
                "version" to n(1),
            ),
        )
        val store = DynamoClubStore(fake.client, tableName)
        val now = start.plusSeconds(120)

        store.joinClub(
            clubId = "test",
            member = MemberRecord(
                id = "zoe",
                name = "Zoe",
                membership = Membership(status = MembershipStatus.ACTIVE, lastWriteAt = now),
            ),
            isNewMember = true,
            notificationWrites = NotificationWrites(),
            clearPendingJoinRequest = true,
        )

        assertFalse(fake.items.containsKey("CLUB#test|JOIN_REQUEST#zoe"))
        assertEquals("ACTIVE", fake.items["CLUB#test|MEMBER#zoe"]!!["membershipStatus"]?.s())
        assertEquals("ACTIVE", fake.items["USER#zoe|MEMBERSHIP#test"]!!["status"]?.s())
        assertTrue(store.loadClub("test")!!.joinRequests.isEmpty())
    }

    private fun memberRow(clubId: String, memberId: String): Map<String, AttributeValue> = mapOf(
        "PK" to s("CLUB#$clubId"),
        "SK" to s("MEMBER#$memberId"),
        "entity" to s("MEMBER"),
        "memberId" to s(memberId),
        "name" to s(memberId.replaceFirstChar { it.uppercase() }),
        "membershipStatus" to s("ACTIVE"),
        "lastWriteAt" to s(start.toString()),
    )

    private fun proposalRow(
        clubId: String,
        proposalId: String,
        kind: String,
        targetId: String? = null,
    ): Map<String, AttributeValue> = buildMap {
        put("PK", s("CLUB#$clubId"))
        put("SK", s("PROPOSAL#$proposalId"))
        put("entity", s("PROPOSAL"))
        put("proposalId", s(proposalId))
        put("kind", s(kind))
        targetId?.let { put("targetId", s(it)) }
        put("outcome", s("PENDING"))
        put("createdBy", s("alex"))
        put("createdAt", s(start.toString()))
        put("updatedAt", s(start.toString()))
        put("version", n(1))
    }

    private fun clubRow(clubId: String): Map<String, AttributeValue> = mapOf(
        "PK" to s("CLUB#$clubId"),
        "SK" to s("META"),
        "entity" to s("CLUB"),
        "clubId" to s(clubId),
        "name" to s("Test Club"),
        "privacy" to s("PRIVATE"),
        "ownerId" to s("alex"),
    )

    private fun clubIndexRow(clubId: String): Map<String, AttributeValue> = mapOf(
        "PK" to s("CLUB_INDEX"),
        "SK" to s("CLUB#$clubId"),
        "entity" to s("CLUB_INDEX"),
        "clubId" to s(clubId),
    )

    private fun bookRow(
        clubId: String,
        bookId: String,
        mediaId: String?,
        totalChapters: Int? = null,
        createdAt: String = start.toString(),
    ): Map<String, AttributeValue> = buildMap {
        put("PK", s("CLUB#$clubId"))
        put("SK", s("BOOK#$bookId"))
        put("entity", s("BOOK"))
        put("bookId", s(bookId))
        mediaId?.let { put("mediaId", s(it)) }
        totalChapters?.let { put("totalChapters", n(it)) }
        put("createdAt", s(createdAt))
    }

    private fun mediaRow(
        mediaId: String,
        title: String = "Dune",
        mediaType: String? = null,
        overview: String? = null,
        provider: String = MediaRecord.PROVIDER_HARDCOVER,
        authors: List<String> = listOf("Frank Herbert"),
    ): Map<String, AttributeValue> = buildMap {
        put("PK", s("MEDIA#$mediaId"))
        put("SK", s("META"))
        put("entity", s("MEDIA"))
        put("mediaId", s(mediaId))
        put("provider", s(provider))
        put("providerId", s(mediaId.substringAfter(':')))
        put("title", s(title))
        put("authors", AttributeValue.builder().l(authors.map { s(it) }).build())
        if (provider == MediaRecord.PROVIDER_HARDCOVER) {
            put("totalPages", n(412))
            put("audioSeconds", n(75600))
            put("releaseYear", n(1965))
            put("coverUrl", s("https://example.com/dune.jpg"))
        } else {
            put("releaseYear", n(1999))
            put("coverUrl", s("https://image.tmdb.org/t/p/w500/fight.jpg"))
        }
        mediaType?.let { put("mediaType", s(it)) }
        overview?.let { put("overview", s(it)) }
        put("fetchedAt", s(start.toString()))
    }

    private fun s(value: String): AttributeValue = AttributeValue.builder().s(value).build()

    private fun n(value: Int): AttributeValue = AttributeValue.builder().n(value.toString()).build()

    private class FakeDynamoClient {
        val items = linkedMapOf<String, MutableMap<String, AttributeValue>>()
        val queries = mutableListOf<QueryRequest>()
        val scans = mutableListOf<ScanRequest>()
        val batchRequests = mutableListOf<BatchGetItemRequest>()
        val batchWriteRequests = mutableListOf<BatchWriteItemRequest>()
        val getRequests = mutableListOf<GetItemRequest>()
        val transactRequests = mutableListOf<TransactWriteItemsRequest>()
        var unprocessedFirstBatch = false
        var unprocessedFirstBatchWrite = false
        var conditionalFailures = 0
        var beforeTransact: (() -> Unit)? = null
        var forcedTransactCancelCode: String? = null

        fun putRaw(item: Map<String, AttributeValue>) {
            items[keyOf(item)] = item.toMutableMap()
        }

        val client: DynamoDbClient = Proxy.newProxyInstance(
            DynamoDbClient::class.java.classLoader,
            arrayOf(DynamoDbClient::class.java),
            InvocationHandler { proxy, method, args ->
                when (method.name) {
                    "query" -> handleQuery(args!![0] as QueryRequest)
                    "putItem" -> handlePut(args!![0] as PutItemRequest)
                    "getItem" -> handleGet(args!![0] as GetItemRequest)
                    "batchGetItem" -> handleBatchGet(args!![0] as BatchGetItemRequest)
                    "batchWriteItem" -> handleBatchWrite(args!![0] as BatchWriteItemRequest)
                    "deleteItem" -> handleDelete(args!![0] as DeleteItemRequest)
                    "scan" -> handleScan(args!![0] as ScanRequest)
                    "transactWriteItems" -> handleTransact(args!![0] as TransactWriteItemsRequest)
                    "updateItem" -> handleUpdateItem(args!![0] as UpdateItemRequest)
                    "serviceName" -> "dynamodb"
                    "close" -> null
                    "toString" -> "FakeDynamoClient"
                    "hashCode" -> System.identityHashCode(proxy)
                    "equals" -> proxy === args?.get(0)
                    else -> throw UnsupportedOperationException(
                        "Unexpected DynamoDbClient method: ${method.name}",
                    )
                }
            },
        ) as DynamoDbClient

        private fun handleTransact(request: TransactWriteItemsRequest): TransactWriteItemsResponse {
            transactRequests += request
            val hook = beforeTransact
            if (hook != null) {
                beforeTransact = null
                hook()
            }
            val forcedCancel = forcedTransactCancelCode
            if (forcedCancel != null) {
                forcedTransactCancelCode = null
                throw cancelled(forcedCancel)
            }
            // Evaluate all conditions before applying any write, mirroring DynamoDB.
            val staged = mutableListOf<() -> Unit>()
            request.transactItems().forEach { item ->
                item.put()?.let { put ->
                    requireUsedExpressionValues(
                        put.conditionExpression(),
                        null,
                        put.expressionAttributeValues(),
                    )
                    val key = keyOf(put.item())
                    if (!conditionHolds(put.conditionExpression(), put.expressionAttributeNames(), put.expressionAttributeValues(), items[key])) {
                        throw cancelled()
                    }
                    staged += { items[key] = put.item().toMutableMap() }
                }
                item.update()?.let { update ->
                    requireUsedExpressionValues(
                        update.conditionExpression(),
                        update.updateExpression(),
                        update.expressionAttributeValues(),
                    )
                    val key = keyOf(update.key())
                    val existing = items[key]?.toMutableMap()
                    if (existing == null ||
                        !conditionHolds(update.conditionExpression(), update.expressionAttributeNames(), update.expressionAttributeValues(), existing)
                    ) {
                        throw cancelled()
                    }
                    val values = update.expressionAttributeValues().orEmpty()
                    val expression = update.updateExpression().orEmpty()
                    val removePart = if (" REMOVE " in expression) {
                        expression.substringAfter(" REMOVE ").trim()
                    } else {
                        null
                    }
                    val setExpression = expression
                        .substringBefore(" REMOVE ")
                        .removePrefix("SET ")
                        .trim()
                    if (setExpression.isNotEmpty()) {
                        setExpression.split(", ").forEach { assignment ->
                            val (rawName, placeholder) = assignment.split(" = ").map { it.trim() }
                            val name = update.expressionAttributeNames()[rawName] ?: rawName
                            val value = values[placeholder]
                                ?: throw IllegalStateException("Missing value $placeholder")
                            existing[name] = value
                        }
                    }
                    removePart?.split(", ")?.forEach { rawName ->
                        val name = update.expressionAttributeNames()[rawName.trim()] ?: rawName.trim()
                        existing.remove(name)
                    }
                    staged += { items[key] = existing }
                }
                item.conditionCheck()?.let { check ->
                    requireUsedExpressionValues(
                        check.conditionExpression(),
                        null,
                        check.expressionAttributeValues(),
                    )
                    val key = keyOf(check.key())
                    if (!conditionHolds(check.conditionExpression(), check.expressionAttributeNames(), check.expressionAttributeValues(), items[key])) {
                        throw cancelled()
                    }
                }
                item.delete()?.let { delete ->
                    requireUsedExpressionValues(
                        delete.conditionExpression(),
                        null,
                        delete.expressionAttributeValues(),
                    )
                    val key = keyOf(delete.key())
                    if (!conditionHolds(
                            delete.conditionExpression(),
                            delete.expressionAttributeNames(),
                            delete.expressionAttributeValues(),
                            items[key],
                        )
                    ) {
                        throw cancelled()
                    }
                    staged += { items.remove(key) }
                }
            }
            staged.forEach { it() }
            return TransactWriteItemsResponse.builder().build()
        }

        private fun conditionHolds(
            expression: String?,
            names: Map<String, String>?,
            values: Map<String, AttributeValue>?,
            existing: Map<String, AttributeValue>?,
        ): Boolean {
            if (expression.isNullOrBlank()) return true
            val parts = expression.split(" AND ").map { it.trim() }
            return parts.all { part ->
                when {
                    part == "attribute_exists(PK)" -> existing != null
                    part == "attribute_not_exists(PK)" -> existing == null
                    part.startsWith("attribute_exists(") -> {
                        val attr = part.removePrefix("attribute_exists(").removeSuffix(")")
                        existing?.containsKey(attr) == true
                    }
                    part.startsWith("attribute_not_exists(") -> {
                        val attr = part.removePrefix("attribute_not_exists(").removeSuffix(")")
                        existing?.containsKey(attr) != true
                    }
                    part.contains(" <> ") -> {
                        val (rawName, placeholder) = part.split(" <> ").map { it.trim() }
                        val name = names?.get(rawName) ?: rawName
                        val forbidden = values?.get(placeholder)?.s()
                        existing != null && forbidden != null && existing[name]?.s() != forbidden
                    }
                    part.contains(" < ") -> {
                        val (rawName, placeholder) = part.split(" < ").map { it.trim() }
                        val name = names?.get(rawName) ?: rawName
                        val expected = values?.get(placeholder)?.n()?.toLongOrNull()
                        val actual = existing?.get(name)?.n()?.toLongOrNull()
                        actual != null && expected != null && actual < expected
                    }
                    part.contains(" = ") -> {
                        val (rawName, placeholder) = part.split(" = ").map { it.trim() }
                        val name = names?.get(rawName) ?: rawName
                        val expected = values?.get(placeholder)
                        existing != null && expected != null &&
                            existing[name]?.s() == expected.s() &&
                            existing[name]?.n() == expected.n()
                    }
                    else -> throw IllegalStateException("Unsupported condition: $part")
                }
            }
        }

        private fun cancelled(code: String = "ConditionalCheckFailed"): TransactionCanceledException =
            TransactionCanceledException.builder()
                .message("Transaction cancelled")
                .cancellationReasons(listOf(CancellationReason.builder().code(code).build()))
                .build()

        private fun handleQuery(request: QueryRequest): QueryResponse {
            queries += request
            val values = request.expressionAttributeValues()
            val pk = values[":pk"]?.s()
            val keyCondition = request.keyConditionExpression()
            val matched = items.values
                .filter { it["PK"]?.s() == pk }
                .filter { item ->
                    when {
                        "BETWEEN" in keyCondition -> {
                            val sk = item["SK"]?.s().orEmpty()
                            sk >= values[":lower"]?.s().orEmpty() &&
                                sk <= values[":upper"]?.s().orEmpty()
                        }
                        "begins_with(SK" in keyCondition -> {
                            item["SK"]?.s()?.startsWith(values[":prefix"]?.s().orEmpty()) == true
                        }
                        else -> true
                    }
                }
                .map { it.toMap() }
            return QueryResponse.builder()
                .items(matched)
                .count(matched.size)
                .build()
        }

        private fun handlePut(request: PutItemRequest): PutItemResponse {
            val key = keyOf(request.item())
            if (request.conditionExpression()?.contains("attribute_not_exists") == true &&
                key in items
            ) {
                conditionalFailures += 1
                throw ConditionalCheckFailedException.builder()
                    .message("The conditional request failed")
                    .build()
            }
            items[key] = request.item().toMutableMap()
            return PutItemResponse.builder().build()
        }

        private fun handleUpdateItem(request: UpdateItemRequest): UpdateItemResponse {
            requireUsedExpressionValues(
                request.conditionExpression(),
                request.updateExpression(),
                request.expressionAttributeValues(),
            )
            val key = keyOf(request.key())
            val existing = items[key]?.toMutableMap()
            if (existing == null ||
                !conditionHolds(
                    request.conditionExpression(),
                    request.expressionAttributeNames(),
                    request.expressionAttributeValues(),
                    existing,
                )
            ) {
                throw ConditionalCheckFailedException.builder()
                    .message("The conditional request failed")
                    .build()
            }
            val values = request.expressionAttributeValues().orEmpty()
            val expression = request.updateExpression().orEmpty().removePrefix("SET ").trim()
            expression.split(", ").forEach { assignment ->
                val (rawName, placeholder) = assignment.split(" = ").map { it.trim() }
                val name = request.expressionAttributeNames()[rawName] ?: rawName
                existing[name] = values[placeholder]
                    ?: throw IllegalStateException("Missing value $placeholder")
            }
            items[key] = existing
            return UpdateItemResponse.builder().build()
        }

        private fun requireUsedExpressionValues(
            conditionExpression: String?,
            updateExpression: String?,
            values: Map<String, AttributeValue>?,
        ) {
            if (values.isNullOrEmpty()) return
            val expressions = listOfNotNull(conditionExpression, updateExpression)
            val unused = values.keys.filterNot { placeholder ->
                expressions.any { expressionUsesPlaceholder(it, placeholder) }
            }
            if (unused.isNotEmpty()) {
                throw DynamoDbException.builder()
                    .message(
                        "Value provided in ExpressionAttributeValues unused in expressions: " +
                            "keys: {${unused.joinToString(", ")}}",
                    )
                    .build()
            }
        }

        private fun expressionUsesPlaceholder(expression: String, placeholder: String): Boolean {
            var index = expression.indexOf(placeholder)
            while (index >= 0) {
                val end = index + placeholder.length
                if (end >= expression.length || (!expression[end].isLetterOrDigit() && expression[end] != '_')) {
                    return true
                }
                index = expression.indexOf(placeholder, index + 1)
            }
            return false
        }

        private fun handleGet(request: GetItemRequest): GetItemResponse {
            getRequests += request
            val found = items[keyOf(request.key())]
            return GetItemResponse.builder()
                .item(found?.toMap() ?: emptyMap())
                .build()
        }

        private fun handleDelete(request: DeleteItemRequest): DeleteItemResponse {
            items.remove(keyOf(request.key()))
            return DeleteItemResponse.builder().build()
        }

        private fun handleScan(request: ScanRequest): ScanResponse {
            scans += request
            val values = request.expressionAttributeValues().orEmpty()
            val filter = request.filterExpression().orEmpty()
            val matched = items.values
                .filter { item ->
                    filter.split(" AND ").map { it.trim() }.all { part ->
                        when {
                            part.startsWith("begins_with(PK, ") -> {
                                val placeholder = part.substringAfter(", ").removeSuffix(")")
                                item["PK"]?.s()?.startsWith(values[placeholder]?.s().orEmpty()) == true
                            }
                            part.contains(" = ") -> {
                                val (attr, placeholder) = part.split(" = ").map { it.trim() }
                                item[attr]?.s() == values[placeholder]?.s()
                            }
                            else -> false
                        }
                    }
                }
                .map { it.toMap() }
            return ScanResponse.builder()
                .items(matched)
                .count(matched.size)
                .build()
        }

        private fun handleBatchGet(request: BatchGetItemRequest): BatchGetItemResponse {
            batchRequests += request
            val table = request.requestItems().keys.single()
            val keys = request.requestItems().getValue(table).keys()
            if (unprocessedFirstBatch) {
                unprocessedFirstBatch = false
                return BatchGetItemResponse.builder()
                    .responses(emptyMap())
                    .unprocessedKeys(
                        mapOf(
                            table to KeysAndAttributes.builder()
                                .keys(keys)
                                .consistentRead(true)
                                .build(),
                        ),
                    )
                    .build()
            }
            val found = keys.mapNotNull { key -> items[keyOf(key)]?.toMap() }
            return BatchGetItemResponse.builder()
                .responses(mapOf(table to found))
                .unprocessedKeys(emptyMap())
                .build()
        }

        private fun handleBatchWrite(request: BatchWriteItemRequest): BatchWriteItemResponse {
            batchWriteRequests += request
            val table = request.requestItems().keys.single()
            val writes = request.requestItems().getValue(table)
            if (unprocessedFirstBatchWrite) {
                unprocessedFirstBatchWrite = false
                return BatchWriteItemResponse.builder()
                    .unprocessedItems(mapOf(table to writes))
                    .build()
            }
            writes.forEach { write ->
                write.putRequest()?.let { put ->
                    items[keyOf(put.item())] = put.item().toMutableMap()
                } ?: throw UnsupportedOperationException("Only PutRequest is supported")
            }
            return BatchWriteItemResponse.builder()
                .unprocessedItems(emptyMap())
                .build()
        }

        private fun keyOf(item: Map<String, AttributeValue>): String =
            "${item["PK"]?.s().orEmpty()}|${item["SK"]?.s().orEmpty()}"
    }
}
