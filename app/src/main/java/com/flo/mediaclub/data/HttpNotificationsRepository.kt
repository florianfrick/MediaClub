package com.flo.mediaclub.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.flo.mediaclub.domain.NotificationKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.time.Instant

/** HTTP-backed notification inbox shared across clubs. */
class HttpNotificationsRepository(
    baseUrl: String,
    auth: ApiAuth,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : NotificationsRepository {
    private val api = ApiClient(baseUrl, auth)

    override var notifications by mutableStateOf<List<ClubNotification>>(emptyList())
        private set

    override var isLoading by mutableStateOf(false)
        private set

    override var errorMessage by mutableStateOf<String?>(null)
        private set

    override fun refresh() {
        scope.launch {
            if (isLoading) return@launch
            isLoading = true
            try {
                apply(parse(api.request("GET", "/notifications")))
                errorMessage = null
            } catch (e: Exception) {
                errorMessage = e.message ?: "Could not load notifications."
            } finally {
                isLoading = false
            }
        }
    }

    override fun markRead(notificationId: String) {
        if (notifications.firstOrNull { it.id == notificationId }?.read != false) return
        scope.launch {
            runMutation {
                val encoded = URLEncoder.encode(notificationId, "UTF-8")
                api.request("PUT", "/notifications/$encoded/read")
            }
        }
    }

    override fun markAllRead() {
        if (notifications.none { !it.read }) return
        scope.launch {
            runMutation {
                api.request("POST", "/notifications/read-all")
            }
        }
    }

    override fun markItemRead(clubId: String, bookId: String) {
        if (clubId.isBlank() || bookId.isBlank()) return
        scope.launch {
            runMutation {
                val body = JSONObject()
                    .put("clubId", clubId)
                    .put("bookId", bookId)
                    .toString()
                api.request("POST", "/notifications/read-item", body)
            }
        }
    }

    private suspend fun runMutation(block: suspend () -> String) {
        try {
            apply(parse(block()))
            errorMessage = null
        } catch (e: Exception) {
            errorMessage = e.message ?: "Could not update notifications."
        }
    }

    private fun apply(parsed: List<ClubNotification>) {
        notifications = parsed
    }

    private fun parse(text: String): List<ClubNotification> {
        val root = JSONObject(text)
        val array = root.optJSONArray("notifications") ?: JSONArray()
        return (0 until array.length()).mapNotNull { index ->
            val item = array.getJSONObject(index)
            val kind = runCatching {
                NotificationKind.valueOf(item.getString("kind"))
            }.getOrNull() ?: return@mapNotNull null
            ClubNotification(
                id = item.getString("id"),
                clubId = item.getString("clubId"),
                clubName = item.optString("clubName"),
                kind = kind,
                actorId = item.optString("actorId"),
                actorName = item.optString("actorName"),
                bookId = item.optNullableString("bookId"),
                bookTitle = item.optNullableString("bookTitle"),
                meetingId = item.optNullableString("meetingId"),
                meetingStartsAt = item.optNullableString("meetingStartsAt")
                    ?.let { runCatching { Instant.parse(it) }.getOrNull() },
                createdAt = Instant.parse(item.getString("createdAt")),
                read = item.optBoolean("read", false),
            )
        }
    }
}
