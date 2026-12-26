package com.flo.mediaclub.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import com.flo.mediaclub.domain.Rating
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.time.Instant

/** HTTP-backed member-owned library; every route is caller-scoped. */
class HttpPersonalLibraryRepository(
    baseUrl: String,
    private val auth: ApiAuth,
    private val coroutineScope: CoroutineScope =
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val cache: SnapshotCache? = null,
) : PersonalLibraryRepository {
    private val api = ApiClient(baseUrl, auth)
    private var resolvedCacheOwner: String? = null
    private val cacheGeneration = cache?.generation ?: 0L
    private var requestGeneration = 0

    override var items by mutableStateOf<List<PersonalItem>>(emptyList())
        private set

    override var isLoading by mutableStateOf(false)
        private set

    override var errorMessage by mutableStateOf<String?>(null)
        private set

    override val isDemoSession: Boolean
        get() = auth.devUserId != null

    init {
        loadCachedPersonalLibrary()
        refresh()
    }

    override fun refresh() {
        coroutineScope.launch {
            if (isLoading) return@launch
            isLoading = true
            val requestId = ++requestGeneration
            try {
                val text = api.request("GET", "/me/library")
                if (requestId == requestGeneration) {
                    applyResponse(text)
                    errorMessage = null
                }
            } catch (e: Exception) {
                if (requestId == requestGeneration) {
                    if (e is ClubApiException && (e.status == 403 || e.status == 404)) {
                        items = emptyList()
                        removeCachedPersonalLibrary()
                    }
                    errorMessage = e.message ?: "Could not reach the club server."
                }
            } finally {
                isLoading = false
            }
        }
    }

    override fun searchBooks(
        query: String,
        onResult: (Result<List<BookCandidate>>) -> Unit,
    ) {
        coroutineScope.launch {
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
        val body = JSONObject()
            .put("hardcoverId", hardcoverId)
            .apply {
                if (totalChapters != null) put("totalChapters", totalChapters)
            }
            .toString()
        mutate("POST", "/me/books", body, "Could not add the book.", onResult)
    }

    override fun searchMedia(
        mediaType: MediaType,
        query: String,
        onResult: (Result<List<MediaCandidate>>) -> Unit,
    ) {
        coroutineScope.launch {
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
        val body = JSONObject()
            .put("mediaType", mediaType.name)
            .put("tmdbId", tmdbId)
            .toString()
        mutate("POST", "/me/media", body, "Could not add the title.", onResult)
    }

    override fun updateProgress(
        mediaId: String,
        progress: Progress,
        onResult: (Result<Unit>) -> Unit,
    ) {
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
        mutate("PUT", "/me/items/${encode(mediaId)}/progress", body, "Could not update progress.", onResult)
    }

    override fun markComplete(mediaId: String, onResult: (Result<Unit>) -> Unit) {
        mutate(
            "POST",
            "/me/items/${encode(mediaId)}/complete",
            null,
            "Could not mark the item complete.",
            onResult,
        )
    }

    override fun setItemRating(
        mediaId: String,
        rating: Rating?,
        onResult: (Result<Unit>) -> Unit,
    ) {
        val current = items.firstOrNull { it.mediaId == mediaId }
        if (current == null) {
            val error = IllegalArgumentException("Item not found")
            errorMessage = error.message
            onResult(Result.failure(error))
            return
        }
        coroutineScope.launch {
            val requestId = ++requestGeneration
            try {
                if (rating != null && !current.participation.completed) {
                    api.request("POST", "/me/items/${encode(mediaId)}/complete")
                }
                val body = JSONObject()
                    .put("rating", rating?.value ?: JSONObject.NULL)
                    .toString()
                val text = api.request("PUT", "/me/items/${encode(mediaId)}/rating", body)
                invalidateClubCaches()
                if (requestId == requestGeneration) {
                    applyResponse(text)
                    errorMessage = null
                }
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                if (requestId == requestGeneration) {
                    errorMessage = e.message ?: "Could not update the rating."
                }
                onResult(Result.failure(e))
            }
        }
    }

    override fun setItemLiked(
        mediaId: String,
        liked: Boolean,
        onResult: (Result<Unit>) -> Unit,
    ) {
        val current = items.firstOrNull { it.mediaId == mediaId }
        if (current == null) {
            val error = IllegalArgumentException("Item not found")
            errorMessage = error.message
            onResult(Result.failure(error))
            return
        }
        coroutineScope.launch {
            val requestId = ++requestGeneration
            try {
                if (!current.participation.completed) {
                    api.request("POST", "/me/items/${encode(mediaId)}/complete")
                }
                val body = JSONObject().put("liked", liked).toString()
                val text = api.request("PUT", "/me/items/${encode(mediaId)}/liked", body)
                invalidateClubCaches()
                if (requestId == requestGeneration) {
                    applyResponse(text)
                    errorMessage = null
                }
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                if (requestId == requestGeneration) {
                    errorMessage = e.message ?: "Could not update the like."
                }
                onResult(Result.failure(e))
            }
        }
    }

    override fun setMovieWatched(
        mediaId: String,
        watched: Boolean,
        onResult: (Result<Unit>) -> Unit,
    ) {
        val current = items.firstOrNull { it.mediaId == mediaId }
        if (current == null) {
            val error = IllegalArgumentException("Item not found")
            errorMessage = error.message
            onResult(Result.failure(error))
            return
        }
        if (watched && current.participation.completed) {
            onResult(Result.success(Unit))
            return
        }
        if (watched) {
            mutate(
                "POST",
                "/me/items/${encode(mediaId)}/complete",
                null,
                "Could not update the movie.",
                onResult,
            )
            return
        }
        val body = JSONObject()
            .put("method", ProgressMethod.WATCHED.name)
            .put("current", 0)
            .put("total", 1)
            .toString()
        mutate(
            "PUT",
            "/me/items/${encode(mediaId)}/progress",
            body,
            "Could not update the movie.",
            onResult,
        )
    }

    override fun setMovieLiked(
        mediaId: String,
        liked: Boolean,
        onResult: (Result<Unit>) -> Unit,
    ) {
        setItemLiked(mediaId, liked, onResult)
    }

    override fun setHidden(
        mediaId: String,
        hidden: Boolean,
        onResult: (Result<Unit>) -> Unit,
    ) {
        val body = JSONObject().put("hidden", hidden).toString()
        mutate(
            "PUT",
            "/me/items/${encode(mediaId)}/hidden",
            body,
            "Could not update the item's visibility.",
            onResult,
        )
    }

    override fun setSkipped(
        mediaId: String,
        skipped: Boolean,
        onResult: (Result<Unit>) -> Unit,
    ) {
        val body = JSONObject().put("skipped", skipped).toString()
        mutate(
            "PUT",
            "/me/items/${encode(mediaId)}/skipped",
            body,
            "Could not update the skip state.",
            onResult,
        )
    }

    override fun revokeItem(
        mediaId: String,
        scope: DataScope,
        onResult: (Result<Unit>) -> Unit,
    ) {
        val body = JSONObject().put("scope", scope.name).toString()
        mutate(
            "POST",
            "/me/items/${encode(mediaId)}/revoke",
            body,
            "Could not change the item's sharing.",
            onResult,
        )
    }

    override fun shareItem(mediaId: String, onResult: (Result<Unit>) -> Unit) {
        mutate(
            "POST",
            "/me/items/${encode(mediaId)}/share",
            null,
            "Could not share the item again.",
            onResult,
        )
    }

    override fun clearAll(scope: DataScope, onResult: (Result<Unit>) -> Unit) {
        val body = JSONObject().put("scope", scope.name).toString()
        mutate("POST", "/me/clear", body, "Could not clear your data.", onResult)
    }

    private fun mutate(
        method: String,
        path: String,
        body: String?,
        fallbackError: String,
        onResult: (Result<Unit>) -> Unit = {},
    ) {
        coroutineScope.launch {
            val requestId = ++requestGeneration
            try {
                val text = api.request(method, path, body)
                invalidateClubCaches()
                if (requestId == requestGeneration) {
                    applyResponse(text)
                    errorMessage = null
                }
                onResult(Result.success(Unit))
            } catch (e: Exception) {
                if (requestId == requestGeneration) {
                    errorMessage = e.message ?: fallbackError
                }
                onResult(Result.failure(e))
            }
        }
    }

    private fun cacheOwner(): String? =
        resolvedCacheOwner ?: auth.cacheOwnerId?.also { resolvedCacheOwner = it }

    private fun activeCache(): SnapshotCache? {
        val store = cache ?: return null
        return store.takeIf { it.generation == cacheGeneration }
    }

    private fun loadCachedPersonalLibrary() {
        val owner = cacheOwner() ?: return
        val store = activeCache() ?: return
        val cached = runCatching {
            store.read(owner, SnapshotCacheKeys.PERSONAL_LIBRARY)
        }.getOrNull() ?: return
        try {
            apply(parsePersonalLibrary(cached))
        } catch (_: Exception) {
            runCatching { store.remove(owner, SnapshotCacheKeys.PERSONAL_LIBRARY) }
        }
    }

    private fun applyResponse(text: String) {
        val snapshot = parsePersonalLibrary(text)
        cachePersonalLibrary(text)
        apply(snapshot)
    }

    private fun cachePersonalLibrary(text: String) {
        val owner = cacheOwner() ?: return
        val store = activeCache() ?: return
        runCatching { store.write(owner, SnapshotCacheKeys.PERSONAL_LIBRARY, text) }
    }

    private fun removeCachedPersonalLibrary() {
        val owner = cacheOwner() ?: return
        val store = activeCache() ?: return
        runCatching { store.remove(owner, SnapshotCacheKeys.PERSONAL_LIBRARY) }
    }

    private fun invalidateClubCaches() {
        val owner = cacheOwner() ?: return
        val store = activeCache() ?: return
        runCatching { store.removeClubSnapshots(owner) }
    }

    private fun apply(snapshot: PersonalLibrarySnapshot) {
        items = snapshot.items
    }

    private fun encode(mediaId: String): String =
        URLEncoder.encode(mediaId, "UTF-8").replace("+", "%20")

    private fun parsePersonalLibrary(text: String): PersonalLibrarySnapshot {
        val root = JSONObject(text)
        val array = root.optJSONArray("items") ?: JSONArray()
        val parsed = (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            PersonalItem(
                mediaId = item.getString("mediaId"),
                title = item.getString("title"),
                authors = item.optJSONArray("authors").toStringList(),
                totalPages = item.optNullableInt("totalPages"),
                totalChapters = item.optNullableInt("totalChapters"),
                chapterStartPages = item.optNullableIntList("chapterStartPages").orEmpty(),
                audioSeconds = item.optNullableInt("audioSeconds"),
                coverUrl = item.optNullableString("coverUrl"),
                releaseYear = item.optNullableInt("releaseYear"),
                mediaType = runCatching {
                    MediaType.valueOf(item.optString("mediaType", "BOOK"))
                }.getOrDefault(MediaType.BOOK),
                overview = item.optNullableString("overview"),
                genres = item.optJSONArray("genres").toStringList(),
                totalSeasons = item.optNullableInt("totalSeasons"),
                totalEpisodes = item.optNullableInt("totalEpisodes"),
                seasonEpisodeCounts = item.optNullableIntList("seasonEpisodeCounts"),
                providerRating = item.optNullableDouble("providerRating"),
                providerRatingCount = item.optNullableInt("providerRatingCount"),
                createdAt = item.optNullableInstant("createdAt"),
                participation = item.getJSONObject("participation").toParticipation(),
                clubRevokedAt = item.optNullableString("clubRevokedAt")
                    ?.let { runCatching { Instant.parse(it) }.getOrNull() },
            )
        }
        return PersonalLibrarySnapshot(parsed)
    }

    private data class PersonalLibrarySnapshot(val items: List<PersonalItem>)
}

/** Parses tracked progress from club/personal JSON, including combined TV season/episode. */
internal fun parseProgressJson(progressJson: JSONObject?): Progress {
    if (progressJson == null || progressJson.isNull("method")) return Progress.Untracked
    return runCatching {
        val method = ProgressMethod.valueOf(progressJson.getString("method"))
        if (method == ProgressMethod.SEASON_EPISODE) {
            val counts = progressJson.optJSONArray("seasonEpisodeCounts")
                ?.let { array -> (0 until array.length()).map { array.getInt(it) } }
                ?: run {
                    val seasons = progressJson.optInt("totalSeasons", 0)
                    val episodes = progressJson.optInt("totalEpisodes", 0)
                    Progress.SeasonEpisode.countsFor(seasons, episodes)
                }
            Progress.SeasonEpisode(
                currentSeason = progressJson.optInt("currentSeason", 0),
                currentEpisode = progressJson.optInt("currentEpisode", 0),
                seasonEpisodeCounts = counts,
            )
        } else {
            Progress.Tracked(
                method = method,
                current = progressJson.getInt("current"),
                total = progressJson.getInt("total"),
            )
        }
    }.getOrElse { Progress.Untracked }
}

/** Parses the shared `Participation` payload used by club and personal libraries. */
internal fun JSONObject.toParticipation(): Participation {
    val progress = parseProgressJson(optJSONObject("progress"))
    val completedAt = optNullableString("completedAt")?.let(Instant::parse)
    val rating = if (isNull("rating")) null else Rating.of(getDouble("rating"))
    val answersJson = optJSONObject("answers")
    val answers = if (answersJson == null) {
        emptyMap()
    } else {
        answersJson.keys().asSequence().mapNotNull { key ->
            val value = answersJson.optString(key).trim()
            if (value.isEmpty()) null else key to value
        }.toMap()
    }
    return Participation(
        progress = progress,
        completed = optBoolean("completed"),
        completedAt = completedAt,
        lastReadingActivityAt = optNullableInstant("lastReadingActivityAt"),
        rating = rating,
        liked = optBoolean("liked"),
        answers = answers,
        hidden = optBoolean("hidden"),
        skipped = optBoolean("skipped"),
    )
}

internal fun JSONObject.optNullableInt(name: String): Int? =
    if (!has(name) || isNull(name)) null else getInt(name)

internal fun JSONObject.optNullableString(name: String): String? =
    if (!has(name) || isNull(name)) null else optString(name).takeIf { it.isNotBlank() }

internal fun JSONObject.optNullableIntList(name: String): List<Int>? {
    if (!has(name) || isNull(name)) return null
    val array = optJSONArray(name) ?: return null
    return (0 until array.length()).map { array.getInt(it) }
}

internal fun JSONArray?.toStringList(): List<String> {
    if (this == null) return emptyList()
    return (0 until length()).mapNotNull { index ->
        optString(index).trim().takeIf { it.isNotEmpty() }
    }
}
