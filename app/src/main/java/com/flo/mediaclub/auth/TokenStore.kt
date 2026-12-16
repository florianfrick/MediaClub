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

class SharedPrefsTokenStore(context: Context) : TokenStore {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun read(): AuthState? {
        val json = prefs.getString(KEY_AUTH_STATE, null) ?: return null
        return runCatching { AuthState.jsonDeserialize(json) }.getOrNull()
    }

    override fun write(state: AuthState) {
        prefs.edit().putString(KEY_AUTH_STATE, state.jsonSerializeString()).apply()
    }

    override fun clear() {
        prefs.edit().remove(KEY_AUTH_STATE).apply()
    }

    companion object {
        const val PREFS_NAME = "mediaclub_auth"
        const val KEY_AUTH_STATE = "appauth_state"
    }
}
