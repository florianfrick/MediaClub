package com.flo.mediaclub.data

import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.OngoingQuery
import com.flo.mediaclub.domain.MeetingStatus
import com.flo.mediaclub.domain.OngoingView
import com.flo.mediaclub.domain.Outcome
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import com.flo.mediaclub.domain.ActionPermission
import com.flo.mediaclub.domain.ClubPermissions
import com.flo.mediaclub.domain.ProposalKind
import com.flo.mediaclub.domain.QuestionScope
import com.flo.mediaclub.domain.Questions
import com.flo.mediaclub.domain.Rating
import com.flo.mediaclub.domain.Rsvp
import com.flo.mediaclub.domain.SeriesFrequency
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

class InMemoryClubRepositoryTest {
    @Test
    fun `club privacy can be switched by the owner`() {
        val repository = InMemoryClubRepository.seeded(Instant.now())

        repository.setClubPrivacy("PUBLIC") { assertTrue(it.isSuccess) }
        assertEquals("PUBLIC", repository.club.privacy)

        repository.setClubPrivacy("SECRET") { assertTrue(it.isFailure) }
        assertEquals("PUBLIC", repository.club.privacy)
    }

    @Test
    fun `owner leave requires an active replacement and leaving marks the member former`() {
        val seeded = InMemoryClubRepository.seeded(Instant.now())
        val memberRepository = InMemoryClubRepository(
            initialMembers = seeded.members,
            initialBooks = seeded.books,
            currentMemberId = "sam",
            initialClub = Club("book-club", "Book Club", ownerId = "alex"),
        )
        var invalidTransfer: Throwable? = null
        memberRepository.leaveClub("alex") { invalidTransfer = it.exceptionOrNull() }
        assertNotNull(invalidTransfer)
        memberRepository.leaveClub { assertTrue(it.isSuccess) }
        assertTrue(memberRepository.members.first { it.id == "sam" }.isFormer)

        val ownerRepository = InMemoryClubRepository(
            initialMembers = seeded.members,
            initialBooks = seeded.books,
            currentMemberId = "alex",
            initialClub = Club("book-club", "Book Club", ownerId = "alex"),
        )
        var missingOwner: Throwable? = null
        ownerRepository.leaveClub { missingOwner = it.exceptionOrNull() }
        assertNotNull(missingOwner)
        ownerRepository.leaveClub("maya") { assertTrue(it.isSuccess) }
        assertEquals("maya", ownerRepository.club.ownerId)
        assertTrue(ownerRepository.members.first { it.id == "alex" }.isFormer)
    }

    @Test
    fun `item like and rating auto-complete incomplete books and shows`() {
        val repository = InMemoryClubRepository.seeded(Instant.now())

        var likeFailure: Throwable? = null
        repository.setItemLiked("book-1", true) { likeFailure = it.exceptionOrNull() }
        assertNull(likeFailure)
        val liked = repository.books.first { it.id == "book-1" }
        val likedMine = liked.participationOf(repository.currentMemberId)
        assertTrue(likedMine.completed)
        assertTrue(likedMine.liked)
        assertEquals(304, (likedMine.progress as Progress.Tracked).current)
        assertNotNull(likedMine.completedAt)
        assertNotNull(likedMine.lastReadingActivityAt)

        var rateFailure: Throwable? = null
        repository.setItemRating("book-1", Rating.of(8.5)) { rateFailure = it.exceptionOrNull() }
        assertNull(rateFailure)
        assertEquals(
            Rating.of(8.5),
            repository.books.first { it.id == "book-1" }
                .participationOf(repository.currentMemberId).rating,
        )

        repository.addMedia(MediaType.TV, "1396") { assertTrue(it.isSuccess) }
        var showFailure: Throwable? = null
        repository.setItemRating("tv-tmdb-1396", Rating.of(9.0)) { showFailure = it.exceptionOrNull() }
        assertNull(showFailure)
        val show = repository.books.first { it.id == "tv-tmdb-1396" }
            .participationOf(repository.currentMemberId)
        assertTrue(show.completed)
        assertEquals(Rating.of(9.0), show.rating)
        assertNotNull(show.completedAt)

        repository.setItemRating("book-1", null) { assertTrue(it.isSuccess) }
        assertNull(
            repository.books.first { it.id == "book-1" }
                .participationOf(repository.currentMemberId).rating,
        )
    }

    @Test
    fun `completed before joining fills progress without inventing a completion date`() {
        val repository = InMemoryClubRepository.seeded(Instant.now())

        var failure: Throwable? = null
        repository.markCompletedBeforeJoining("book-3") { failure = it.exceptionOrNull() }
        assertNull(failure)
        val after = repository.books.first { it.id == "book-3" }
        val mine = after.participationOf(repository.currentMemberId)
        assertTrue(mine.completed)
        assertNull(mine.completedAt)
        assertEquals(Progress.Untracked, mine.progress)
        assertNull(mine.lastReadingActivityAt)
        assertTrue(mine.readingHistory.isEmpty())

        var alreadyCompleted: Throwable? = null
        repository.markCompletedBeforeJoining("book-2") {
            alreadyCompleted = it.exceptionOrNull()
        }
        assertTrue(alreadyCompleted is IllegalStateException)
    }

    @Test
    fun `clearing completion removes rating like and answers and refreshes activity`() {
        val now = Instant.now()
        val repository = InMemoryClubRepository.seeded(now)
        var completeFailure: Throwable? = null
        repository.completeBook(
            "book-1",
            Rating.of(8.0),
            mapOf(Questions.DEFAULT_QUESTION_ID to "Great"),
            liked = true,
        ) { completeFailure = it.exceptionOrNull() }
        assertNull(completeFailure)
        val before = repository.books.first { it.id == "book-1" }
        val completed = before.participationOf(repository.currentMemberId)
        assertTrue(completed.completed)
        assertEquals(Rating.of(8.0), completed.rating)
        assertTrue(completed.liked)
        assertEquals("Great", completed.answers[Questions.DEFAULT_QUESTION_ID])

        repository.updateProgress("book-1", Progress.Tracked(ProgressMethod.PAGES, 10, 304))
        val after = repository.books.first { it.id == "book-1" }
        val cleared = after.participationOf(repository.currentMemberId)
        assertFalse(cleared.completed)
        assertNull(cleared.completedAt)
        assertNull(cleared.rating)
        assertFalse(cleared.liked)
        assertTrue(cleared.answers.isEmpty())
        assertEquals(Progress.Tracked(ProgressMethod.PAGES, 10, 304), cleared.progress)
        assertNotNull(cleared.lastReadingActivityAt)
        assertNotNull(before.participationOf(repository.currentMemberId).lastReadingActivityAt)
    }

