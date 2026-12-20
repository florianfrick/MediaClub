package com.flo.mediaclub

import android.content.Context
import com.google.firebase.messaging.FirebaseMessaging

/** Local cache of the current FCM token so sign-out can unregister it. */
object PushTokenStore {
    private const val PREFS = "mediaclub_push"
    private const val KEY_TOKEN = "fcm_token"

    fun get(context: Context): String? =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_TOKEN, null)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    fun save(context: Context, token: String) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_TOKEN, token)
            .apply()
    }

    fun clear(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_TOKEN)
            .apply()
    }

    /**
     * Clears the cached token and deletes the local FCM registration so a
     * signed-out device cannot receive pushes for the previous member even if
     * the server unregister request fails or the session expires.
     */
    fun invalidate(context: Context) {
        clear(context)
        runCatching { FirebaseMessaging.getInstance().deleteToken() }
    }
}
