package com.flo.mediaclub.auth

import android.content.Context
import net.openid.appauth.AuthState

/**
 * Persists the AppAuth [AuthState] (access, refresh, and ID tokens plus the
 * last authorization/token responses) as JSON in app-private SharedPreferences.
 * See docs/decisions/0006-android-auth-token-storage.md.
 */
interface TokenStore {
    fun read(): AuthState?
    fun write(state: AuthState)
    fun clear()
}

/**
 * Stores tokens together with the app client id that issued them. A stored
 * session for a different client (for example after the user pool was
 * replaced) is discarded instead of being sent to the new API.
 */
class SharedPrefsTokenStore(
    context: Context,
    private val clientId: String,
) : TokenStore {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun read(): AuthState? {
        val storedClientId = prefs.getString(KEY_CLIENT_ID, null)
        if (storedClientId != clientId) {
            if (prefs.contains(KEY_AUTH_STATE) || storedClientId != null) clear()
            return null
        }
        val json = prefs.getString(KEY_AUTH_STATE, null) ?: return null
        return runCatching { AuthState.jsonDeserialize(json) }.getOrNull()
    }

    override fun write(state: AuthState) {
        prefs.edit()
            .putString(KEY_AUTH_STATE, state.jsonSerializeString())
            .putString(KEY_CLIENT_ID, clientId)
            .apply()
    }

    override fun clear() {
        prefs.edit()
            .remove(KEY_AUTH_STATE)
            .remove(KEY_CLIENT_ID)
            .apply()
    }

    companion object {
        const val PREFS_NAME = "mediaclub_auth"
        const val KEY_AUTH_STATE = "appauth_state"
        const val KEY_CLIENT_ID = "client_id"
    }
}
