package com.flo.mediaclub.data

import android.content.Context

/**
 * Best-effort local read cache for API snapshots, scoped by a stable cache owner
 * id and an entry key. Implementations must never be used as a write queue: all
 * mutations still require a successful server response.
 */
interface SnapshotCache {
    fun read(ownerId: String, key: String): String?

    fun write(ownerId: String, key: String, json: String)

    fun remove(ownerId: String, key: String)

    fun clear()
}

/** Shared cache entry keys so repositories can invalidate each other's entries. */
internal object SnapshotCacheKeys {
    const val CLUBS = "clubs"
    const val PERSONAL_LIBRARY = "personalLibrary"
    const val NOTIFICATIONS = "notifications"
    const val NOTIFICATION_PREFERENCES = "notificationPreferences"

    fun library(clubId: String): String = "library:$clubId"

    fun meetings(clubId: String): String = "meetings:$clubId"

    fun meetingsRange(clubId: String): String = "meetingsRange:$clubId"

    fun proposals(clubId: String): String = "proposals:$clubId"

    fun joinRequests(clubId: String): String = "joinRequests:$clubId"
}

/**
 * App-private SharedPreferences snapshot cache (`mediaclub_cache`). The file is
 * excluded from Auto Backup and device-to-device transfer in `res/xml`.
 */
class SharedPrefsSnapshotCache(context: Context) : SnapshotCache {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun read(ownerId: String, key: String): String? =
        prefs.getString(entryKey(ownerId, key), null)

    override fun write(ownerId: String, key: String, json: String) {
        prefs.edit().putString(entryKey(ownerId, key), json).apply()
    }

    override fun remove(ownerId: String, key: String) {
        prefs.edit().remove(entryKey(ownerId, key)).apply()
    }

    override fun clear() {
        prefs.edit().clear().apply()
    }

    private fun entryKey(ownerId: String, key: String): String = "$SCHEMA|$ownerId|$key"

    companion object {
        const val PREFS_NAME = "mediaclub_cache"
        private const val SCHEMA = "v1"
    }
}
