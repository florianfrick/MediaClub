package com.flo.mediaclub.ui

import com.flo.mediaclub.data.ClubNotification
import com.flo.mediaclub.domain.NotificationKind
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class NotificationUiTest {
    private val now = Instant.parse("2026-12-20T12:00:00Z")

    private fun notification(
        kind: NotificationKind,
        bookTitle: String? = null,
    ) = ClubNotification(
        id = "notification-1",
        clubId = "club-1",
        clubName = "Book Club",
        kind = kind,
        actorId = "alex",
        actorName = "Alex",
        bookId = if (bookTitle != null) "book-1" else null,
        bookTitle = bookTitle,
        createdAt = now,
        read = false,
    )

    @Test
    fun `item notification messages include actor action item and club`() {
        assertEquals(
            "Alex completed \"Dune\" in Book Club",
            notification(NotificationKind.COMPLETED, "Dune").message(),
        )
        assertEquals(
            "Alex is intending to skip \"Dune\" in Book Club",
            notification(NotificationKind.SKIPPED, "Dune").message(),
        )
        assertEquals(
            "Alex added \"Dune\" to Book Club",
            notification(NotificationKind.ITEM_ADDED, "Dune").message(),
        )
    }

    @Test
    fun `clear and undo notifications do not claim the action still applies`() {
        assertEquals(
            "Alex cleared progress on \"Dune\" in Book Club",
            notification(NotificationKind.PROGRESS_CLEARED, "Dune").message(),
        )
        assertEquals(
            "Alex cleared the rating on \"Dune\" in Book Club",
            notification(NotificationKind.RATING_CLEARED, "Dune").message(),
        )
        assertEquals(
            "Alex removed the like on \"Dune\" in Book Club",
            notification(NotificationKind.LIKE_REMOVED, "Dune").message(),
        )
        assertEquals(
            "Alex updated answers on \"Dune\" in Book Club",
            notification(NotificationKind.ANSWERS_UPDATED, "Dune").message(),
        )
        assertEquals(
            "Alex is no longer intending to skip \"Dune\" in Book Club",
            notification(NotificationKind.SKIPPED_UNDONE, "Dune").message(),
        )
    }

    @Test
    fun `meeting and membership notifications format clearly`() {
        assertEquals(
            "Alex scheduled a meeting for \"Dune\" in Book Club",
            notification(NotificationKind.MEETING_SCHEDULED, "Dune").message(),
        )
        assertEquals(
            "Alex cancelled a meeting in Book Club",
            notification(NotificationKind.MEETING_CANCELLED).message(),
        )
        assertEquals(
            "Alex joined Book Club",
            notification(NotificationKind.MEMBER_JOINED).message(),
        )
    }

    @Test
    fun `date-only meeting notifications keep their calendar date`() {
        val dateOnlySeriesOccurrence = notification(NotificationKind.MEETING_SCHEDULED).copy(
            meetingStartsAt = Instant.parse("2026-03-31T15:00:00Z"),
            meetingHasTime = false,
            meetingTimeZone = "Asia/Tokyo",
        )
        assertEquals("Wed, Apr 1, 2026", formatNotificationMeetingTime(dateOnlySeriesOccurrence))

        val dateOnlyOneOff = notification(NotificationKind.MEETING_CHANGED).copy(
            meetingStartsAt = Instant.parse("2026-04-01T00:00:00Z"),
            meetingHasTime = false,
            meetingTimeZone = null,
        )
        assertEquals("Wed, Apr 1, 2026", formatNotificationMeetingTime(dateOnlyOneOff))
    }
}
