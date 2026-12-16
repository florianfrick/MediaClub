package com.flo.mediaclub.data

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.flo.mediaclub.domain.ItemActivity
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Duration
import java.time.Instant

private class ClubApiException(message: String) : RuntimeException(message)

private data class HttpResult(val status: Int, val text: String)

/**
 * Repository backed by the MediaClub HTTP API (local server or deployed API
 * Gateway). Every successful mutation returns the updated library snapshot,
 * which replaces local state.
 *
 * Auth headers come from [ApiAuth]: dev mode sends `X-Dev-User-Id`; Cognito
 * mode sends `Authorization: Bearer <access token>` and refreshes once on 401
 * before returning to sign-in.
 */
class HttpClubRepository(
    private val baseUrl: String,
    private val clubId: String,
    private val auth: ApiAuth,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : ClubRepository {
    override var currentMemberId by mutableStateOf(auth.devUserId.orEmpty())
        private set

    override val isDemoSession: Boolean
        get() = auth.devUserId != null

    override var members by mutableStateOf<List<Member>>(emptyList())
        private set

    override var books by mutableStateOf<List<ClubBook>>(emptyList())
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
                applySnapshot(parseSnapshot(request("GET", "/clubs/$clubId/library")))
                errorMessage = null
            } catch (e: Exception) {
                errorMessage = e.message ?: "Could not reach the club server."
            } finally {
                isLoading = false
            }
        }
    }

    override fun addBook(title: String, author: String, totalPages: Int?, totalChapters: Int?) {
        scope.launch {
            runMutation {
                val body = JSONObject()
                    .put("title", title)
                    .put("author", author)
                    .apply {
                        if (totalPages != null) put("totalPages", totalPages)
                        if (totalChapters != null) put("totalChapters", totalChapters)
                    }
                    .toString()
                request("POST", "/clubs/$clubId/books", body)
            }
        }
    }

    override fun updateProgress(bookId: String, progress: Progress) {
        val tracked = progress as? Progress.Tracked ?: return
        scope.launch {
            runMutation {
                val body = JSONObject()
                    .put("method", tracked.method.name)
                    .put("current", tracked.current)
                    .put("total", tracked.total)
                    .toString()
                request("PUT", "/clubs/$clubId/books/$bookId/progress", body)
            }
        }
    }

    override fun markComplete(bookId: String) {
        scope.launch {
            runMutation {
                request("POST", "/clubs/$clubId/books/$bookId/complete")
            }
        }
    }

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
    }

    private suspend fun request(method: String, path: String, body: String? = null): String {
        val first = performRequest(method, path, body, forceRefresh = false)
        if (first.status in 200..299) return first.text
        if (first.status != 401) {
            throw ClubApiException(errorMessage(first.text, first.status))
        }
        if (auth.devUserId != null) {
            throw ClubApiException(errorMessage(first.text, 401))
        }

        // Bearer session rejected: force one token refresh and retry.
        val retry = try {
            performRequest(method, path, body, forceRefresh = true)
        } catch (e: ClubApiException) {
            auth.onUnauthorized()
            throw ClubApiException("Session expired. Please sign in again.")
        }
        if (retry.status in 200..299) return retry.text
        if (retry.status == 401) {
            auth.onUnauthorized()
            throw ClubApiException("Session expired. Please sign in again.")
        }
        throw ClubApiException(errorMessage(retry.text, retry.status))
    }

    private suspend fun performRequest(
        method: String,
        path: String,
        body: String?,
        forceRefresh: Boolean,
    ): HttpResult = withContext(Dispatchers.IO) {
        val headers = mutableMapOf("Accept" to "application/json")
        val devUserId = auth.devUserId
        if (devUserId != null) {
            headers["X-Dev-User-Id"] = devUserId
        } else {
            val token = auth.accessToken(forceRefresh)
                ?: throw ClubApiException("Please sign in to continue.")
            headers["Authorization"] = "Bearer $token"
        }

        val connection = try {
            (URL(baseUrl.trimEnd('/') + path).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 5_000
                readTimeout = 5_000
                headers.forEach { (name, value) -> setRequestProperty(name, value) }
            }
        } catch (e: IOException) {
            throw ClubApiException("Could not reach the club server.")
        }
        try {
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            HttpResult(code, text)
        } catch (e: IOException) {
            Log.w("HttpClubRepository", "Request failed for $method $path", e)
            throw ClubApiException("Could not reach the club server.")
        } finally {
            connection.disconnect()
        }
    }

    private fun errorMessage(body: String, status: Int): String =
        runCatching { JSONObject(body).optString("error") }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: "Request failed with status $status."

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
                Participation(
                    progress = progress,
                    completed = p.getBoolean("completed"),
                    hasCompletedBefore = p.getBoolean("hasCompletedBefore"),
                    completionDates = completionDates,
                )
            }
            ClubBook(
                id = item.getString("id"),
                title = item.getString("title"),
                author = item.getString("author"),
                totalPages = item.optNullableInt("totalPages"),
                totalChapters = item.optNullableInt("totalChapters"),
                activity = ItemActivity(
                    lastActivityAt = Instant.parse(activityJson.getString("lastActivityAt")),
                    window = Duration.ofDays(activityJson.getInt("windowDays").toLong()),
                ),
                participation = participation,
            )
        }
        return LibrarySnapshot(
            members = parsedMembers,
            currentMemberId = root.getString("currentMemberId"),
            books = parsedBooks,
        )
    }

    private fun JSONObject.optNullableInt(name: String): Int? =
        if (isNull(name)) null else getInt(name)

    private data class LibrarySnapshot(
        val members: List<Member>,
        val currentMemberId: String,
        val books: List<ClubBook>,
    )
}
