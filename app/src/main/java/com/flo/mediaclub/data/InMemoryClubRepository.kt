package com.flo.mediaclub.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.flo.mediaclub.domain.ActivityWindow
import com.flo.mediaclub.domain.ClubPrivacy
import com.flo.mediaclub.domain.Completion
import com.flo.mediaclub.domain.ItemActivity
import com.flo.mediaclub.domain.ItemSharing
import com.flo.mediaclub.domain.ItemVisibility
import com.flo.mediaclub.domain.Likes
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.MediaTypes
import com.flo.mediaclub.domain.Meeting
import com.flo.mediaclub.domain.MeetingSeries
import com.flo.mediaclub.domain.MeetingStatus
import com.flo.mediaclub.domain.Meetings
import com.flo.mediaclub.domain.Outcome
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import com.flo.mediaclub.domain.Proposal
import com.flo.mediaclub.domain.ProposalKind
import com.flo.mediaclub.domain.Question
import com.flo.mediaclub.domain.QuestionScope
import com.flo.mediaclub.domain.Questions
import com.flo.mediaclub.domain.Rating
import com.flo.mediaclub.domain.Ratings
import com.flo.mediaclub.domain.Recurrence
import com.flo.mediaclub.domain.Rsvp
import com.flo.mediaclub.domain.SeriesFrequency
import com.flo.mediaclub.domain.SeriesOccurrence
import com.flo.mediaclub.domain.Vote
import com.flo.mediaclub.domain.VotingRules
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.util.UUID

/**
 * In-memory club store for previews and tests. It holds no backend or
 * persistence; every write goes through the shared :core:domain rules.
 */
