package com.flo.mediaclub.domain

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.format.DateTimeParseException

/**
 * Lifecycle of a meeting. Meetings start ACTIVE; canceling is terminal and
 * keeps the meeting visible with CANCELED state. A member who cannot attend a
 * meeting (or a recurring occurrence) responds NO to the RSVP instead of
 * skipping the meeting itself.
 */
enum class MeetingStatus { ACTIVE, CANCELED }

/**
 * RSVP is strictly yes or no. No response is represented by the absence of an
 * RSVP row, never by a third value.
 */
enum class Rsvp { YES, NO }

/**
 * A club-owned meeting. One-off meetings are stored as their own row; recurring
 * series occurrences are computed from the series and only get a row here once
 * a member changes something from the default (RSVP, linked media, date, or
 * cancel). Meetings have no owner column; [bookId] optionally links the
 * meeting to a club item (a book in this slice) and is stored so future item
 * removal can cascade to linked meetings.
 */
data class Meeting(
    val id: String,
    /** Start time in UTC. Clients display it in the device's local timezone. */
    val startsAt: Instant,
    val bookId: String? = null,
    val status: MeetingStatus = MeetingStatus.ACTIVE,
    val createdAt: Instant,
    val updatedAt: Instant = createdAt,
    /** Non-null when this row is a materialized occurrence of a recurring series. */
    val seriesId: String? = null,
    /** The series slot this occurrence overrides (its original scheduled instant). */
    val occurrenceSlot: Instant? = null,
    /** The member whose turn it is to pick the media for this occurrence. */
    val pickerId: String? = null,
    /**
     * False for a date-only meeting. A date-only one-off meeting stores its
     * calendar date as 00:00 UTC in [startsAt].
     */
    val hasTime: Boolean = true,
)

/** Rules for one-off meeting schedule, status transitions, and activity reset. */
object Meetings {
    /**
     * Parses a required ISO-8601 UTC timestamp; invalid or missing is rejected.
     * Date-only meetings ([hasTime] = false) must be midnight UTC so the date
     * does not shift between timezones.
     */
    fun parseStartsAt(
        raw: String?,
        hasTime: Boolean = true,
        seriesOccurrence: Boolean = false,
    ): Instant {
        val value = raw?.trim().orEmpty()
        require(value.isNotEmpty()) { "startsAt is required" }
        val instant = try {
            Instant.parse(value)
        } catch (e: DateTimeParseException) {
            throw IllegalArgumentException("startsAt must be an ISO-8601 UTC timestamp")
        }
        if (!hasTime && !seriesOccurrence) {
            val utc = instant.atZone(ZoneOffset.UTC)
            require(utc.toLocalTime() == LocalTime.MIDNIGHT) {
                "startsAt for a date-only meeting must be midnight UTC"
            }
        }
        return instant
    }

    /**
     * Normalizes an optional linked book id. Absent/null means unlinked; an
     * explicit blank string is invalid rather than silently unlinked.
     */
    fun normalizeBookId(raw: String?): String? {
        if (raw == null) return null
        val trimmed = raw.trim()
        require(trimmed.isNotEmpty()) { "bookId must not be blank" }
        return trimmed
    }

    /** Creates a new ACTIVE one-off meeting. */
    fun create(
        id: String,
        rawStartsAt: String?,
        rawBookId: String?,
        now: Instant,
        hasTime: Boolean = true,
    ): Meeting {
        require(id.isNotBlank()) { "Meeting id is required" }
        return Meeting(
            id = id,
            startsAt = parseStartsAt(rawStartsAt, hasTime),
            bookId = normalizeBookId(rawBookId),
            status = MeetingStatus.ACTIVE,
            createdAt = now,
            updatedAt = now,
            hasTime = hasTime,
        )
    }

    /**
     * Replaces the schedule and optional link. Canceled meetings are terminal
     * and cannot be edited. Editing never refreshes item activity, whether it
     * adds, changes, or removes a link.
     */
    fun edit(
        meeting: Meeting,
        rawStartsAt: String?,
        rawBookId: String?,
        now: Instant,
        hasTime: Boolean = meeting.hasTime,
    ): Meeting {
        require(meeting.status != MeetingStatus.CANCELED) {
            "Canceled meetings cannot be edited"
        }
        return meeting.copy(
            startsAt = parseStartsAt(
                rawStartsAt,
                hasTime = hasTime,
                seriesOccurrence = meeting.seriesId != null,
            ),
            bookId = normalizeBookId(rawBookId),
            updatedAt = now,
            hasTime = hasTime,
        )
    }

    /**
     * Cancels a meeting. Cancel is terminal and idempotent; the meeting stays
     * visible with CANCELED state. Canceled meetings cannot be edited or given
     * RSVPs.
     */
    fun cancel(meeting: Meeting, now: Instant): Meeting =
        meeting.copy(status = MeetingStatus.CANCELED, updatedAt = now)

    /** True when the meeting accepts edits and RSVPs. */
    fun isWritable(meeting: Meeting): Boolean = meeting.status != MeetingStatus.CANCELED

    /**
     * Creation-time linked-item activity rule: creating a meeting linked to an
     * item refreshes that item's window to seven days and revives stale items.
     * An unlinked meeting returns null so nothing is refreshed.
     */
    fun activityOnCreate(
        linkedBookId: String?,
        current: ItemActivity,
        now: Instant,
    ): ItemActivity? = if (linkedBookId != null) current.refreshed(now) else null

    /**
     * Edits never refresh item activity, including adding or changing a link;
     * the original creation-time reset (if any) stands and is never rewound.
     */
    fun activityOnEdit(linkedBookId: String?): ItemActivity? = null
}

/** Strict RSVP rules: only YES/NO, and clearing removes the response. */
object Rsvps {
    /** Parses a wire value; null/absent means no response. Anything else is invalid. */
    fun parse(raw: String?): Rsvp? = when (raw) {
        null -> null
        Rsvp.YES.name -> Rsvp.YES
        Rsvp.NO.name -> Rsvp.NO
        else -> throw IllegalArgumentException("RSVP must be YES or NO")
    }

    /**
     * Applies a set, change, or clear to the member's single RSVP row. A null
     * [next] clears the response so absence is normal again.
     */
    fun apply(current: Rsvp?, next: Rsvp?): Rsvp? = next
}
