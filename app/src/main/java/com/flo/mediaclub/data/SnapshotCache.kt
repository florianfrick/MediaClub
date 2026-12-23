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

    /** Removes every entry for [ownerId] whose key begins with [prefix]. */
    fun removePrefix(ownerId: String, prefix: String) {}

    fun clear()

    /**
     * Monotonic counter bumped by [clear]. Repositories capture it when created
     * so a response that was in flight during sign-out cannot write the cache
     * back after it was cleared.
     */
    val generation: Long get() = 0L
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

    val CLUB_DATA_PREFIXES = listOf(
        "library:",
        "meetings:",
        "meetingsRange:",
        "proposals:",
        "joinRequests:",
    )
}

/** Drops every cached per-club snapshot for an owner after member-data changes. */
internal fun SnapshotCache.removeClubSnapshots(ownerId: String) {
    SnapshotCacheKeys.CLUB_DATA_PREFIXES.forEach { prefix ->
        removePrefix(ownerId, prefix)
    }
}

/**
 * App-private SharedPreferences snapshot cache (`mediaclub_cache`). The file is
 * excluded from Auto Backup and device-to-device transfer in `res/xml`.
 */
class SharedPrefsSnapshotCache(context: Context) : SnapshotCache {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    @Volatile
    private var clearGeneration = 0L

    override val generation: Long
        get() = clearGeneration

    override fun read(ownerId: String, key: String): String? =
        prefs.getString(entryKey(ownerId, key), null)

    override fun write(ownerId: String, key: String, json: String) {
        prefs.edit().putString(entryKey(ownerId, key), json).apply()
    }

    override fun remove(ownerId: String, key: String) {
        prefs.edit().remove(entryKey(ownerId, key)).apply()
    }

    override fun removePrefix(ownerId: String, prefix: String) {
        val keyPrefix = entryKey(ownerId, prefix)
        val editor = prefs.edit()
        var changed = false
        prefs.all.keys.forEach { key ->
            if (key != null && key.startsWith(keyPrefix)) {
                editor.remove(key)
                changed = true
            }
        }
        if (changed) editor.apply()
    }

    override fun clear() {
        clearGeneration++
        prefs.edit().clear().apply()
    }

    private fun entryKey(ownerId: String, key: String): String = "$SCHEMA|$ownerId|$key"

    companion object {
        const val PREFS_NAME = "mediaclub_cache"
        private const val SCHEMA = "v1"
    }
}
