package com.flo.mediaclub

import android.content.Context
import com.google.firebase.messaging.FirebaseMessaging

/** Local cache of the current FCM token so sign-out can unregister it. */
object PushTokenStore {
    private const val PREFS = "mediaclub_push"
    private const val KEY_TOKEN = "fcm_token"
    private const val KEY_PENDING_DELETE = "fcm_pending_delete"

    private val lock = Any()
    private var deletionInFlight = false

    fun get(context: Context): String? =
        prefs(context)
            .getString(KEY_TOKEN, null)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    fun save(context: Context, token: String) {
        prefs(context).edit().putString(KEY_TOKEN, token).apply()
    }

    fun clear(context: Context) {
        prefs(context).edit().remove(KEY_TOKEN).apply()
    }

    /**
     * Clears the cached token and deletes the local FCM registration so a
     * signed-out device cannot receive pushes for the previous member even if
     * the server unregister request fails or the session expires. The pending
     * flag is retried on a later signed-out launch if local deletion fails
     * (for example while offline).
     */
    fun invalidate(context: Context) {
        val appContext = context.applicationContext
        prefs(appContext)
            .edit()
            .remove(KEY_TOKEN)
            .putBoolean(KEY_PENDING_DELETE, true)
            .apply()
        deleteLocalToken(appContext)
    }

    /** Retries a previously failed local FCM token deletion while signed out. */
    fun retryPendingInvalidation(context: Context) {
        val appContext = context.applicationContext
        if (!prefs(appContext).getBoolean(KEY_PENDING_DELETE, false)) return
        deleteLocalToken(appContext)
    }

    private fun deleteLocalToken(context: Context) {
        synchronized(lock) {
            if (deletionInFlight) return
            deletionInFlight = true
        }
        @Suppress("DEPRECATION")
        val task = runCatching { FirebaseMessaging.getInstance().deleteToken() }.getOrNull()
        if (task == null) {
            synchronized(lock) { deletionInFlight = false }
            return
        }
        task.addOnCompleteListener { result ->
            synchronized(lock) { deletionInFlight = false }
            if (result.isSuccessful) {
                prefs(context)
                    .edit()
                    .putBoolean(KEY_PENDING_DELETE, false)
                    .apply()
            }
        }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
