package com.flo.mediaclub.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.flo.mediaclub.domain.Completion
import com.flo.mediaclub.domain.ItemActivity
import com.flo.mediaclub.domain.Likes
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.MeetingStatus
import com.flo.mediaclub.domain.Outcome
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import com.flo.mediaclub.domain.ProposalKind
import com.flo.mediaclub.domain.Question
import com.flo.mediaclub.domain.QuestionScope
import com.flo.mediaclub.domain.Questions
import com.flo.mediaclub.domain.Rating
import com.flo.mediaclub.domain.Ratings
import com.flo.mediaclub.domain.Rsvp
import com.flo.mediaclub.domain.SeriesFrequency
import com.flo.mediaclub.domain.Vote
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/**
 * Repository backed by the MediaClub HTTP API (local server or deployed API
 * Gateway). Every successful mutation returns the updated library snapshot,
 * which replaces local state.
 *
 * Auth headers and retry behavior live in [ApiClient]: dev mode sends
 * `X-Dev-User-Id`; Cognito mode sends `Authorization: Bearer <access token>`
 * and refreshes once on 401 before returning to sign-in.
 */
class HttpClubRepository(
    baseUrl: String,
    private val clubId: String,
    private val auth: ApiAuth,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : ClubRepository {
    private val api = ApiClient(baseUrl, auth)
    private val rememberedMovieRatings = mutableMapOf<String, Rating>()
    private var calendarFrom: Instant? = null
    private var calendarTo: Instant? = null
    private var meetingsRequestId = 0
    override var currentMemberId by mutableStateOf(auth.devUserId.orEmpty())
        private set

    override val isDemoSession: Boolean
        get() = auth.devUserId != null

    override var members by mutableStateOf<List<Member>>(emptyList())
        private set

    override var books by mutableStateOf<List<ClubBook>>(emptyList())
        private set

    override var meetings by mutableStateOf<List<ClubMeeting>>(emptyList())
        private set

    override var series by mutableStateOf<List<ClubSeries>>(emptyList())
        private set

    override var proposals by mutableStateOf<List<ClubProposal>>(emptyList())
        private set

    override var questions by mutableStateOf<List<Question>>(listOf(Questions.defaultQuestion))
        private set

    override var clubDeleted by mutableStateOf(false)
        private set

    override var isLoading by mutableStateOf(false)
        private set

    override var errorMessage by mutableStateOf<String?>(null)
        private set

    override val currentMember: Member
        get() = members.firstOrNull { it.id == currentMemberId }
            ?: Member(currentMemberId, currentMemberId)

    init {
        refresh()
    }

    override fun refresh() {
        scope.launch {
            if (isLoading) return@launch
            isLoading = true
            try {
                val requestId = ++meetingsRequestId
                applySnapshot(parseSnapshot(api.request("GET", "/clubs/$clubId/library")))
                val snapshot = parseMeetings(api.request("GET", meetingsUrl()))
                if (requestId == meetingsRequestId) applyMeetings(snapshot)
                errorMessage = null
            } catch (e: Exception) {
                errorMessage = e.message ?: "Could not reach the club server."
            } finally {
                isLoading = false
            }
        }
    }

    override fun loadCalendar(from: Instant, to: Instant) {
        calendarFrom = from
        calendarTo = to
        val requestId = ++meetingsRequestId
        scope.launch {
            try {
                val snapshot = parseMeetings(api.request("GET", meetingsUrl()))
                if (requestId == meetingsRequestId) {
                    applyMeetings(snapshot)
                    errorMessage = null
                }
            } catch (e: Exception) {
                if (requestId == meetingsRequestId) {
                    errorMessage = e.message ?: "Could not load meetings."
                }
            }
        }
    }

    override fun loadMeetings() {
        calendarFrom = null
        calendarTo = null
        val requestId = ++meetingsRequestId
        scope.launch {
            try {
                val snapshot = parseMeetings(api.request("GET", meetingsUrl()))
                if (requestId == meetingsRequestId) {
                    applyMeetings(snapshot)
                    errorMessage = null
                }
            } catch (e: Exception) {
                if (requestId == meetingsRequestId) {
                    errorMessage = e.message ?: "Could not load meetings."
                }
            }
        }
    }

    private fun meetingsUrl(): String {
        val from = calendarFrom
        val to = calendarTo
        return if (from != null && to != null) {
            val encodedFrom = URLEncoder.encode(from.toString(), "UTF-8")
            val encodedTo = URLEncoder.encode(to.toString(), "UTF-8")
            "/clubs/$clubId/meetings?from=$encodedFrom&to=$encodedTo"
        } else {
            "/clubs/$clubId/meetings"
        }
    }

    /** Re-fetches the visible calendar range (or the default snapshot) after a mutation. */
    private suspend fun reloadMeetings() {
        val snapshot = parseMeetings(api.request("GET", meetingsUrl()))
        applyMeetings(snapshot)
    }

    override fun searchBooks(query: String, onResult: (Result<List<BookCandidate>>) -> Unit) {
        scope.launch {
            try {
                val encoded = URLEncoder.encode(query.trim(), "UTF-8")
                val response = JSONObject(api.request("GET", "/books/search?q=$encoded"))
                val results = response.optJSONArray("results") ?: JSONArray()
                val parsed = (0 until results.length()).map { index ->
                    val item = results.getJSONObject(index)
                    BookCandidate(
                        hardcoverId = item.getString("hardcoverId"),
                        title = item.getString("title"),
                        authors = item.optJSONArray("authors").toStringList(),
                        totalPages = item.optNullableInt("totalPages"),
                        audioSeconds = item.optNullableInt("audioSeconds"),
                        coverUrl = item.optNullableString("coverUrl"),
                        releaseYear = item.optNullableInt("releaseYear"),
                    )
                }
                errorMessage = null
                onResult(Result.success(parsed))
            } catch (e: Exception) {
                onResult(Result.failure(e))
            }
        }
    }

    override fun addBook(
        hardcoverId: String,
        totalChapters: Int?,
        onResult: (Result<Unit>) -> Unit,
    ) {
        scope.launch {
            try {
                val body = JSONObject()
                    .put("hardcoverId", hardcoverId)
                    .apply {
                        if (totalChapters != null) put("totalChapters", totalChapters)
                    }
                    .toString()
                applySnapshot(parseSnapshot(api.request("POST", "/clubs/$clubId/books", body)))
                errorMessage = null
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                errorMessage = e.message ?: "Could not add the book."
                onResult(Result.failure(e))
            }
        }
    }

    override fun searchMedia(
        mediaType: MediaType,
        query: String,
        onResult: (Result<List<MediaCandidate>>) -> Unit,
    ) {
        scope.launch {
            try {
                val encoded = URLEncoder.encode(query.trim(), "UTF-8")
                val response = JSONObject(
                    api.request(
                        "GET",
                        "/media/search?mediaType=${mediaType.name}&q=$encoded",
                    ),
                )
                val results = response.optJSONArray("results") ?: JSONArray()
                val parsed = (0 until results.length()).map { index ->
                    val item = results.getJSONObject(index)
                    MediaCandidate(
                        tmdbId = item.getString("tmdbId"),
                        mediaType = runCatching {
                            MediaType.valueOf(item.optString("mediaType", mediaType.name))
                        }.getOrDefault(mediaType),
                        title = item.getString("title"),
                        overview = item.optNullableString("overview"),
                        coverUrl = item.optNullableString("coverUrl"),
                        releaseYear = item.optNullableInt("releaseYear"),
                    )
                }
                errorMessage = null
                onResult(Result.success(parsed))
            } catch (e: Exception) {
                onResult(Result.failure(e))
            }
        }
    }

    override fun addMedia(
        mediaType: MediaType,
        tmdbId: String,
        onResult: (Result<Unit>) -> Unit,
    ) {
        scope.launch {
            try {
                val body = JSONObject()
                    .put("mediaType", mediaType.name)
                    .put("tmdbId", tmdbId)
                    .toString()
                applySnapshot(parseSnapshot(api.request("POST", "/clubs/$clubId/media", body)))
                errorMessage = null
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                errorMessage = e.message ?: "Could not add the title."
                onResult(Result.failure(e))
            }
        }
    }

    override fun updateProgress(bookId: String, progress: Progress) {
        scope.launch {
            runMutation {
                val body = when (progress) {
                    Progress.Untracked -> JSONObject()
                        .put("progress", JSONObject.NULL)
                        .toString()
                    is Progress.Tracked -> JSONObject()
                        .put("method", progress.method.name)
                        .put("current", progress.current)
                        .put("total", progress.total)
                        .toString()
                }
                api.request("PUT", "/clubs/$clubId/books/$bookId/progress", body)
            }
        }
    }

    override fun markComplete(bookId: String) {
        scope.launch {
            runMutation {
                api.request("POST", "/clubs/$clubId/books/$bookId/complete")
            }
        }
    }

    override fun rememberedMovieRating(bookId: String): Rating? =
        rememberedMovieRatings[bookId]

    override fun setMovieWatched(
        bookId: String,
        watched: Boolean,
        onResult: (Result<Unit>) -> Unit,
    ) {
        scope.launch {
            val book = books.firstOrNull { it.id == bookId }
            if (book == null) {
                errorMessage = "Book not found"
                onResult(Result.failure(IllegalArgumentException("Book not found")))
                return@launch
            }
            val previousBooks = books
            val previousRemembered = rememberedMovieRatings[bookId]
            val current = book.participationOf(currentMemberId)
            val now = Instant.now()
            var lastSnapshot: String? = null
            try {
                if (watched) {
                    var optimistic = current
                    if (!optimistic.completed) {
                        optimistic = Completion.markComplete(optimistic, now)
                    }
                    previousRemembered?.let { remembered ->
                        optimistic = Ratings.set(optimistic, remembered)
                    }
                    setLocalParticipation(bookId, optimistic, now)

                    if (!current.completed) {
                        lastSnapshot = api.request(
                            "POST",
                            "/clubs/$clubId/books/$bookId/complete",
                        )
                    }
                    previousRemembered?.let { remembered ->
                        val body = JSONObject().put("rating", remembered.value).toString()
                        lastSnapshot = api.request(
                            "PUT",
                            "/clubs/$clubId/books/$bookId/rating",
                            body,
                        )
                    }
                    if (lastSnapshot != null) {
                        applySnapshot(parseSnapshot(lastSnapshot!!))
                    }
                    rememberedMovieRatings.remove(bookId)
                } else {
                    val remembered = current.rating ?: previousRemembered
                    val needsClear = current.completed ||
                        current.rating != null ||
                        current.liked
                    var optimistic = current
                    if (needsClear) {
                        if (!optimistic.completed) {
                            // Legacy rows can keep a stored rating/like after a
                            // progress drop. Clear routes need completion first.
                            optimistic = Completion.markComplete(optimistic, now)
                        }
                        // Clear member data while the movie is still complete:
                        // the rating and liked routes reject incomplete items.
                        optimistic = Ratings.clear(optimistic)
                        optimistic = Likes.set(optimistic, false)
                    }
                    optimistic = Completion.editProgress(
                        optimistic,
                        Progress.Tracked(ProgressMethod.WATCHED, current = 0, total = 1),
                    )
                    if (remembered != null) {
                        rememberedMovieRatings[bookId] = remembered
                    } else {
                        rememberedMovieRatings.remove(bookId)
                    }
                    setLocalParticipation(bookId, optimistic, now)

                    if (needsClear) {
                        if (!current.completed) {
                            lastSnapshot = api.request(
                                "POST",
                                "/clubs/$clubId/books/$bookId/complete",
                            )
                        }
                        val clearRating = JSONObject()
                            .put("rating", JSONObject.NULL)
                            .toString()
                        lastSnapshot = api.request(
                            "PUT",
                            "/clubs/$clubId/books/$bookId/rating",
                            clearRating,
                        )
                        val clearLiked = JSONObject().put("liked", false).toString()
                        lastSnapshot = api.request(
                            "PUT",
                            "/clubs/$clubId/books/$bookId/liked",
                            clearLiked,
                        )
                    }
                    val body = JSONObject()
                        .put("method", ProgressMethod.WATCHED.name)
                        .put("current", 0)
                        .put("total", 1)
                        .toString()
                    lastSnapshot = api.request(
                        "PUT",
                        "/clubs/$clubId/books/$bookId/progress",
                        body,
                    )
                    applySnapshot(parseSnapshot(lastSnapshot!!))
                }
                errorMessage = null
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                restoreLocalMovieState(previousBooks, lastSnapshot)
                if (previousRemembered != null) {
                    rememberedMovieRatings[bookId] = previousRemembered
                } else {
                    rememberedMovieRatings.remove(bookId)
                }
                errorMessage = e.message ?: "Could not update the movie."
                onResult(Result.failure(e))
            }
        }
    }

    override fun setMovieLiked(
        bookId: String,
        liked: Boolean,
        onResult: (Result<Unit>) -> Unit,
    ) {
        scope.launch {
            val book = books.firstOrNull { it.id == bookId }
            if (book == null) {
                errorMessage = "Book not found"
                onResult(Result.failure(IllegalArgumentException("Book not found")))
                return@launch
            }
            val previousBooks = books
            val previousRemembered = rememberedMovieRatings[bookId]
            val current = book.participationOf(currentMemberId)
            val now = Instant.now()
            var lastSnapshot: String? = null
            try {
                var optimistic = current
                if (!optimistic.completed) {
                    optimistic = Completion.markComplete(optimistic, now)
                }
                previousRemembered?.let { remembered ->
                    optimistic = Ratings.set(optimistic, remembered)
                }
                optimistic = Likes.set(optimistic, liked)
                setLocalParticipation(bookId, optimistic, now)

                if (!current.completed) {
                    lastSnapshot = api.request(
                        "POST",
                        "/clubs/$clubId/books/$bookId/complete",
                    )
                }
                previousRemembered?.let { remembered ->
                    val body = JSONObject().put("rating", remembered.value).toString()
                    lastSnapshot = api.request(
                        "PUT",
                        "/clubs/$clubId/books/$bookId/rating",
                        body,
                    )
                }
                val body = JSONObject().put("liked", liked).toString()
                lastSnapshot = api.request(
                    "PUT",
                    "/clubs/$clubId/books/$bookId/liked",
                    body,
                )
                applySnapshot(parseSnapshot(lastSnapshot!!))
                rememberedMovieRatings.remove(bookId)
                errorMessage = null
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                restoreLocalMovieState(previousBooks, lastSnapshot)
                if (previousRemembered != null) {
                    rememberedMovieRatings[bookId] = previousRemembered
                } else {
                    rememberedMovieRatings.remove(bookId)
                }
                errorMessage = e.message ?: "Could not update the movie."
                onResult(Result.failure(e))
            }
        }
    }

    private fun setLocalParticipation(
        bookId: String,
        updated: Participation,
        now: Instant,
    ) {
        val memberId = currentMemberId
        books = books.map { item ->
            if (item.id != bookId) {
                item
            } else {
                item.copy(
                    participation = item.participation + (memberId to updated),
                    activity = item.activity.refreshed(now),
                )
            }
        }
    }

    private fun restoreLocalMovieState(previousBooks: List<ClubBook>, lastSnapshot: String?) {
        if (lastSnapshot != null) {
            try {
                applySnapshot(parseSnapshot(lastSnapshot))
                return
            } catch (_: Exception) {
                // Fall back to the pre-mutation list below.
            }
        }
        books = previousBooks
    }

    override fun completeBook(
        bookId: String,
        rating: Rating?,
        answers: Map<String, String?>,
        liked: Boolean?,
        onResult: (Result<Unit>) -> Unit,
    ) {
        scope.launch {
            try {
                val book = books.firstOrNull { it.id == bookId }
                if (book == null || !book.participationOf(currentMemberId).completed) {
                    applySnapshot(
                        parseSnapshot(api.request("POST", "/clubs/$clubId/books/$bookId/complete")),
                    )
                }
                val ratingBody = JSONObject()
                    .put("rating", rating?.value ?: JSONObject.NULL)
                    .toString()
                applySnapshot(
                    parseSnapshot(
                        api.request("PUT", "/clubs/$clubId/books/$bookId/rating", ratingBody),
                    ),
                )
                if (liked != null) {
                    val likedBody = JSONObject()
                        .put("liked", liked)
                        .toString()
                    applySnapshot(
                        parseSnapshot(
                            api.request("PUT", "/clubs/$clubId/books/$bookId/liked", likedBody),
                        ),
                    )
                }
                answers.forEach { (questionId, answer) ->
                    val body = JSONObject()
                        .put("answer", answer ?: JSONObject.NULL)
                        .toString()
                    applySnapshot(
                        parseSnapshot(
                            api.request(
                                "PUT",
                                "/clubs/$clubId/books/$bookId/answers/$questionId",
                                body,
                            ),
                        ),
                    )
                }
                errorMessage = null
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                errorMessage = e.message ?: "Could not mark the item complete."
                onResult(Result.failure(e))
            }
        }
    }

    override fun setRating(bookId: String, rating: Rating?) {
        scope.launch {
            runMutation {
                val body = JSONObject()
                    .put("rating", rating?.value ?: JSONObject.NULL)
                    .toString()
                api.request("PUT", "/clubs/$clubId/books/$bookId/rating", body)
            }
        }
    }

    override fun setLiked(bookId: String, liked: Boolean) {
        scope.launch {
            runMutation {
                val body = JSONObject().put("liked", liked).toString()
                api.request("PUT", "/clubs/$clubId/books/$bookId/liked", body)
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
        this@HttpClubRepository.scope.launch {
            try {
                val body = JSONObject()
                    .put("prompt", prompt)
                    .put("scope", scope.name)
                    .apply {
                        if (bookId != null) put("bookId", bookId)
                        if (mediaType != null) put("mediaType", mediaType.name)
                    }
                    .toString()
                applySnapshot(
                    parseSnapshot(api.request("POST", "/clubs/$clubId/questions", body)),
                )
                errorMessage = null
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                onResult(Result.failure(e))
            }
        }
    }

    override fun updateQuestion(
        questionId: String,
        prompt: String,
        onResult: (Result<Unit>) -> Unit,
    ) {
        scope.launch {
            try {
                val body = JSONObject().put("prompt", prompt).toString()
                applySnapshot(
                    parseSnapshot(
                        api.request("PUT", "/clubs/$clubId/questions/$questionId", body),
                    ),
                )
                errorMessage = null
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                onResult(Result.failure(e))
            }
        }
    }

    override fun setAnswer(bookId: String, questionId: String, answer: String?) {
        scope.launch {
            runMutation {
                val body = JSONObject()
                    .put("answer", answer ?: JSONObject.NULL)
                    .toString()
                api.request("PUT", "/clubs/$clubId/books/$bookId/answers/$questionId", body)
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
        scope.launch {
            try {
                answers.forEach { (questionId, answer) ->
                    val body = JSONObject()
                        .put("answer", answer ?: JSONObject.NULL)
                        .toString()
                    applySnapshot(
                        parseSnapshot(
                            api.request(
                                "PUT",
                                "/clubs/$clubId/books/$bookId/answers/$questionId",
                                body,
                            ),
                        ),
                    )
                }
                errorMessage = null
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                errorMessage = e.message ?: "Could not save answers."
                onResult(Result.failure(e))
            }
        }
    }

    override fun setHidden(
        bookId: String,
        hidden: Boolean,
        onResult: (Result<Unit>) -> Unit,
    ) {
        scope.launch {
            try {
                val body = JSONObject().put("hidden", hidden).toString()
                applySnapshot(
                    parseSnapshot(
                        api.request("PUT", "/clubs/$clubId/books/$bookId/hidden", body),
                    ),
                )
                errorMessage = null
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                errorMessage = e.message ?: "Could not update the Ongoing view."
                onResult(Result.failure(e))
            }
        }
    }

    override fun setSkipped(bookId: String, skipped: Boolean) {
        scope.launch {
            runMutation {
                val body = JSONObject().put("skipped", skipped).toString()
                api.request("PUT", "/clubs/$clubId/books/$bookId/skipped", body)
            }
        }
    }

    override fun createInvite(onResult: (Result<InviteInfo>) -> Unit) {
        scope.launch {
            try {
                val body = JSONObject().put("memberName", memberName()).toString()
                val response = JSONObject(api.request("POST", "/clubs/$clubId/invites", body))
                errorMessage = null
                onResult(
                    Result.success(
                        InviteInfo(
                            code = response.getString("code"),
                            link = response.getString("link"),
                            expiresAt = response.optString("expiresAt"),
                        ),
                    ),
                )
            } catch (e: Exception) {
                onResult(Result.failure(e))
            }
        }
    }

    override fun leaveClub(onResult: (Result<Unit>) -> Unit) {
        scope.launch {
            try {
                api.request("POST", "/clubs/$clubId/leave")
                errorMessage = null
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                errorMessage = e.message ?: "Could not leave the club."
                onResult(Result.failure(e))
            }
        }
    }

    override fun createMeeting(
        startsAt: Instant,
        bookId: String?,
        hasTime: Boolean,
        onResult: (Result<Unit>) -> Unit,
    ) {
        scope.launch {
            try {
                val body = JSONObject()
                    .put("startsAt", startsAt.toString())
                    .put("bookId", bookId ?: JSONObject.NULL)
                    .put("hasTime", hasTime)
                    .toString()
                api.request("POST", "/clubs/$clubId/meetings", body)
                reloadMeetings()
                errorMessage = null
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                errorMessage = e.message ?: "Could not create the meeting."
                onResult(Result.failure(e))
            }
        }
    }

    override fun updateMeeting(
        meetingId: String,
        startsAt: Instant,
        bookId: String?,
        hasTime: Boolean?,
        onResult: (Result<Unit>) -> Unit,
    ) {
        scope.launch {
            try {
                val body = JSONObject()
                    .put("startsAt", startsAt.toString())
                    .put("bookId", bookId ?: JSONObject.NULL)
                    .apply { hasTime?.let { put("hasTime", it) } }
                    .toString()
                api.request("PUT", "/clubs/$clubId/meetings/$meetingId", body)
                reloadMeetings()
                errorMessage = null
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                errorMessage = e.message ?: "Could not update the meeting."
                onResult(Result.failure(e))
            }
        }
    }

    override fun cancelMeeting(meetingId: String) {
        scope.launch {
            runMeetingMutation {
                api.request("POST", "/clubs/$clubId/meetings/$meetingId/cancel")
            }
        }
    }

    override fun setRsvp(meetingId: String, response: Rsvp?) {
        scope.launch {
            runMeetingMutation {
                val body = JSONObject()
                    .put("response", response?.name ?: JSONObject.NULL)
                    .toString()
                api.request("PUT", "/clubs/$clubId/meetings/$meetingId/rsvp", body)
            }
        }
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
        scope.launch {
            try {
                val body = JSONObject()
                    .put("startDate", startDate.toString())
                    .put("frequency", frequency.name)
                    .put("localTime", localTime.toString())
                    .put("timeZone", timeZone)
                    .put("rotation", JSONArray(rotation))
                    .put("hasTime", hasTime)
                    .toString()
                api.request("POST", "/clubs/$clubId/series", body)
                reloadMeetings()
                errorMessage = null
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                errorMessage = e.message ?: "Could not create the regular meeting."
                onResult(Result.failure(e))
            }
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
        scope.launch {
            try {
                val body = JSONObject().apply {
                    startDate?.let { put("startDate", it.toString()) }
                    frequency?.let { put("frequency", it.name) }
                    localTime?.let { put("localTime", it.toString()) }
                    rotation?.let { put("rotation", JSONArray(it)) }
                    hasTime?.let { put("hasTime", it) }
                }.toString()
                api.request("PUT", "/clubs/$clubId/series/$seriesId", body)
                reloadMeetings()
                errorMessage = null
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                errorMessage = e.message ?: "Could not update the regular meeting."
                onResult(Result.failure(e))
            }
        }
    }

    override fun deleteSeries(seriesId: String) {
        scope.launch {
            runMeetingMutation {
                api.request("DELETE", "/clubs/$clubId/series/$seriesId")
            }
        }
    }

    override fun loadProposals() {
        scope.launch {
            try {
                applyProposals(parseProposals(api.request("GET", "/clubs/$clubId/proposals")))
                errorMessage = null
            } catch (e: Exception) {
                errorMessage = e.message ?: "Could not load proposals."
            }
        }
    }

    override fun createProposal(
        kind: ProposalKind,
        bookId: String?,
        targetId: String?,
        questionId: String?,
        onResult: (Result<Unit>) -> Unit,
    ) {
        scope.launch {
            try {
                val body = JSONObject()
                    .put("kind", kind.name)
                    .apply {
                        bookId?.let { put("bookId", it) }
                        targetId?.let { put("targetId", it) }
                        questionId?.let { put("questionId", it) }
                    }
                    .toString()
                applyProposals(parseProposals(api.request("POST", "/clubs/$clubId/proposals", body)))
                errorMessage = null
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                onResult(Result.failure(e))
            }
        }
    }

    override fun setVote(
        proposalId: String,
        vote: Vote?,
        onResult: (Result<Unit>) -> Unit,
    ) {
        scope.launch {
            try {
                val body = JSONObject()
                    .put("vote", vote?.name ?: JSONObject.NULL)
                    .toString()
                applyProposals(
                    parseProposals(
                        api.request("PUT", "/clubs/$clubId/proposals/$proposalId/vote", body),
                    ),
                )
                errorMessage = null
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                onResult(Result.failure(e))
            }
        }
    }

    override fun cancelProposal(proposalId: String, onResult: (Result<Unit>) -> Unit) {
        scope.launch {
            try {
                applyProposals(
                    parseProposals(
                        api.request("POST", "/clubs/$clubId/proposals/$proposalId/cancel"),
                    ),
                )
                errorMessage = null
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                onResult(Result.failure(e))
            }
        }
    }

    private fun applyProposals(snapshot: ProposalsSnapshot) {
        members = snapshot.members
        currentMemberId = snapshot.currentMemberId
        proposals = snapshot.proposals
        val deletedQuestionIds = snapshot.proposals
            .filter { it.kind == ProposalKind.DELETE_QUESTION && it.outcome == Outcome.APPROVED }
            .mapNotNull { it.questionId }
            .toSet()
        if (deletedQuestionIds.isNotEmpty()) {
            questions = questions.filterNot { it.id in deletedQuestionIds }
        }
        if (snapshot.proposals.any {
                it.kind == ProposalKind.DELETE_CLUB && it.outcome == Outcome.APPROVED
            }
        ) {
            clubDeleted = true
        }
    }

    private fun parseProposals(text: String): ProposalsSnapshot {
        val root = JSONObject(text)
        val membersJson = root.getJSONArray("members")
        val parsedMembers = (0 until membersJson.length()).map { index ->
            val item = membersJson.getJSONObject(index)
            Member(item.getString("id"), item.getString("name"))
        }
        val proposalsJson = root.optJSONArray("proposals") ?: JSONArray()
        val parsedProposals = (0 until proposalsJson.length()).mapNotNull { index ->
            val item = proposalsJson.getJSONObject(index)
            val kind = runCatching { ProposalKind.valueOf(item.getString("kind")) }.getOrNull()
                ?: return@mapNotNull null
            val votesJson = item.optJSONObject("votes")
            val votes = if (votesJson == null) {
                emptyMap()
            } else {
                votesJson.keys().asSequence().mapNotNull { memberId ->
                    val vote = runCatching { Vote.valueOf(votesJson.getString(memberId)) }.getOrNull()
                        ?: return@mapNotNull null
                    memberId to vote
                }.toMap()
            }
            ClubProposal(
                id = item.getString("id"),
                kind = kind,
                bookId = item.optNullableString("bookId"),
                questionId = item.optNullableString("questionId"),
                targetId = item.optNullableString("targetId"),
                outcome = Outcome.valueOf(item.getString("outcome")),
                eligibleVoterIds = item.optJSONArray("eligibleVoterIds").toStringList(),
                votes = votes,
                cancelledBy = item.optNullableString("cancelledBy"),
                createdBy = item.optString("createdBy"),
                createdAt = item.optString("createdAt"),
                updatedAt = item.optString("updatedAt"),
            )
        }
        return ProposalsSnapshot(
            members = parsedMembers,
            currentMemberId = root.getString("currentMemberId"),
            proposals = parsedProposals,
        )
    }

    private suspend fun runMeetingMutation(block: suspend () -> String) {
        try {
            block()
            reloadMeetings()
            errorMessage = null
        } catch (e: Exception) {
            errorMessage = e.message ?: "Request failed."
        }
    }

    private fun applyMeetings(snapshot: MeetingsSnapshot) {
        members = snapshot.members
        currentMemberId = snapshot.currentMemberId
        meetings = snapshot.meetings
        series = snapshot.series
    }

    private fun memberName(): String =
        auth.displayName()?.trim()?.takeIf { it.isNotEmpty() } ?: "Member"

    private suspend fun runMutation(block: suspend () -> String) {
        try {
            applySnapshot(parseSnapshot(block()))
            errorMessage = null
        } catch (e: Exception) {
            errorMessage = e.message ?: "Request failed."
        }
    }

    private fun applySnapshot(snapshot: LibrarySnapshot) {
        members = snapshot.members
        books = snapshot.books
        currentMemberId = snapshot.currentMemberId
        questions = snapshot.questions
    }

    private fun parseSnapshot(text: String): LibrarySnapshot {
        val root = JSONObject(text)
        val membersJson = root.getJSONArray("members")
        val parsedMembers = (0 until membersJson.length()).map { index ->
            val item = membersJson.getJSONObject(index)
            Member(item.getString("id"), item.getString("name"))
        }
        val booksJson = root.getJSONArray("books")
        val parsedBooks = (0 until booksJson.length()).map { index ->
            val item = booksJson.getJSONObject(index)
            val activityJson = item.getJSONObject("activity")
            val participationJson = item.getJSONObject("participation")
            val participation = participationJson.keys().asSequence().associateWith { memberId ->
                val p = participationJson.getJSONObject(memberId)
                val progressJson = p.optJSONObject("progress")
                val progress = if (progressJson == null) {
                    Progress.Untracked
                } else {
                    Progress.Tracked(
                        method = ProgressMethod.valueOf(progressJson.getString("method")),
                        current = progressJson.getInt("current"),
                        total = progressJson.getInt("total"),
                    )
                }
                val datesJson = p.getJSONArray("completionDates")
                val completionDates = (0 until datesJson.length()).map { dateIndex ->
                    Instant.parse(datesJson.getString(dateIndex))
                }
                val rating = if (p.isNull("rating")) {
                    null
                } else {
                    Rating.of(p.getDouble("rating"))
                }
                val answersJson = p.optJSONObject("answers")
                val answers = if (answersJson == null) {
                    emptyMap()
                } else {
                    answersJson.keys().asSequence().mapNotNull { key ->
                        val value = answersJson.optString(key).trim()
                        if (value.isEmpty()) null else key to value
                    }.toMap()
                }
                Participation(
                    progress = progress,
                    completed = p.getBoolean("completed"),
                    hasCompletedBefore = p.getBoolean("hasCompletedBefore"),
                    rating = rating,
                    liked = p.optBoolean("liked", false),
                    answers = answers,
                    completionDates = completionDates,
                    hidden = p.optBoolean("hidden", false),
                    skipped = p.optBoolean("skipped", false),
                )
            }
            ClubBook(
                id = item.getString("id"),
                mediaId = item.optString("mediaId"),
                title = item.getString("title"),
                authors = item.optJSONArray("authors").toStringList(),
                totalPages = item.optNullableInt("totalPages"),
                totalChapters = item.optNullableInt("totalChapters"),
                audioSeconds = item.optNullableInt("audioSeconds"),
                coverUrl = item.optNullableString("coverUrl"),
                releaseYear = item.optNullableInt("releaseYear"),
                activity = ItemActivity(
                    lastActivityAt = Instant.parse(activityJson.getString("lastActivityAt")),
                    window = Duration.ofDays(activityJson.getInt("windowDays").toLong()),
                ),
                participation = participation,
                mediaType = runCatching {
                    MediaType.valueOf(item.optString("mediaType", "BOOK"))
                }.getOrDefault(MediaType.BOOK),
                overview = item.optNullableString("overview"),
            )
        }
        val questionsJson = root.optJSONArray("questions") ?: JSONArray()
        val parsedQuestions = (0 until questionsJson.length()).mapNotNull { index ->
            val item = questionsJson.getJSONObject(index)
            val scope = runCatching { QuestionScope.valueOf(item.getString("scope")) }.getOrNull()
                ?: return@mapNotNull null
            runCatching {
                Question(
                    id = item.getString("id"),
                    prompt = item.getString("prompt"),
                    scope = scope,
                    bookId = item.optNullableString("bookId"),
                    mediaType = item.optNullableString("mediaType")?.let { raw ->
                        MediaType.valueOf(raw)
                    },
                    createdBy = item.optString("createdBy"),
                    createdAt = item.optNullableInstant("createdAt") ?: Instant.EPOCH,
                    updatedAt = item.optNullableInstant("updatedAt") ?: Instant.EPOCH,
                    archivedAt = item.optNullableInstant("archivedAt"),
                    default = item.optBoolean("default", false),
                )
            }.getOrNull()
        }
        val questions = if (parsedQuestions.any { it.default }) {
            parsedQuestions
        } else {
            listOf(Questions.defaultQuestion) + parsedQuestions
        }
        return LibrarySnapshot(
            members = parsedMembers,
            currentMemberId = root.getString("currentMemberId"),
            books = parsedBooks,
            questions = questions,
        )
    }

    private fun parseMeetings(text: String): MeetingsSnapshot {
        val root = JSONObject(text)
        val membersJson = root.getJSONArray("members")
        val parsedMembers = (0 until membersJson.length()).map { index ->
            val item = membersJson.getJSONObject(index)
            Member(item.getString("id"), item.getString("name"))
        }
        val meetingsJson = root.getJSONArray("meetings")
        val parsedMeetings = (0 until meetingsJson.length()).map { index ->
            val item = meetingsJson.getJSONObject(index)
            val rsvpsJson = item.optJSONObject("rsvps")
            val rsvps = if (rsvpsJson == null) {
                emptyMap()
            } else {
                rsvpsJson.keys().asSequence().associateWith { memberId ->
                    Rsvp.valueOf(rsvpsJson.getString(memberId))
                }
            }
            ClubMeeting(
                id = item.getString("id"),
                startsAt = Instant.parse(item.getString("startsAt")),
                bookId = item.optNullableString("bookId"),
                status = MeetingStatus.valueOf(item.getString("status")),
                rsvps = rsvps,
                seriesId = item.optNullableString("seriesId"),
                pickerId = item.optNullableString("pickerId"),
                virtual = item.optBoolean("virtual", false),
                hasTime = item.optBoolean("hasTime", true),
            )
        }
        val seriesJson = root.optJSONArray("series") ?: JSONArray()
        val parsedSeries = (0 until seriesJson.length()).map { index ->
            val item = seriesJson.getJSONObject(index)
            ClubSeries(
                id = item.getString("id"),
                dayOfWeek = DayOfWeek.valueOf(item.getString("dayOfWeek")),
                localTime = LocalTime.parse(item.getString("localTime")),
                timeZone = item.getString("timeZone"),
                rotation = item.optJSONArray("rotation").toStringList(),
                hasTime = item.optBoolean("hasTime", true),
                startDate = item.optNullableString("startDate")?.let { LocalDate.parse(it) }
                    ?: LocalDate.now(),
                frequency = runCatching {
                    SeriesFrequency.valueOf(item.optString("frequency", "WEEKLY"))
                }.getOrDefault(SeriesFrequency.WEEKLY),
            )
        }
        return MeetingsSnapshot(
            members = parsedMembers,
            currentMemberId = root.getString("currentMemberId"),
            meetings = parsedMeetings,
            series = parsedSeries,
        )
    }

    private fun JSONObject.optNullableInt(name: String): Int? =
        if (!has(name) || isNull(name)) null else getInt(name)

    private fun JSONObject.optNullableString(name: String): String? =
        if (!has(name) || isNull(name)) null else optString(name).takeIf { it.isNotBlank() }

    private fun JSONObject.optNullableInstant(name: String): Instant? =
        optNullableString(name)?.let { runCatching { Instant.parse(it) }.getOrNull() }

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        return (0 until length()).mapNotNull { index ->
            optString(index).trim().takeIf { it.isNotEmpty() }
        }
    }

    private data class LibrarySnapshot(
        val members: List<Member>,
        val currentMemberId: String,
        val books: List<ClubBook>,
        val questions: List<Question>,
    )

    private data class MeetingsSnapshot(
        val members: List<Member>,
        val currentMemberId: String,
        val meetings: List<ClubMeeting>,
        val series: List<ClubSeries>,
    )

    private data class ProposalsSnapshot(
        val members: List<Member>,
        val currentMemberId: String,
        val proposals: List<ClubProposal>,
    )
}
