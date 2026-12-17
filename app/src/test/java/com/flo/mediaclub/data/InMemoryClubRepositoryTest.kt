package com.flo.mediaclub.data

import com.flo.mediaclub.domain.ActivityWindow
import com.flo.mediaclub.domain.MeetingStatus
import com.flo.mediaclub.domain.OngoingView
import com.flo.mediaclub.domain.Rating
import com.flo.mediaclub.domain.Rsvp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

class InMemoryClubRepositoryTest {
    @Test
    fun `rating a completed book updates it and refreshes activity`() {
        val repository = InMemoryClubRepository.seeded(Instant.now())
        val before = repository.books.first { it.id == "book-2" }

        repository.setRating("book-2", Rating.of(8.5))

        val after = repository.books.first { it.id == "book-2" }
        assertEquals(Rating.of(8.5), after.participationOf(repository.currentMemberId).rating)
        assertEquals(ActivityWindow.AFTER_ACTIVITY, after.activity.window)
        assertTrue(after.activity.lastActivityAt > before.activity.lastActivityAt)
    }

    @Test
    fun `hide and skip toggle without refreshing activity`() {
        val repository = InMemoryClubRepository.seeded(Instant.now())
        val before = repository.books.first { it.id == "book-1" }

        repository.setHidden("book-1", true)
        repository.setSkipped("book-1", true)

        val after = repository.books.first { it.id == "book-1" }
        val mine = after.participationOf(repository.currentMemberId)
        assertTrue(mine.hidden)
        assertTrue(mine.skipped)
        assertNull(mine.displayPercent)
        assertEquals(before.activity, after.activity)

        val ongoing = OngoingView.filter(
            items = repository.books,
            now = Instant.now(),
            activityOf = { it.activity },
            viewerParticipationOf = { it.participationOf(repository.currentMemberId) },
        )
        assertFalse(ongoing.any { it.id == "book-1" })

        repository.setHidden("book-1", false)
        repository.setSkipped("book-1", false)
        val restored = repository.books.first { it.id == "book-1" }
            .participationOf(repository.currentMemberId)
        assertFalse(restored.hidden)
        assertFalse(restored.skipped)
    }

    @Test
    fun `search and add book uses catalog candidate and is idempotent`() {
        val repository = InMemoryClubRepository.seeded(Instant.now())
        var results: List<BookCandidate>? = null
        repository.searchBooks("dune") { result ->
            results = result.getOrNull()
        }
        val dune = results!!.single()
        assertEquals("44767458", dune.hardcoverId)

        var addFailure: Throwable? = null
        repository.addBook(dune.hardcoverId, 30) { result ->
            addFailure = result.exceptionOrNull()
        }
        assertNull(addFailure)
        val added = repository.books.first { it.id == "book-hardcover-44767458" }
        assertEquals("Dune", added.title)
        assertEquals(listOf("Frank Herbert"), added.authors)
        assertEquals(30, added.totalChapters)
        assertEquals(412, added.totalPages)

        val count = repository.books.size
        repository.addBook(dune.hardcoverId, 30) { result ->
            assertTrue(result.isSuccess)
        }
        assertEquals(count, repository.books.size)
    }

    @Test
    fun `add book rejects blank ids invalid chapters and unknown catalog ids`() {
        val repository = InMemoryClubRepository.seeded(Instant.now())
        val initialCount = repository.books.size

        var blankIdFailure: Throwable? = null
        repository.addBook("   ", null) { blankIdFailure = it.exceptionOrNull() }
        assertTrue(blankIdFailure is IllegalArgumentException)
        assertEquals("hardcoverId is required", blankIdFailure?.message)

        listOf(0, -1).forEach { chapters ->
            var chaptersFailure: Throwable? = null
            repository.addBook("44767458", chapters) { chaptersFailure = it.exceptionOrNull() }
            assertTrue(chaptersFailure is IllegalArgumentException)
            assertEquals("Total chapters must be positive", chaptersFailure?.message)
        }

        var unknownFailure: Throwable? = null
        repository.addBook("999999", null) { unknownFailure = it.exceptionOrNull() }
        assertTrue(unknownFailure is IllegalArgumentException)
        assertEquals("Book not found", unknownFailure?.message)

        assertEquals(initialCount, repository.books.size)
    }

