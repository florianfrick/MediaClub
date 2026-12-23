package com.flo.mediaclub

import android.content.Context

/**
 * Persists the user's explicit light/dark override. An unset preference follows
 * the system theme; toggling the home-settings switch records a fixed choice.
 */
object ThemePreference {
    private const val PREFS = "mediaclub_theme"
    private const val KEY_DARK_MODE = "dark_mode"

    fun read(context: Context): Boolean? {
        val prefs = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return if (prefs.contains(KEY_DARK_MODE)) {
            prefs.getBoolean(KEY_DARK_MODE, false)
        } else {
            null
        }
    }

    fun write(context: Context, darkMode: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_DARK_MODE, darkMode)
            .apply()
    }
}
