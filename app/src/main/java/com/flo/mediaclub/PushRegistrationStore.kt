package com.flo.mediaclub

import android.content.Context
import com.google.firebase.messaging.FirebaseMessaging

/** Local cache of the current Firebase Installation ID (FID) for push registration. */
object PushRegistrationStore {
    private const val PREFS = "mediaclub_push"
    private const val KEY_FID = "fid"
    private const val KEY_PENDING_UNREGISTER = "fid_pending_unregister"

    private val lock = Any()
    private var unregisterInFlight = false

    fun get(context: Context): String? =
        prefs(context)
            .getString(KEY_FID, null)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    /** Caches a successfully registered FID; a fresh registration supersedes any pending unregister. */
    fun save(context: Context, fid: String) {
        prefs(context).edit()
            .putString(KEY_FID, fid)
            .putBoolean(KEY_PENDING_UNREGISTER, false)
            .apply()
    }

    /**
     * Clears the cached FID and unregisters the app instance from FCM so a
     * signed-out device cannot receive pushes for the previous member even if
     * the server unregister request fails or the session expires. Auto-init is
     * disabled too, because otherwise the SDK automatically re-registers the
     * same FID on the next launch. The pending flag is retried on a later
     * signed-out launch if local unregistration fails (for example offline).
     */
    fun invalidate(context: Context) {
        val appContext = context.applicationContext
        prefs(appContext)
            .edit()
            .remove(KEY_FID)
            .putBoolean(KEY_PENDING_UNREGISTER, true)
            .apply()
        unregisterLocal(appContext)
    }

    /** Retries a previously failed local FCM unregistration while signed out. */
    fun retryPendingInvalidation(context: Context) {
        val appContext = context.applicationContext
        if (!prefs(appContext).getBoolean(KEY_PENDING_UNREGISTER, false)) return
        unregisterLocal(appContext)
    }

    private fun unregisterLocal(context: Context) {
        synchronized(lock) {
            if (unregisterInFlight) return
            unregisterInFlight = true
        }
        val messaging = runCatching { FirebaseMessaging.getInstance() }.getOrNull()
        if (messaging == null) {
            synchronized(lock) { unregisterInFlight = false }
            return
        }
        runCatching { messaging.setAutoInitEnabled(false) }
        val task = runCatching { messaging.unregister() }.getOrNull()
        if (task == null) {
            synchronized(lock) { unregisterInFlight = false }
            return
        }
        task.addOnCompleteListener { result ->
            synchronized(lock) { unregisterInFlight = false }
            if (result.isSuccessful) {
                prefs(context)
                    .edit()
                    .putBoolean(KEY_PENDING_UNREGISTER, false)
                    .apply()
            }
        }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