    @Test
    fun `untouched item with only a private hide can be deleted directly with linked meetings`() {
        val now = Instant.now()
        val movie = ClubBook(
            id = "movie-tmdb-550",
            mediaId = "tmdb_movie:550",
            title = "Fight Club",
            authors = emptyList(),
            totalPages = null,
            totalChapters = null,
            mediaType = MediaType.MOVIE,
            participation = mapOf("alex" to Participation(hidden = true)),
        )
        val sharedBook = ClubBook(
            id = "book-1",
            mediaId = "hardcover:30183",
            title = "The Left Hand of Darkness",
            authors = listOf("Ursula K. Le Guin"),
            totalPages = 304,
            totalChapters = 20,
            participation = mapOf(
                "alex" to Participation(progress = Progress.Tracked(ProgressMethod.PAGES, 10, 304)),
            ),
        )
        val repository = InMemoryClubRepository(
            initialMembers = listOf(Member("alex", "Alex")),
            initialBooks = listOf(movie, sharedBook),
            currentMemberId = "alex",
            initialClub = Club("book-club", "Book Club", ownerId = "alex"),
        )
        repository.createMeeting(now.plus(Duration.ofDays(1)), "movie-tmdb-550") {
            assertTrue(it.isSuccess)
        }
        val linkedId = repository.meetings.first { it.bookId == "movie-tmdb-550" }.id

        var failure: Throwable? = null
        repository.deleteUntouchedItem("movie-tmdb-550") { failure = it.exceptionOrNull() }
        assertNull(failure)
        assertFalse(repository.books.any { it.id == "movie-tmdb-550" })
        assertFalse(repository.meetings.any { it.id == linkedId })

        var shared: Throwable? = null
        repository.deleteUntouchedItem("book-1") { shared = it.exceptionOrNull() }
        assertTrue(shared is IllegalStateException)
        assertTrue(repository.books.any { it.id == "book-1" })
    }

    @Test
    fun `rating a completed book updates it without refreshing reading activity`() {
        val repository = InMemoryClubRepository.seeded(Instant.now())
        val before = repository.books.first { it.id == "book-2" }
            .participationOf(repository.currentMemberId)

        repository.setRating("book-2", Rating.of(8.5))

        val after = repository.books.first { it.id == "book-2" }
        assertEquals(Rating.of(8.5), after.participationOf(repository.currentMemberId).rating)
        assertEquals(
            before.lastReadingActivityAt,
            after.participationOf(repository.currentMemberId).lastReadingActivityAt,
        )
    }

