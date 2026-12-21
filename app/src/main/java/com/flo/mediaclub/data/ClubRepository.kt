package com.flo.mediaclub.data

import com.flo.mediaclub.domain.ClubPermissions
import com.flo.mediaclub.domain.InviteKind
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProposalKind
import com.flo.mediaclub.domain.Question
import com.flo.mediaclub.domain.QuestionScope
import com.flo.mediaclub.domain.Questions
import com.flo.mediaclub.domain.Rating
import com.flo.mediaclub.domain.Rsvp
import com.flo.mediaclub.domain.SeriesFrequency
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/**
 * Club data boundary used by the screens. The app uses [HttpClubRepository];
 * [InMemoryClubRepository] stays available for previews and tests.
 */
interface ClubRepository {
    val club: Club
    val currentMemberId: String
    val members: List<Member>
    val books: List<ClubBook>
    val meetings: List<ClubMeeting>
    val series: List<ClubSeries>
    val proposals: List<ClubProposal>
    /** Pending join requests, loaded for the owner's settings queue. */
    val joinRequests: List<ClubJoinRequest>
        get() = emptyList()
    /** Club questions as returned by the server, built-in default first. */
    val questions: List<Question>
        get() = listOf(Questions.defaultQuestion)
    /** True once an approved `DELETE_CLUB` proposal has deleted this club. */
    val clubDeleted: Boolean
        get() = false
    val currentMember: Member
    val isLoading: Boolean
    val errorMessage: String?

    /** True only for the local dev-identity stub, so UI can label it as demo. */
    val isDemoSession: Boolean
        get() = false

    fun refresh()

    /** Searches Hardcover for books that can be added to the club. */
    fun searchBooks(query: String, onResult: (Result<List<BookCandidate>>) -> Unit)

    /** Adds a Hardcover search result to the club by provider id. */
    fun addBook(hardcoverId: String, totalChapters: Int?, onResult: (Result<Unit>) -> Unit)

    /** Searches TMDB for movies or TV shows that can be added to the club. */
    fun searchMedia(
        mediaType: MediaType,
        query: String,
        onResult: (Result<List<MediaCandidate>>) -> Unit,
    )

    /** Adds a TMDB search result to the club by media type and TMDB id. */
    fun addMedia(mediaType: MediaType, tmdbId: String, onResult: (Result<Unit>) -> Unit)

    fun updateProgress(bookId: String, progress: Progress)

    /** Changes the club's PRIVATE/PUBLIC privacy; the callback reports success or failure. */
    fun setClubPrivacy(privacy: String, onResult: (Result<Unit>) -> Unit = {})

    /** Updates non-owner action/link permissions (owner only). */
    fun setClubPermissions(permissions: ClubPermissions, onResult: (Result<Unit>) -> Unit = {})

    /** Transfers club ownership to an active member (owner only). */
    fun transferOwnership(memberId: String, onResult: (Result<Unit>) -> Unit = {})

    /** Loads pending join requests for the owner. */
    fun loadJoinRequests()

    fun approveJoinRequest(userId: String, onResult: (Result<Unit>) -> Unit = {})

    fun rejectJoinRequest(userId: String, onResult: (Result<Unit>) -> Unit = {})

    fun markComplete(bookId: String, onResult: (Result<Unit>) -> Unit = {})

    /** Marks an incomplete item completed before joining (no completion date appended). */
    fun markCompletedBeforeJoining(bookId: String, onResult: (Result<Unit>) -> Unit = {})

    /** Removes one completion date from the caller's history for [bookId]. */
    fun removeCompletion(
        bookId: String,
        completedAt: Instant,
        onResult: (Result<Unit>) -> Unit = {},
    )

    /** Directly archives an untouched item with no club-readable member data. */
    fun deleteUntouchedItem(bookId: String, onResult: (Result<Unit>) -> Unit)

    /**
     * Sets the caller's like on any media type. Liking an incomplete item
     * auto-completes it first, mirroring the movie card's auto-complete flow.
     */
    fun setItemLiked(
        bookId: String,
        liked: Boolean,
        onResult: (Result<Unit>) -> Unit = {},
    )

    /**
     * Sets or clears the caller's rating on any media type. Rating an
     * incomplete item auto-completes it first.
     */
    fun setItemRating(
        bookId: String,
        rating: Rating?,
        onResult: (Result<Unit>) -> Unit = {},
    )

    /**
     * Sets the caller's own watched state for a movie. Watched completes the
     * movie when needed and restores the rating remembered from the last
     * unwatch; unwatched clears the stored rating and like while the movie is
     * still complete, then sets `WATCHED` progress to `0/1`.
     */
    fun setMovieWatched(
        bookId: String,
        watched: Boolean,
        onResult: (Result<Unit>) -> Unit = {},
    )

    /**
     * Sets the caller's like on a movie. An unwatched movie is watched first
     * (restoring its remembered rating), because liking auto-triggers the eye.
     */
    fun setMovieLiked(
        bookId: String,
        liked: Boolean,
        onResult: (Result<Unit>) -> Unit = {},
    )

    /**
     * Rating cleared client-side when the caller last unwatched [bookId], for
     * placeholder display until the movie is watched again and it is restored.
     */
    fun rememberedMovieRating(bookId: String): Rating?

