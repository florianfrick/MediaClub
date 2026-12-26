package com.flo.mediaclub.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.flo.mediaclub.domain.ActionPermission
import com.flo.mediaclub.domain.ClubPermissions
import com.flo.mediaclub.domain.ClubPrivacy
import com.flo.mediaclub.domain.Completion
import com.flo.mediaclub.domain.InviteKind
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
import com.flo.mediaclub.domain.ProgressRules
import com.flo.mediaclub.domain.Proposal
import com.flo.mediaclub.domain.ProposalKind
import com.flo.mediaclub.domain.Question
import com.flo.mediaclub.domain.QuestionScope
import com.flo.mediaclub.domain.Questions
import com.flo.mediaclub.domain.Rating
import com.flo.mediaclub.domain.ReadingActivity
import com.flo.mediaclub.domain.Ratings
import com.flo.mediaclub.domain.Recurrence
import com.flo.mediaclub.domain.Rsvp
import com.flo.mediaclub.domain.SeriesFrequency
import com.flo.mediaclub.domain.SeriesOccurrence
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
    override var club by mutableStateOf(
        initialClub.copy(ownerId = initialClub.ownerId.ifBlank { currentMemberId }),
    )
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

    private var storedJoinRequests by mutableStateOf<List<ClubJoinRequest>>(emptyList())

    private var storedQuestions by mutableStateOf<List<Question>>(emptyList())

    override val proposals: List<ClubProposal>
        get() = storedProposals
            .filter { club.ownerId == currentMemberId || it.createdBy == currentMemberId }
            .map { it.toClubProposal() }

    override val joinRequests: List<ClubJoinRequest>
        get() = storedJoinRequests

    override val questions: List<Question>
        get() {
            val defaultDeleted = storedQuestions.any {
                it.id == Questions.DEFAULT_QUESTION_ID && it.archivedAt != null
            }
            val stored = storedQuestions
                .filter { it.archivedAt == null && !it.default }
                .sortedWith(compareBy({ it.createdAt }, { it.id }))
            return (if (defaultDeleted) emptyList() else listOf(Questions.defaultQuestion)) + stored
        }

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
        val now = Instant.now()
        val startProgress = ProgressRules.initialProgress(
            mediaType = MediaType.BOOK,
            totalPages = candidate.totalPages,
            totalChapters = totalChapters,
            audioSeconds = candidate.audioSeconds,
        )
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
            providerRating = candidate.providerRating,
            providerRatingCount = candidate.providerRatingCount,
            createdAt = now,
            participation = mapOf(
                currentMemberId to ReadingActivity.record(
                    Participation(progress = startProgress ?: Progress.Untracked),
                    at = now,
                ),
            ),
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
        val now = Instant.now()
        val startProgress = ProgressRules.initialProgress(
            mediaType = mediaType,
            seasonEpisodeCounts = candidate.seasonEpisodeCounts,
            totalSeasons = candidate.totalSeasons,
            totalEpisodes = candidate.totalEpisodes,
        )
        val item = ClubBook(
            id = id,
            mediaId = MediaTypes.mediaId(mediaType, canonicalId),
            title = candidate.title,
            authors = emptyList(),
            totalPages = null,
            totalChapters = null,
            coverUrl = candidate.coverUrl,
            releaseYear = candidate.releaseYear,
            createdAt = now,
            participation = mapOf(
                currentMemberId to ReadingActivity.record(
                    Participation(progress = startProgress ?: Progress.Untracked),
                    at = now,
                ),
            ),
            mediaType = mediaType,
            overview = candidate.overview,
            genres = candidate.genres,
            totalSeasons = candidate.totalSeasons,
            totalEpisodes = candidate.totalEpisodes,
            seasonEpisodeCounts = candidate.seasonEpisodeCounts,
            providerRating = candidate.providerRating,
            providerRatingCount = candidate.providerRatingCount,
        )
        books = books + item
        onResult(Result.success(Unit))
    }

    override fun updateProgress(bookId: String, progress: Progress) {
        val now = Instant.now()
        updateCurrentMember(bookId) { participation ->
            if (progress is Progress.Untracked) {
                Completion.clearProgress(participation, now)
            } else {
                Completion.editProgress(participation, progress, now)
            }
        }
    }

    override fun setClubPrivacy(privacy: String, onResult: (Result<Unit>) -> Unit) {
        val result = runCatching {
            if (club.ownerId != currentMemberId) {
                throw IllegalStateException("Only the club owner can change privacy")
            }
            val parsed = ClubPrivacy.valueOf(privacy)
            club = club.copy(privacy = parsed.name)
        }
        onResult(result)
    }

    override fun setClubPermissions(
        permissions: ClubPermissions,
        onResult: (Result<Unit>) -> Unit,
    ) {
        val result = runCatching {
            if (club.ownerId != currentMemberId) {
                throw IllegalStateException("Only the club owner can change permissions")
            }
            club = club.copy(permissions = permissions)
        }
        onResult(result)
    }

    override fun transferOwnership(memberId: String, onResult: (Result<Unit>) -> Unit) {
        val result = runCatching {
            if (club.ownerId != currentMemberId) {
                throw IllegalStateException("Only the club owner can transfer ownership")
            }
            if (members.none { it.id == memberId && !it.isFormer }) {
                throw IllegalArgumentException("The new owner must be an active member")
            }
            club = club.copy(ownerId = memberId)
        }
        onResult(result)
    }

    override fun loadJoinRequests() = Unit

    override fun approveJoinRequest(userId: String, onResult: (Result<Unit>) -> Unit) {
        val result = runCatching {
            if (club.ownerId != currentMemberId) {
                throw IllegalStateException("Only the club owner can approve join requests")
            }
            val request = storedJoinRequests.firstOrNull { it.userId == userId }
                ?: throw IllegalArgumentException("Join request not found")
            storedJoinRequests = storedJoinRequests.filterNot { it.userId == userId }
            if (members.any { it.id == userId }) {
                members = members.map { member ->
                    if (member.id == userId) {
                        member.copy(name = request.name, status = "ACTIVE")
                    } else {
                        member
                    }
                }
            } else {
                members = members + Member(userId, request.name)
            }
        }
        onResult(result)
    }

    override fun rejectJoinRequest(userId: String, onResult: (Result<Unit>) -> Unit) {
        val result = runCatching {
            if (club.ownerId != currentMemberId) {
                throw IllegalStateException("Only the club owner can reject join requests")
            }
            if (storedJoinRequests.none { it.userId == userId }) {
                throw IllegalArgumentException("Join request not found")
            }
            storedJoinRequests = storedJoinRequests.filterNot { it.userId == userId }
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
        val completed = Completion.markCompletedBeforeJoining(current)
        books = books.map { item ->
            if (item.id != bookId) {
                item
            } else {
                item.copy(
                    participation = item.participation + (currentMemberId to completed),
                )
            }
        }
        onResult(Result.success(Unit))
    }

    override fun deleteUntouchedItem(bookId: String, onResult: (Result<Unit>) -> Unit) {
        if (club.ownerId != currentMemberId &&
            club.permissions.deleteItem != ActionPermission.DIRECT
        ) {
            onResult(Result.failure(IllegalStateException("You do not have permission to delete items directly")))
            return
        }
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
                )
            }
        }
        onResult(Result.success(Unit))
    }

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
            participation = if (watched) {
                if (participation.completed) {
                    participation
                } else {
                    Completion.markComplete(participation, now)
                }
            } else {
                Completion.editProgress(
                    participation,
                    Progress.Tracked(ProgressMethod.WATCHED, current = 0, total = 1),
                    now,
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
                )
            }
        }
        onResult(Result.success(Unit))
    }

    override fun setRating(bookId: String, rating: Rating?) {
        updateCurrentMember(bookId) { participation ->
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
        updateCurrentMember(bookId) { participation ->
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
        books = books.map { item ->
            if (item.id != bookId) {
                item
            } else {
                item.copy(
                    participation = item.participation + (currentMemberId to updated),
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
        books = books.map { item ->
            if (item.id != bookId) {
                item
            } else {
                item.copy(
                    participation = item.participation + (currentMemberId to participation),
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
        val question = questions.firstOrNull { it.id == questionId } ?: return null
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
        updateCurrentMember(bookId) { participation ->
            ItemVisibility.setHidden(participation, hidden)
        }
        onResult(Result.success(Unit))
    }

    override fun setSkipped(bookId: String, skipped: Boolean) {
        val book = books.firstOrNull { it.id == bookId } ?: return
        if (!ItemVisibility.allowsSkip(book.mediaType)) return
        updateCurrentMember(bookId) { participation ->
            ItemVisibility.setSkipped(participation, skipped)
        }
    }

    override fun createInvite(kind: InviteKind, onResult: (Result<InviteInfo>) -> Unit) {
        val result = runCatching {
            if (club.ownerId != currentMemberId && !club.permissions.allowsCreatingLink(kind)) {
                throw IllegalStateException("You do not have permission to create this link")
            }
            val code = "ABCD2345"
            InviteInfo(
                code = code,
                link = "com.flo.mediaclub://join?code=$code",
                expiresAt = Instant.now().plus(Duration.ofHours(72)).toString(),
                kind = kind,
            )
        }
        onResult(result)
    }

    override fun leaveClub(newOwnerId: String?, onResult: (Result<Unit>) -> Unit) {
        val result = runCatching {
            val current = members.firstOrNull { it.id == currentMemberId }
                ?: throw IllegalStateException("Member not found")
            if (current.status == "KICKED") {
                throw IllegalStateException("Removed members cannot leave the club")
            }
            if (current.status == "LEFT") {
                return@runCatching Unit
            }
            if (club.ownerId == currentMemberId) {
                if (newOwnerId == null) {
                    throw IllegalArgumentException("Choose a new owner before leaving the club")
                }
                val target = members.firstOrNull { it.id == newOwnerId && !it.isFormer }
                    ?: throw IllegalArgumentException("Choose an active member as the new owner")
                if (target.id == currentMemberId) {
                    throw IllegalArgumentException("Choose another member as the new owner")
                }
                club = club.copy(ownerId = target.id)
            } else if (newOwnerId != null) {
                throw IllegalArgumentException("Only the club owner can transfer ownership")
            }
            members = members.map { member ->
                if (member.id == currentMemberId) {
                    member.copy(status = "LEFT")
                } else {
                    member
                }
            }
        }
        onResult(result)
    }

    override fun createMeeting(
        startsAt: Instant,
        bookId: String?,
        hasTime: Boolean,
        onResult: (Result<Unit>) -> Unit,
    ) {
        if (bookId != null && books.none { it.id == bookId }) {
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
        removeSeries(seriesId)
    }

    override fun loadProposals() = Unit

    override fun createProposal(
        kind: ProposalKind,
        bookId: String?,
        targetId: String?,
        questionId: String?,
        onResult: (Result<Unit>) -> Unit,
    ) {
        val owner = club.ownerId == currentMemberId
        val permission = club.permissions.forKind(kind)
        if (!owner && permission == ActionPermission.OFF) {
            onResult(Result.failure(IllegalStateException("You do not have permission to propose or perform this action")))
            return
        }
        val direct = owner || permission == ActionPermission.DIRECT
        val outcome = if (direct) Outcome.APPROVED else Outcome.PENDING
        val decidedBy = if (direct) currentMemberId else null
        val pending = outcome == Outcome.PENDING
        val now = Instant.now()
        val proposal = when (kind) {
            ProposalKind.DELETE_ITEM -> {
                if (bookId == null || books.none { it.id == bookId }) {
                    onResult(Result.failure(IllegalArgumentException("Book not found")))
                    return
                }
                if (pending && storedProposals.any {
                        it.proposal.outcome == Outcome.PENDING &&
                            it.proposal.kind == kind &&
                            it.proposal.bookId == bookId
                    }
                ) {
                    onResult(Result.failure(IllegalStateException("A deletion proposal for this book is already pending")))
                    return
                }
                Proposal(kind = kind, bookId = bookId, outcome = outcome, decidedBy = decidedBy)
            }
            ProposalKind.DELETE_QUESTION -> {
                if (questionId == null) {
                    onResult(Result.failure(IllegalArgumentException("questionId is required")))
                    return
                }
                val question = questions.firstOrNull { it.id == questionId }
                if (question == null) {
                    onResult(Result.failure(IllegalArgumentException("Question not found")))
                    return
                }
                if (pending && storedProposals.any {
                        it.proposal.outcome == Outcome.PENDING &&
                            it.proposal.kind == kind &&
                            it.proposal.questionId == questionId
                    }
                ) {
                    onResult(Result.failure(IllegalStateException("A deletion proposal for this question is already pending")))
                    return
                }
                Proposal(kind = kind, questionId = questionId, outcome = outcome, decidedBy = decidedBy)
            }
            ProposalKind.KICK_MEMBER -> {
                val target = targetId?.let { id -> members.firstOrNull { it.id == id } }
                if (target == null) {
                    onResult(Result.failure(IllegalArgumentException("Member not found")))
                    return
                }
                if (targetId == currentMemberId) {
                    onResult(Result.failure(IllegalArgumentException("You cannot kick yourself")))
                    return
                }
                if (targetId == club.ownerId) {
                    onResult(Result.failure(IllegalStateException("The club owner cannot be kicked")))
                    return
                }
                if (target.isFormer) {
                    onResult(Result.failure(IllegalStateException("Only active members can be kicked")))
                    return
                }
                if (pending && storedProposals.any {
                        it.proposal.outcome == Outcome.PENDING &&
                            it.proposal.kind == kind &&
                            it.proposal.targetId == targetId
                    }
                ) {
                    onResult(Result.failure(IllegalStateException("A kick proposal for this member is already pending")))
                    return
                }
                Proposal(kind = kind, targetId = targetId, outcome = outcome, decidedBy = decidedBy)
            }
            ProposalKind.REVOKE_MEMBER_DATA -> {
                if (targetId == null || members.none { it.id == targetId }) {
                    onResult(Result.failure(IllegalArgumentException("Member not found")))
                    return
                }
                if (targetId == club.ownerId) {
                    onResult(Result.failure(IllegalStateException("The club owner's data cannot be revoked")))
                    return
                }
                if (pending && storedProposals.any {
                        it.proposal.outcome == Outcome.PENDING &&
                            it.proposal.kind == kind &&
                            it.proposal.targetId == targetId
                    }
                ) {
                    onResult(Result.failure(IllegalStateException("A revocation proposal is already pending")))
                    return
                }
                Proposal(kind = kind, targetId = targetId, outcome = outcome, decidedBy = decidedBy)
            }
            ProposalKind.DELETE_SERIES -> {
                if (bookId != null) {
                    onResult(Result.failure(IllegalArgumentException("DELETE_SERIES does not take a bookId")))
                    return
                }
                if (questionId != null) {
                    onResult(Result.failure(IllegalArgumentException("DELETE_SERIES does not take a questionId")))
                    return
                }
                if (targetId == null || domainSeries.none { it.id == targetId }) {
                    onResult(Result.failure(IllegalArgumentException("Series not found")))
                    return
                }
                if (pending && storedProposals.any {
                        it.proposal.outcome == Outcome.PENDING &&
                            it.proposal.kind == kind &&
                            it.proposal.targetId == targetId
                    }
                ) {
                    onResult(
                        Result.failure(
                            IllegalStateException(
                                "A deletion proposal for this regular meeting is already pending",
                            ),
                        ),
                    )
                    return
                }
                Proposal(kind = kind, targetId = targetId, outcome = outcome, decidedBy = decidedBy)
            }
            ProposalKind.DELETE_CLUB -> {
                if (pending && storedProposals.any {
                        it.proposal.outcome == Outcome.PENDING && it.proposal.kind == kind
                    }
                ) {
                    onResult(Result.failure(IllegalStateException("A club deletion proposal is already pending")))
                    return
                }
                Proposal(kind = kind, outcome = outcome, decidedBy = decidedBy)
            }
        }
        storedProposals = storedProposals + StoredProposal(
            id = "proposal-${UUID.randomUUID()}",
            proposal = proposal,
            createdBy = currentMemberId,
            createdAt = now,
            updatedAt = now,
        )
        if (proposal.outcome == Outcome.APPROVED) applyProposalEffect(proposal)
        onResult(Result.success(Unit))
    }

    override fun approveProposal(proposalId: String, onResult: (Result<Unit>) -> Unit) {
        val existing = storedProposals.firstOrNull { it.id == proposalId }
        if (existing == null) {
            onResult(Result.failure(IllegalArgumentException("Proposal not found")))
            return
        }
        if (club.ownerId != currentMemberId) {
            onResult(Result.failure(IllegalStateException("Only the club owner can approve proposals")))
            return
        }
        if (existing.proposal.outcome != Outcome.PENDING) {
            onResult(Result.failure(IllegalStateException("Proposal is already decided")))
            return
        }
        approvalConflict(existing.proposal)?.let { conflict ->
            onResult(Result.failure(IllegalStateException(conflict)))
            return
        }
        val next = existing.proposal.approve(currentMemberId)
        storedProposals = storedProposals.map {
            if (it.id == proposalId) it.copy(proposal = next, updatedAt = Instant.now()) else it
        }
        applyProposalEffect(next)
        onResult(Result.success(Unit))
    }

    override fun rejectProposal(proposalId: String, onResult: (Result<Unit>) -> Unit) {
        val existing = storedProposals.firstOrNull { it.id == proposalId }
        if (existing == null) {
            onResult(Result.failure(IllegalArgumentException("Proposal not found")))
            return
        }
        if (club.ownerId != currentMemberId) {
            onResult(Result.failure(IllegalStateException("Only the club owner can reject proposals")))
            return
        }
        if (existing.proposal.outcome != Outcome.PENDING) {
            onResult(Result.failure(IllegalStateException("Proposal is already decided")))
            return
        }
        val next = existing.proposal.reject(currentMemberId)
        storedProposals = storedProposals.map {
            if (it.id == proposalId) it.copy(proposal = next, updatedAt = Instant.now()) else it
        }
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
        if (existing.createdBy != currentMemberId) {
            onResult(Result.failure(IllegalStateException("Only the creator can cancel this proposal")))
            return
        }
        val next = existing.proposal.reject(currentMemberId)
        storedProposals = storedProposals.map {
            if (it.id == proposalId) it.copy(proposal = next, updatedAt = Instant.now()) else it
        }
        onResult(Result.success(Unit))
    }

    private fun approvalConflict(proposal: Proposal): String? = when (proposal.kind) {
        ProposalKind.DELETE_ITEM ->
            if (books.none { it.id == proposal.bookId }) "The item no longer exists" else null
        ProposalKind.DELETE_QUESTION -> {
            val exists = questions.any { it.id == proposal.questionId }
            if (exists) null else "The question no longer exists"
        }
        ProposalKind.DELETE_SERIES ->
            if (domainSeries.none { it.id == proposal.targetId }) {
                "The regular meeting no longer exists"
            } else {
                null
            }
        ProposalKind.KICK_MEMBER -> {
            val target = members.firstOrNull { it.id == proposal.targetId }
            when {
                proposal.targetId == club.ownerId -> "The club owner cannot be kicked"
                target == null -> "Member not found"
                target.isFormer -> "Only active members can be kicked"
                else -> null
            }
        }
        ProposalKind.REVOKE_MEMBER_DATA -> {
            val target = members.firstOrNull { it.id == proposal.targetId }
            when {
                proposal.targetId == club.ownerId -> "The club owner's data cannot be revoked"
                target == null -> "Member not found"
                else -> null
            }
        }
        ProposalKind.DELETE_CLUB -> null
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
                storedJoinRequests = emptyList()
                clubDeleted = true
            }
            ProposalKind.DELETE_QUESTION -> {
                val questionId = proposal.questionId ?: return
                val now = Instant.now()
                if (questionId == Questions.DEFAULT_QUESTION_ID) {
                    val hasTombstone = storedQuestions.any {
                        it.id == questionId && it.archivedAt != null
                    }
                    if (!hasTombstone) {
                        storedQuestions = storedQuestions + Questions.defaultQuestion.copy(
                            archivedAt = now,
                        )
                    }
                } else {
                    storedQuestions = storedQuestions.map { question ->
                        if (question.id == questionId && question.archivedAt == null) {
                            question.copy(archivedAt = now)
                        } else {
                            question
                        }
                    }
                }
            }
            ProposalKind.DELETE_SERIES -> {
                val seriesId = proposal.targetId ?: return
                removeSeries(seriesId)
            }
        }
    }

    private fun removeSeries(seriesId: String) {
        val existing = domainSeries.firstOrNull { it.id == seriesId } ?: return
        val stored = storedMeetings.filter { it.seriesId == seriesId }.map { it.toDomain() }
        val futureIds = Recurrence.futureStoredIds(existing, stored, Instant.now()).toSet()
        storedMeetings = storedMeetings.filter { it.id !in futureIds }
        domainSeries = domainSeries.filter { it.id != seriesId }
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
            decidedBy = proposal.decidedBy,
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
        transform: (Participation) -> Participation,
    ) {
        books = books.map { book ->
            if (book.id != bookId) {
                book
            } else {
                val updated = transform(book.participationOf(currentMemberId))
                book.copy(
                    participation = book.participation + (currentMemberId to updated),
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
                providerRating = 8.4,
                providerRatingCount = 69000,
            ),
            BookCandidate(
                hardcoverId = "44767458",
                title = "Dune",
                authors = listOf("Frank Herbert"),
                totalPages = 412,
                audioSeconds = 75600,
                releaseYear = 1965,
                providerRating = 8.4,
                providerRatingCount = 12345,
            ),
            BookCandidate(
                hardcoverId = "30183",
                title = "The Left Hand of Darkness",
                authors = listOf("Ursula K. Le Guin"),
                totalPages = 304,
                releaseYear = 1969,
                providerRating = 8.4,
                providerRatingCount = 4821,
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
                providerRating = 8.4,
                providerRatingCount = 30000,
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
                providerRating = 9.5,
                providerRatingCount = 15000,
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
                    providerRating = 8.4,
                    providerRatingCount = 4821,
                    overview = "An envoy journeys to an icy world.",
                    coverUrl = "https://covers.openlibrary.org/b/isbn/9780441478125-M.jpg",
                    genres = listOf("Science Fiction", "Classic"),
                    participation = mapOf(
                        alex.id to ReadingActivity.record(
                            Participation(
                                progress = Progress.Tracked(ProgressMethod.PAGES, 152, 304),
                            ),
                            at = now.minus(Duration.ofDays(2)),
                        ),
                        maya.id to ReadingActivity.record(
                            Participation(
                                progress = Progress.Tracked(ProgressMethod.CHAPTERS, 5, 20),
                            ),
                            at = now.minus(Duration.ofDays(1)),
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
                    providerRating = 8.1,
                    providerRatingCount = 3152,
                    overview = "A man explores an infinite house of statues and tides.",
                    coverUrl = "https://covers.openlibrary.org/b/isbn/9781635575637-M.jpg",
                    genres = listOf("Fantasy", "Mystery"),
                    participation = mapOf(
                        alex.id to ReadingActivity.record(
                            Participation(
                                progress = Progress.Tracked(ProgressMethod.PAGES, 272, 272),
                                completed = true,
                                completedAt = now.minus(Duration.ofDays(12)),
                            ),
                            at = now.minus(Duration.ofDays(12)),
                        ),
                        maya.id to ReadingActivity.record(
                            Participation(
                                progress = Progress.Tracked(ProgressMethod.PAGES, 204, 272),
                            ),
                            at = now.minus(Duration.ofDays(10)),
                        ),
                        sam.id to ReadingActivity.record(
                            Participation(
                                progress = Progress.Tracked(ProgressMethod.CHAPTERS, 40, 44),
                            ),
                            at = now.minus(Duration.ofDays(9)),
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
                    providerRating = 9.0,
                    providerRatingCount = 8940,
                    overview = "A lone astronaut wakes up with amnesia.",
                    coverUrl = "https://covers.openlibrary.org/b/isbn/9780593135204-M.jpg",
                    genres = listOf("Science Fiction", "Adventure"),
                    participation = mapOf(
                        sam.id to ReadingActivity.record(
                            Participation(
                                progress = Progress.Tracked(ProgressMethod.PAGES, 100, 496),
                            ),
                            at = now.minus(Duration.ofDays(3)),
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
