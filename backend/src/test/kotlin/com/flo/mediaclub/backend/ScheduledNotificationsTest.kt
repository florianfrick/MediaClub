package com.flo.mediaclub.backend

import com.flo.mediaclub.domain.ItemActivity
import com.flo.mediaclub.domain.NotificationKind
import com.flo.mediaclub.domain.NotificationPreferences
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import com.flo.mediaclub.domain.Rating
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class ScheduledNotificationsTest {
    private class FakeClock(var now: Instant) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
        override fun instant(): Instant = now
    }

    private class FakeSender : PushSender {
        val messages = mutableListOf<PushMessage>()

        override fun send(message: PushMessage): PushSendResult {
            messages += message
            return PushSendResult.Sent
        }
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val start = Instant.parse("2026-03-01T18:35:00Z")

    private fun setupSeed(): Triple<InMemoryClubStore, FakeClock, ClubApi> {
        val store = InMemoryClubStore()
        DevSeed.seed(store, start)
        val clock = FakeClock(start)
        return Triple(store, clock, ClubApi(store, clock))
    }

    private fun seedCompletionStore(
        completedAt: Instant?,
        completed: Boolean = true,
        rating: Double? = null,
        answers: Map<String, String> = emptyMap(),
        questions: List<com.flo.mediaclub.domain.Question> = emptyList(),
    ): Pair<InMemoryClubStore, FakeClock> {
        val store = InMemoryClubStore()
        store.seedClub(
            club = ClubRecord("test", "Test Club"),
            members = listOf(
                MemberRecord(
                    id = "alex",
                    name = "Alex",
                    membership = com.flo.mediaclub.domain.Membership(
                        lastWriteAt = start,
                    ),
                ),
            ),
            books = listOf(
                BookRecord(
                    id = "book-1",
                    mediaId = "hardcover:1",
                    title = "Test Book",
                    authors = listOf("Author"),
                    activity = ItemActivity(lastActivityAt = start, window = Duration.ofDays(30)),
                    createdAt = start,
                ),
            ),
            participations = listOf(
                ParticipationRecord(
                    bookId = "book-1",
                    memberId = "alex",
                    participation = Participation(
                        progress = Progress.Tracked(ProgressMethod.PAGES, 100, 100),
                        completed = completed,
                        completedAt = completedAt,
                        rating = rating?.let { Rating.of(it) },
                        answers = answers,
                    ),
                    version = 1,
                ),
            ),
            meetings = emptyList(),
            rsvps = emptyList(),
            series = emptyList(),
            proposals = emptyList(),
            questions = questions,
        )
        return store to FakeClock(start)
    }

    @Test
    fun `meeting reminders skip members with an rsvp and are deduplicated`() {
        val (store, clock, api) = setupSeed()
        val created = api.handle(
            ApiRequest(
                method = "POST",
                path = "/clubs/book-club/meetings",
                body = """{"startsAt":"2026-03-02T18:00:00Z","bookId":"book-1"}""",
                authenticatedUserId = "alex",
            ),
        )
        assertEquals(201, created.status)
        val meetingId = store.loadClub("book-club")!!.meetings.single().meeting.id
        assertEquals(
            200,
            api.handle(
                ApiRequest(
                    method = "PUT",
                    path = "/clubs/book-club/meetings/$meetingId/rsvp",
                    body = """{"response":"YES"}""",
                    authenticatedUserId = "maya",
                ),
            ).status,
        )
        store.registerDeviceToken("alex", "token-alex", "ANDROID", start)

        clock.now = start.plus(Duration.ofHours(1))
        assertEquals(2, ScheduledNotificationsProcessor(store, clock).process())
        val alexReminder = store.loadNotifications("alex")
            .single { it.kind == NotificationKind.MEETING_REMINDER }
        assertEquals("system", alexReminder.actorId)
        assertEquals(meetingId, alexReminder.meetingId)
        assertEquals("book-1", alexReminder.bookId)
        assertEquals(
            1,
            store.loadNotifications("sam").count { it.kind == NotificationKind.MEETING_REMINDER },
        )
        assertTrue(
            store.loadNotifications("maya").none { it.kind == NotificationKind.MEETING_REMINDER },
        )
        assertEquals(0, ScheduledNotificationsProcessor(store, clock).process())

        val notifications = json.decodeFromString(
            NotificationsResponse.serializer(),
            api.handle(
                ApiRequest(
                    method = "GET",
                    path = "/notifications",
                    authenticatedUserId = "alex",
                ),
            ).body,
        ).notifications
        val rendered = notifications.single { it.id == alexReminder.id }
        assertEquals("system", rendered.actorId)
        assertEquals("book-1", rendered.bookId)
        assertEquals("The Left Hand of Darkness", rendered.bookTitle)
        assertEquals("2026-03-02T18:00:00Z", rendered.meetingStartsAt)
        assertFalse(rendered.read)

        val sender = FakeSender()
        PushOutboxProcessor(store, sender, clock).process()
        val push = sender.messages.single {
            it.data["kind"] == NotificationKind.MEETING_REMINDER.name &&
                it.token == "token-alex"
        }
        assertEquals("Book Club", push.title)
        assertEquals(
            "Upcoming meeting for \"The Left Hand of Darkness\" in Book Club",
            push.body,
        )
        assertEquals(meetingId, push.data["meetingId"])
        assertEquals("book-1", push.data["bookId"])
    }

    @Test
    fun `projected series occurrence notifies active members and its picker without materializing`() {
        val (store, clock, api) = setupSeed()
        val created = api.handle(
            ApiRequest(
                method = "POST",
                path = "/clubs/book-club/series",
                body = """
                    {"startDate":"2026-03-02","frequency":"WEEKLY","localTime":"18:00",
                     "timeZone":"UTC","rotation":["alex","maya"]}
                """.trimIndent(),
                authenticatedUserId = "alex",
            ),
        )
        assertEquals(201, created.status)
        clock.now = start.plus(Duration.ofHours(2))

        assertEquals(4, ScheduledNotificationsProcessor(store, clock).process())
        assertTrue(store.loadClub("book-club")!!.meetings.isEmpty())
        val alexNotifications = store.loadNotifications("alex")
        val reminder = alexNotifications.single { it.kind == NotificationKind.MEETING_REMINDER }
        val picker = alexNotifications.single { it.kind == NotificationKind.YOUR_TURN_TO_PICK }
        assertEquals(reminder.meetingId, picker.meetingId)
        assertTrue(reminder.meetingId!!.startsWith("meeting-"))
        assertTrue(reminder.meetingId!!.endsWith("-20260302"))
        assertEquals(
            1,
            store.loadNotifications("maya").count { it.kind == NotificationKind.MEETING_REMINDER },
        )
        assertEquals(
            0,
            store.loadNotifications("maya").count { it.kind == NotificationKind.YOUR_TURN_TO_PICK },
        )
        assertEquals(
            1,
            store.loadNotifications("sam").count { it.kind == NotificationKind.MEETING_REMINDER },
        )
        assertEquals(0, ScheduledNotificationsProcessor(store, clock).process())

        val rendered = json.decodeFromString(
            NotificationsResponse.serializer(),
            api.handle(
                ApiRequest(
                    method = "GET",
                    path = "/notifications",
                    authenticatedUserId = "alex",
                ),
            ).body,
        ).notifications.single { it.id == picker.id }
        assertEquals("system", rendered.actorId)
        assertEquals("2026-03-02T18:00:00Z", rendered.meetingStartsAt)
        assertEquals("UTC", rendered.meetingTimeZone)
        assertEquals(true, rendered.meetingHasTime)
    }

    @Test
    fun `completion follow-up fires once after 24 hours only when opted in and data is missing`() {
        val (store, clock) = seedCompletionStore(
            completedAt = start.minus(Duration.ofHours(25)),
        )
        store.saveNotificationPreferences(
            "alex",
            NotificationPreferences(setOf(NotificationKind.COMPLETION_FOLLOW_UP)),
        )
        store.registerDeviceToken("alex", "token-alex", "ANDROID", start)

        assertEquals(1, ScheduledNotificationsProcessor(store, clock).process())
        val prompt = store.loadNotifications("alex").single()
        assertEquals(NotificationKind.COMPLETION_FOLLOW_UP, prompt.kind)
        assertEquals("system", prompt.actorId)
        assertEquals("book-1", prompt.bookId)
        assertEquals(0, ScheduledNotificationsProcessor(store, clock).process())

        val sender = FakeSender()
        PushOutboxProcessor(store, sender, clock).process()
        assertEquals(
            "How was \"Test Book\"? Add a rating or answer questions in Test Club",
            sender.messages.single().body,
        )
    }

    @Test
    fun `completion follow-up waits 24 hours and is off by default`() {
        val (recentStore, recentClock) = seedCompletionStore(
            completedAt = start.minus(Duration.ofHours(23)),
        )
        recentStore.saveNotificationPreferences(
            "alex",
            NotificationPreferences(setOf(NotificationKind.COMPLETION_FOLLOW_UP)),
        )
        assertEquals(0, ScheduledNotificationsProcessor(recentStore, recentClock).process())
        recentClock.now = start.plus(Duration.ofHours(2))
        assertEquals(1, ScheduledNotificationsProcessor(recentStore, recentClock).process())

        val (defaultStore, defaultClock) = seedCompletionStore(
            completedAt = start.minus(Duration.ofHours(25)),
        )
        assertEquals(0, ScheduledNotificationsProcessor(defaultStore, defaultClock).process())
        assertTrue(defaultStore.loadNotifications("alex").isEmpty())
    }

    @Test
    fun `completion follow-up skips rated and fully answered items`() {
        val (store, clock) = seedCompletionStore(
            completedAt = start.minus(Duration.ofHours(25)),
            rating = 8.5,
            answers = mapOf("default-one-word-review" to "Great"),
        )
        store.saveNotificationPreferences(
            "alex",
            NotificationPreferences(setOf(NotificationKind.COMPLETION_FOLLOW_UP)),
        )

        assertEquals(0, ScheduledNotificationsProcessor(store, clock).process())
        assertTrue(store.loadNotifications("alex").isEmpty())
    }

    @Test
    fun `completion follow-up ignores a deleted default question`() {
        val (store, clock) = seedCompletionStore(
            completedAt = start.minus(Duration.ofHours(25)),
            rating = 8.5,
            questions = listOf(
                com.flo.mediaclub.domain.Questions.defaultQuestion.copy(archivedAt = start),
            ),
        )
        store.saveNotificationPreferences(
            "alex",
            NotificationPreferences(setOf(NotificationKind.COMPLETION_FOLLOW_UP)),
        )

        assertEquals(0, ScheduledNotificationsProcessor(store, clock).process())
        assertTrue(store.loadNotifications("alex").isEmpty())
    }
}
