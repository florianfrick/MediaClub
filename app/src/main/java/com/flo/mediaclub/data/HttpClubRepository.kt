package com.flo.mediaclub.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.flo.mediaclub.domain.ClubPermissions
import com.flo.mediaclub.domain.Completion
import com.flo.mediaclub.domain.InviteKind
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
import com.flo.mediaclub.domain.Rating
import com.flo.mediaclub.domain.Ratings
import com.flo.mediaclub.domain.Rsvp
import com.flo.mediaclub.domain.SeriesFrequency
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
    private val cache: SnapshotCache? = null,
) : ClubRepository {
    private val api = ApiClient(baseUrl, auth)
    private var resolvedCacheOwner: String? = null
    private val cacheGeneration = cache?.generation ?: 0L
    private var calendarFrom: Instant? = null
    private var calendarTo: Instant? = null
    private var meetingsRequestId = 0
    private var proposalsRequestId = 0
    private var joinRequestsRequestId = 0
    private var libraryGeneration = 0
    private var clubSessionClosed = false
    override var club by mutableStateOf(Club(id = clubId, name = ""))
        private set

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

    override var joinRequests by mutableStateOf<List<ClubJoinRequest>>(emptyList())
        private set

    override var questions by mutableStateOf<List<Question>>(emptyList())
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
        loadCachedLibrary()
        loadCachedMeetings()
        refresh()
    }

    override fun refresh() {
        scope.launch {
            if (isLoading || clubDeleted) return@launch
            isLoading = true
            try {
                val requestId = ++meetingsRequestId
                val libraryRequestGeneration = libraryGeneration
                val libraryText = try {
                    api.request("GET", "/clubs/$clubId/library")
                } catch (e: Exception) {
                    if (
                        e is ClubApiException &&
                        (e.status == 403 || e.status == 404) &&
                        libraryRequestGeneration == libraryGeneration
                    ) {
                        removeAllCachedClubData()
                        closeClubSession()
                        clearClubState()
                    }
                    throw e
                }
                if (libraryRequestGeneration == libraryGeneration) {
                    applyLibraryResponse(libraryText, invalidatePersonalCache = false)
                }
                val from = calendarFrom
                val to = calendarTo
                val meetingsText = try {
                    api.request("GET", meetingsUrl(from, to))
                } catch (e: Exception) {
                    if (
                        requestId == meetingsRequestId &&
                        e is ClubApiException &&
                        (e.status == 403 || e.status == 404)
                    ) {
                        removeCachedMeetings()
                        meetings = emptyList()
                        series = emptyList()
                    }
                    throw e
                }
                val snapshot = parseMeetingsSnapshot(meetingsText)
                if (requestId == meetingsRequestId) {
                    cacheMeetingsSnapshot(from, to, meetingsText, invalidateOther = false)
                    applyMeetings(snapshot)
                }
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
        loadCachedMeetingsRange(from, to)
        val requestId = ++meetingsRequestId
        scope.launch {
            try {
                val text = api.request("GET", meetingsUrl(from, to))
                if (requestId == meetingsRequestId) {
                    val snapshot = parseMeetingsSnapshot(text)
                    cacheMeetingsRange(from, to, text)
                    applyMeetings(snapshot)
                    errorMessage = null
                }
            } catch (e: Exception) {
                if (requestId == meetingsRequestId) {
                    if (e is ClubApiException && (e.status == 403 || e.status == 404)) {
                        removeCachedMeetings()
                        meetings = emptyList()
                        series = emptyList()
                    }
                    errorMessage = e.message ?: "Could not load meetings."
                }
            }
        }
    }

    override fun loadMeetings() {
        calendarFrom = null
        calendarTo = null
        loadCachedMeetings()
        val requestId = ++meetingsRequestId
        scope.launch {
            try {
                val text = api.request("GET", meetingsUrl())
                if (requestId == meetingsRequestId) {
                    val snapshot = parseMeetingsSnapshot(text)
                    cacheMeetings(text)
                    applyMeetings(snapshot)
                    errorMessage = null
                }
            } catch (e: Exception) {
                if (requestId == meetingsRequestId) {
                    if (e is ClubApiException && (e.status == 403 || e.status == 404)) {
                        removeCachedMeetings()
                        meetings = emptyList()
                        series = emptyList()
                    }
                    errorMessage = e.message ?: "Could not load meetings."
                }
            }
        }
    }

    private fun meetingsUrl(from: Instant? = calendarFrom, to: Instant? = calendarTo): String {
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
        val requestId = ++meetingsRequestId
        val from = calendarFrom
        val to = calendarTo
        val text = api.request("GET", meetingsUrl(from, to))
        if (requestId != meetingsRequestId) return
        val snapshot = parseMeetingsSnapshot(text)
        cacheMeetingsSnapshot(from, to, text, invalidateOther = true)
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
                        providerRating = item.optNullableDouble("providerRating"),
                        providerRatingCount = item.optNullableInt("providerRatingCount"),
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
                applyLibraryResponse(api.request("POST", "/clubs/$clubId/books", body))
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
                        genres = item.optJSONArray("genres").toStringList(),
                        providerRating = item.optNullableDouble("providerRating"),
                        providerRatingCount = item.optNullableInt("providerRatingCount"),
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
                applyLibraryResponse(api.request("POST", "/clubs/$clubId/media", body))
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
                    is Progress.SeasonEpisode -> JSONObject()
                        .put("method", ProgressMethod.SEASON_EPISODE.name)
                        .put("currentSeason", progress.currentSeason)
                        .put("currentEpisode", progress.currentEpisode)
                        .put("seasonEpisodeCounts", JSONArray(progress.seasonEpisodeCounts))
                        .toString()
                }
                api.request("PUT", "/clubs/$clubId/books/$bookId/progress", body)
            }
        }
    }

    override fun markCompletedBeforeJoining(
        bookId: String,
        onResult: (Result<Unit>) -> Unit,
    ) {
        scope.launch {
            try {
                applyLibraryResponse(
                    api.request(
                        "POST",
                        "/clubs/$clubId/books/$bookId/complete-before-joining",
                    ),
                )
                errorMessage = null
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                errorMessage = e.message ?: "Could not mark the item completed."
                onResult(Result.failure(e))
            }
        }
    }

    override fun deleteUntouchedItem(bookId: String, onResult: (Result<Unit>) -> Unit) {
        scope.launch {
            try {
                applyLibraryResponse(api.request("DELETE", "/clubs/$clubId/books/$bookId"))
                removeCachedMeetings()
                errorMessage = null
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                errorMessage = e.message ?: "Could not delete the item."
                onResult(Result.failure(e))
            }
        }
    }

    override fun setClubPrivacy(privacy: String, onResult: (Result<Unit>) -> Unit) {
        scope.launch {
            try {
                val body = JSONObject().put("privacy", privacy).toString()
                val updated = parseClubJson(
                    JSONObject(api.request("PUT", "/clubs/$clubId/privacy", body)),
                )
                applyClubUpdate(updated)
                errorMessage = null
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                onResult(Result.failure(e))
            }
        }
    }

    override fun setClubPermissions(
        permissions: ClubPermissions,
        onResult: (Result<Unit>) -> Unit,
    ) {
        scope.launch {
            try {
                val body = JSONObject()
                    .put("deleteItem", permissions.deleteItem.name)
                    .put("deleteQuestion", permissions.deleteQuestion.name)
                    .put("deleteSeries", permissions.deleteSeries.name)
                    .put("kickMember", permissions.kickMember.name)
                    .put("revokeMemberData", permissions.revokeMemberData.name)
                    .put("deleteClub", permissions.deleteClub.name)
                    .put("linkPermission", permissions.linkPermission.name)
                    .toString()
                applyClubUpdate(
                    parseClubJson(
                        JSONObject(api.request("PUT", "/clubs/$clubId/permissions", body)),
                    ),
                )
                errorMessage = null
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                onResult(Result.failure(e))
            }
        }
    }

    override fun transferOwnership(memberId: String, onResult: (Result<Unit>) -> Unit) {
        scope.launch {
            try {
                val body = JSONObject().put("ownerId", memberId).toString()
                val updated = parseClubJson(
                    JSONObject(api.request("PUT", "/clubs/$clubId/owner", body)),
                )
                applyClubUpdate(updated)
                if (updated.ownerId != currentMemberId) {
                    joinRequestsRequestId++
                    joinRequests = emptyList()
                    removeCachedJoinRequests()
                }
                errorMessage = null
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                onResult(Result.failure(e))
            }
        }
    }

    override fun loadJoinRequests() {
        loadCachedJoinRequests()
        val requestId = ++joinRequestsRequestId
        scope.launch {
            try {
                val text = api.request("GET", "/clubs/$clubId/join-requests")
                if (requestId == joinRequestsRequestId) {
                    applyJoinRequestsResponse(text, requestId)
                    errorMessage = null
                }
            } catch (e: Exception) {
                if (requestId == joinRequestsRequestId) {
                    if (e is ClubApiException && (e.status == 403 || e.status == 404)) {
                        joinRequests = emptyList()
                        removeCachedJoinRequests()
                    }
                    errorMessage = e.message ?: "Could not load join requests."
                }
            }
        }
    }

    override fun approveJoinRequest(userId: String, onResult: (Result<Unit>) -> Unit) {
        val requestId = ++joinRequestsRequestId
        scope.launch {
            try {
                val encoded = URLEncoder.encode(userId, "UTF-8")
                val text = api.request("POST", "/clubs/$clubId/join-requests/$encoded/approve")
                applyJoinRequestsResponse(text, requestId)
                refresh()
                errorMessage = null
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                onResult(Result.failure(e))
            }
        }
    }

    override fun rejectJoinRequest(userId: String, onResult: (Result<Unit>) -> Unit) {
        val requestId = ++joinRequestsRequestId
        scope.launch {
            try {
                val encoded = URLEncoder.encode(userId, "UTF-8")
                val text = api.request("POST", "/clubs/$clubId/join-requests/$encoded/reject")
                applyJoinRequestsResponse(text, requestId)
                errorMessage = null
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                onResult(Result.failure(e))
            }
        }
    }

    override fun markComplete(bookId: String, onResult: (Result<Unit>) -> Unit) {
        scope.launch {
            val book = books.firstOrNull { it.id == bookId }
            if (book == null) {
                val error = IllegalArgumentException("Book not found")
                errorMessage = error.message
                onResult(Result.failure(error))
                return@launch
            }
            val current = book.participationOf(currentMemberId)
            if (current.completed) {
                onResult(Result.success(Unit))
                return@launch
            }
            val previousBooks = books
            val now = Instant.now()
            var lastSnapshot: String? = null
            try {
                setLocalParticipation(bookId, Completion.markComplete(current, now))
                lastSnapshot = api.request("POST", "/clubs/$clubId/books/$bookId/complete")
                applyLibraryResponse(lastSnapshot)
                errorMessage = null
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                restoreLocalMovieState(previousBooks, lastSnapshot)
                errorMessage = e.message ?: "Could not mark the item complete."
                onResult(Result.failure(e))
            }
        }
    }

    override fun setItemLiked(
        bookId: String,
        liked: Boolean,
        onResult: (Result<Unit>) -> Unit,
    ) {
        scope.launch {
            val book = books.firstOrNull { it.id == bookId }
            if (book == null) {
                val error = IllegalArgumentException("Book not found")
                errorMessage = error.message
                onResult(Result.failure(error))
                return@launch
            }
            val previousBooks = books
            val current = book.participationOf(currentMemberId)
            val now = Instant.now()
            var lastSnapshot: String? = null
            try {
                var optimistic = current
                if (!optimistic.completed) {
                    optimistic = Completion.markComplete(optimistic, now)
                }
                optimistic = Likes.set(optimistic, liked)
                setLocalParticipation(bookId, optimistic)

                if (!current.completed) {
                    lastSnapshot = api.request("POST", "/clubs/$clubId/books/$bookId/complete")
                }
                val body = JSONObject().put("liked", liked).toString()
                lastSnapshot = api.request("PUT", "/clubs/$clubId/books/$bookId/liked", body)
                applyLibraryResponse(lastSnapshot)
                errorMessage = null
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                restoreLocalMovieState(previousBooks, lastSnapshot)
                errorMessage = e.message ?: "Could not update the like."
                onResult(Result.failure(e))
            }
        }
    }

    override fun setItemRating(
        bookId: String,
        rating: Rating?,
        onResult: (Result<Unit>) -> Unit,
    ) {
        scope.launch {
            val book = books.firstOrNull { it.id == bookId }
            if (book == null) {
                val error = IllegalArgumentException("Book not found")
                errorMessage = error.message
                onResult(Result.failure(error))
                return@launch
            }
            val previousBooks = books
            val current = book.participationOf(currentMemberId)
            val now = Instant.now()
            var lastSnapshot: String? = null
            try {
                val completes = rating != null && !current.completed
                val clears = rating == null && current.completed
                if (completes || clears) {
                    var optimistic = current
                    if (completes) {
                        optimistic = Completion.markComplete(optimistic, now)
                    }
                    optimistic = if (rating == null) {
                        Ratings.clear(optimistic)
                    } else {
                        Ratings.set(optimistic, rating)
                    }
                    setLocalParticipation(bookId, optimistic)
                } else if (rating != null && current.rating != rating) {
                    setLocalParticipation(bookId, Ratings.set(current, rating))
                }

                if (completes) {
                    lastSnapshot = api.request("POST", "/clubs/$clubId/books/$bookId/complete")
                }
                if (completes || clears || (rating != null && current.rating != rating)) {
                    val body = JSONObject()
                        .put("rating", rating?.value ?: JSONObject.NULL)
                        .toString()
                    lastSnapshot = api.request("PUT", "/clubs/$clubId/books/$bookId/rating", body)
                }
                if (lastSnapshot != null) {
                    applyLibraryResponse(lastSnapshot)
                }
                errorMessage = null
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                restoreLocalMovieState(previousBooks, lastSnapshot)
                errorMessage = e.message ?: "Could not update the rating."
                onResult(Result.failure(e))
            }
        }
    }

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
            val current = book.participationOf(currentMemberId)
            val now = Instant.now()
            var lastSnapshot: String? = null
            try {
                val nextProgress = Progress.Tracked(ProgressMethod.WATCHED, current = 0, total = 1)
                val optimistic = if (watched) {
                    if (current.completed) current else Completion.markComplete(current, now)
                } else {
                    Completion.editProgress(current, nextProgress, now)
                }
                setLocalParticipation(bookId, optimistic)
                if (watched && !current.completed) {
                    lastSnapshot = api.request(
                        "POST",
                        "/clubs/$clubId/books/$bookId/complete",
                    )
                } else if (!watched) {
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
                }
                if (lastSnapshot != null) {
                    applyLibraryResponse(lastSnapshot!!)
                }
                errorMessage = null
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                restoreLocalMovieState(previousBooks, lastSnapshot)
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
            val current = book.participationOf(currentMemberId)
            val now = Instant.now()
            var lastSnapshot: String? = null
            try {
                val completed = if (current.completed) current else Completion.markComplete(current, now)
                val optimistic = Likes.set(completed, liked)
                setLocalParticipation(bookId, optimistic)
                if (!current.completed) {
                    lastSnapshot = api.request(
                        "POST",
                        "/clubs/$clubId/books/$bookId/complete",
                    )
                }
                val body = JSONObject().put("liked", liked).toString()
                lastSnapshot = api.request(
                    "PUT",
                    "/clubs/$clubId/books/$bookId/liked",
                    body,
                )
                applyLibraryResponse(lastSnapshot!!)
                errorMessage = null
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                restoreLocalMovieState(previousBooks, lastSnapshot)
                errorMessage = e.message ?: "Could not update the movie."
                onResult(Result.failure(e))
            }
        }
    }

    private fun setLocalParticipation(
        bookId: String,
        updated: Participation,
    ) {
        val memberId = currentMemberId
        books = books.map { item ->
            if (item.id != bookId) {
                item
            } else {
                item.copy(
                    participation = item.participation + (memberId to updated),
                )
            }
        }
    }

    private fun restoreLocalMovieState(previousBooks: List<ClubBook>, lastSnapshot: String?) {
        if (lastSnapshot != null) {
            try {
                applyLibraryResponse(lastSnapshot)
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
                    applyLibraryResponse(
                        api.request("POST", "/clubs/$clubId/books/$bookId/complete"),
                    )
                }
                val current = books.firstOrNull { it.id == bookId }
                    ?.participationOf(currentMemberId)
                if (current == null || rating != current.rating) {
                    val ratingBody = JSONObject()
                        .put("rating", rating?.value ?: JSONObject.NULL)
                        .toString()
                    applyLibraryResponse(
                        api.request("PUT", "/clubs/$clubId/books/$bookId/rating", ratingBody),
                    )
                }
                if (liked != null && (current == null || liked != current.liked)) {
                    val likedBody = JSONObject()
                        .put("liked", liked)
                        .toString()
                    applyLibraryResponse(
                        api.request("PUT", "/clubs/$clubId/books/$bookId/liked", likedBody),
                    )
                }
                if (answers.isNotEmpty()) {
                    val answerFields = JSONObject()
                    answers.forEach { (questionId, answer) ->
                        answerFields.put(questionId, answer ?: JSONObject.NULL)
                    }
                    val body = JSONObject().put("answers", answerFields).toString()
                    applyLibraryResponse(
                        api.request(
                            "PUT",
                            "/clubs/$clubId/books/$bookId/answers",
                            body,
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
                applyLibraryResponse(api.request("POST", "/clubs/$clubId/questions", body))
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
                applyLibraryResponse(
                    api.request("PUT", "/clubs/$clubId/questions/$questionId", body),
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
                val answerFields = JSONObject()
                answers.forEach { (questionId, answer) ->
                    answerFields.put(questionId, answer ?: JSONObject.NULL)
                }
                val body = JSONObject().put("answers", answerFields).toString()
                applyLibraryResponse(
                    api.request(
                        "PUT",
                        "/clubs/$clubId/books/$bookId/answers",
                        body,
                    ),
                )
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
                applyLibraryResponse(
                    api.request("PUT", "/clubs/$clubId/books/$bookId/hidden", body),
                )
                errorMessage = null
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                errorMessage = e.message ?: "Could not update Club Activity."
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

    override fun createInvite(kind: InviteKind, onResult: (Result<InviteInfo>) -> Unit) {
        scope.launch {
            try {
                val body = JSONObject()
                    .put("kind", kind.name)
                    .put("memberName", memberName())
                    .toString()
                val response = JSONObject(api.request("POST", "/clubs/$clubId/invites", body))
                errorMessage = null
                onResult(
                    Result.success(
                        InviteInfo(
                            code = response.getString("code"),
                            link = response.getString("link"),
                            expiresAt = response.optString("expiresAt"),
                            kind = parseInviteKind(response.optString("kind")),
                        ),
                    ),
                )
            } catch (e: Exception) {
                onResult(Result.failure(e))
            }
        }
    }

    override fun leaveClub(newOwnerId: String?, onResult: (Result<Unit>) -> Unit) {
        scope.launch {
            try {
                val body = newOwnerId?.let { JSONObject().put("newOwnerId", it).toString() }
                api.request("POST", "/clubs/$clubId/leave", body)
                removeAllCachedClubData()
                closeClubSession()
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
        loadCachedProposals()
        val requestId = ++proposalsRequestId
        scope.launch {
            try {
                val text = api.request("GET", "/clubs/$clubId/proposals")
                if (requestId == proposalsRequestId) {
                    applyProposalsResponse(text, requestId)
                    errorMessage = null
                }
            } catch (e: Exception) {
                if (requestId == proposalsRequestId) {
                    if (e is ClubApiException && (e.status == 403 || e.status == 404)) {
                        proposals = emptyList()
                        removeCachedProposals()
                    }
                    errorMessage = e.message ?: "Could not load proposals."
                }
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
        val requestId = ++proposalsRequestId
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
                val existingIds = proposals.map { it.id }.toSet()
                val snapshot = applyProposalsResponse(
                    api.request("POST", "/clubs/$clubId/proposals", body),
                    requestId,
                )
                val createdApproved = snapshot.proposals.any {
                    it.id !in existingIds && it.outcome == Outcome.APPROVED
                }
                if (!clubDeleted && createdApproved) {
                    if (kind == ProposalKind.DELETE_ITEM || kind == ProposalKind.DELETE_SERIES) {
                        removeCachedMeetings()
                    }
                    refresh()
                }
                errorMessage = null
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                onResult(Result.failure(e))
            }
        }
    }

    override fun approveProposal(proposalId: String, onResult: (Result<Unit>) -> Unit) {
        val requestId = ++proposalsRequestId
        scope.launch {
            try {
                val snapshot = applyProposalsResponse(
                    api.request("POST", "/clubs/$clubId/proposals/$proposalId/approve"),
                    requestId,
                )
                val approved = snapshot.proposals.firstOrNull {
                    it.id == proposalId && it.outcome == Outcome.APPROVED
                }
                if (!clubDeleted && approved != null) {
                    if (approved.kind == ProposalKind.DELETE_ITEM ||
                        approved.kind == ProposalKind.DELETE_SERIES
                    ) {
                        removeCachedMeetings()
                    }
                    refresh()
                }
                errorMessage = null
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                onResult(Result.failure(e))
            }
        }
    }

    override fun rejectProposal(proposalId: String, onResult: (Result<Unit>) -> Unit) {
        val requestId = ++proposalsRequestId
        scope.launch {
            try {
                val text = api.request("POST", "/clubs/$clubId/proposals/$proposalId/reject")
                applyProposalsResponse(text, requestId)
                errorMessage = null
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                onResult(Result.failure(e))
            }
        }
    }

    override fun cancelProposal(proposalId: String, onResult: (Result<Unit>) -> Unit) {
        val requestId = ++proposalsRequestId
        scope.launch {
            try {
                val text = api.request("POST", "/clubs/$clubId/proposals/$proposalId/cancel")
                applyProposalsResponse(text, requestId)
                errorMessage = null
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                onResult(Result.failure(e))
            }
        }
    }

    private fun applyProposalsResponse(text: String, requestId: Int? = null): ProposalsSnapshot {
        val snapshot = parseProposalsSnapshot(text)
        if (requestId == null || requestId == proposalsRequestId) {
            cacheProposals(text)
            applyProposals(snapshot)
        }
        return snapshot
    }

    private fun applyJoinRequestsResponse(text: String, requestId: Int) {
        if (requestId != joinRequestsRequestId) return
        val snapshot = parseJoinRequestsSnapshot(text)
        cacheJoinRequests(text)
        joinRequests = snapshot
    }

    private fun applyProposals(
        snapshot: ProposalsSnapshot,
        bumpLibraryGeneration: Boolean = true,
    ) {
        if (bumpLibraryGeneration || members.isEmpty()) members = snapshot.members
        if (bumpLibraryGeneration || currentMemberId.isBlank()) {
            currentMemberId = snapshot.currentMemberId
        }
        proposals = snapshot.proposals
        val deletedQuestionIds = snapshot.proposals
            .filter { it.kind == ProposalKind.DELETE_QUESTION && it.outcome == Outcome.APPROVED }
            .mapNotNull { it.questionId }
            .toSet()
        if (deletedQuestionIds.isNotEmpty()) {
            questions = questions.filterNot { it.id in deletedQuestionIds }
        }
        val deletedSeriesIds = snapshot.proposals
            .filter { it.kind == ProposalKind.DELETE_SERIES && it.outcome == Outcome.APPROVED }
            .mapNotNull { it.targetId }
            .toSet()
        if (deletedSeriesIds.isNotEmpty()) {
            series = series.filterNot { it.id in deletedSeriesIds }
        }
        if (bumpLibraryGeneration) libraryGeneration++
        if (snapshot.proposals.any {
                it.kind == ProposalKind.DELETE_CLUB && it.outcome == Outcome.APPROVED
            }
        ) {
            clubDeleted = true
            removeAllCachedClubData()
            closeClubSession()
        }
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

    private fun applyMeetings(snapshot: MeetingsSnapshot, updateMembers: Boolean = true) {
        if (updateMembers || members.isEmpty()) members = snapshot.members
        if (updateMembers || currentMemberId.isBlank()) currentMemberId = snapshot.currentMemberId
        meetings = snapshot.meetings
        series = snapshot.series
    }

    private fun memberName(): String =
        auth.displayName()?.trim()?.takeIf { it.isNotEmpty() } ?: "Member"

    private suspend fun runMutation(block: suspend () -> String) {
        try {
            applyLibraryResponse(block())
            errorMessage = null
        } catch (e: Exception) {
            errorMessage = e.message ?: "Request failed."
        }
    }

    private fun cacheOwner(): String? =
        resolvedCacheOwner ?: auth.cacheOwnerId?.also { resolvedCacheOwner = it }

    private fun activeCache(): SnapshotCache? {
        if (clubSessionClosed) return null
        val store = cache ?: return null
        return store.takeIf { it.generation == cacheGeneration }
    }

    private fun closeClubSession() {
        clubSessionClosed = true
        meetingsRequestId++
        proposalsRequestId++
        joinRequestsRequestId++
        libraryGeneration++
    }

    private fun loadCachedLibrary() {
        val owner = cacheOwner() ?: return
        val store = activeCache() ?: return
        val cached = runCatching { store.read(owner, SnapshotCacheKeys.library(clubId)) }.getOrNull()
            ?: return
        try {
            applySnapshot(parseLibrarySnapshot(cached))
        } catch (_: Exception) {
            runCatching { store.remove(owner, SnapshotCacheKeys.library(clubId)) }
        }
    }

    private fun applyLibraryResponse(text: String, invalidatePersonalCache: Boolean = true) {
        val snapshot = parseLibrarySnapshot(text)
        cacheLibrary(text)
        if (invalidatePersonalCache) removeCachedPersonalLibrary()
        applySnapshot(snapshot)
        libraryGeneration++
    }

    private fun applyClubUpdate(updated: Club) {
        club = updated
        libraryGeneration++
        updateCachedClub(updated)
    }

    private fun clearClubState() {
        club = Club(id = clubId, name = "")
        members = emptyList()
        books = emptyList()
        meetings = emptyList()
        series = emptyList()
        proposals = emptyList()
        joinRequests = emptyList()
        questions = emptyList()
        currentMemberId = auth.devUserId.orEmpty()
    }

    private fun cacheLibrary(text: String) {
        val owner = cacheOwner() ?: return
        val store = activeCache() ?: return
        runCatching { store.write(owner, SnapshotCacheKeys.library(clubId), text) }
    }

    private fun updateCachedClub(updated: Club) {
        val owner = cacheOwner() ?: return
        val store = activeCache() ?: return
        runCatching {
            store.read(owner, SnapshotCacheKeys.library(clubId))?.let { cached ->
                val root = JSONObject(cached)
                root.put("club", encodeClubJson(updated))
                store.write(owner, SnapshotCacheKeys.library(clubId), root.toString())
            }
        }
        runCatching {
            store.read(owner, SnapshotCacheKeys.CLUBS)?.let { cached ->
                replaceClubInClubsJson(cached, updated)?.let { updatedJson ->
                    store.write(owner, SnapshotCacheKeys.CLUBS, updatedJson)
                }
            }
        }
    }

    private fun removeCachedLibrary() {
        val owner = cacheOwner() ?: return
        val store = activeCache() ?: return
        runCatching { store.remove(owner, SnapshotCacheKeys.library(clubId)) }
    }

    private fun removeCachedClubFromList() {
        val owner = cacheOwner() ?: return
        val store = activeCache() ?: return
        runCatching {
            store.read(owner, SnapshotCacheKeys.CLUBS)?.let { cached ->
                removeClubFromClubsJson(cached, clubId)?.let { updated ->
                    store.write(owner, SnapshotCacheKeys.CLUBS, updated)
                }
            }
        }
    }

    private fun removeCachedPersonalLibrary() {
        val owner = cacheOwner() ?: return
        val store = activeCache() ?: return
        runCatching { store.remove(owner, SnapshotCacheKeys.PERSONAL_LIBRARY) }
    }

    private fun loadCachedMeetings() {
        val owner = cacheOwner() ?: return
        val store = activeCache() ?: return
        val cached = runCatching { store.read(owner, SnapshotCacheKeys.meetings(clubId)) }.getOrNull()
            ?: return
        try {
            applyMeetings(parseMeetingsSnapshot(cached), updateMembers = false)
        } catch (_: Exception) {
            runCatching { store.remove(owner, SnapshotCacheKeys.meetings(clubId)) }
        }
    }

    private fun loadCachedMeetingsRange(from: Instant, to: Instant) {
        val owner = cacheOwner() ?: return
        val store = activeCache() ?: return
        val cached = runCatching {
            store.read(owner, SnapshotCacheKeys.meetingsRange(clubId))
        }.getOrNull() ?: return
        try {
            val range = parseMeetingsRangeCache(cached)
            if (range.from == from && range.to == to) {
                applyMeetings(parseMeetingsSnapshot(range.payload), updateMembers = false)
            }
        } catch (_: Exception) {
            runCatching { store.remove(owner, SnapshotCacheKeys.meetingsRange(clubId)) }
        }
    }

    private fun loadCachedProposals() {
        val owner = cacheOwner() ?: return
        val store = activeCache() ?: return
        val cached = runCatching { store.read(owner, SnapshotCacheKeys.proposals(clubId)) }.getOrNull()
            ?: return
        try {
            applyProposals(parseProposalsSnapshot(cached), bumpLibraryGeneration = false)
        } catch (_: Exception) {
            runCatching { store.remove(owner, SnapshotCacheKeys.proposals(clubId)) }
        }
    }

    private fun loadCachedJoinRequests() {
        val owner = cacheOwner() ?: return
        val store = activeCache() ?: return
        val cached = runCatching {
            store.read(owner, SnapshotCacheKeys.joinRequests(clubId))
        }.getOrNull() ?: return
        try {
            joinRequests = parseJoinRequestsSnapshot(cached)
        } catch (_: Exception) {
            runCatching { store.remove(owner, SnapshotCacheKeys.joinRequests(clubId)) }
        }
    }

    private fun cacheMeetings(text: String) {
        val owner = cacheOwner() ?: return
        val store = activeCache() ?: return
        runCatching { store.write(owner, SnapshotCacheKeys.meetings(clubId), text) }
    }

    private fun cacheMeetingsSnapshot(
        from: Instant?,
        to: Instant?,
        text: String,
        invalidateOther: Boolean,
    ) {
        if (from != null && to != null) {
            cacheMeetingsRange(from, to, text)
            if (invalidateOther) removeCachedMeetingsOnly()
        } else {
            cacheMeetings(text)
            if (invalidateOther) removeCachedMeetingsRange()
        }
    }

    private fun cacheMeetingsRange(from: Instant, to: Instant, text: String) {
        val owner = cacheOwner() ?: return
        val store = activeCache() ?: return
        runCatching {
            store.write(
                owner,
                SnapshotCacheKeys.meetingsRange(clubId),
                encodeMeetingsRangeCache(from, to, text),
            )
        }
    }

    private fun cacheProposals(text: String) {
        val owner = cacheOwner() ?: return
        val store = activeCache() ?: return
        runCatching { store.write(owner, SnapshotCacheKeys.proposals(clubId), text) }
    }

    private fun cacheJoinRequests(text: String) {
        val owner = cacheOwner() ?: return
        val store = activeCache() ?: return
        runCatching { store.write(owner, SnapshotCacheKeys.joinRequests(clubId), text) }
    }

    private fun removeCachedMeetingsOnly() {
        val owner = cacheOwner() ?: return
        val store = activeCache() ?: return
        runCatching { store.remove(owner, SnapshotCacheKeys.meetings(clubId)) }
    }

    private fun removeCachedMeetingsRange() {
        val owner = cacheOwner() ?: return
        val store = activeCache() ?: return
        runCatching { store.remove(owner, SnapshotCacheKeys.meetingsRange(clubId)) }
    }

    private fun removeCachedMeetings() {
        removeCachedMeetingsOnly()
        removeCachedMeetingsRange()
    }

    private fun removeCachedProposals() {
        val owner = cacheOwner() ?: return
        val store = activeCache() ?: return
        runCatching { store.remove(owner, SnapshotCacheKeys.proposals(clubId)) }
    }

    private fun removeCachedJoinRequests() {
        val owner = cacheOwner() ?: return
        val store = activeCache() ?: return
        runCatching { store.remove(owner, SnapshotCacheKeys.joinRequests(clubId)) }
    }

    private fun removeAllCachedClubData() {
        removeCachedLibrary()
        removeCachedMeetings()
        removeCachedProposals()
        removeCachedJoinRequests()
        removeCachedClubFromList()
    }

    private fun applySnapshot(snapshot: LibrarySnapshot) {
        club = snapshot.club
        members = snapshot.members
        books = snapshot.books
        currentMemberId = snapshot.currentMemberId
        questions = snapshot.questions
    }

}
