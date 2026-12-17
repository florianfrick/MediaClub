package com.flo.mediaclub.domain

import java.time.Instant
import java.time.format.DateTimeParseException

/**
 * Lifecycle of a one-off meeting. Skipping is reversible (SKIPPED -> ACTIVE);
 * canceling is terminal and keeps the meeting visible with CANCELED state.
 */
enum class MeetingStatus { ACTIVE, SKIPPED, CANCELED }

/**
 * RSVP is strictly yes or no. No response is represented by the absence of an
 * RSVP row, never by a third value.
 */
enum class Rsvp { YES, NO }

/**
 * A one-off club meeting. Meetings are club-owned and have no owner column;
 * [bookId] optionally links the meeting to a club item (a book in this slice)
 * and is stored so future item removal can cascade to linked meetings.
 */
data class Meeting(
    val id: String,
    /** Start time in UTC. Clients display it in the device's local timezone. */
    val startsAt: Instant,
    val bookId: String? = null,
    val status: MeetingStatus = MeetingStatus.ACTIVE,
    val createdAt: Instant,
    val updatedAt: Instant = createdAt,
)

/** Rules for one-off meeting schedule, status transitions, and activity reset. */
object Meetings {
    /** Parses a required ISO-8601 UTC timestamp; invalid or missing is rejected. */
    fun parseStartsAt(raw: String?): Instant {
        val value = raw?.trim().orEmpty()
        require(value.isNotEmpty()) { "startsAt is required" }
        return try {
            Instant.parse(value)
        } catch (e: DateTimeParseException) {
            throw IllegalArgumentException("startsAt must be an ISO-8601 UTC timestamp")
        }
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
    ): Meeting {
        require(id.isNotBlank()) { "Meeting id is required" }
        return Meeting(
            id = id,
            startsAt = parseStartsAt(rawStartsAt),
            bookId = normalizeBookId(rawBookId),
            status = MeetingStatus.ACTIVE,
            createdAt = now,
            updatedAt = now,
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
    ): Meeting {
        require(meeting.status != MeetingStatus.CANCELED) {
            "Canceled meetings cannot be edited"
        }
        return meeting.copy(
            startsAt = parseStartsAt(rawStartsAt),
            bookId = normalizeBookId(rawBookId),
            updatedAt = now,
        )
    }

    /**
     * Skips or un-skips a meeting. Skipping is reversible and the meeting stays
     * visible with SKIPPED state; canceling cannot be undone.
     */
    fun setSkipped(meeting: Meeting, skipped: Boolean, now: Instant): Meeting {
        require(meeting.status != MeetingStatus.CANCELED) {
            "Canceled meetings cannot be skipped"
        }
        return meeting.copy(
            status = if (skipped) MeetingStatus.SKIPPED else MeetingStatus.ACTIVE,
            updatedAt = now,
        )
    }

    /**
     * Cancels a meeting. Cancel is terminal and idempotent; the meeting stays
     * visible with CANCELED state. Canceled meetings cannot be edited, skipped,
     * or given RSVPs.
     */
    fun cancel(meeting: Meeting, now: Instant): Meeting =
        meeting.copy(status = MeetingStatus.CANCELED, updatedAt = now)

    /** True when the meeting accepts edits, skip changes, and RSVPs. */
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
