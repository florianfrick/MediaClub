package com.flo.mediaclub.backend

import com.amazonaws.services.lambda.runtime.Context
import com.amazonaws.services.lambda.runtime.RequestHandler
import com.flo.mediaclub.domain.COMPLETION_FOLLOW_UP_DELAY
import com.flo.mediaclub.domain.ItemSharing
import com.flo.mediaclub.domain.MEETING_REMINDER_LEAD
import com.flo.mediaclub.domain.MeetingStatus
import com.flo.mediaclub.domain.MembershipStatus
import com.flo.mediaclub.domain.NotificationKind
import com.flo.mediaclub.domain.NotificationPreferences
import com.flo.mediaclub.domain.Questions
import com.flo.mediaclub.domain.Recurrence
import com.flo.mediaclub.domain.Rsvp
import com.flo.mediaclub.domain.SYSTEM_ACTOR_ID
import java.time.Clock
import java.time.Instant
import java.util.UUID

/**
 * Scheduled notification sweep, run by its own Lambda on a 15-minute schedule.
 *
 * - `MEETING_REMINDER`: active members without an RSVP for occurrences starting
 *   within the next 24 hours (including projected recurring occurrences).
 * - `YOUR_TURN_TO_PICK`: the assigned picker of each upcoming occurrence within
 *   the same 24-hour window.
 * - `COMPLETION_FOLLOW_UP`: opted-in active members whose latest completion is
 *   at least 24 hours old and who still lack a rating or have applicable
 *   questions unanswered.
 *
 * Each notification is deduplicated by a stable key in its store row, written
 * atomically with its push outbox row, and respects per-member preferences.
 */