    @Test
    fun `add book trims and canonicalizes the hardcover id before deduplicating`() {
        val repository = InMemoryClubRepository.seeded(Instant.now())
        val initialCount = repository.books.size

        var firstFailure: Throwable? = null
        repository.addBook(" 44767458 ", 30) { firstFailure = it.exceptionOrNull() }
        assertNull(firstFailure)
        val added = repository.books.first { it.id == "book-hardcover-44767458" }
        assertEquals("Dune", added.title)
        assertEquals(30, added.totalChapters)

        var duplicateFailure: Throwable? = null
        repository.addBook("0044767458", 12) { duplicateFailure = it.exceptionOrNull() }
        assertNull(duplicateFailure)
        assertEquals(initialCount + 1, repository.books.size)
        assertEquals(1, repository.books.count { it.id == "book-hardcover-44767458" })
        assertEquals(
            30,
            repository.books.single { it.id == "book-hardcover-44767458" }.totalChapters,
        )
    }

    @Test
    fun `creating a linked meeting refreshes the book while unlinked and edits do not`() {
        val now = Instant.now()
        val repository = InMemoryClubRepository.seeded(now)
        val book2Before = repository.books.first { it.id == "book-2" }
        val book1Before = repository.books.first { it.id == "book-1" }
        assertFalse(book2Before.activity.isOngoing(now))

        var failure: Throwable? = null
        repository.createMeeting(now.plus(Duration.ofDays(1)), "book-2") {
            failure = it.exceptionOrNull()
        }
        assertNull(failure)
        val book2After = repository.books.first { it.id == "book-2" }
        assertEquals(ActivityWindow.AFTER_ACTIVITY, book2After.activity.window)
        assertTrue(book2After.activity.isOngoing(now))
        val linked = repository.meetings.first { it.bookId == "book-2" }
        assertEquals(MeetingStatus.ACTIVE, linked.status)

        repository.createMeeting(now.plus(Duration.ofDays(2)), null) { assertTrue(it.isSuccess) }
        assertEquals(book1Before.activity, repository.books.first { it.id == "book-1" }.activity)
        val unlinked = repository.meetings.first { it.bookId == null && it.id != "meeting-2" }

        val refreshedAt = book2After.activity.lastActivityAt
        repository.updateMeeting(linked.id, now.plus(Duration.ofDays(3)), null) {
            assertTrue(it.isSuccess)
        }
        val unlinkedAfter = repository.meetings.first { it.id == linked.id }
        assertNull(unlinkedAfter.bookId)
        assertEquals(refreshedAt, repository.books.first { it.id == "book-2" }.activity.lastActivityAt)

        val book1Activity = repository.books.first { it.id == "book-1" }.activity
        repository.updateMeeting(unlinked.id, now.plus(Duration.ofDays(4)), "book-1") {
            assertTrue(it.isSuccess)
        }
        assertEquals(
            book1Activity,
            repository.books.first { it.id == "book-1" }.activity,
        )
    }

    @Test
    fun `meeting skip undo cancel and rsvp set change clear`() {
        val repository = InMemoryClubRepository.seeded(Instant.now())
        val meetingId = "meeting-2"
        assertNull(repository.meetings.first { it.id == meetingId }.rsvpOf(repository.currentMemberId))

        repository.setRsvp(meetingId, Rsvp.YES)
        assertEquals(Rsvp.YES, repository.meetings.first { it.id == meetingId }.rsvpOf("alex"))
        repository.setRsvp(meetingId, Rsvp.NO)
        assertEquals(Rsvp.NO, repository.meetings.first { it.id == meetingId }.rsvpOf("alex"))
        repository.setRsvp(meetingId, null)
        assertNull(repository.meetings.first { it.id == meetingId }.rsvpOf("alex"))

        repository.setMeetingSkipped(meetingId, true)
        assertEquals(MeetingStatus.SKIPPED, repository.meetings.first { it.id == meetingId }.status)
        repository.setMeetingSkipped(meetingId, false)
        assertEquals(MeetingStatus.ACTIVE, repository.meetings.first { it.id == meetingId }.status)

        repository.cancelMeeting(meetingId)
        assertEquals(MeetingStatus.CANCELED, repository.meetings.first { it.id == meetingId }.status)
        assertNotNull(repository.meetings.firstOrNull { it.id == meetingId })

        // Canceled meetings ignore skip changes.
        repository.setMeetingSkipped(meetingId, false)
        assertEquals(MeetingStatus.CANCELED, repository.meetings.first { it.id == meetingId }.status)
    }

    @Test
    fun `search trims blank queries and preserves catalog ordering`() {
        val repository = InMemoryClubRepository.seeded(Instant.now())
        var blankFailure: Throwable? = null
        repository.searchBooks("   ") { blankFailure = it.exceptionOrNull() }
        assertTrue(blankFailure is IllegalArgumentException)
        assertEquals("Query is required", blankFailure?.message)

        var results: List<BookCandidate>? = null
        repository.searchBooks("the") { results = it.getOrNull() }
        assertEquals(
            listOf("2767052", "30183"),
            results!!.map { it.hardcoverId },
        )
    }
}
