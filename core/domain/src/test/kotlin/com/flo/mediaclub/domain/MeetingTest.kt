package com.flo.mediaclub.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

class MeetingTest {
    private val now = Instant.parse("2026-03-01T18:00:00Z")
    private val startsAt = "2026-03-08T19:30:00Z"

    @Test
    fun `create validates required timestamp and stores UTC instant`() {
        val meeting = Meetings.create("meeting-1", startsAt, null, now)

        assertEquals("meeting-1", meeting.id)
        assertEquals(Instant.parse(startsAt), meeting.startsAt)
        assertNull(meeting.bookId)
        assertEquals(MeetingStatus.ACTIVE, meeting.status)
        assertEquals(now, meeting.createdAt)
        assertEquals(now, meeting.updatedAt)

        val linked = Meetings.create("meeting-2", "  $startsAt  ", "  book-1 ", now)
        assertEquals("book-1", linked.bookId)

        listOf(null, "", "   ").forEach { raw ->
            assertThrows(IllegalArgumentException::class.java) {
                Meetings.create("meeting-1", raw, null, now)
            }
        }
        listOf("not-a-timestamp", "2026-03-08", "2026-03-08T19:30:00").forEach { raw ->
            assertThrows(IllegalArgumentException::class.java) {
                Meetings.create("meeting-1", raw, null, now)
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            Meetings.create("meeting-1", startsAt, "   ", now)
        }
        assertThrows(IllegalArgumentException::class.java) {
            Meetings.create("  ", startsAt, null, now)
        }
    }

    @Test
    fun `multiple meetings can share a club and book and edit replaces schedule and link`() {
        val first = Meetings.create("meeting-1", startsAt, "book-1", now)
        val second = Meetings.create("meeting-2", "2026-03-09T19:30:00Z", "book-1", now)
        assertEquals("book-1", first.bookId)
        assertEquals("book-1", second.bookId)

        val later = now.plus(Duration.ofHours(2))
        val edited = Meetings.edit(
            first,
            "2026-03-10T20:00:00Z",
            null,
            later,
        )
        assertEquals(Instant.parse("2026-03-10T20:00:00Z"), edited.startsAt)
        assertNull(edited.bookId)
        assertEquals(later, edited.updatedAt)
        assertEquals(first.createdAt, edited.createdAt)
        assertEquals(MeetingStatus.ACTIVE, edited.status)
    }

    @Test
    fun `date-only meetings require midnight UTC and edit preserves or changes hasTime`() {
        val dateOnly = Meetings.create("meeting-1", "2026-03-08T00:00:00Z", null, now, hasTime = false)
        assertFalse(dateOnly.hasTime)
        assertEquals(Instant.parse("2026-03-08T00:00:00Z"), dateOnly.startsAt)

        assertThrows(IllegalArgumentException::class.java) {
            Meetings.create("meeting-1", "2026-03-08T19:30:00Z", null, now, hasTime = false)
        }

        val editedDate = Meetings.edit(
            dateOnly,
            "2026-03-09T00:00:00Z",
            "book-1",
            now.plusSeconds(60),
        )
        assertFalse(editedDate.hasTime)
        assertEquals("book-1", editedDate.bookId)

        val timed = Meetings.edit(
            editedDate,
            "2026-03-10T19:30:00Z",
            null,
            now.plusSeconds(120),
            hasTime = true,
        )
        assertTrue(timed.hasTime)
        assertNull(timed.bookId)

        assertThrows(IllegalArgumentException::class.java) {
            Meetings.edit(timed, "2026-03-11T19:30:00Z", null, now, hasTime = false)
        }
    }

    @Test
    fun `cancel is terminal and blocks edits`() {
        val meeting = Meetings.create("meeting-1", startsAt, "book-1", now)
        val canceled = Meetings.cancel(meeting, now.plusSeconds(30))
        assertEquals(MeetingStatus.CANCELED, canceled.status)
        assertEquals(meeting.startsAt, canceled.startsAt)
        assertEquals(meeting.bookId, canceled.bookId)
        assertFalse(Meetings.isWritable(canceled))
        assertEquals(MeetingStatus.CANCELED, Meetings.cancel(canceled, now.plusSeconds(60)).status)
        assertTrue(Meetings.isWritable(meeting))

        assertThrows(IllegalArgumentException::class.java) {
            Meetings.edit(canceled, startsAt, null, now)
        }
    }

    @Test
    fun `creating a linked meeting refreshes activity to seven days and revives stale items`() {
        val stale = ItemActivity(
            lastActivityAt = now.minus(Duration.ofDays(40)),
            window = ActivityWindow.NEW_ITEM,
        )
        assertFalse(stale.isOngoing(now))

        val refreshed = Meetings.activityOnCreate("book-1", stale, now)
        assertEquals(now, refreshed!!.lastActivityAt)
        assertEquals(ActivityWindow.AFTER_ACTIVITY, refreshed.window)
        assertTrue(refreshed.isOngoing(now))
    }

    @Test
    fun `unlinked meeting resets nothing and edits never refresh activity`() {
        val activity = ItemActivity(lastActivityAt = now.minus(Duration.ofDays(20)))
        assertNull(Meetings.activityOnCreate(null, activity, now))
        assertNull(Meetings.activityOnEdit("book-1"))
        assertNull(Meetings.activityOnEdit(null))
    }

    @Test
    fun `rsvp is strictly yes or no and absence is normal`() {
        assertNull(Rsvps.parse(null))
        assertEquals(Rsvp.YES, Rsvps.parse("YES"))
        assertEquals(Rsvp.NO, Rsvps.parse("NO"))
        listOf("", "yes", "MAYBE", "UNKNOWN", "YES ").forEach { raw ->
            assertThrows(IllegalArgumentException::class.java) { Rsvps.parse(raw) }
        }

        assertEquals(Rsvp.YES, Rsvps.apply(null, Rsvp.YES))
        assertEquals(Rsvp.NO, Rsvps.apply(Rsvp.YES, Rsvp.NO))
        assertNull(Rsvps.apply(Rsvp.NO, null))
    }
}