class InMemoryClubRepository(
    initialMembers: List<Member>,
    initialBooks: List<ClubBook>,
    override val currentMemberId: String,
    initialMeetings: List<ClubMeeting> = emptyList(),
    initialClub: Club = Club("book-club", "Book Club"),
) : ClubRepository {
    private val rememberedMovieRatings = mutableMapOf<String, Rating>()

    override var club by mutableStateOf(initialClub)
        private set

    override var members by mutableStateOf(initialMembers)
        private set

    override var books by mutableStateOf(initialBooks)
        private set

    private var storedMeetings by mutableStateOf(
        initialMeetings.sortedWith(compareBy({ it.startsAt }, { it.id })),
    )

    private var domainSeries by mutableStateOf<List<MeetingSeries>>(emptyList())

    private var storedProposals by mutableStateOf<List<StoredProposal>>(emptyList())

    private var storedQuestions by mutableStateOf<List<Question>>(emptyList())

    override val proposals: List<ClubProposal>
        get() = storedProposals.map { it.toClubProposal() }

    override val questions: List<Question>
        get() = listOf(Questions.defaultQuestion) +
            storedQuestions
                .filter { it.archivedAt == null && !it.default }
                .sortedWith(compareBy({ it.createdAt }, { it.id }))

    override var clubDeleted by mutableStateOf(false)
        private set

    private var calendarFrom: Instant? = null
    private var calendarTo: Instant? = null

    override val series: List<ClubSeries>
        get() = domainSeries.map { it.toClubSeries() }

    override val meetings: List<ClubMeeting>
        get() = projectedMeetings()

    override val isLoading: Boolean
        get() = false

    override val errorMessage: String?
        get() = null

    override val currentMember: Member
        get() = members.first { it.id == currentMemberId }

    override fun refresh() = Unit

    override fun loadCalendar(from: Instant, to: Instant) {
        calendarFrom = from
        calendarTo = to
    }

    override fun loadMeetings() {
        calendarFrom = null
        calendarTo = null
    }

    override fun searchBooks(query: String, onResult: (Result<List<BookCandidate>>) -> Unit) {
        val needle = query.trim()
        if (needle.isEmpty()) {
            onResult(Result.failure(IllegalArgumentException("Query is required")))
            return
        }
        val matches = catalog.filter { candidate ->
            candidate.title.contains(needle, ignoreCase = true) ||
                candidate.authors.any { it.contains(needle, ignoreCase = true) }
        }
        onResult(Result.success(matches))
    }

    override fun addBook(
        hardcoverId: String,
        totalChapters: Int?,
        onResult: (Result<Unit>) -> Unit,
    ) {
        val trimmed = hardcoverId.trim()
        if (trimmed.isEmpty()) {
            onResult(Result.failure(IllegalArgumentException("hardcoverId is required")))
            return
        }
        if (totalChapters != null && totalChapters <= 0) {
            onResult(Result.failure(IllegalArgumentException("Total chapters must be positive")))
            return
        }
        val canonicalId = trimmed.toIntOrNull()?.toString() ?: trimmed
        val id = "book-hardcover-$canonicalId"
        if (books.any { it.id == id }) {
            onResult(Result.success(Unit))
            return
        }
        val candidate = catalog.firstOrNull { it.hardcoverId == canonicalId }
        if (candidate == null) {
            onResult(Result.failure(IllegalArgumentException("Book not found")))
            return
        }
        val book = ClubBook(
            id = id,
            mediaId = MediaTypes.mediaId(MediaType.BOOK, canonicalId),
            title = candidate.title,
            authors = candidate.authors,
            totalPages = candidate.totalPages,
            totalChapters = totalChapters,
            audioSeconds = candidate.audioSeconds,
            coverUrl = candidate.coverUrl,
            releaseYear = candidate.releaseYear,
            activity = ItemActivity(lastActivityAt = Instant.now()),
        )
        books = books + book
        onResult(Result.success(Unit))
    }

    override fun searchMedia(
        mediaType: MediaType,
        query: String,
        onResult: (Result<List<MediaCandidate>>) -> Unit,
    ) {
        if (mediaType == MediaType.BOOK) {
            onResult(Result.failure(IllegalArgumentException("mediaType must be MOVIE or TV")))
            return
        }
        val needle = query.trim()
        if (needle.isEmpty()) {
            onResult(Result.failure(IllegalArgumentException("Query is required")))
            return
        }
        val matches = mediaCatalog.filter { candidate ->
            candidate.mediaType == mediaType &&
                candidate.title.contains(needle, ignoreCase = true)
        }
        onResult(Result.success(matches))
    }

    override fun addMedia(
        mediaType: MediaType,
        tmdbId: String,
        onResult: (Result<Unit>) -> Unit,
    ) {
        if (mediaType == MediaType.BOOK) {
            onResult(Result.failure(IllegalArgumentException("mediaType must be MOVIE or TV")))
            return
        }
        val canonicalId = try {
            MediaTypes.normalizeProviderId(mediaType, tmdbId)
        } catch (e: IllegalArgumentException) {
            onResult(Result.failure(e))
            return
        }
        val id = MediaTypes.itemId(mediaType, canonicalId)
        if (books.any { it.id == id }) {
            onResult(Result.success(Unit))
            return
        }
        val candidate = mediaCatalog.firstOrNull {
            it.mediaType == mediaType && it.tmdbId == canonicalId
        }
        if (candidate == null) {
            onResult(Result.failure(IllegalArgumentException("Title not found")))
            return
        }
        val item = ClubBook(
            id = id,
            mediaId = MediaTypes.mediaId(mediaType, canonicalId),
            title = candidate.title,
            authors = emptyList(),
            totalPages = null,
            totalChapters = null,
            coverUrl = candidate.coverUrl,
            releaseYear = candidate.releaseYear,
            activity = ItemActivity(lastActivityAt = Instant.now()),
            mediaType = mediaType,
            overview = candidate.overview,
            genres = candidate.genres,
            totalSeasons = candidate.totalSeasons,
            totalEpisodes = candidate.totalEpisodes,
            seasonEpisodeCounts = candidate.seasonEpisodeCounts,
        )
        books = books + item
        onResult(Result.success(Unit))
    }

    override fun updateProgress(bookId: String, progress: Progress) {
        val now = Instant.now()
        updateCurrentMember(bookId, now) { participation ->
            if (progress is Progress.Untracked) {
                Completion.clearProgress(participation)
            } else {
                Completion.editProgress(participation, progress)
            }
        }
    }

    override fun setClubPrivacy(privacy: String, onResult: (Result<Unit>) -> Unit) {
        val result = runCatching {
            val parsed = ClubPrivacy.valueOf(privacy)
            club = club.copy(privacy = parsed.name)
        }
        onResult(result)
    }

    override fun markComplete(bookId: String, onResult: (Result<Unit>) -> Unit) {
        val book = books.firstOrNull { it.id == bookId }
        if (book == null) {
            onResult(Result.failure(IllegalArgumentException("Book not found")))
            return
        }
        val now = Instant.now()
        val current = book.participationOf(currentMemberId)
        if (!current.completed) {
            val completed = Completion.markComplete(current, now)
            books = books.map { item ->
                if (item.id != bookId) {
                    item
                } else {
                    item.copy(
                        participation = item.participation + (currentMemberId to completed),
                        activity = item.activity.refreshed(now),
                    )
                }
            }
        }
        onResult(Result.success(Unit))
    }

    override fun markCompletedBeforeJoining(
        bookId: String,
        onResult: (Result<Unit>) -> Unit,
    ) {
        val book = books.firstOrNull { it.id == bookId }
        if (book == null) {
            onResult(Result.failure(IllegalArgumentException("Book not found")))
            return
        }
        val current = book.participationOf(currentMemberId)
        if (current.completed) {
            onResult(Result.failure(IllegalStateException("Item is already completed")))
            return
        }
        val now = Instant.now()
        val completed = Completion.markCompletedBeforeJoining(current)
        books = books.map { item ->
            if (item.id != bookId) {
                item
            } else {
                item.copy(
                    participation = item.participation + (currentMemberId to completed),
                    activity = item.activity.refreshed(now),
                )
            }
        }
        onResult(Result.success(Unit))
    }

    override fun removeCompletion(
        bookId: String,
        completedAt: Instant,
        onResult: (Result<Unit>) -> Unit,
    ) {
        val book = books.firstOrNull { it.id == bookId }
        if (book == null) {
            onResult(Result.failure(IllegalArgumentException("Book not found")))
            return
        }
        val current = book.participationOf(currentMemberId)
        if (completedAt !in current.completionDates) {
            onResult(Result.failure(IllegalArgumentException("Completion date not found")))
            return
        }
        val updated = Completion.removeCompletion(current, completedAt)
        books = books.map { item ->
            if (item.id != bookId) {
                item
            } else {
                item.copy(participation = item.participation + (currentMemberId to updated))
            }
        }
        onResult(Result.success(Unit))
    }

    override fun deleteUntouchedItem(bookId: String, onResult: (Result<Unit>) -> Unit) {
        val book = books.firstOrNull { it.id == bookId }
        if (book == null) {
            onResult(Result.failure(IllegalArgumentException("Book not found")))
            return
        }
        if (book.participation.values.any { ItemSharing.hasSharedData(it) }) {
            onResult(Result.failure(IllegalStateException("Item has member data; use a deletion proposal")))
            return
        }
        books = books.filterNot { it.id == bookId }
        storedMeetings = storedMeetings.filterNot { it.bookId == bookId }
        onResult(Result.success(Unit))
    }

    override fun setItemLiked(
        bookId: String,
        liked: Boolean,
        onResult: (Result<Unit>) -> Unit,
    ) {
        val book = books.firstOrNull { it.id == bookId }
        if (book == null) {
            onResult(Result.failure(IllegalArgumentException("Book not found")))
            return
        }
        val now = Instant.now()
        var participation = book.participationOf(currentMemberId)
        try {
            if (!participation.completed) {
                participation = Completion.markComplete(participation, now)
            }
            participation = Likes.set(participation, liked)
        } catch (e: IllegalArgumentException) {
            onResult(Result.failure(e))
            return
        }
        books = books.map { item ->
            if (item.id != bookId) {
                item
            } else {
                item.copy(
                    participation = item.participation + (currentMemberId to participation),
                    activity = item.activity.refreshed(now),
                )
            }
        }
        onResult(Result.success(Unit))
    }

    override fun setItemRating(
        bookId: String,
        rating: Rating?,
        onResult: (Result<Unit>) -> Unit,
    ) {
        val book = books.firstOrNull { it.id == bookId }
        if (book == null) {
            onResult(Result.failure(IllegalArgumentException("Book not found")))
            return
        }
        val now = Instant.now()
        var participation = book.participationOf(currentMemberId)
        try {
            if (rating != null) {
                if (!participation.completed) {
                    participation = Completion.markComplete(participation, now)
                }
                participation = Ratings.set(participation, rating)
            } else if (participation.completed) {
                participation = Ratings.clear(participation)
            }
        } catch (e: IllegalArgumentException) {
            onResult(Result.failure(e))
            return
        }
        books = books.map { item ->
            if (item.id != bookId) {
                item
            } else {
                item.copy(
                    participation = item.participation + (currentMemberId to participation),
                    activity = item.activity.refreshed(now),
                )
            }
        }
        onResult(Result.success(Unit))
    }

    override fun rememberedMovieRating(bookId: String): Rating? =
        rememberedMovieRatings[bookId]

    override fun setMovieWatched(
        bookId: String,
        watched: Boolean,
        onResult: (Result<Unit>) -> Unit,
    ) {
        val book = books.firstOrNull { it.id == bookId }
        if (book == null) {
            onResult(Result.failure(IllegalArgumentException("Book not found")))
            return
        }
        val now = Instant.now()
        var participation = book.participationOf(currentMemberId)
        try {
            if (watched) {
                if (!participation.completed) {
                    participation = Completion.markComplete(participation, now)
                }
                rememberedMovieRatings[bookId]?.let { remembered ->
                    participation = Ratings.set(participation, remembered)
                }
                rememberedMovieRatings.remove(bookId)
            } else {
                val remembered = participation.rating ?: rememberedMovieRatings[bookId]
                val needsClear = participation.completed ||
                    participation.rating != null ||
                    participation.liked
                if (needsClear) {
                    if (!participation.completed) {
                        participation = Completion.markComplete(participation, now)
                    }
                    participation = Ratings.clear(participation)
                    participation = Likes.set(participation, false)
                }
                participation = Completion.editProgress(
                    participation,
                    Progress.Tracked(ProgressMethod.WATCHED, current = 0, total = 1),
                )
                if (remembered != null) {
                    rememberedMovieRatings[bookId] = remembered
                } else {
                    rememberedMovieRatings.remove(bookId)
                }
            }
        } catch (e: IllegalArgumentException) {
            onResult(Result.failure(e))
            return
        }
        books = books.map { item ->
            if (item.id != bookId) {
                item
            } else {
                item.copy(
                    participation = item.participation + (currentMemberId to participation),
                    activity = item.activity.refreshed(now),
                )
            }
        }
        onResult(Result.success(Unit))
    }

    override fun setMovieLiked(
        bookId: String,
        liked: Boolean,
        onResult: (Result<Unit>) -> Unit,
    ) {
        val book = books.firstOrNull { it.id == bookId }
        if (book == null) {
            onResult(Result.failure(IllegalArgumentException("Book not found")))
            return
        }
        val now = Instant.now()
        var participation = book.participationOf(currentMemberId)
        try {
            if (!participation.completed) {
                participation = Completion.markComplete(participation, now)
                rememberedMovieRatings[bookId]?.let { remembered ->
                    participation = Ratings.set(participation, remembered)
                }
                rememberedMovieRatings.remove(bookId)
            }
            participation = Likes.set(participation, liked)
        } catch (e: IllegalArgumentException) {
            onResult(Result.failure(e))
            return
        }
        books = books.map { item ->
            if (item.id != bookId) {
                item
            } else {
                item.copy(
                    participation = item.participation + (currentMemberId to participation),
                    activity = item.activity.refreshed(now),
                )
            }
        }
        onResult(Result.success(Unit))
    }

    override fun completeBook(
        bookId: String,
        rating: Rating?,
        answers: Map<String, String?>,
        liked: Boolean?,
        onResult: (Result<Unit>) -> Unit,
    ) {
        val book = books.firstOrNull { it.id == bookId }
        if (book == null) {
            onResult(Result.failure(IllegalArgumentException("Book not found")))
            return
        }
        val now = Instant.now()
        var participation = book.participationOf(currentMemberId)
        if (!participation.completed) {
            participation = Completion.markComplete(participation, now)
        }
        participation = if (rating == null) {
            Ratings.clear(participation)
        } else {
            Ratings.set(participation, rating)
        }
        if (liked != null) {
            participation = Likes.set(participation, liked)
        }
        try {
            answers.forEach { (questionId, raw) ->
                val question = resolveQuestion(questionId, bookId, book.mediaType)
                    ?: throw IllegalArgumentException("Question not found")
                participation = Questions.withAnswer(
                    participation,
                    question.id,
                    Questions.normalizeAnswer(raw),
                )
            }
        } catch (e: IllegalArgumentException) {
            onResult(Result.failure(e))
            return
        }
        books = books.map { item ->
            if (item.id != bookId) {
                item
            } else {
                item.copy(
                    participation = item.participation + (currentMemberId to participation),
                    activity = item.activity.refreshed(now),
                )
            }
        }
        onResult(Result.success(Unit))
    }

    override fun setRating(bookId: String, rating: Rating?) {
        val now = Instant.now()
        updateCurrentMember(bookId, now) { participation ->
            if (!participation.completed) {
                participation
            } else if (rating == null) {
                Ratings.clear(participation)
            } else {
                Ratings.set(participation, rating)
            }
        }
    }

    override fun setLiked(bookId: String, liked: Boolean) {
        val now = Instant.now()
        updateCurrentMember(bookId, now) { participation ->
            if (!participation.completed) {
                participation
            } else {
                Likes.set(participation, liked)
            }
        }
    }

    override fun createQuestion(
        prompt: String,
        scope: QuestionScope,
        bookId: String?,
        mediaType: MediaType?,
        onResult: (Result<Unit>) -> Unit,
    ) {
        val normalized = try {
            Questions.normalizePrompt(prompt)
        } catch (e: IllegalArgumentException) {
            onResult(Result.failure(e))
            return
        }
        val resolvedBookId = when (scope) {
            QuestionScope.CLUB -> {
                if (bookId != null) {
                    onResult(
                        Result.failure(
                            IllegalArgumentException("CLUB questions do not take a bookId"),
                        ),
                    )
                    return
                }
                if (mediaType != null) {
                    onResult(
                        Result.failure(
                            IllegalArgumentException("CLUB questions do not take a mediaType"),
                        ),
                    )
                    return
                }
                null
            }
            QuestionScope.MEDIA_TYPE -> {
                if (bookId != null) {
                    onResult(
                        Result.failure(
                            IllegalArgumentException("MEDIA_TYPE questions do not take a bookId"),
                        ),
                    )
                    return
                }
                if (mediaType == null) {
                    onResult(
                        Result.failure(
                            IllegalArgumentException("MEDIA_TYPE questions require a mediaType"),
                        ),
                    )
                    return
                }
                null
            }
            QuestionScope.ITEM -> {
                if (mediaType != null) {
                    onResult(
                        Result.failure(
                            IllegalArgumentException("ITEM questions do not take a mediaType"),
                        ),
                    )
                    return
                }
                val id = bookId?.trim()
                if (id.isNullOrEmpty()) {
                    onResult(
                        Result.failure(
                            IllegalArgumentException("bookId is required for ITEM questions"),
                        ),
                    )
                    return
                }
                if (books.none { it.id == id }) {
                    onResult(Result.failure(IllegalArgumentException("Book not found")))
                    return
                }
                id
            }
        }
        val now = Instant.now()
        val question = Question(
            id = "question-${UUID.randomUUID()}",
            prompt = normalized,
            scope = scope,
            bookId = resolvedBookId,
            mediaType = mediaType.takeIf { scope == QuestionScope.MEDIA_TYPE },
            createdBy = currentMemberId,
            createdAt = now,
            updatedAt = now,
        )
        storedQuestions = storedQuestions + question
        onResult(Result.success(Unit))
    }

    override fun updateQuestion(
        questionId: String,
        prompt: String,
        onResult: (Result<Unit>) -> Unit,
    ) {
        if (questionId == Questions.DEFAULT_QUESTION_ID) {
            onResult(
                Result.failure(IllegalArgumentException("The default question cannot be edited")),
            )
            return
        }
        val existing = storedQuestions.firstOrNull {
            it.id == questionId && it.archivedAt == null && !it.default
        }
        if (existing == null) {
            onResult(Result.failure(IllegalArgumentException("Question not found")))
            return
        }
        val normalized = try {
            Questions.normalizePrompt(prompt)
        } catch (e: IllegalArgumentException) {
            onResult(Result.failure(e))
            return
        }
        storedQuestions = storedQuestions.map { question ->
            if (question.id == questionId) {
                question.copy(prompt = normalized, updatedAt = Instant.now())
            } else {
                question
            }
        }
        onResult(Result.success(Unit))
    }

    override fun setAnswer(bookId: String, questionId: String, answer: String?) {
        val book = books.firstOrNull { it.id == bookId } ?: return
        val participation = book.participationOf(currentMemberId)
        if (!participation.completed) return
        val question = resolveQuestion(questionId, bookId, book.mediaType) ?: return
        val normalized = try {
            Questions.normalizeAnswer(answer)
        } catch (e: IllegalArgumentException) {
            return
        }
        val updated = Questions.withAnswer(participation, question.id, normalized)
        val now = Instant.now()
        books = books.map { item ->
            if (item.id != bookId) {
                item
            } else {
                item.copy(
                    participation = item.participation + (currentMemberId to updated),
                    activity = item.activity.refreshed(now),
                )
            }
        }
    }

    override fun saveAnswers(
        bookId: String,
        answers: Map<String, String?>,
        onResult: (Result<Unit>) -> Unit,
    ) {
        if (answers.isEmpty()) {
            onResult(Result.success(Unit))
            return
        }
        val book = books.firstOrNull { it.id == bookId }
        if (book == null) {
            onResult(Result.failure(IllegalArgumentException("Book not found")))
            return
        }
        var participation = book.participationOf(currentMemberId)
        if (!participation.completed) {
            onResult(
                Result.failure(IllegalStateException("Only completed books can be answered")),
            )
            return
        }
        val resolved = mutableListOf<Pair<Question, String?>>()
        for ((questionId, raw) in answers) {
            val question = resolveQuestion(questionId, bookId, book.mediaType)
            if (question == null) {
                onResult(Result.failure(IllegalArgumentException("Question not found")))
                return
            }
            val normalized = try {
                Questions.normalizeAnswer(raw)
            } catch (e: IllegalArgumentException) {
                onResult(Result.failure(e))
                return
            }
            resolved += question to normalized
        }
        resolved.forEach { (question, normalized) ->
            participation = Questions.withAnswer(participation, question.id, normalized)
        }
        val now = Instant.now()
        books = books.map { item ->
            if (item.id != bookId) {
                item
            } else {
                item.copy(
                    participation = item.participation + (currentMemberId to participation),
                    activity = item.activity.refreshed(now),
                )
            }
        }
        onResult(Result.success(Unit))
    }

    private fun resolveQuestion(
        questionId: String,
        bookId: String,
        mediaType: MediaType,
    ): Question? {
        val question = if (questionId == Questions.DEFAULT_QUESTION_ID) {
            Questions.defaultQuestion
        } else {
            storedQuestions.firstOrNull { it.id == questionId && it.archivedAt == null }
        } ?: return null
        if (!Questions.appliesTo(question, bookId, mediaType)) return null
        return question
    }

    override fun setHidden(
        bookId: String,
        hidden: Boolean,
        onResult: (Result<Unit>) -> Unit,
    ) {
        if (books.none { it.id == bookId }) {
            onResult(Result.failure(IllegalArgumentException("Book not found")))
            return
        }
        updateCurrentMember(bookId, now = null) { participation ->
            ItemVisibility.setHidden(participation, hidden)
        }
        onResult(Result.success(Unit))
    }

    override fun setSkipped(bookId: String, skipped: Boolean) {
        val book = books.firstOrNull { it.id == bookId } ?: return
        if (!ItemVisibility.allowsSkip(book.mediaType)) return
        updateCurrentMember(bookId, now = null) { participation ->
            ItemVisibility.setSkipped(participation, skipped)
        }
    }

    override fun createInvite(onResult: (Result<InviteInfo>) -> Unit) {
        val code = "ABCD2345"
        onResult(
            Result.success(
                InviteInfo(
                    code = code,
                    link = "com.flo.mediaclub://join?code=$code",
                    expiresAt = Instant.now().plus(Duration.ofDays(14)).toString(),
                ),
            ),
        )
    }

    override fun leaveClub(onResult: (Result<Unit>) -> Unit) {
        onResult(Result.success(Unit))
    }

    override fun createMeeting(
        startsAt: Instant,
        bookId: String?,
        hasTime: Boolean,
        onResult: (Result<Unit>) -> Unit,
    ) {
        val now = Instant.now()
        val linkedBook = bookId?.let { id -> books.firstOrNull { it.id == id } }
        if (bookId != null && linkedBook == null) {
            onResult(Result.failure(IllegalArgumentException("Book not found")))
            return
        }
        if (!hasTime && (startsAt.atZone(ZoneOffset.UTC).toLocalTime() != LocalTime.MIDNIGHT)) {
            onResult(
                Result.failure(
                    IllegalArgumentException("startsAt for a date-only meeting must be midnight UTC"),
                ),
            )
            return
        }
        val meeting = ClubMeeting(
            id = "meeting-${UUID.randomUUID()}",
            startsAt = startsAt,
            bookId = bookId,
            status = MeetingStatus.ACTIVE,
            hasTime = hasTime,
        )
        storedMeetings = (storedMeetings + meeting)
            .sortedWith(compareBy({ it.startsAt }, { it.id }))
        if (linkedBook != null) {
            val refreshed = Meetings.activityOnCreate(bookId, linkedBook.activity, now)
            if (refreshed != null) {
                books = books.map { book ->
                    if (book.id == bookId) book.copy(activity = refreshed) else book
                }
            }
        }
        onResult(Result.success(Unit))
    }

    override fun updateMeeting(
        meetingId: String,
        startsAt: Instant,
        bookId: String?,
        hasTime: Boolean?,
        onResult: (Result<Unit>) -> Unit,
    ) {
        val existing = storedMeetings.firstOrNull { it.id == meetingId }
        if (existing != null) {
            if (existing.status == MeetingStatus.CANCELED) {
                onResult(Result.failure(IllegalStateException("Canceled meetings cannot be edited")))
                return
            }
            if (bookId != null && books.none { it.id == bookId }) {
                onResult(Result.failure(IllegalArgumentException("Book not found")))
                return
            }
            val newHasTime = hasTime ?: existing.hasTime
            if (!newHasTime) {
                val invalid = if (existing.seriesId == null) {
                    startsAt.atZone(ZoneOffset.UTC).toLocalTime() != LocalTime.MIDNIGHT
                } else {
                    val series = domainSeries.firstOrNull { it.id == existing.seriesId }
                    series != null &&
                        startsAt.atZone(series.timeZone).toLocalTime() != LocalTime.MIDNIGHT
                }
                if (invalid) {
                    onResult(
                        Result.failure(
                            IllegalArgumentException(
                                "startsAt for a date-only meeting must be midnight in its timezone",
                            ),
                        ),
                    )
                    return
                }
            }
            storedMeetings = storedMeetings.map { meeting ->
                if (meeting.id == meetingId) {
                    meeting.copy(startsAt = startsAt, bookId = bookId, hasTime = newHasTime)
                } else {
                    meeting
                }
            }.sortedWith(compareBy({ it.startsAt }, { it.id }))
            onResult(Result.success(Unit))
            return
        }
        val (series, occurrence) = findVirtualOccurrence(meetingId)
            ?: run {
                onResult(Result.failure(IllegalArgumentException("Meeting not found")))
                return
            }
        if (bookId != null && books.none { it.id == bookId }) {
            onResult(Result.failure(IllegalArgumentException("Book not found")))
            return
        }
        val newHasTime = hasTime ?: occurrence.hasTime
        if (!newHasTime && startsAt.atZone(series.timeZone).toLocalTime() != LocalTime.MIDNIGHT) {
            onResult(
                Result.failure(
                    IllegalArgumentException(
                        "startsAt for a date-only occurrence must be midnight in the series timezone",
                    ),
                ),
            )
            return
        }
        val materialized = ClubMeeting(
            id = occurrence.id,
            startsAt = startsAt,
            bookId = bookId,
            status = MeetingStatus.ACTIVE,
            seriesId = series.id,
            pickerId = occurrence.pickerId,
            occurrenceSlot = occurrence.slot,
            hasTime = newHasTime,
        )
        storedMeetings = (storedMeetings + materialized)
            .sortedWith(compareBy({ it.startsAt }, { it.id }))
        onResult(Result.success(Unit))
    }

    override fun cancelMeeting(meetingId: String) {
        val existing = storedMeetings.firstOrNull { it.id == meetingId }
        if (existing != null) {
            storedMeetings = storedMeetings.map { meeting ->
                if (meeting.id == meetingId) {
                    meeting.copy(status = MeetingStatus.CANCELED)
                } else {
                    meeting
                }
            }
            return
        }
        val (series, occurrence) = findVirtualOccurrence(meetingId) ?: return
        val materialized = ClubMeeting(
            id = occurrence.id,
            startsAt = occurrence.startsAt,
            status = MeetingStatus.CANCELED,
            seriesId = series.id,
            pickerId = occurrence.pickerId,
            occurrenceSlot = occurrence.slot,
            hasTime = occurrence.hasTime,
        )
        storedMeetings = (storedMeetings + materialized)
            .sortedWith(compareBy({ it.startsAt }, { it.id }))
    }

    override fun setRsvp(meetingId: String, response: Rsvp?) {
        val existing = storedMeetings.firstOrNull { it.id == meetingId }
        if (existing != null) {
            storedMeetings = storedMeetings.map { meeting ->
                if (meeting.id != meetingId) {
                    meeting
                } else {
                    val rsvps = if (response == null) {
                        meeting.rsvps - currentMemberId
                    } else {
                        meeting.rsvps + (currentMemberId to response)
                    }
                    meeting.copy(rsvps = rsvps)
                }
            }
            return
        }
        val (series, occurrence) = findVirtualOccurrence(meetingId) ?: return
        // Clearing a response on a projected occurrence changes nothing.
        if (response == null) return
        val materialized = ClubMeeting(
            id = occurrence.id,
            startsAt = occurrence.startsAt,
            status = MeetingStatus.ACTIVE,
            rsvps = mapOf(currentMemberId to response),
            seriesId = series.id,
            pickerId = occurrence.pickerId,
            occurrenceSlot = occurrence.slot,
            hasTime = occurrence.hasTime,
        )
        storedMeetings = (storedMeetings + materialized)
            .sortedWith(compareBy({ it.startsAt }, { it.id }))
    }

    override fun createSeries(
        startDate: LocalDate,
        frequency: SeriesFrequency,
        localTime: LocalTime,
        timeZone: String,
        rotation: List<String>,
        hasTime: Boolean,
        onResult: (Result<Unit>) -> Unit,
    ) {
        try {
            val created = Recurrence.create(
                id = "series-${UUID.randomUUID()}",
                rawDayOfWeek = null,
                rawLocalTime = localTime.toString(),
                rawTimeZone = timeZone,
                rotation = rotation,
                now = Instant.now(),
                hasTime = hasTime,
                rawStartDate = startDate.toString(),
                rawFrequency = frequency.name,
            )
            domainSeries = domainSeries + created
            onResult(Result.success(Unit))
        } catch (e: IllegalArgumentException) {
            onResult(Result.failure(e))
        }
    }

    override fun updateSeries(
        seriesId: String,
        startDate: LocalDate?,
        frequency: SeriesFrequency?,
        localTime: LocalTime?,
        rotation: List<String>?,
        hasTime: Boolean?,
        onResult: (Result<Unit>) -> Unit,
    ) {
        val existing = domainSeries.firstOrNull { it.id == seriesId }
        if (existing == null) {
            onResult(Result.failure(IllegalArgumentException("Series not found")))
            return
        }
        try {
            val stored = storedMeetings.filter { it.seriesId == seriesId }.map { it.toDomain() }
            val edit = Recurrence.edit(
                series = existing,
                newDayOfWeek = null,
                newLocalTime = localTime,
                newRotation = rotation,
                stored = stored,
                now = Instant.now(),
                noRsvps = noRsvpsByMeeting(),
                newHasTime = hasTime,
                newStartDate = startDate,
                newFrequency = frequency,
            )
            val updates = edit.updatedMeetings.associateBy { it.id }
            storedMeetings = storedMeetings.map { meeting ->
                val updated = updates[meeting.id]
                if (updated == null) {
                    meeting
                } else {
                    meeting.copy(
                        startsAt = updated.startsAt,
                        occurrenceSlot = updated.occurrenceSlot,
                        pickerId = updated.pickerId,
                        status = updated.status,
                        hasTime = updated.hasTime,
                    )
                }
            }.sortedWith(compareBy({ it.startsAt }, { it.id }))
            domainSeries = domainSeries.map { if (it.id == seriesId) edit.series else it }
            onResult(Result.success(Unit))
        } catch (e: IllegalArgumentException) {
            onResult(Result.failure(e))
        }
    }

    override fun deleteSeries(seriesId: String) {
        val existing = domainSeries.firstOrNull { it.id == seriesId } ?: return
        val stored = storedMeetings.filter { it.seriesId == seriesId }.map { it.toDomain() }
        val futureIds = Recurrence.futureStoredIds(existing, stored, Instant.now()).toSet()
        storedMeetings = storedMeetings.filter { it.id !in futureIds }
        domainSeries = domainSeries.filter { it.id != seriesId }
    }

    override fun loadProposals() = Unit

    override fun createProposal(
        kind: ProposalKind,
        bookId: String?,
        targetId: String?,
        questionId: String?,
        onResult: (Result<Unit>) -> Unit,
    ) {
        val activeIds = members.map { it.id }.toSet()
        val relevant: Set<String> = when (kind) {
            ProposalKind.DELETE_ITEM -> {
                val book = books.firstOrNull { it.id == bookId }
                if (book == null) {
                    onResult(Result.failure(IllegalArgumentException("Book not found")))
                    return
                }
                book.participation
                    .filterValues { VotingRules.isRelevantParticipation(it) }
                    .keys
            }
            ProposalKind.KICK_MEMBER -> {
                if (targetId == null || members.none { it.id == targetId }) {
                    onResult(Result.failure(IllegalArgumentException("Member not found")))
                    return
                }
                if (targetId == currentMemberId) {
                    onResult(
                        Result.failure(
                            IllegalArgumentException("You cannot propose kicking yourself"),
                        ),
                    )
                    return
                }
                activeIds
            }
            ProposalKind.REVOKE_MEMBER_DATA -> {
                if (targetId == null || members.none { it.id == targetId }) {
                    onResult(Result.failure(IllegalArgumentException("Member not found")))
                    return
                }
                activeIds
            }
            ProposalKind.DELETE_CLUB -> activeIds
            ProposalKind.DELETE_QUESTION -> {
                if (questionId == null) {
                    onResult(Result.failure(IllegalArgumentException("questionId is required")))
                    return
                }
                if (questionId == Questions.DEFAULT_QUESTION_ID) {
                    onResult(
                        Result.failure(
                            IllegalArgumentException("The default question cannot be deleted"),
                        ),
                    )
                    return
                }
                val question = storedQuestions.firstOrNull {
                    it.id == questionId && it.archivedAt == null && !it.default
                }
                if (question == null) {
                    onResult(Result.failure(IllegalArgumentException("Question not found")))
                    return
                }
                val answered = books
                    .flatMap { it.participation.entries }
                    .filter { (_, participation) ->
                        participation.answers[questionId]?.isNotBlank() == true
                    }
                    .map { it.key }
                    .toSet()
                answered intersect activeIds
            }
        }
        val duplicate = storedProposals.any { record ->
            record.proposal.outcome == Outcome.PENDING &&
                record.proposal.kind == kind &&
                when (kind) {
                    ProposalKind.DELETE_ITEM -> record.proposal.bookId == bookId
                    ProposalKind.DELETE_QUESTION -> record.proposal.questionId == questionId
                    ProposalKind.KICK_MEMBER, ProposalKind.REVOKE_MEMBER_DATA ->
                        record.proposal.targetId == targetId
                    ProposalKind.DELETE_CLUB -> true
                }
        }
        if (duplicate) {
            onResult(Result.failure(IllegalStateException("A matching proposal is already pending")))
            return
        }
        val now = Instant.now()
        val proposal = Proposal.create(
            kind = kind,
            relevantMemberIds = relevant,
            targetId = if (kind == ProposalKind.KICK_MEMBER || kind == ProposalKind.REVOKE_MEMBER_DATA) targetId else null,
            targetIsActive = kind == ProposalKind.REVOKE_MEMBER_DATA,
            bookId = if (kind == ProposalKind.DELETE_ITEM) bookId else null,
            questionId = if (kind == ProposalKind.DELETE_QUESTION) questionId else null,
        )
        storedProposals = storedProposals + StoredProposal(
            id = "proposal-${UUID.randomUUID()}",
            proposal = proposal,
            createdBy = currentMemberId,
            createdAt = now,
            updatedAt = now,
        )
        onResult(Result.success(Unit))
    }

    override fun setVote(
        proposalId: String,
        vote: Vote?,
        onResult: (Result<Unit>) -> Unit,
    ) {
        val existing = storedProposals.firstOrNull { it.id == proposalId }
        if (existing == null) {
            onResult(Result.failure(IllegalArgumentException("Proposal not found")))
            return
        }
        if (existing.proposal.outcome != Outcome.PENDING) {
            onResult(Result.failure(IllegalStateException("Proposal is already decided")))
            return
        }
        if (currentMemberId !in existing.proposal.eligibleVoterIds) {
            onResult(Result.failure(IllegalStateException("Not eligible to vote on this proposal")))
            return
        }
        val next = try {
            if (vote == null) {
                existing.proposal.withdrawVote(currentMemberId)
            } else {
                existing.proposal.castVote(currentMemberId, vote)
            }
        } catch (e: IllegalArgumentException) {
            onResult(Result.failure(IllegalStateException(e.message ?: "Vote cannot be changed")))
            return
        }
        val updated = existing.copy(proposal = next, updatedAt = Instant.now())
        storedProposals = storedProposals.map { if (it.id == proposalId) updated else it }
        if (next.outcome == Outcome.APPROVED) applyProposalEffect(next)
        onResult(Result.success(Unit))
    }

    override fun cancelProposal(proposalId: String, onResult: (Result<Unit>) -> Unit) {
        val existing = storedProposals.firstOrNull { it.id == proposalId }
        if (existing == null) {
            onResult(Result.failure(IllegalArgumentException("Proposal not found")))
            return
        }
        if (existing.proposal.outcome != Outcome.PENDING) {
            onResult(Result.failure(IllegalStateException("Proposal is already decided")))
            return
        }
        if (currentMemberId !in existing.proposal.eligibleVoterIds) {
            onResult(Result.failure(IllegalStateException("Not eligible to cancel this proposal")))
            return
        }
        if (existing.proposal.votes[currentMemberId] == Vote.YES) {
            onResult(
                Result.failure(
                    IllegalStateException("You have voted yes and are not blocking this proposal"),
                ),
            )
            return
        }
        val next = existing.proposal.cancel(currentMemberId)
        storedProposals = storedProposals.map {
            if (it.id == proposalId) it.copy(proposal = next, updatedAt = Instant.now()) else it
        }
        onResult(Result.success(Unit))
    }

    private fun applyProposalEffect(proposal: Proposal) {
        when (proposal.kind) {
            ProposalKind.DELETE_ITEM -> {
                val bookId = proposal.bookId ?: return
                books = books.filter { it.id != bookId }
                storedMeetings = storedMeetings.filter { it.bookId != bookId }
            }
            ProposalKind.KICK_MEMBER -> {
                val target = proposal.targetId ?: return
                members = members.filter { it.id != target }
            }
            ProposalKind.REVOKE_MEMBER_DATA -> {
                val target = proposal.targetId ?: return
                books = books
                    .filterNot { book ->
                        val participants = book.participation.keys
                        target in participants && participants.none { it != target }
                    }
                    .map { book ->
                        if (book.participation.containsKey(target)) {
                            book.copy(participation = book.participation - target)
                        } else {
                            book
                        }
                    }
            }
            ProposalKind.DELETE_CLUB -> {
                books = emptyList()
                storedMeetings = emptyList()
                domainSeries = emptyList()
                storedQuestions = emptyList()
                clubDeleted = true
            }
            ProposalKind.DELETE_QUESTION -> {
                val questionId = proposal.questionId ?: return
                storedQuestions = storedQuestions.map { question ->
                    if (question.id == questionId && question.archivedAt == null) {
                        question.copy(archivedAt = Instant.now())
                    } else {
                        question
                    }
                }
            }
        }
    }

    private data class StoredProposal(
        val id: String,
        val proposal: Proposal,
        val createdBy: String,
        val createdAt: Instant,
        val updatedAt: Instant,
    ) {
        fun toClubProposal(): ClubProposal = ClubProposal(
            id = id,
            kind = proposal.kind,
            bookId = proposal.bookId,
            questionId = proposal.questionId,
            targetId = proposal.targetId,
            outcome = proposal.outcome,
            eligibleVoterIds = proposal.eligibleVoterIds.sorted(),
            votes = proposal.votes,
            cancelledBy = proposal.cancelledBy,
            createdBy = createdBy,
            createdAt = createdAt.toString(),
            updatedAt = updatedAt.toString(),
        )
    }

    private fun projectedMeetings(): List<ClubMeeting> {
        val now = Instant.now()
        val from = calendarFrom
        val to = calendarTo
        val noRsvps = noRsvpsByMeeting()
        val projectedById = mutableMapOf<String, SeriesOccurrence>()
        val virtuals = mutableListOf<ClubMeeting>()
        domainSeries.forEach { series ->
            val stored = storedMeetings.filter { it.seriesId == series.id }.map { it.toDomain() }
            val occurrences = if (from != null && to != null) {
                Recurrence.projectRange(series, stored, now, from, to, noRsvps)
            } else {
                Recurrence.project(series, stored, now, noRsvps)
            }
            occurrences.forEach { occurrence ->
                if (occurrence.isVirtual) {
                    virtuals += ClubMeeting(
                        id = occurrence.id,
                        startsAt = occurrence.startsAt,
                        status = occurrence.status,
                        seriesId = series.id,
                        pickerId = occurrence.pickerId,
                        virtual = true,
                        occurrenceSlot = occurrence.slot,
                        hasTime = occurrence.hasTime,
                    )
                } else {
                    projectedById[occurrence.id] = occurrence
                }
            }
        }
        val stored = storedMeetings
            .filter { meeting ->
                if (from == null || to == null) {
                    true
                } else {
                    !meeting.startsAt.isBefore(from) && !meeting.startsAt.isAfter(to)
                }
            }
            .map { meeting ->
                val occurrence = projectedById[meeting.id]
                meeting.copy(
                    pickerId = if (occurrence != null) occurrence.pickerId else meeting.pickerId,
                    status = if (meeting.status == MeetingStatus.CANCELED) {
                        MeetingStatus.CANCELED
                    } else {
                        occurrence?.status ?: meeting.status
                    },
                )
            }
        return (stored + virtuals).sortedWith(compareBy({ it.startsAt }, { it.id }))
    }

    private fun findVirtualOccurrence(meetingId: String): Pair<MeetingSeries, SeriesOccurrence>? {
        val now = Instant.now()
        val noRsvps = noRsvpsByMeeting()
        domainSeries.forEach { series ->
            val slot = Recurrence.occurrenceSlotForId(series, meetingId) ?: return@forEach
            val stored = storedMeetings.filter { it.seriesId == series.id }.map { it.toDomain() }
            val occurrence = Recurrence.projectRange(series, stored, now, slot, slot, noRsvps)
                .firstOrNull { it.id == meetingId && it.isVirtual }
            if (occurrence != null) return series to occurrence
        }
        return null
    }

    private fun noRsvpsByMeeting(): Map<String, Set<String>> =
        storedMeetings
            .associate { meeting ->
                meeting.id to meeting.rsvps.filterValues { it == Rsvp.NO }.keys
            }
            .filterValues { it.isNotEmpty() }

    private fun ClubMeeting.toDomain(): Meeting = Meeting(
        id = id,
        startsAt = startsAt,
        bookId = bookId,
        status = status,
        createdAt = Instant.EPOCH,
        updatedAt = Instant.EPOCH,
        seriesId = seriesId,
        occurrenceSlot = occurrenceSlot,
        pickerId = pickerId,
        hasTime = hasTime,
    )

    private fun MeetingSeries.toClubSeries(): ClubSeries = ClubSeries(
        id = id,
        dayOfWeek = dayOfWeek,
        localTime = localTime,
        timeZone = timeZone.id,
        rotation = rotation,
        hasTime = hasTime,
        startDate = startDate,
        frequency = frequency,
    )

    private fun updateCurrentMember(
        bookId: String,
        now: Instant?,
        transform: (Participation) -> Participation,
    ) {
        books = books.map { book ->
            if (book.id != bookId) {
                book
            } else {
                val updated = transform(book.participationOf(currentMemberId))
                book.copy(
                    participation = book.participation + (currentMemberId to updated),
                    activity = if (now != null) book.activity.refreshed(now) else book.activity,
                )
            }
        }
    }

    companion object {
        private val catalog = listOf(
            BookCandidate(
                hardcoverId = "2767052",
                title = "The Hunger Games",
                authors = listOf("Suzanne Collins"),
                totalPages = 374,
                audioSeconds = 40020,
                releaseYear = 2008,
            ),
            BookCandidate(
                hardcoverId = "44767458",
                title = "Dune",
                authors = listOf("Frank Herbert"),
                totalPages = 412,
                audioSeconds = 75600,
                releaseYear = 1965,
            ),
            BookCandidate(
                hardcoverId = "30183",
                title = "The Left Hand of Darkness",
                authors = listOf("Ursula K. Le Guin"),
                totalPages = 304,
                releaseYear = 1969,
            ),
        )

        private val mediaCatalog = listOf(
            MediaCandidate(
                tmdbId = "550",
                mediaType = MediaType.MOVIE,
                title = "Fight Club",
                overview = "A ticking-time-bomb insomniac and a slippery soap salesman.",
                releaseYear = 1999,
                genres = listOf("Drama"),
            ),
            MediaCandidate(
                tmdbId = "1396",
                mediaType = MediaType.TV,
                title = "Breaking Bad",
                overview = "A chemistry teacher turned methamphetamine manufacturer.",
                releaseYear = 2008,
                genres = listOf("Drama", "Crime"),
                totalSeasons = 5,
                totalEpisodes = 62,
                seasonEpisodeCounts = listOf(7, 13, 13, 13, 16),
            ),
        )

        fun seeded(now: Instant = Instant.now()): InMemoryClubRepository {
            val alex = Member("alex", "Alex")
            val maya = Member("maya", "Maya")
            val sam = Member("sam", "Sam")

            val books = listOf(
                ClubBook(
                    id = "book-1",
                    mediaId = "hardcover:30183",
                    title = "The Left Hand of Darkness",
                    authors = listOf("Ursula K. Le Guin"),
                    totalPages = 304,
                    totalChapters = 20,
                    releaseYear = 1969,
                    activity = ItemActivity(lastActivityAt = now.minus(Duration.ofDays(2))),
                    participation = mapOf(
                        alex.id to Participation(
                            progress = Progress.Tracked(ProgressMethod.PAGES, 152, 304),
                        ),
                        maya.id to Participation(
                            progress = Progress.Tracked(ProgressMethod.CHAPTERS, 5, 20),
                        ),
                    ),
                ),
                ClubBook(
                    id = "book-2",
                    mediaId = "hardcover:1",
                    title = "Piranesi",
                    authors = listOf("Susanna Clarke"),
                    totalPages = 272,
                    totalChapters = 44,
                    releaseYear = 2020,
                    activity = ItemActivity(
                        lastActivityAt = now.minus(Duration.ofDays(10)),
                        window = ActivityWindow.AFTER_ACTIVITY,
                    ),
                    participation = mapOf(
                        alex.id to Participation(
                            progress = Progress.Tracked(ProgressMethod.PAGES, 272, 272),
                            completed = true,
                            hasCompletedBefore = true,
                            completionDates = listOf(now.minus(Duration.ofDays(12))),
                        ),
                        maya.id to Participation(
                            progress = Progress.Tracked(ProgressMethod.PAGES, 204, 272),
                        ),
                        sam.id to Participation(
                            progress = Progress.Tracked(ProgressMethod.CHAPTERS, 40, 44),
                        ),
                    ),
                ),
                ClubBook(
                    id = "book-3",
                    mediaId = "hardcover:2",
                    title = "Project Hail Mary",
                    authors = listOf("Andy Weir"),
                    totalPages = 496,
                    totalChapters = 30,
                    audioSeconds = 58253,
                    releaseYear = 2021,
                    activity = ItemActivity(
                        lastActivityAt = now.minus(Duration.ofDays(3)),
                        window = ActivityWindow.AFTER_ACTIVITY,
                    ),
                    participation = mapOf(
                        sam.id to Participation(
                            progress = Progress.Tracked(ProgressMethod.PAGES, 100, 496),
                        ),
                    ),
                ),
            )

            val meetings = listOf(
                ClubMeeting(
                    id = "meeting-1",
                    startsAt = now.plus(Duration.ofDays(3)),
                    bookId = "book-1",
                    status = MeetingStatus.ACTIVE,
                    rsvps = mapOf(
                        alex.id to Rsvp.YES,
                        maya.id to Rsvp.NO,
                    ),
                ),
                ClubMeeting(
                    id = "meeting-2",
                    startsAt = now.plus(Duration.ofDays(10)),
                    bookId = null,
                    status = MeetingStatus.ACTIVE,
                ),
            )

            return InMemoryClubRepository(
                initialMembers = listOf(alex, maya, sam),
                initialBooks = books,
                currentMemberId = alex.id,
                initialMeetings = meetings,
            )
        }
    }
}