    /**
     * Marks [bookId] complete, then applies [rating] (null clears it),
     * [liked] when non-null, and each changed answer (null clears it) in
     * order. Stops at the first failure.
     */
    fun completeBook(
        bookId: String,
        rating: Rating?,
        answers: Map<String, String?>,
        liked: Boolean? = null,
        onResult: (Result<Unit>) -> Unit,
    )

    /** Sets or clears the caller's rating on a completed item. */
    fun setRating(bookId: String, rating: Rating?)

    /** Sets (true) or returns to neutral (false) the caller's like on a completed item. */
    fun setLiked(bookId: String, liked: Boolean)

    /** Creates a club-wide, media-type-scoped, or item-scoped question. */
    fun createQuestion(
        prompt: String,
        scope: QuestionScope,
        bookId: String? = null,
        mediaType: MediaType? = null,
        onResult: (Result<Unit>) -> Unit,
    )

    /** Edits a stored question's prompt; scope, bookId, and mediaType are immutable. */
    fun updateQuestion(
        questionId: String,
        prompt: String,
        onResult: (Result<Unit>) -> Unit,
    )

    /** Sets or clears the caller's answer to a question on a completed item. */
    fun setAnswer(bookId: String, questionId: String, answer: String?)

    /** Saves changed answers (null clears) on a completed item, in order. */
    fun saveAnswers(
        bookId: String,
        answers: Map<String, String?>,
        onResult: (Result<Unit>) -> Unit,
    )

    /**
     * Hides or unhides an item from the caller's own Ongoing view. [onResult]
     * reports the stored state so callers can offer an undo only after the
     * hide has actually been applied.
     */
    fun setHidden(
        bookId: String,
        hidden: Boolean,
        onResult: (Result<Unit>) -> Unit = {},
    )

    /** Marks the caller as intending to skip a book or show, or undoes it. */
    fun setSkipped(bookId: String, skipped: Boolean)

    /** Creates a reusable request or auto-join link when permitted. */
    fun createInvite(kind: InviteKind, onResult: (Result<InviteInfo>) -> Unit)

    /** Leaves this club; a departing owner must supply [newOwnerId]. */
    fun leaveClub(newOwnerId: String? = null, onResult: (Result<Unit>) -> Unit)

    /** Loads meetings and projected series occurrences whose time falls in [from]..[to]. */
    fun loadCalendar(from: Instant, to: Instant)

    /** Loads the default meetings snapshot: all stored meetings plus upcoming projections. */
    fun loadMeetings()

    /** Schedules a one-off meeting, optionally linked to a book. */
    fun createMeeting(
        startsAt: Instant,
        bookId: String?,
        hasTime: Boolean = true,
        onResult: (Result<Unit>) -> Unit,
    )

    /** Replaces a meeting's schedule and optional linked book; null hasTime keeps it unchanged. */
    fun updateMeeting(
        meetingId: String,
        startsAt: Instant,
        bookId: String?,
        hasTime: Boolean? = null,
        onResult: (Result<Unit>) -> Unit,
    )

    /** Cancels a meeting (terminal). */
    fun cancelMeeting(meetingId: String)

    /** Sets, changes, or clears the caller's own RSVP; null means no response. */
    fun setRsvp(meetingId: String, response: Rsvp?)

    /**
     * Creates an open-ended series starting on [startDate] (weekly, or monthly
     * on that date's ordinal weekday) with an optional ordered picker rotation.
     */
    fun createSeries(
        startDate: LocalDate,
        frequency: SeriesFrequency,
        localTime: LocalTime,
        timeZone: String,
        rotation: List<String>,
        hasTime: Boolean = true,
        onResult: (Result<Unit>) -> Unit,
    )

    /** Changes the schedule and/or rotation of a series; omitted fields stay unchanged. */
    fun updateSeries(
        seriesId: String,
        startDate: LocalDate?,
        frequency: SeriesFrequency?,
        localTime: LocalTime?,
        rotation: List<String>?,
        hasTime: Boolean? = null,
        onResult: (Result<Unit>) -> Unit,
    )

    /** Stops a series and removes its future occurrences. */
    fun deleteSeries(seriesId: String)

    /** Loads the club's proposals (and current members) for the settings screen. */
    fun loadProposals()

    /**
     * Creates a proposal: [bookId] for `DELETE_ITEM`, [questionId] for
     * `DELETE_QUESTION`, [targetId] for `KICK_MEMBER` / `REVOKE_MEMBER_DATA`,
     * none for `DELETE_CLUB`.
     */
    fun createProposal(
        kind: ProposalKind,
        bookId: String? = null,
        targetId: String? = null,
        questionId: String? = null,
        onResult: (Result<Unit>) -> Unit,
    )

    /** Owner approves a pending proposal. */
    fun approveProposal(proposalId: String, onResult: (Result<Unit>) -> Unit = {})

    /** Owner rejects a pending proposal. */
    fun rejectProposal(proposalId: String, onResult: (Result<Unit>) -> Unit = {})

    /** Creator cancels their own pending proposal. */
    fun cancelProposal(proposalId: String, onResult: (Result<Unit>) -> Unit)
}
