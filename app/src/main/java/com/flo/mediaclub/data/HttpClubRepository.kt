package com.flo.mediaclub.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.flo.mediaclub.domain.ClubPermissions
import com.flo.mediaclub.domain.Completion
import com.flo.mediaclub.domain.InviteKind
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
            if (isLoading || clubDeleted) return@launch
            isLoading = true
            try {
                val requestId = ++meetingsRequestId
                applySnapshot(parseLibrarySnapshot(api.request("GET", "/clubs/$clubId/library")))
                val snapshot = parseMeetingsSnapshot(api.request("GET", meetingsUrl()))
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
                val snapshot = parseMeetingsSnapshot(api.request("GET", meetingsUrl()))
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
                val snapshot = parseMeetingsSnapshot(api.request("GET", meetingsUrl()))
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
        val snapshot = parseMeetingsSnapshot(api.request("GET", meetingsUrl()))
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
                applySnapshot(parseLibrarySnapshot(api.request("POST", "/clubs/$clubId/books", body)))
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
                applySnapshot(parseLibrarySnapshot(api.request("POST", "/clubs/$clubId/media", body)))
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
                applySnapshot(
                    parseLibrarySnapshot(
                        api.request(
                            "POST",
                            "/clubs/$clubId/books/$bookId/complete-before-joining",
                        ),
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

    override fun removeCompletion(
        bookId: String,
        completedAt: Instant,
        onResult: (Result<Unit>) -> Unit,
    ) {
        scope.launch {
            try {
                val body = JSONObject()
                    .put("completedAt", completedAt.toString())
                    .toString()
                applySnapshot(
                    parseLibrarySnapshot(
                        api.request(
                            "DELETE",
                            "/clubs/$clubId/books/$bookId/completions",
                            body,
                        ),
                    ),
                )
                errorMessage = null
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                errorMessage = e.message ?: "Could not remove the completion date."
                onResult(Result.failure(e))
            }
        }
    }

    override fun deleteUntouchedItem(bookId: String, onResult: (Result<Unit>) -> Unit) {
        scope.launch {
            try {
                applySnapshot(
                    parseLibrarySnapshot(
                        api.request("DELETE", "/clubs/$clubId/books/$bookId"),
                    ),
                )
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
                club = updated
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
                    .put("kickMember", permissions.kickMember.name)
                    .put("revokeMemberData", permissions.revokeMemberData.name)
                    .put("deleteClub", permissions.deleteClub.name)
                    .put("linkPermission", permissions.linkPermission.name)
                    .toString()
                club = parseClubJson(
                    JSONObject(api.request("PUT", "/clubs/$clubId/permissions", body)),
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
                club = parseClubJson(JSONObject(api.request("PUT", "/clubs/$clubId/owner", body)))
                errorMessage = null
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                onResult(Result.failure(e))
            }
        }
    }

    override fun loadJoinRequests() {
        scope.launch {
            try {
                joinRequests = parseJoinRequestsSnapshot(
                    api.request("GET", "/clubs/$clubId/join-requests"),
                )
                errorMessage = null
            } catch (e: Exception) {
                errorMessage = e.message ?: "Could not load join requests."
            }
        }
    }

    override fun approveJoinRequest(userId: String, onResult: (Result<Unit>) -> Unit) {
        scope.launch {
            try {
                val encoded = URLEncoder.encode(userId, "UTF-8")
                joinRequests = parseJoinRequestsSnapshot(
                    api.request("POST", "/clubs/$clubId/join-requests/$encoded/approve"),
                )
                refresh()
                errorMessage = null
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                onResult(Result.failure(e))
            }
        }
    }

    override fun rejectJoinRequest(userId: String, onResult: (Result<Unit>) -> Unit) {
        scope.launch {
            try {
                val encoded = URLEncoder.encode(userId, "UTF-8")
                joinRequests = parseJoinRequestsSnapshot(
                    api.request("POST", "/clubs/$clubId/join-requests/$encoded/reject"),
                )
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
                setLocalParticipation(bookId, Completion.markComplete(current, now), now)
                lastSnapshot = api.request("POST", "/clubs/$clubId/books/$bookId/complete")
                applySnapshot(parseLibrarySnapshot(lastSnapshot))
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
                setLocalParticipation(bookId, optimistic, now)

                if (!current.completed) {
                    lastSnapshot = api.request("POST", "/clubs/$clubId/books/$bookId/complete")
                }
                val body = JSONObject().put("liked", liked).toString()
                lastSnapshot = api.request("PUT", "/clubs/$clubId/books/$bookId/liked", body)
                applySnapshot(parseLibrarySnapshot(lastSnapshot))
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
                    setLocalParticipation(bookId, optimistic, now)
                } else if (rating != null && current.rating != rating) {
                    setLocalParticipation(bookId, Ratings.set(current, rating), now)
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
                    applySnapshot(parseLibrarySnapshot(lastSnapshot))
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
                        applySnapshot(parseLibrarySnapshot(lastSnapshot!!))
                    }
                    rememberedMovieRatings.remove(bookId)
                } else {
                    val remembered = current.rating ?: previousRemembered
                    val hadRating = current.rating != null
                    val hadLiked = current.liked
                    val needsCompleteBeforeClear = !current.completed && (hadRating || hadLiked)
                    var optimistic = current
                    if (needsCompleteBeforeClear) {
                        // Legacy rows can keep a stored rating/like after a
                        // progress drop. Clear routes need completion first.
                        optimistic = Completion.markComplete(optimistic, now)
                    }
                    // Clear member data while the movie is still complete:
                    // the rating and liked routes reject incomplete items.
                    if (hadRating) optimistic = Ratings.clear(optimistic)
                    if (hadLiked) optimistic = Likes.set(optimistic, false)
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

                    if (needsCompleteBeforeClear) {
                        lastSnapshot = api.request(
                            "POST",
                            "/clubs/$clubId/books/$bookId/complete",
                        )
                    }
                    if (hadRating) {
                        val clearRating = JSONObject()
                            .put("rating", JSONObject.NULL)
                            .toString()
                        lastSnapshot = api.request(
                            "PUT",
                            "/clubs/$clubId/books/$bookId/rating",
                            clearRating,
                        )
                    }
                    if (hadLiked) {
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
                    applySnapshot(parseLibrarySnapshot(lastSnapshot!!))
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
                applySnapshot(parseLibrarySnapshot(lastSnapshot!!))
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
                applySnapshot(parseLibrarySnapshot(lastSnapshot))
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
                        parseLibrarySnapshot(api.request("POST", "/clubs/$clubId/books/$bookId/complete")),
                    )
                }
                val current = books.firstOrNull { it.id == bookId }
                    ?.participationOf(currentMemberId)
                if (current == null || rating != current.rating) {
                    val ratingBody = JSONObject()
                        .put("rating", rating?.value ?: JSONObject.NULL)
                        .toString()
                    applySnapshot(
                        parseLibrarySnapshot(
                            api.request("PUT", "/clubs/$clubId/books/$bookId/rating", ratingBody),
                        ),
                    )
                }
                if (liked != null && (current == null || liked != current.liked)) {
                    val likedBody = JSONObject()
                        .put("liked", liked)
                        .toString()
                    applySnapshot(
                        parseLibrarySnapshot(
                            api.request("PUT", "/clubs/$clubId/books/$bookId/liked", likedBody),
                        ),
                    )
                }
                if (answers.isNotEmpty()) {
                    val answerFields = JSONObject()
                    answers.forEach { (questionId, answer) ->
                        answerFields.put(questionId, answer ?: JSONObject.NULL)
                    }
                    val body = JSONObject().put("answers", answerFields).toString()
                    applySnapshot(
                        parseLibrarySnapshot(
                            api.request(
                                "PUT",
                                "/clubs/$clubId/books/$bookId/answers",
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
                    parseLibrarySnapshot(api.request("POST", "/clubs/$clubId/questions", body)),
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
                    parseLibrarySnapshot(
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
                val answerFields = JSONObject()
                answers.forEach { (questionId, answer) ->
                    answerFields.put(questionId, answer ?: JSONObject.NULL)
                }
                val body = JSONObject().put("answers", answerFields).toString()
                applySnapshot(
                    parseLibrarySnapshot(
                        api.request(
                            "PUT",
                            "/clubs/$clubId/books/$bookId/answers",
                            body,
                        ),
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
                applySnapshot(
                    parseLibrarySnapshot(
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
                applyProposals(parseProposalsSnapshot(api.request("GET", "/clubs/$clubId/proposals")))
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
                val existingIds = proposals.map { it.id }.toSet()
                val snapshot = parseProposalsSnapshot(api.request("POST", "/clubs/$clubId/proposals", body))
                applyProposals(snapshot)
                val createdApproved = snapshot.proposals.any {
                    it.id !in existingIds && it.outcome == Outcome.APPROVED
                }
                if (!clubDeleted && createdApproved) refresh()
                errorMessage = null
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                onResult(Result.failure(e))
            }
        }
    }

    override fun approveProposal(proposalId: String, onResult: (Result<Unit>) -> Unit) {
        scope.launch {
            try {
                val snapshot = parseProposalsSnapshot(
                    api.request("POST", "/clubs/$clubId/proposals/$proposalId/approve"),
                )
                applyProposals(snapshot)
                if (!clubDeleted && snapshot.proposals.any {
                        it.id == proposalId && it.outcome == Outcome.APPROVED
                    }
                ) {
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
        scope.launch {
            try {
                applyProposals(
                    parseProposalsSnapshot(
                        api.request("POST", "/clubs/$clubId/proposals/$proposalId/reject"),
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
                    parseProposalsSnapshot(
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
            applySnapshot(parseLibrarySnapshot(block()))
            errorMessage = null
        } catch (e: Exception) {
            errorMessage = e.message ?: "Request failed."
        }
    }

    private fun applySnapshot(snapshot: LibrarySnapshot) {
        club = snapshot.club
        members = snapshot.members
        books = snapshot.books
        currentMemberId = snapshot.currentMemberId
        questions = snapshot.questions
    }

}
