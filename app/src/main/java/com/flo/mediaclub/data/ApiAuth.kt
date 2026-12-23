package com.flo.mediaclub.data

/**
 * Supplies API authentication headers for [HttpClubRepository].
 *
 * Dev mode returns a dev-only user id (sent as `X-Dev-User-Id` by the local
 * server). Cognito mode returns a Bearer access token and can refresh it when
 * the API answers 401.
 */
interface ApiAuth {
    /** Dev-only local identity; null whenever real auth is in use. */
    val devUserId: String?

    /**
     * Display name used when creating or joining a club. Cognito builds read
     * it from the ID token claims; dev mode derives it from the dev user id.
     */
    fun displayName(): String?

    /** Returns a Bearer access token, refreshing when [forceRefresh] is true. */
    suspend fun accessToken(forceRefresh: Boolean = false): String?

    /**
     * True while a local session still exists, even if a token refresh failed
     * transiently (for example while offline).
     */
    val hasStoredSession: Boolean get() = devUserId != null

    /** Called when the API rejects the session; real auth returns to sign-in. */
    fun onUnauthorized()

    /**
     * Stable per-account namespace for app-private snapshot caches, or null when
     * no account is available. Never used for access control.
     */
    val cacheOwnerId: String?
        get() = devUserId?.let { "dev:$it" }
}

/** Local-development stub: sends `X-Dev-User-Id` to the local backend only. */
class DevApiAuth(private val userId: String) : ApiAuth {
    override val devUserId: String = userId

    override fun displayName(): String? =
        userId.trim()
            .takeIf { it.isNotEmpty() }
            ?.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }

    override suspend fun accessToken(forceRefresh: Boolean): String? = null

    override fun onUnauthorized() = Unit
}