    @Test
    fun `hide and skip toggle without refreshing activity`() {
        val repository = InMemoryClubRepository.seeded(Instant.now())
        val before = repository.books.first { it.id == "book-1" }
            .participationOf(repository.currentMemberId).lastReadingActivityAt

        repository.setHidden("book-1", true)
        repository.setSkipped("book-1", true)

        val after = repository.books.first { it.id == "book-1" }
        val mine = after.participationOf(repository.currentMemberId)
        assertTrue(mine.hidden)
        assertTrue(mine.skipped)
        assertNull(mine.displayPercent)
        assertEquals(before, mine.lastReadingActivityAt)

        val ongoing = OngoingView.filter(
            items = repository.books,
            query = OngoingQuery(),
            now = Instant.now(),
            activeMemberIds = setOf("alex", "maya", "sam"),
            viewerParticipationOf = { it.participationOf(repository.currentMemberId) },
            participationOf = { book, memberId -> book.participation[memberId] },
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
    fun `tv shows can be skipped but movies cannot`() {
        val repository = InMemoryClubRepository.seeded(Instant.now())
        repository.addMedia(MediaType.MOVIE, "550") { assertTrue(it.isSuccess) }
        repository.addMedia(MediaType.TV, "1396") { assertTrue(it.isSuccess) }

        repository.setSkipped("tv-tmdb-1396", true)
        repository.setSkipped("movie-tmdb-550", true)

        assertTrue(
            repository.books.single { it.id == "tv-tmdb-1396" }
                .participationOf(repository.currentMemberId).skipped,
        )
        assertFalse(
            repository.books.single { it.id == "movie-tmdb-550" }
                .participationOf(repository.currentMemberId).skipped,
        )
    }

    @Test
    fun `adding TV and movie items auto-starts the current member at zero`() {
        val repository = InMemoryClubRepository.seeded(Instant.now())
        repository.addMedia(MediaType.MOVIE, "550") { assertTrue(it.isSuccess) }
        repository.addMedia(MediaType.TV, "1396") { assertTrue(it.isSuccess) }

        val movie = repository.books.single { it.id == "movie-tmdb-550" }
            .participationOf(repository.currentMemberId)
        assertEquals(Progress.Tracked(ProgressMethod.WATCHED, 0, 1), movie.progress)
        assertNotNull(movie.lastReadingActivityAt)

        val show = repository.books.single { it.id == "tv-tmdb-1396" }
            .participationOf(repository.currentMemberId)
        assertEquals(
            Progress.SeasonEpisode(0, 0, listOf(7, 13, 13, 13, 16)),
            show.progress,
        )
        assertNotNull(show.lastReadingActivityAt)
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
        val starter = added.participationOf(repository.currentMemberId)
        assertEquals(
            Progress.Tracked(ProgressMethod.PAGES, 0, 412),
            starter.progress,
        )
        assertNotNull(starter.lastReadingActivityAt)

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
    fun `search and add movie and tv keeps types distinct and is idempotent`() {
        val repository = InMemoryClubRepository.seeded(Instant.now())
        var movies: List<MediaCandidate>? = null
        repository.searchMedia(MediaType.MOVIE, "fight") { movies = it.getOrNull() }
        assertEquals(listOf("550"), movies!!.map { it.tmdbId })

        var tv: List<MediaCandidate>? = null
        repository.searchMedia(MediaType.TV, "breaking") { tv = it.getOrNull() }
        assertEquals(listOf("1396"), tv!!.map { it.tmdbId })

        var failure: Throwable? = null
        repository.addMedia(MediaType.MOVIE, " 550 ") { failure = it.exceptionOrNull() }
        assertNull(failure)
        val movie = repository.books.single { it.id == "movie-tmdb-550" }
        assertEquals(MediaType.MOVIE, movie.mediaType)
        assertEquals("Fight Club", movie.title)
        assertTrue(movie.authors.isEmpty())
        assertEquals(1999, movie.releaseYear)
        assertNotNull(movie.overview)

        val count = repository.books.size
        repository.addMedia(MediaType.MOVIE, "00550") { assertTrue(it.isSuccess) }
        assertEquals(count, repository.books.size)

        var tvFailure: Throwable? = null
        repository.addMedia(MediaType.TV, "1396") { tvFailure = it.exceptionOrNull() }
        assertNull(tvFailure)
        assertEquals(MediaType.TV, repository.books.single { it.id == "tv-tmdb-1396" }.mediaType)
    }

    @Test
    fun `media search and add reject books blank queries invalid ids and unknown titles`() {
        val repository = InMemoryClubRepository.seeded(Instant.now())
        val count = repository.books.size

        var bookSearch: Throwable? = null
        repository.searchMedia(MediaType.BOOK, "dune") { bookSearch = it.exceptionOrNull() }
        assertEquals("mediaType must be MOVIE or TV", bookSearch?.message)

        var blankQuery: Throwable? = null
        repository.searchMedia(MediaType.MOVIE, "   ") { blankQuery = it.exceptionOrNull() }
        assertEquals("Query is required", blankQuery?.message)

        var bookAdd: Throwable? = null
        repository.addMedia(MediaType.BOOK, "550") { bookAdd = it.exceptionOrNull() }
        assertEquals("mediaType must be MOVIE or TV", bookAdd?.message)

        listOf("", "0", "-1", "abc").forEach { raw ->
            var invalid: Throwable? = null
            repository.addMedia(MediaType.MOVIE, raw) { invalid = it.exceptionOrNull() }
            assertTrue(invalid is IllegalArgumentException)
        }

        var missing: Throwable? = null
        repository.addMedia(MediaType.TV, "550") { missing = it.exceptionOrNull() }
        assertEquals("Title not found", missing?.message)
        assertEquals(count, repository.books.size)
    }

    @Test
    fun `creating and editing linked meetings leaves reading activity unchanged`() {
        val now = Instant.now()
        val repository = InMemoryClubRepository.seeded(now)
        val readingBefore = repository.books.associate { book ->
            book.id to book.participationOf(repository.currentMemberId).lastReadingActivityAt
        }

        var failure: Throwable? = null
        repository.createMeeting(now.plus(Duration.ofDays(1)), "book-2") {
            failure = it.exceptionOrNull()
        }
        assertNull(failure)
        val linked = repository.meetings.first { it.bookId == "book-2" }
        assertEquals(MeetingStatus.ACTIVE, linked.status)

        repository.createMeeting(now.plus(Duration.ofDays(2)), null) { assertTrue(it.isSuccess) }
        val unlinked = repository.meetings.first { it.bookId == null && it.id != "meeting-2" }

        repository.updateMeeting(linked.id, now.plus(Duration.ofDays(3)), null) {
            assertTrue(it.isSuccess)
        }
        val unlinkedAfter = repository.meetings.first { it.id == linked.id }
        assertNull(unlinkedAfter.bookId)

        repository.updateMeeting(unlinked.id, now.plus(Duration.ofDays(4)), "book-1") {
            assertTrue(it.isSuccess)
        }
        assertEquals(
            readingBefore,
            repository.books.associate { book ->
                book.id to book.participationOf(repository.currentMemberId).lastReadingActivityAt
            },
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
            startDate = LocalDate.now().plusDays(1),
            frequency = SeriesFrequency.WEEKLY,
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
            startDate = null,
            frequency = null,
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
            startDate = LocalDate.now().plusDays(1),
            frequency = SeriesFrequency.WEEKLY,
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
    fun `like requires completion and is kept across reread for books and movies`() {
        val repository = InMemoryClubRepository.seeded(Instant.now())

        repository.setLiked("book-2", true)
        val likedBook = repository.books.first { it.id == "book-2" }
        assertTrue(likedBook.participationOf(repository.currentMemberId).liked)

        repository.setLiked("book-2", false)
        assertFalse(
            repository.books.first { it.id == "book-2" }
                .participationOf(repository.currentMemberId).liked,
        )

        // Incomplete items ignore the like.
        repository.setLiked("book-1", true)
        assertFalse(
            repository.books.first { it.id == "book-1" }
                .participationOf(repository.currentMemberId).liked,
        )

        repository.addMedia(MediaType.MOVIE, "550") { assertTrue(it.isSuccess) }
        var failure: Throwable? = null
        repository.completeBook(
            bookId = "movie-tmdb-550",
            rating = Rating.of(8.0),
            answers = mapOf(Questions.DEFAULT_QUESTION_ID to "Fun"),
            liked = true,
        ) { failure = it.exceptionOrNull() }
        assertNull(failure)
        val movie = repository.books.single { it.id == "movie-tmdb-550" }
            .participationOf(repository.currentMemberId)
        assertTrue(movie.completed)
        assertEquals(Rating.of(8.0), movie.rating)
        assertTrue(movie.liked)
        assertEquals("Fun", movie.answers[Questions.DEFAULT_QUESTION_ID])

        repository.updateProgress("movie-tmdb-550", Progress.Untracked)
        val cleared = repository.books.single { it.id == "movie-tmdb-550" }
            .participationOf(repository.currentMemberId)
        assertFalse(cleared.completed)
        assertNull(cleared.completedAt)
        assertNull(cleared.rating)
        assertFalse(cleared.liked)
        assertTrue(cleared.answers.isEmpty())
    }

    @Test
    fun `movie and tv progress normalize percentages and clearing removes completion data`() {
        val repository = InMemoryClubRepository.seeded(Instant.now())
        repository.addMedia(MediaType.MOVIE, "550") { assertTrue(it.isSuccess) }
        repository.addMedia(MediaType.TV, "1396") { assertTrue(it.isSuccess) }

        repository.updateProgress(
            "movie-tmdb-550",
            Progress.Tracked(ProgressMethod.WATCHED, 1, 1),
        )
        val movie = repository.books.single { it.id == "movie-tmdb-550" }
        val watched = movie.participationOf(repository.currentMemberId)
        assertEquals(Progress.Tracked(ProgressMethod.WATCHED, 1, 1), watched.progress)
        assertEquals(100, watched.displayPercent)
        assertNotNull(watched.lastReadingActivityAt)

        repository.markComplete("movie-tmdb-550")
        val completed = repository.books.single { it.id == "movie-tmdb-550" }
            .participationOf(repository.currentMemberId)
        assertTrue(completed.completed)
        assertNotNull(completed.completedAt)

        repository.updateProgress("movie-tmdb-550", Progress.Untracked)
        val cleared = repository.books.single { it.id == "movie-tmdb-550" }
            .participationOf(repository.currentMemberId)
        assertEquals(Progress.Untracked, cleared.progress)
        assertFalse(cleared.completed)
        assertNull(cleared.completedAt)
        assertNull(cleared.displayPercent)

        val counts = listOf(7, 13, 13, 13, 16)
        repository.updateProgress(
            "tv-tmdb-1396",
            Progress.SeasonEpisode(currentSeason = 2, currentEpisode = 5, seasonEpisodeCounts = counts),
        )
        assertEquals(
            19,
            repository.books.single { it.id == "tv-tmdb-1396" }
                .participationOf(repository.currentMemberId).displayPercent,
        )
        repository.updateProgress(
            "tv-tmdb-1396",
            Progress.SeasonEpisode(0, 0, counts),
        )
        assertEquals(
            0,
            repository.books.single { it.id == "tv-tmdb-1396" }
                .participationOf(repository.currentMemberId).displayPercent,
        )
        val show = repository.books.single { it.id == "tv-tmdb-1396" }
        assertEquals(counts, show.seasonEpisodeCounts)
        assertEquals(5, show.totalSeasons)
        assertEquals(62, show.totalEpisodes)
    }

    @Test
    fun `book audio position progress is tracked in seconds`() {
        val repository = InMemoryClubRepository.seeded(Instant.now())

        repository.updateProgress(
            "book-3",
            Progress.Tracked(ProgressMethod.AUDIO_POSITION, 18000, 58253),
        )

        val book = repository.books.single { it.id == "book-3" }
        val progress = book.participationOf(repository.currentMemberId)
        assertEquals(
            Progress.Tracked(ProgressMethod.AUDIO_POSITION, 18000, 58253),
            progress.progress,
        )
        assertEquals(31, progress.displayPercent)
        assertEquals(58253, book.audioSeconds)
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
    fun `delete item direct by owner archives without proposal approval`() {
        val seeded = InMemoryClubRepository.seeded(Instant.now())
        val repository = seeded
        repository.createProposal(ProposalKind.DELETE_ITEM, bookId = "book-3") {
            assertTrue(it.isSuccess)
        }
        val proposal = repository.proposals.single()
        assertEquals(Outcome.APPROVED, proposal.outcome)
        assertEquals("alex", proposal.decidedBy)
        assertFalse(repository.books.any { it.id == "book-3" })
    }

    @Test
    fun `delete question direct by owner archives custom and default questions`() {
        val repository = InMemoryClubRepository.seeded(Instant.now())
        repository.createQuestion("What stayed with you?", QuestionScope.CLUB) {
            assertTrue(it.isSuccess)
        }
        val question = repository.questions.first { it.prompt == "What stayed with you?" }

        var missing: Throwable? = null
        repository.createProposal(ProposalKind.DELETE_QUESTION) { missing = it.exceptionOrNull() }
        assertNotNull(missing)
        var unknown: Throwable? = null
        repository.createProposal(ProposalKind.DELETE_QUESTION, questionId = "question-missing") {
            unknown = it.exceptionOrNull()
        }
        assertNotNull(unknown)

        repository.createProposal(ProposalKind.DELETE_QUESTION, questionId = question.id) {
            assertTrue(it.isSuccess)
        }
        val proposal = repository.proposals.single()
        assertEquals(question.id, proposal.questionId)
        assertEquals(Outcome.APPROVED, proposal.outcome)
        assertEquals("alex", proposal.decidedBy)
        assertEquals(listOf(Questions.DEFAULT_QUESTION_ID), repository.questions.map { it.id })

        repository.createProposal(
            ProposalKind.DELETE_QUESTION,
            questionId = Questions.DEFAULT_QUESTION_ID,
        ) {
            assertTrue(it.isSuccess)
        }
        assertTrue(repository.questions.isEmpty())
        var deletedDefaultFailure: Throwable? = null
        repository.createProposal(
            ProposalKind.DELETE_QUESTION,
            questionId = Questions.DEFAULT_QUESTION_ID,
        ) {
            deletedDefaultFailure = it.exceptionOrNull()
        }
        assertNotNull(deletedDefaultFailure)
        assertEquals(Outcome.APPROVED, repository.proposals.last().outcome)
    }

    @Test
    fun `non-owner proposal is pending until owner decision and creator can cancel`() {
        val seeded = InMemoryClubRepository.seeded(Instant.now())
        val repository = InMemoryClubRepository(
            initialMembers = seeded.members,
            initialBooks = seeded.books,
            currentMemberId = "sam",
            initialClub = Club("book-club", "Book Club", ownerId = "alex"),
        )
        repository.createProposal(ProposalKind.DELETE_ITEM, bookId = "book-3") {
            assertTrue(it.isSuccess)
        }
        val proposal = repository.proposals.single()
        assertEquals(Outcome.PENDING, proposal.outcome)
        assertNull(proposal.decidedBy)
        assertEquals("sam", proposal.createdBy)

        var duplicate: Throwable? = null
        repository.createProposal(ProposalKind.DELETE_ITEM, bookId = "book-3") {
            duplicate = it.exceptionOrNull()
        }
        assertNotNull(duplicate)

        var approveFailure: Throwable? = null
        repository.approveProposal(proposal.id) { approveFailure = it.exceptionOrNull() }
        assertNotNull(approveFailure)

        repository.cancelProposal(proposal.id) { assertTrue(it.isSuccess) }
        val cancelled = repository.proposals.single()
        assertEquals(Outcome.REJECTED, cancelled.outcome)
        assertEquals("sam", cancelled.decidedBy)
        assertTrue(repository.books.any { it.id == "book-3" })
    }

    @Test
    fun `member permissions gate proposing and direct actions`() {
        val seeded = InMemoryClubRepository.seeded(Instant.now())
        val offRepository = InMemoryClubRepository(
            initialMembers = seeded.members,
            initialBooks = seeded.books,
            currentMemberId = "sam",
            initialClub = Club(
                id = "book-club",
                name = "Book Club",
                ownerId = "alex",
                permissions = ClubPermissions(deleteItem = ActionPermission.OFF),
            ),
        )
        var failure: Throwable? = null
        offRepository.createProposal(ProposalKind.DELETE_ITEM, bookId = "book-3") {
            failure = it.exceptionOrNull()
        }
        assertNotNull(failure)

        val directRepository = InMemoryClubRepository(
            initialMembers = seeded.members,
            initialBooks = seeded.books,
            currentMemberId = "sam",
            initialClub = Club(
                id = "book-club",
                name = "Book Club",
                ownerId = "alex",
                permissions = ClubPermissions(deleteItem = ActionPermission.DIRECT),
            ),
        )
        directRepository.createProposal(ProposalKind.DELETE_ITEM, bookId = "book-3") {
            assertTrue(it.isSuccess)
        }
        val proposal = directRepository.proposals.single()
        assertEquals(Outcome.APPROVED, proposal.outcome)
        assertEquals("sam", proposal.decidedBy)
        assertFalse(directRepository.books.any { it.id == "book-3" })
    }

    @Test
    fun `delete series proposals gate on permission and clean up on owner approval`() {
        val now = Instant.now()
        val seeded = InMemoryClubRepository.seeded(now)
        val ownerRepository = InMemoryClubRepository(
            initialMembers = seeded.members,
            initialBooks = seeded.books,
            currentMemberId = "alex",
            initialClub = Club("book-club", "Book Club", ownerId = "alex"),
        )
        ownerRepository.createSeries(
            startDate = LocalDate.now().plusDays(1),
            frequency = SeriesFrequency.WEEKLY,
            localTime = LocalTime.of(19, 30),
            timeZone = "America/Denver",
            rotation = listOf("alex"),
        ) { assertTrue(it.isSuccess) }
        val seriesId = ownerRepository.series.single().id
        var missingFailure: Throwable? = null
        ownerRepository.createProposal(ProposalKind.DELETE_SERIES) {
            missingFailure = it.exceptionOrNull()
        }
        assertNotNull(missingFailure)
        var unknownFailure: Throwable? = null
        ownerRepository.createProposal(ProposalKind.DELETE_SERIES, targetId = "series-missing") {
            unknownFailure = it.exceptionOrNull()
        }
        assertNotNull(unknownFailure)
        ownerRepository.createProposal(ProposalKind.DELETE_SERIES, targetId = seriesId) {
            assertTrue(it.isSuccess)
        }
        assertTrue(ownerRepository.series.isEmpty())
        assertTrue(ownerRepository.meetings.none { it.seriesId == seriesId })
        assertEquals(Outcome.APPROVED, ownerRepository.proposals.single().outcome)

        val offRepository = InMemoryClubRepository(
            initialMembers = seeded.members,
            initialBooks = seeded.books,
            currentMemberId = "sam",
            initialClub = Club(
                id = "book-club",
                name = "Book Club",
                ownerId = "alex",
                permissions = ClubPermissions(deleteSeries = ActionPermission.OFF),
            ),
        )
        var offFailure: Throwable? = null
        offRepository.createProposal(ProposalKind.DELETE_SERIES, targetId = seriesId) {
            offFailure = it.exceptionOrNull()
        }
        assertNotNull(offFailure)
    }

    @Test
    fun `owner direct kick removes the target and protects the owner`() {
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
        assertEquals(Outcome.APPROVED, proposal.outcome)
        assertEquals("alex", proposal.decidedBy)
        assertEquals(listOf("alex"), repository.members.map { it.id })
    }

    @Test
    fun `in-memory repository rejects kicking a former member and leaving as kicked`() {
        val owner = Member("alex", "Alex")
        val former = Member("maya", "Maya", status = "KICKED")
        val club = Club("book-club", "Book Club", ownerId = "alex")
        val ownerRepository = InMemoryClubRepository(
            initialMembers = listOf(owner, former),
            initialBooks = emptyList(),
            currentMemberId = "alex",
            initialClub = club,
        )
        var kickFailure: Throwable? = null
        ownerRepository.createProposal(ProposalKind.KICK_MEMBER, targetId = "maya") {
            kickFailure = it.exceptionOrNull()
        }
        assertNotNull(kickFailure)

        val kickedRepository = InMemoryClubRepository(
            initialMembers = listOf(owner, former),
            initialBooks = emptyList(),
            currentMemberId = "maya",
            initialClub = club,
        )
        var leaveFailure: Throwable? = null
        kickedRepository.leaveClub { leaveFailure = it.exceptionOrNull() }
        assertNotNull(leaveFailure)
        assertEquals("KICKED", kickedRepository.members.first { it.id == "maya" }.status)
    }

    @Test
    fun `revoking a member's data archives items only they shared`() {
        val alex = Member("alex", "Alex")
        val maya = Member("maya", "Maya")
        val books = listOf(
            ClubBook(
                id = "book-mine",
                title = "Mine",
                authors = listOf("Author"),
                totalPages = 100,
                totalChapters = 10,
                participation = mapOf(
                    "maya" to Participation(completed = true),
                ),
            ),
            ClubBook(
                id = "book-shared",
                title = "Shared",
                authors = listOf("Author"),
                totalPages = 100,
                totalChapters = 10,
                participation = mapOf(
                    "alex" to Participation(completed = true),
                    "maya" to Participation(completed = true),
                ),
            ),
        )
        val repository = InMemoryClubRepository(
            initialMembers = listOf(alex, maya),
            initialBooks = books,
            currentMemberId = alex.id,
        )
        repository.createProposal(ProposalKind.REVOKE_MEMBER_DATA, targetId = "maya") {
            assertTrue(it.isSuccess)
        }
        val proposal = repository.proposals.single()
        assertEquals(Outcome.APPROVED, proposal.outcome)
        assertEquals("alex", proposal.decidedBy)
        assertEquals(listOf("book-shared"), repository.books.map { it.id })
        assertEquals(listOf("alex"), repository.books.single().participation.keys.toList())
    }

    @Test
    fun `questions include default first and adding or editing does not refresh activity`() {
        val now = Instant.now()
        val repository = InMemoryClubRepository.seeded(now)
        val initial = repository.questions
        assertEquals(Questions.DEFAULT_QUESTION_ID, initial.first().id)
        assertTrue(initial.first().default)
        assertEquals(QuestionScope.CLUB, initial.first().scope)
        assertEquals("Give a one word review", initial.first().prompt)

        val book1Before = repository.books.first { it.id == "book-1" }
            .participationOf(repository.currentMemberId).lastReadingActivityAt

        var failure: Throwable? = null
        repository.createQuestion("What did you think?", QuestionScope.CLUB) {
            failure = it.exceptionOrNull()
        }
        assertNull(failure)
        repository.createQuestion("Favorite chapter?", QuestionScope.ITEM, bookId = "book-1") {
            assertTrue(it.isSuccess)
        }

        val afterCreate = repository.questions
        assertEquals(3, afterCreate.size)
        assertEquals(Questions.DEFAULT_QUESTION_ID, afterCreate.first().id)
        val clubQuestion = afterCreate.first { it.prompt == "What did you think?" }
        val itemQuestion = afterCreate.first { it.prompt == "Favorite chapter?" }
        assertEquals(QuestionScope.CLUB, clubQuestion.scope)
        assertNull(clubQuestion.bookId)
        assertEquals(QuestionScope.ITEM, itemQuestion.scope)
        assertEquals("book-1", itemQuestion.bookId)
        assertEquals("alex", itemQuestion.createdBy)
        assertEquals(
            book1Before,
            repository.books.first { it.id == "book-1" }
                .participationOf(repository.currentMemberId).lastReadingActivityAt,
        )

        val applicableBook1 = Questions.applicable(repository.questions, "book-1")
        assertEquals(3, applicableBook1.size)
        assertTrue(applicableBook1.first().default)
        val applicableBook2 = Questions.applicable(repository.questions, "book-2")
        assertEquals(2, applicableBook2.size)
        assertTrue(applicableBook2.none { it.scope == QuestionScope.ITEM })

        repository.updateQuestion(clubQuestion.id, "  What stood out?  ") {
            assertTrue(it.isSuccess)
        }
        val updated = repository.questions.first { it.id == clubQuestion.id }
        assertEquals("What stood out?", updated.prompt)
        assertEquals(clubQuestion.createdAt, updated.createdAt)
        assertEquals(QuestionScope.CLUB, updated.scope)
        assertTrue(updated.updatedAt >= clubQuestion.updatedAt)
        assertEquals(
            book1Before,
            repository.books.first { it.id == "book-1" }
                .participationOf(repository.currentMemberId).lastReadingActivityAt,
        )

        var defaultEdit: Throwable? = null
        repository.updateQuestion(Questions.DEFAULT_QUESTION_ID, "Changed") {
            defaultEdit = it.exceptionOrNull()
        }
        assertNotNull(defaultEdit)
        var missingEdit: Throwable? = null
        repository.updateQuestion("question-missing", "Changed") {
            missingEdit = it.exceptionOrNull()
        }
        assertNotNull(missingEdit)
        var blankPrompt: Throwable? = null
        repository.createQuestion("   ", QuestionScope.CLUB) {
            blankPrompt = it.exceptionOrNull()
        }
        assertNotNull(blankPrompt)
        var clubWithBook: Throwable? = null
        repository.createQuestion("Bad", QuestionScope.CLUB, "book-1") {
            clubWithBook = it.exceptionOrNull()
        }
        assertNotNull(clubWithBook)
        var itemWithoutBook: Throwable? = null
        repository.createQuestion("Bad", QuestionScope.ITEM) {
            itemWithoutBook = it.exceptionOrNull()
        }
        assertNotNull(itemWithoutBook)
        var itemUnknownBook: Throwable? = null
        repository.createQuestion("Bad", QuestionScope.ITEM, "book-missing") {
            itemUnknownBook = it.exceptionOrNull()
        }
        assertNotNull(itemUnknownBook)
    }

    @Test
    fun `answers set clear without refreshing reading activity while new questions light up completed books`() {
        val now = Instant.now()
        val repository = InMemoryClubRepository.seeded(now)
        val defaultId = Questions.DEFAULT_QUESTION_ID
        val book2Before = repository.books.first { it.id == "book-2" }
            .participationOf(repository.currentMemberId)

        assertTrue(
            Questions.needsAnswer(
                repository.questions,
                "book-2",
                book2Before,
            ),
        )

        repository.setAnswer("book-2", defaultId, "  great  ")
        val afterAnswer = repository.books.first { it.id == "book-2" }
        val answered = afterAnswer.participationOf(repository.currentMemberId)
        assertEquals("great", answered.answers[defaultId])
        assertFalse(Questions.needsAnswer(repository.questions, "book-2", answered))
        assertEquals(book2Before.lastReadingActivityAt, answered.lastReadingActivityAt)

        // A question added later makes an already-completed book need answers again.
        var failure: Throwable? = null
        repository.createQuestion("What stayed with you?", QuestionScope.CLUB) {
            failure = it.exceptionOrNull()
        }
        assertNull(failure)
        val newQuestion = repository.questions.first { it.prompt == "What stayed with you?" }
        assertTrue(
            Questions.needsAnswer(
                repository.questions,
                "book-2",
                repository.books.first { it.id == "book-2" }
                    .participationOf(repository.currentMemberId),
            ),
        )

        repository.setAnswer("book-2", newQuestion.id, "The statues")
        assertFalse(
            Questions.needsAnswer(
                repository.questions,
                "book-2",
                repository.books.first { it.id == "book-2" }
                    .participationOf(repository.currentMemberId),
            ),
        )

        // Clearing with blank or null removes the answer.
        repository.setAnswer("book-2", newQuestion.id, "   ")
        assertFalse(
            repository.books.first { it.id == "book-2" }
                .participationOf(repository.currentMemberId).answers.containsKey(newQuestion.id),
        )
        repository.setAnswer("book-2", defaultId, null)
        assertTrue(
            repository.books.first { it.id == "book-2" }
                .participationOf(repository.currentMemberId).answers.isEmpty(),
        )

        // Incomplete books cannot be answered; item questions only apply to their book.
        repository.setAnswer("book-1", defaultId, "Not done")
        assertTrue(
            repository.books.first { it.id == "book-1" }
                .participationOf(repository.currentMemberId).answers.isEmpty(),
        )
        repository.createQuestion("Only book 1", QuestionScope.ITEM, "book-1") {
            assertTrue(it.isSuccess)
        }
        val book1Question = repository.questions.first { it.prompt == "Only book 1" }
        repository.setAnswer("book-2", book1Question.id, "Wrong book")
        assertFalse(
            repository.books.first { it.id == "book-2" }
                .participationOf(repository.currentMemberId).answers.containsKey(book1Question.id),
        )
    }

    @Test
    fun `complete book saves rating and changed answers in one flow`() {
        val repository = InMemoryClubRepository.seeded(Instant.now())
        val defaultId = Questions.DEFAULT_QUESTION_ID
        repository.createQuestion("What stayed with you?", QuestionScope.CLUB) {
            assertTrue(it.isSuccess)
        }
        val clubQuestion = repository.questions.first { it.prompt == "What stayed with you?" }
        val before = repository.books.first { it.id == "book-1" }

        var failure: Throwable? = null
        repository.completeBook(
            bookId = "book-1",
            rating = Rating.of(9.0),
            answers = mapOf(defaultId to "  epic  ", clubQuestion.id to "The ending"),
        ) { failure = it.exceptionOrNull() }
        assertNull(failure)

        val after = repository.books.first { it.id == "book-1" }
        val mine = after.participationOf(repository.currentMemberId)
        assertTrue(mine.completed)
        assertEquals(Rating.of(9.0), mine.rating)
        assertEquals("epic", mine.answers[defaultId])
        assertEquals("The ending", mine.answers[clubQuestion.id])
        assertEquals(304, (mine.progress as Progress.Tracked).current)
        assertNotNull(mine.lastReadingActivityAt)
        assertNotNull(before.participationOf(repository.currentMemberId).lastReadingActivityAt)
        assertTrue(mine.readingHistory.size >= 2)
        assertFalse(Questions.needsAnswer(repository.questions, "book-1", mine))

        var saveFailure: Throwable? = null
        repository.saveAnswers(
            "book-1",
            mapOf(defaultId to null, clubQuestion.id to "The statues"),
        ) { saveFailure = it.exceptionOrNull() }
        assertNull(saveFailure)
        val saved = repository.books.first { it.id == "book-1" }
            .participationOf(repository.currentMemberId)
        assertNull(saved.answers[defaultId])
        assertEquals("The statues", saved.answers[clubQuestion.id])
        assertTrue(Questions.needsAnswer(repository.questions, "book-1", saved))

        val repository2 = InMemoryClubRepository.seeded(Instant.now())
        var secondFailure: Throwable? = null
        repository2.completeBook("book-3", null, emptyMap()) {
            secondFailure = it.exceptionOrNull()
        }
        assertNull(secondFailure)
        val completed = repository2.books.first { it.id == "book-3" }
            .participationOf(repository2.currentMemberId)
        assertTrue(completed.completed)
        assertTrue(Questions.needsAnswer(repository2.questions, "book-3", completed))
    }

    @Test
    fun `media type questions apply only to matching items`() {
        val repository = InMemoryClubRepository.seeded(Instant.now())
        repository.addMedia(MediaType.TV, "1396") { assertTrue(it.isSuccess) }
        repository.addMedia(MediaType.MOVIE, "550") { assertTrue(it.isSuccess) }

        var failure: Throwable? = null
        repository.createQuestion(
            "Best episode?",
            QuestionScope.MEDIA_TYPE,
            mediaType = MediaType.TV,
        ) {
            failure = it.exceptionOrNull()
        }
        assertNull(failure)
        val question = repository.questions.first { it.prompt == "Best episode?" }
        assertEquals(QuestionScope.MEDIA_TYPE, question.scope)
        assertEquals(MediaType.TV, question.mediaType)
        assertNull(question.bookId)

        val tvApplicable = Questions.applicable(
            repository.questions,
            "tv-tmdb-1396",
            MediaType.TV,
        )
        val movieApplicable = Questions.applicable(
            repository.questions,
            "movie-tmdb-550",
            MediaType.MOVIE,
        )
        val bookApplicable = Questions.applicable(
            repository.questions,
            "book-1",
            MediaType.BOOK,
        )
        assertTrue(tvApplicable.any { it.id == question.id })
        assertFalse(movieApplicable.any { it.id == question.id })
        assertFalse(bookApplicable.any { it.id == question.id })

        repository.completeBook("tv-tmdb-1396", null, emptyMap()) { assertTrue(it.isSuccess) }
        repository.completeBook("movie-tmdb-550", null, emptyMap()) { assertTrue(it.isSuccess) }
        repository.setAnswer("tv-tmdb-1396", question.id, "Ozymandias")
        repository.setAnswer("movie-tmdb-550", question.id, "Wrong type")
        assertEquals(
            "Ozymandias",
            repository.books.single { it.id == "tv-tmdb-1396" }
                .participationOf(repository.currentMemberId).answers[question.id],
        )
        assertFalse(
            repository.books.single { it.id == "movie-tmdb-550" }
                .participationOf(repository.currentMemberId).answers.containsKey(question.id),
        )

        var missingMediaType: Throwable? = null
        repository.createQuestion("Bad", QuestionScope.MEDIA_TYPE) {
            missingMediaType = it.exceptionOrNull()
        }
        assertNotNull(missingMediaType)
        var mediaTypeWithBook: Throwable? = null
        repository.createQuestion(
            "Bad",
            QuestionScope.MEDIA_TYPE,
            bookId = "book-1",
            mediaType = MediaType.TV,
        ) {
            mediaTypeWithBook = it.exceptionOrNull()
        }
        assertNotNull(mediaTypeWithBook)
    }

    @Test
    fun `delete club direct sets clubDeleted and clears club-owned data`() {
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
                ),
            ),
            currentMemberId = alex.id,
        )
        repository.createQuestion("Club question", QuestionScope.CLUB) { assertTrue(it.isSuccess) }
        assertEquals(2, repository.questions.size)
        repository.createProposal(ProposalKind.DELETE_CLUB) { assertTrue(it.isSuccess) }
        val proposal = repository.proposals.single()
        assertEquals(Outcome.APPROVED, proposal.outcome)
        assertEquals("alex", proposal.decidedBy)
        assertTrue(repository.clubDeleted)
        assertTrue(repository.books.isEmpty())
        assertEquals(listOf(Questions.DEFAULT_QUESTION_ID), repository.questions.map { it.id })
    }
    @Test
    fun `date-only meetings and regular meetings keep hasTime in memory`() {
        val repository = InMemoryClubRepository.seeded(Instant.now())
        val dateOnly = Instant.parse("2030-04-01T00:00:00Z")
        repository.createMeeting(dateOnly, "book-1", hasTime = false) { result ->
            assertTrue(result.isSuccess)
        }
        val meeting = repository.meetings.first { it.startsAt == dateOnly }
        assertFalse(meeting.hasTime)

        // Omitted hasTime on update preserves the date-only flag.
        repository.updateMeeting(meeting.id, Instant.parse("2030-04-02T00:00:00Z"), "book-1") { result ->
            assertTrue(result.isSuccess)
        }
        val updated = repository.meetings.first { it.id == meeting.id }
        assertFalse(updated.hasTime)
        assertEquals("book-1", updated.bookId)

        repository.createSeries(
            startDate = LocalDate.now().plusDays(1),
            frequency = SeriesFrequency.WEEKLY,
            localTime = LocalTime.of(19, 30),
            timeZone = "America/Denver",
            rotation = emptyList(),
            hasTime = false,
        ) { result ->
            assertTrue(result.isSuccess)
        }
        val series = repository.series.single()
        assertFalse(series.hasTime)
        assertEquals(LocalTime.MIDNIGHT, series.localTime)
        val virtual = repository.meetings.first { it.virtual && it.seriesId == series.id }
        assertFalse(virtual.hasTime)

        repository.setRsvp(virtual.id, Rsvp.YES)
        val materialized = repository.meetings.first { it.id == virtual.id }
        assertFalse(materialized.virtual)
        assertFalse(materialized.hasTime)

        // hasTime-only series update works and updates stored future occurrences.
        repository.updateSeries(
            seriesId = series.id,
            startDate = null,
            frequency = null,
            localTime = LocalTime.of(19, 30),
            rotation = null,
            hasTime = true,
        ) { result ->
            assertTrue(result.isSuccess)
        }
        assertTrue(repository.series.single().hasTime)
        assertEquals(LocalTime.of(19, 30), repository.series.single().localTime)
        assertTrue(repository.meetings.first { it.id == virtual.id }.hasTime)
    }

    @Test
    fun `unwatching a movie clears completion rating like and answers and rewatching does not restore rating`() {
        val now = Instant.now()
        val movie = ClubBook(
            id = "movie-tmdb-550",
            mediaId = "tmdb:550",
            title = "Fight Club",
            authors = emptyList(),
            totalPages = null,
            totalChapters = null,
            participation = mapOf(
                "alex" to Participation(
                    progress = Progress.Tracked(ProgressMethod.WATCHED, 1, 1),
                    completed = true,
                    completedAt = now.minus(Duration.ofHours(2)),
                    rating = Rating.of(8.5),
                    liked = true,
                    answers = mapOf(Questions.DEFAULT_QUESTION_ID to "Twisty"),
                ),
            ),
            mediaType = MediaType.MOVIE,
        )
        val repository = InMemoryClubRepository(
            initialMembers = listOf(Member("alex", "Alex")),
            initialBooks = listOf(movie),
            currentMemberId = "alex",
        )

        var unwatchFailure: Throwable? = null
        repository.setMovieWatched(movie.id, false) { result ->
            unwatchFailure = result.exceptionOrNull()
        }
        assertNull(unwatchFailure)
        val unwatched = repository.books.single().participationOf("alex")
        assertFalse(unwatched.completed)
        assertNull(unwatched.completedAt)
        assertNull(unwatched.rating)
        assertFalse(unwatched.liked)
        assertTrue(unwatched.answers.isEmpty())
        assertEquals(
            Progress.Tracked(ProgressMethod.WATCHED, 0, 1),
            unwatched.progress,
        )
        assertNotNull(unwatched.lastReadingActivityAt)
        assertTrue((unwatched.lastReadingActivityAt ?: Instant.EPOCH) >= now)

        var rewatchFailure: Throwable? = null
        repository.setMovieWatched(movie.id, true) { result ->
            rewatchFailure = result.exceptionOrNull()
        }
        assertNull(rewatchFailure)
        val rewatched = repository.books.single().participationOf("alex")
        assertTrue(rewatched.completed)
        assertNotNull(rewatched.completedAt)
        assertNull(rewatched.rating)
        assertFalse(rewatched.liked)
        assertEquals(
            Progress.Tracked(ProgressMethod.WATCHED, 1, 1),
            rewatched.progress,
        )
    }

    @Test
    fun `unwatching an incomplete movie with legacy stored data clears rating like and answers`() {
        val now = Instant.now()
        val movie = ClubBook(
            id = "movie-tmdb-603",
            mediaId = "tmdb:603",
            title = "The Matrix",
            authors = emptyList(),
            totalPages = null,
            totalChapters = null,
            participation = mapOf(
                "alex" to Participation(
                    progress = Progress.Tracked(ProgressMethod.WATCHED, 1, 1),
                    completed = false,
                    rating = Rating.of(9.0),
                    liked = true,
                    answers = mapOf(Questions.DEFAULT_QUESTION_ID to "Classic"),
                ),
            ),
            mediaType = MediaType.MOVIE,
        )
        val repository = InMemoryClubRepository(
            initialMembers = listOf(Member("alex", "Alex")),
            initialBooks = listOf(movie),
            currentMemberId = "alex",
        )

        repository.setMovieWatched(movie.id, false) { result -> assertTrue(result.isSuccess) }
        val cleared = repository.books.single().participationOf("alex")
        assertNull(cleared.rating)
        assertFalse(cleared.liked)
        assertTrue(cleared.answers.isEmpty())
        assertFalse(cleared.completed)
        assertNull(cleared.completedAt)
        assertEquals(Progress.Tracked(ProgressMethod.WATCHED, 0, 1), cleared.progress)
    }

    @Test
    fun `liking an unwatched movie watches it without restoring a cleared rating`() {
        val now = Instant.now()
        val movie = ClubBook(
            id = "movie-tmdb-550",
            mediaId = "tmdb:550",
            title = "Fight Club",
            authors = emptyList(),
            totalPages = null,
            totalChapters = null,
            participation = mapOf(
                "alex" to Participation(
                    progress = Progress.Tracked(ProgressMethod.WATCHED, 1, 1),
                    completed = true,
                    completedAt = now.minus(Duration.ofHours(2)),
                    rating = Rating.of(8.5),
                    liked = false,
                ),
            ),
            mediaType = MediaType.MOVIE,
        )
        val repository = InMemoryClubRepository(
            initialMembers = listOf(Member("alex", "Alex")),
            initialBooks = listOf(movie),
            currentMemberId = "alex",
        )
        repository.setMovieWatched(movie.id, false) { assertTrue(it.isSuccess) }

        var failure: Throwable? = null
        repository.setMovieLiked(movie.id, true) { result -> failure = result.exceptionOrNull() }
        assertNull(failure)
        val liked = repository.books.single().participationOf("alex")
        assertTrue(liked.completed)
        assertNotNull(liked.completedAt)
        assertTrue(liked.liked)
        assertNull(liked.rating)
        assertEquals(Progress.Tracked(ProgressMethod.WATCHED, 1, 1), liked.progress)
    }

    @Test
    fun `liking a watched movie toggles the like without changing rating or completion date`() {
        val now = Instant.now()
        val completedAt = now.minus(Duration.ofHours(2))
        val movie = ClubBook(
            id = "movie-tmdb-550",
            mediaId = "tmdb:550",
            title = "Fight Club",
            authors = emptyList(),
            totalPages = null,
            totalChapters = null,
            participation = mapOf(
                "alex" to Participation(
                    progress = Progress.Tracked(ProgressMethod.WATCHED, 1, 1),
                    completed = true,
                    completedAt = completedAt,
                    rating = Rating.of(7.0),
                    liked = false,
                ),
            ),
            mediaType = MediaType.MOVIE,
        )
        val repository = InMemoryClubRepository(
            initialMembers = listOf(Member("alex", "Alex")),
            initialBooks = listOf(movie),
            currentMemberId = "alex",
        )

        repository.setMovieLiked(movie.id, true) { assertTrue(it.isSuccess) }
        val liked = repository.books.single().participationOf("alex")
        assertTrue(liked.liked)
        assertEquals(Rating.of(7.0), liked.rating)
        assertEquals(completedAt, liked.completedAt)

        repository.setMovieLiked(movie.id, false) { assertTrue(it.isSuccess) }
        val unliked = repository.books.single().participationOf("alex")
        assertFalse(unliked.liked)
        assertEquals(Rating.of(7.0), unliked.rating)
        assertEquals(completedAt, unliked.completedAt)
    }

    @Test
    fun `liking a full-progress incomplete movie completes it and preserves its rating`() {
        val now = Instant.now()
        val movie = ClubBook(
            id = "movie-tmdb-603",
            mediaId = "tmdb:603",
            title = "The Matrix",
            authors = emptyList(),
            totalPages = null,
            totalChapters = null,
            participation = mapOf(
                "alex" to Participation(
                    progress = Progress.Tracked(ProgressMethod.WATCHED, 1, 1),
                    completed = false,
                    rating = Rating.of(9.0),
                    liked = false,
                ),
            ),
            mediaType = MediaType.MOVIE,
        )
        val repository = InMemoryClubRepository(
            initialMembers = listOf(Member("alex", "Alex")),
            initialBooks = listOf(movie),
            currentMemberId = "alex",
        )

        repository.setMovieLiked(movie.id, true) { assertTrue(it.isSuccess) }
        val liked = repository.books.single().participationOf("alex")
        assertTrue(liked.completed)
        assertNotNull(liked.completedAt)
        assertTrue(liked.liked)
        assertEquals(Rating.of(9.0), liked.rating)
    }
}
