package com.flo.mediaclub.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.flo.mediaclub.domain.NotificationKind
import com.flo.mediaclub.domain.NotificationPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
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

    override var preferences by mutableStateOf(NotificationPreferences())
        private set

    override var preferencesLoaded by mutableStateOf(false)
        private set

    override var isLoadingPreferences by mutableStateOf(false)
        private set

    override var isSavingPreferences by mutableStateOf(false)
        private set

    override var preferencesError by mutableStateOf<String?>(null)
        private set

    override fun refreshPreferences() {
        scope.launch {
            if (isLoadingPreferences) return@launch
            isLoadingPreferences = true
            try {
                applyPreferences(parsePreferences(api.request("GET", "/notifications/preferences")))
                preferencesLoaded = true
                preferencesError = null
            } catch (e: Exception) {
                preferencesError = e.message ?: "Could not load notification preferences."
            } finally {
                isLoadingPreferences = false
            }
        }
    }

    override fun registerDeviceToken(token: String) {
        val clean = token.trim().takeIf { it.isNotEmpty() } ?: return
        scope.launch {
            try {
                val body = JSONObject()
                    .put("token", clean)
                    .put("platform", "ANDROID")
                    .toString()
                api.request("POST", "/notifications/device-tokens", body)
            } catch (e: Exception) {
                // Token registration retries on the next app launch.
            }
        }
    }

    override fun unregisterDeviceToken(token: String, onDone: () -> Unit) {
        val clean = token.trim().takeIf { it.isNotEmpty() }
        if (clean == null) {
            onDone()
            return
        }
        scope.launch {
            val request = launch {
                try {
                    val body = JSONObject().put("token", clean).toString()
                    api.request("POST", "/notifications/device-tokens/remove", body)
                } catch (e: Exception) {
                    // Best-effort on sign-out; sign-out must still complete.
                }
            }
            withTimeoutOrNull(UNREGISTER_TIMEOUT_MS) { request.join() }
            request.cancel()
            onDone()
        }
    }

    override fun setNotificationKindEnabled(kind: NotificationKind, enabled: Boolean) {
        if (!preferencesLoaded || isLoadingPreferences || isSavingPreferences) return
        val next = preferences.enabledKinds.toMutableSet().apply {
            if (enabled) add(kind) else remove(kind)
        }
        val ordered = NotificationKind.entries.filter { it in next }
        scope.launch {
            isSavingPreferences = true
            try {
                val array = JSONArray()
                ordered.forEach { array.put(it.name) }
                val body = JSONObject().put("enabledKinds", array).toString()
                applyPreferences(parsePreferences(api.request("PUT", "/notifications/preferences", body)))
                preferencesError = null
            } catch (e: Exception) {
                preferencesError = e.message ?: "Could not save notification preferences."
            } finally {
                isSavingPreferences = false
            }
        }
    }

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
        if (notifications.firstOrNull { it.id == notificationId }?.read == true) return
        scope.launch {
            val encoded = URLEncoder.encode(notificationId, "UTF-8")
            try {
                apply(parse(api.request("PUT", "/notifications/$encoded/read")))
                errorMessage = null
            } catch (e: ClubApiException) {
                if (e.status == 404) {
                    // A stale push may reference an already-removed row; refresh quietly.
                    errorMessage = null
                    refresh()
                } else {
                    errorMessage = e.message ?: "Could not update notifications."
                }
            } catch (e: Exception) {
                errorMessage = e.message ?: "Could not update notifications."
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

    private fun applyPreferences(parsed: NotificationPreferences) {
        preferences = parsed
    }

    private fun parsePreferences(text: String): NotificationPreferences {
        val array = JSONObject(text).optJSONArray("enabledKinds") ?: JSONArray()
        val kinds = (0 until array.length()).mapNotNull { index ->
            runCatching { NotificationKind.valueOf(array.getString(index)) }.getOrNull()
        }.toSet()
        return NotificationPreferences(kinds)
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
                meetingHasTime = if (!item.has("meetingHasTime") || item.isNull("meetingHasTime")) {
                    null
                } else {
                    item.getBoolean("meetingHasTime")
                },
                meetingTimeZone = item.optNullableString("meetingTimeZone"),
                createdAt = Instant.parse(item.getString("createdAt")),
                read = item.optBoolean("read", false),
            )
        }
    }

    private companion object {
        const val UNREGISTER_TIMEOUT_MS = 2_000L
    }
}