class ScheduledNotificationsProcessor(
    private val store: ClubStore,
    private val clock: Clock = Clock.systemUTC(),
) {
    fun process(): Int {
        val now = clock.instant()
        val windowEnd = now.plus(MEETING_REMINDER_LEAD)
        val followUpCutoff = now.minus(COMPLETION_FOLLOW_UP_DELAY)
        var created = 0
        store.loadAllClubs().forEach { club ->
            val records = store.loadClub(club.id) ?: return@forEach
            created += processClub(records, now, windowEnd, followUpCutoff)
        }
        return created
    }

    private fun processClub(
        records: ClubRecords,
        now: Instant,
        windowEnd: Instant,
        followUpCutoff: Instant,
    ): Int {
        val activeMembers = records.members.filter {
            it.membership.status == MembershipStatus.ACTIVE
        }
        if (activeMembers.isEmpty()) return 0
        val activeById = activeMembers.associateBy { it.id }
        val preferences = store.loadNotificationPreferencesFor(activeMembers.map { it.id })
        var created = 0

        val rsvpsByMeeting = records.rsvps
            .groupBy({ it.meetingId }, { it.memberId })
            .mapValues { (_, memberIds) -> memberIds.toSet() }
        upcomingOccurrences(records, now, windowEnd).forEach { occurrence ->
            val rsvped = rsvpsByMeeting[occurrence.id].orEmpty()
            activeMembers.forEach { member ->
                if (
                    preferences.allows(member.id, NotificationKind.MEETING_REMINDER) &&
                    member.id !in rsvped &&
                    emit(
                        records = records,
                        kind = NotificationKind.MEETING_REMINDER,
                        userId = member.id,
                        bookId = occurrence.bookId,
                        meetingId = occurrence.id,
                        dedupeKey = "MEETING_REMINDER:${records.club.id}:${occurrence.id}:${member.id}",
                        now = now,
                    )
                ) {
                    created += 1
                }
            }
            val picker = occurrence.pickerId?.let(activeById::get)
            if (
                picker != null &&
                preferences.allows(picker.id, NotificationKind.YOUR_TURN_TO_PICK) &&
                emit(
                    records = records,
                    kind = NotificationKind.YOUR_TURN_TO_PICK,
                    userId = picker.id,
                    bookId = occurrence.bookId,
                    meetingId = occurrence.id,
                    dedupeKey = "YOUR_TURN_TO_PICK:${records.club.id}:${occurrence.id}:${picker.id}",
                    now = now,
                )
            ) {
                created += 1
            }
        }

        val booksById = records.books.associateBy { it.id }
        val defaultDeleted = records.questions.any {
            it.id == Questions.DEFAULT_QUESTION_ID && it.archivedAt != null
        }
        val clubQuestions = (if (defaultDeleted) emptyList() else listOf(Questions.defaultQuestion)) +
            records.questions.filter { !it.default && it.archivedAt == null }
        records.participations.forEach { record ->
            val member = activeById[record.memberId] ?: return@forEach
            val participation = record.participation
            if (!participation.completed) return@forEach
            val book = booksById[record.bookId] ?: return@forEach
            val completedAt = participation.completedAt ?: return@forEach
            if (completedAt.isAfter(followUpCutoff)) return@forEach
            if (!ItemSharing.sharesWithClub(member.membership, record.share, participation)) {
                return@forEach
            }
            if (!preferences.allows(member.id, NotificationKind.COMPLETION_FOLLOW_UP)) {
                return@forEach
            }
            val applicable = Questions.applicable(clubQuestions, book.id, book.mediaType)
            val needsFollowUp = participation.rating == null ||
                Questions.needsAnswer(applicable, participation)
            if (!needsFollowUp) return@forEach
            if (
                emit(
                    records = records,
                    kind = NotificationKind.COMPLETION_FOLLOW_UP,
                    userId = member.id,
                    bookId = book.id,
                    meetingId = null,
                    dedupeKey = "COMPLETION_FOLLOW_UP:${records.club.id}:${member.id}:${book.id}",
                    now = now,
                )
            ) {
                created += 1
            }
        }
        return created
    }

    private data class ScheduledOccurrence(
        val id: String,
        val startsAt: Instant,
        val pickerId: String?,
        val bookId: String?,
    )

    private fun upcomingOccurrences(
        records: ClubRecords,
        now: Instant,
        windowEnd: Instant,
    ): List<ScheduledOccurrence> {
        val noRsvps = records.rsvps
            .filter { it.response == Rsvp.NO }
            .groupBy({ it.meetingId }, { it.memberId })
            .mapValues { (_, memberIds) -> memberIds.toSet() }
        val seriesIds = records.series.map { it.series.id }.toSet()
        val result = mutableListOf<ScheduledOccurrence>()
        records.series.forEach { seriesRecord ->
            val series = seriesRecord.series
            val stored = records.meetings
                .filter { it.meeting.seriesId == series.id }
                .map { it.meeting }
            Recurrence.projectRange(series, stored, now, now, windowEnd, noRsvps)
                .forEach { occurrence ->
                    if (
                        occurrence.status == MeetingStatus.ACTIVE &&
                        occurrence.startsAt.isAfter(now) &&
                        !occurrence.startsAt.isAfter(windowEnd)
                    ) {
                        result += ScheduledOccurrence(
                            id = occurrence.id,
                            startsAt = occurrence.startsAt,
                            pickerId = occurrence.pickerId,
                            bookId = occurrence.stored?.bookId,
                        )
                    }
                }
        }
        records.meetings.forEach { record ->
            val meeting = record.meeting
            val coveredBySeries = meeting.seriesId != null && meeting.seriesId in seriesIds
            if (
                !coveredBySeries &&
                meeting.status == MeetingStatus.ACTIVE &&
                meeting.startsAt.isAfter(now) &&
                !meeting.startsAt.isAfter(windowEnd)
            ) {
                result += ScheduledOccurrence(
                    id = meeting.id,
                    startsAt = meeting.startsAt,
                    pickerId = meeting.pickerId,
                    bookId = meeting.bookId,
                )
            }
        }
        return result
            .distinctBy { it.id }
            .sortedWith(compareBy({ it.startsAt }, { it.id }))
    }

    private fun Map<String, NotificationPreferences>.allows(
        userId: String,
        kind: NotificationKind,
    ): Boolean = (this[userId] ?: NotificationPreferences()).allows(kind)

    private fun emit(
        records: ClubRecords,
        kind: NotificationKind,
        userId: String,
        bookId: String?,
        meetingId: String?,
        dedupeKey: String,
        now: Instant,
    ): Boolean {
        val notificationId = "notification-${UUID.randomUUID()}"
        val notification = NotificationRecord(
            userId = userId,
            id = notificationId,
            clubId = records.club.id,
            kind = kind,
            actorId = SYSTEM_ACTOR_ID,
            bookId = bookId,
            meetingId = meetingId,
            createdAt = now,
            dedupeKey = dedupeKey,
        )
        val outbox = PushOutboxRecord(
            id = "push-${UUID.randomUUID()}",
            notificationId = notificationId,
            userId = userId,
            clubId = records.club.id,
            kind = kind,
            actorId = SYSTEM_ACTOR_ID,
            bookId = bookId,
            meetingId = meetingId,
            createdAt = now,
        )
        return store.createScheduledNotification(notification, outbox)
    }
}

/** Scheduled (every 15 minutes) Lambda entry point for the notification sweep. */
class ScheduledNotificationHandler : RequestHandler<Map<String, Any>, Unit> {
    private val config = BackendConfig.fromEnv(localDefaults = false)
    private val store by lazy {
        DynamoClubStore(DynamoSetup.createClient(config), config.tableName)
    }

    override fun handleRequest(input: Map<String, Any>?, context: Context?) {
        try {
            ScheduledNotificationsProcessor(store, Clock.systemUTC()).process()
        } catch (e: Exception) {
            context?.logger?.log("Scheduled notification sweep failed: ${e.stackTraceToString()}")
            throw e
        }
    }
}
