package com.flo.mediaclub.data

import com.flo.mediaclub.domain.ActivityWindow
import com.flo.mediaclub.domain.ItemActivity
import com.flo.mediaclub.domain.MeetingStatus
import com.flo.mediaclub.domain.OngoingView
import com.flo.mediaclub.domain.Outcome
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.ProposalKind
import com.flo.mediaclub.domain.Rating
import com.flo.mediaclub.domain.Rsvp
import com.flo.mediaclub.domain.Vote
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalTime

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
    fun `meeting rsvp set change clear and cancel is terminal`() {
        val repository = InMemoryClubRepository.seeded(Instant.now())
        val meetingId = "meeting-2"
        assertNull(repository.meetings.first { it.id == meetingId }.rsvpOf(repository.currentMemberId))

        repository.setRsvp(meetingId, Rsvp.YES)
        assertEquals(Rsvp.YES, repository.meetings.first { it.id == meetingId }.rsvpOf("alex"))
        repository.setRsvp(meetingId, Rsvp.NO)
        assertEquals(Rsvp.NO, repository.meetings.first { it.id == meetingId }.rsvpOf("alex"))
        repository.setRsvp(meetingId, null)
        assertNull(repository.meetings.first { it.id == meetingId }.rsvpOf("alex"))

        repository.cancelMeeting(meetingId)
        assertEquals(MeetingStatus.CANCELED, repository.meetings.first { it.id == meetingId }.status)
        assertNotNull(repository.meetings.firstOrNull { it.id == meetingId })
    }

    @Test
    fun `series projects occurrences and materializes on rsvp no with rotation rules`() {
        val repository = InMemoryClubRepository.seeded(Instant.now())
        var failure: Throwable? = null
        repository.createSeries(
            dayOfWeek = DayOfWeek.FRIDAY,
            localTime = LocalTime.of(19, 30),
            timeZone = "America/Denver",
            rotation = listOf("alex", "maya", "sam"),
        ) { failure = it.exceptionOrNull() }
        assertNull(failure)
        assertEquals(1, repository.series.size)

        val virtuals = repository.meetings.filter { it.virtual }
        assertEquals(8, virtuals.size)
        assertEquals(
            listOf("alex", "maya", "sam", "alex", "maya", "sam", "alex", "maya"),
            virtuals.map { it.pickerId },
        )
        assertEquals(emptyList<Any>(), virtuals.map { it.bookId }.filterNotNull())

        // Current member alex responds NO to their own pick: maya picks this
        // week, alex is deferred, and the occurrence is materialized.
        val first = virtuals.first()
        repository.setRsvp(first.id, Rsvp.NO)
        val afterNo = repository.meetings
        val storedFirst = afterNo.first { it.id == first.id }
        assertFalse(storedFirst.virtual)
        assertEquals(MeetingStatus.ACTIVE, storedFirst.status)
        assertEquals("maya", storedFirst.pickerId)
        assertEquals(Rsvp.NO, storedFirst.rsvpOf("alex"))
        assertEquals("alex", afterNo.filter { it.virtual }.first().pickerId)

        // Changing the rotation reassigns future pickers from the next occurrence.
        var updateFailure: Throwable? = null
        repository.updateSeries(
            seriesId = repository.series.single().id,
            dayOfWeek = null,
            localTime = null,
            rotation = listOf("sam", "alex"),
        ) { updateFailure = it.exceptionOrNull() }
        assertNull(updateFailure)
        assertEquals(listOf("sam", "alex"), repository.series.single().rotation)
        assertEquals("sam", repository.meetings.first { it.id == first.id }.pickerId)

        // Stopping the series removes the stored occurrence and all virtual projections.
        repository.deleteSeries(repository.series.single().id)
        assertTrue(repository.series.isEmpty())
        assertTrue(repository.meetings.none { it.seriesId != null })
    }

    @Test
    fun `calendar range projects future months without storing occurrences`() {
        val repository = InMemoryClubRepository.seeded(Instant.now())
        repository.createSeries(
            dayOfWeek = DayOfWeek.FRIDAY,
            localTime = LocalTime.of(19, 30),
            timeZone = "America/Denver",
            rotation = listOf("alex", "maya", "sam"),
        ) { assertTrue(it.isSuccess) }

        val now = Instant.now()
        val from = now.plus(Duration.ofDays(200))
        val to = from.plus(Duration.ofDays(31))
        repository.loadCalendar(from, to)
        val inRange = repository.meetings.filter { it.seriesId != null }
        assertTrue(inRange.isNotEmpty())
        assertTrue(inRange.all { it.virtual })
        assertTrue(inRange.all { it.startsAt >= from && it.startsAt <= to })
        assertEquals(3, inRange.take(3).map { it.pickerId }.toSet().size)

        // Materializing a far-future occurrence by its projected id works.
        val far = inRange.first()
        repository.setRsvp(far.id, Rsvp.YES)
        val materialized = repository.meetings.first { it.id == far.id }
        assertFalse(materialized.virtual)
        assertEquals(Rsvp.YES, materialized.rsvpOf(repository.currentMemberId))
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

    @Test
    fun `delete item proposal approves on unanimous yes and archives the book`() {
        val seeded = InMemoryClubRepository.seeded(Instant.now())
        val repository = InMemoryClubRepository(
            initialMembers = seeded.members,
            initialBooks = seeded.books,
            currentMemberId = "sam",
        )
        repository.createProposal(ProposalKind.DELETE_ITEM, bookId = "book-3") {
            assertTrue(it.isSuccess)
        }
        val proposal = repository.proposals.single()
        assertEquals(Outcome.PENDING, proposal.outcome)
        assertEquals(listOf("sam"), proposal.eligibleVoterIds)

        var duplicate: Throwable? = null
        repository.createProposal(ProposalKind.DELETE_ITEM, bookId = "book-3") {
            duplicate = it.exceptionOrNull()
        }
        assertNotNull(duplicate)

        repository.setVote(proposal.id, Vote.YES) { assertTrue(it.isSuccess) }
        assertEquals(Outcome.APPROVED, repository.proposals.single().outcome)
        assertFalse(repository.books.any { it.id == "book-3" })
    }

    @Test
    fun `a voter can withdraw or change a vote and a blocking voter can cancel`() {
        val repository = InMemoryClubRepository.seeded(Instant.now())
        repository.createProposal(ProposalKind.DELETE_ITEM, bookId = "book-1") {
            assertTrue(it.isSuccess)
        }
        val proposal = repository.proposals.single()
        assertEquals(listOf("alex", "maya"), proposal.eligibleVoterIds)

        repository.setVote(proposal.id, Vote.YES) { assertTrue(it.isSuccess) }
        assertEquals(Outcome.PENDING, repository.proposals.single().outcome)
        var cancelWhileYes: Throwable? = null
        repository.cancelProposal(proposal.id) { cancelWhileYes = it.exceptionOrNull() }
        assertNotNull(cancelWhileYes)

        repository.setVote(proposal.id, null) { assertTrue(it.isSuccess) }
        assertTrue(repository.proposals.single().votes.isEmpty())
        repository.setVote(proposal.id, Vote.NO) { assertTrue(it.isSuccess) }
        repository.cancelProposal(proposal.id) { assertTrue(it.isSuccess) }
        val rejected = repository.proposals.single()
        assertEquals(Outcome.REJECTED, rejected.outcome)
        assertEquals("alex", rejected.cancelledBy)
        assertTrue(repository.books.any { it.id == "book-1" })

        var decided: Throwable? = null
        repository.setVote(proposal.id, Vote.YES) { decided = it.exceptionOrNull() }
        assertNotNull(decided)
    }

    @Test
    fun `kick member proposal removes the target and excludes them from voting`() {
        val alex = Member("alex", "Alex")
        val maya = Member("maya", "Maya")
        val repository = InMemoryClubRepository(
            initialMembers = listOf(alex, maya),
            initialBooks = emptyList(),
            currentMemberId = alex.id,
        )
        repository.createProposal(ProposalKind.KICK_MEMBER, targetId = "maya") {
            assertTrue(it.isSuccess)
        }
        val proposal = repository.proposals.single()
        assertEquals(listOf("alex"), proposal.eligibleVoterIds)

        repository.setVote(proposal.id, Vote.YES) { assertTrue(it.isSuccess) }
        assertEquals(Outcome.APPROVED, repository.proposals.single().outcome)
        assertEquals(listOf("alex"), repository.members.map { it.id })
    }

    @Test
    fun `revoking a member's data archives items only they shared`() {
        val alex = Member("alex", "Alex")
        val books = listOf(
            ClubBook(
                id = "book-mine",
                title = "Mine",
                authors = listOf("Author"),
                totalPages = 100,
                totalChapters = 10,
                activity = ItemActivity(lastActivityAt = Instant.now()),
                participation = mapOf(
                    "alex" to Participation(completed = true),
                ),
            ),
            ClubBook(
                id = "book-other",
                title = "Other",
                authors = listOf("Author"),
                totalPages = 100,
                totalChapters = 10,
                activity = ItemActivity(lastActivityAt = Instant.now()),
            ),
        )
        val repository = InMemoryClubRepository(
            initialMembers = listOf(alex),
            initialBooks = books,
            currentMemberId = alex.id,
        )
        repository.createProposal(ProposalKind.REVOKE_MEMBER_DATA, targetId = "alex") {
            assertTrue(it.isSuccess)
        }
        val proposal = repository.proposals.single()
        assertEquals(listOf("alex"), proposal.eligibleVoterIds)

        repository.setVote(proposal.id, Vote.YES) { assertTrue(it.isSuccess) }
        assertEquals(Outcome.APPROVED, repository.proposals.single().outcome)
        assertEquals(listOf("book-other"), repository.books.map { it.id })
    }

    @Test
    fun `delete club proposal sets clubDeleted and clears club-owned data`() {
        val alex = Member("alex", "Alex")
        val repository = InMemoryClubRepository(
            initialMembers = listOf(alex),
            initialBooks = listOf(
                ClubBook(
                    id = "book-1",
                    title = "Book",
                    authors = listOf("Author"),
                    totalPages = 100,
                    totalChapters = 10,
                    activity = ItemActivity(lastActivityAt = Instant.now()),
                ),
            ),
            currentMemberId = alex.id,
        )
        repository.createProposal(ProposalKind.DELETE_CLUB) { assertTrue(it.isSuccess) }
        val proposal = repository.proposals.single()
        assertEquals(listOf("alex"), proposal.eligibleVoterIds)
        assertFalse(repository.clubDeleted)

        repository.setVote(proposal.id, Vote.YES) { assertTrue(it.isSuccess) }
        assertTrue(repository.clubDeleted)
        assertTrue(repository.books.isEmpty())
    }
}
