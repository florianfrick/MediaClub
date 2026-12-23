package com.flo.mediaclub.auth

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.flo.mediaclub.data.ApiAuth
import com.flo.mediaclub.domain.UsernameResult
import com.flo.mediaclub.domain.Usernames
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import net.openid.appauth.AuthState
import net.openid.appauth.AuthorizationException
import net.openid.appauth.AuthorizationRequest
import net.openid.appauth.AuthorizationResponse
import net.openid.appauth.AuthorizationService
import net.openid.appauth.AuthorizationServiceConfiguration
import net.openid.appauth.ResponseTypeValues
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64
import kotlin.coroutines.resume

/**
 * AppAuth reports transport/server failures while refreshing tokens as
 * [AuthorizationException.TYPE_GENERAL_ERROR]; OAuth token errors (such as
 * `invalid_grant`) reject the stored session.
 */
internal fun isTransientTokenRefreshFailure(exception: AuthorizationException?): Boolean =
    exception?.type == AuthorizationException.TYPE_GENERAL_ERROR

sealed interface AuthUiState {
    data object Loading : AuthUiState
    data object SignedOut : AuthUiState
    data object SigningIn : AuthUiState

    /** Signed in, but the member has not chosen a username yet. */
    data object NeedsUsername : AuthUiState
    data object SignedIn : AuthUiState
    data class Error(val message: String) : AuthUiState
}

/**
 * Cognito Managed Login (OAuth2 authorization code + PKCE) through AppAuth and
 * Android Custom Tabs. Tokens are persisted by [TokenStore] and refreshed on
 * demand; [ApiAuth] exposes the access token to the repository.
 */
class AuthManager(
    context: Context,
    private val config: AuthConfig,
    private val tokenStore: TokenStore = SharedPrefsTokenStore(context, config.clientId),
) : ApiAuth {
    private val appContext = context.applicationContext
    private val authService = AuthorizationService(appContext)
    private val serviceConfig = AuthorizationServiceConfiguration(
        config.authorizationEndpoint,
        config.tokenEndpoint,
        null,
        config.endSessionEndpoint,
    )
    private var authState: AuthState? = tokenStore.read()

    var uiState by mutableStateOf(initialState())
        private set

    override val devUserId: String? = null

    override val hasStoredSession: Boolean
        get() = hasSession()

    override val cacheOwnerId: String?
        get() = idTokenClaims()
            ?.optString("sub")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { "cognito:$it" }

    /**
     * Display name used when creating or joining a club: the member's chosen
     * username (`preferred_username`) first, then the Google-mapped ID token
     * claims (full name, given/family name, email local part). The API access
     * token only carries the subject, so the client supplies the name.
     */
    override fun displayName(): String? {
        val claims = idTokenClaims() ?: return null
        val username = claims.optString("preferred_username").trim()
        if (username.isNotEmpty()) return username
        val fullName = claims.optString("name").trim()
        if (fullName.isNotEmpty()) return fullName
        val composed = listOf(
            claims.optString("given_name").trim(),
            claims.optString("family_name").trim(),
        ).filter { it.isNotEmpty() }.joinToString(" ")
        if (composed.isNotEmpty()) return composed
        val email = claims.optString("email").trim()
        if (email.isNotEmpty()) return email.substringBefore('@')
        return null
    }

    private fun idTokenClaims(state: AuthState? = authState): JSONObject? {
        val payload = state?.idToken?.split('.')?.getOrNull(1) ?: return null
        return runCatching {
            JSONObject(String(Base64.getUrlDecoder().decode(payload), Charsets.UTF_8))
        }.getOrNull()
    }

    private fun preferredUsername(state: AuthState? = authState): String? =
        idTokenClaims(state)
            ?.optString("preferred_username")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    private fun initialState(): AuthUiState = when {
        !config.isConfigured -> AuthUiState.Error(
            "Sign-in is not configured for this build. Set the Cognito domain and client id.",
        )
        else -> sessionState(authState)
    }

    private fun sessionState(state: AuthState? = authState): AuthUiState = when {
        !hasSession(state) -> AuthUiState.SignedOut
        preferredUsername(state) != null -> AuthUiState.SignedIn
        else -> AuthUiState.NeedsUsername
    }

    private fun hasSession(state: AuthState? = authState): Boolean {
        if (state == null) return false
        return state.accessToken != null || state.refreshToken != null
    }

    /**
     * Builds the AppAuth authorization intent (Custom Tabs + PKCE). Launch it
     * with an ActivityResult launcher and pass the result intent to
     * [handleAuthorizationResult].
     */
    fun createAuthorizationIntent(): Intent? {
        if (!config.isConfigured) {
            uiState = AuthUiState.Error(
                "Sign-in is not configured for this build. Set the Cognito domain and client id.",
            )
            return null
        }
        return try {
            val request = AuthorizationRequest.Builder(
                serviceConfig,
                config.clientId,
                ResponseTypeValues.CODE,
                Uri.parse(config.redirectUri),
            )
                .setScopes(config.scopes)
                .build()
            uiState = AuthUiState.SigningIn
            authService.getAuthorizationRequestIntent(request)
        } catch (e: Exception) {
            uiState = AuthUiState.Error("Could not start sign-in.")
            null
        }
    }

    fun reportLaunchFailure() {
        uiState = AuthUiState.Error("Could not open the sign-in browser.")
    }

    /** Handles the redirect result from the AppAuth authorization activity. */
    fun handleAuthorizationResult(intent: Intent?) {
        if (intent == null) {
            uiState = sessionState(authState)
            return
        }
        val response = runCatching { AuthorizationResponse.fromIntent(intent) }.getOrNull()
        val exception = runCatching { AuthorizationException.fromIntent(intent) }.getOrNull()
        if (response == null && exception == null) {
            uiState = sessionState(authState)
            return
        }
        if (exception != null) {
            val description = exception.errorDescription.orEmpty()
            val errorCode = exception.error.orEmpty()
            val message = when {
                errorCode == "access_denied" -> "Sign-in was cancelled."
                description.isNotBlank() -> description
                errorCode.isNotBlank() -> errorCode
                else -> "Sign-in failed."
            }
            uiState = AuthUiState.Error(message)
            return
        }
        val authResponse = response ?: return
        val newState = AuthState(authResponse, null)
        val exchangeRequest = try {
            authResponse.createTokenExchangeRequest()
        } catch (e: Exception) {
            uiState = AuthUiState.Error("Sign-in response was invalid.")
            return
        }
        authService.performTokenRequest(exchangeRequest) { tokenResponse, tokenException ->
            if (tokenResponse != null) {
                newState.update(tokenResponse, null)
                authState = newState
                tokenStore.write(newState)
                uiState = sessionState(newState)
            } else {
                uiState = AuthUiState.Error(
                    tokenException?.errorDescription ?: "Could not finish sign-in.",
                )
            }
        }
    }

    /**
     * Saves the member-chosen username as the Cognito `preferred_username`
     * alias, then refreshes tokens so the ID token carries the claim.
     */
    suspend fun setUsername(raw: String): Result<Unit> {
        val username = when (val validation = Usernames.validate(raw)) {
            is UsernameResult.Invalid -> return Result.failure(
                IllegalArgumentException(validation.message),
            )
            is UsernameResult.Valid -> validation.username
        }
        val token = accessToken() ?: return Result.failure(
            IllegalStateException(
                if (hasStoredSession) {
                    "Could not refresh your session. Check your connection and try again."
                } else {
                    "You are signed out. Sign in again."
                },
            ),
        )
        val update = withContext(Dispatchers.IO) { updatePreferredUsername(token, username) }
        if (update.isFailure) {
            val error = update.exceptionOrNull()
            if (error is UsernameUpdateException && error.sessionExpired) {
                clearSession()
                uiState = AuthUiState.SignedOut
            }
            return Result.failure(
                IllegalStateException(error?.message ?: "Could not save your username. Try again."),
            )
        }
        val refreshed = accessToken(forceRefresh = true)
            ?: return Result.failure(
                IllegalStateException(
                    if (hasStoredSession) {
                        "Could not refresh your session. Check your connection and try again."
                    } else {
                        "Could not refresh your session. Sign in again."
                    },
                ),
            )
        val nextState = if (refreshed.isNotBlank()) sessionState(authState) else AuthUiState.SignedOut
        uiState = nextState
        return if (nextState == AuthUiState.SignedIn) {
            Result.success(Unit)
        } else {
            Result.failure(IllegalStateException("Could not save your username. Try again."))
        }
    }

    private fun updatePreferredUsername(accessToken: String, username: String): Result<Unit> {
        val endpoint = config.cognitoIdpEndpoint
            ?: return Result.failure(
                UsernameUpdateException("Sign-in is not configured for this build."),
            )
        return try {
            val connection = (URL(endpoint.toString()).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                doOutput = true
                setRequestProperty("Content-Type", "application/x-amz-json-1.1")
                setRequestProperty(
                    "X-Amz-Target",
                    "AWSCognitoIdentityProviderService.UpdateUserAttributes",
                )
                setRequestProperty("Authorization", "Bearer $accessToken")
            }
            val payload = JSONObject()
                .put("AccessToken", accessToken)
                .put(
                    "UserAttributes",
                    JSONArray().put(
                        JSONObject()
                            .put("Name", "preferred_username")
                            .put("Value", username),
                    ),
                )
                .toString()
            connection.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val responseText = (
                if (status in 200..299) connection.inputStream else connection.errorStream
                )?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            connection.disconnect()
            if (status in 200..299) {
                Result.success(Unit)
            } else {
                Result.failure(usernameUpdateError(responseText, status))
            }
        } catch (e: Exception) {
            Result.failure(
                UsernameUpdateException(
                    "Could not reach the server. Check your connection and try again.",
                ),
            )
        }
    }

    private fun usernameUpdateError(responseText: String, status: Int): UsernameUpdateException {
        val type = runCatching { JSONObject(responseText).optString("__type") }.getOrDefault("")
        val sessionExpired = status == 401 || type.contains("NotAuthorized", ignoreCase = true)
        val message = when {
            type.contains("AliasExists", ignoreCase = true) ||
                type.contains("UsernameExists", ignoreCase = true) ->
                "That username is already taken. Try another."
            type.contains("InvalidParameter", ignoreCase = true) ->
                "That username can't be used. Try another."
            sessionExpired -> "Your session expired. Sign in again."
            else -> "Could not save your username. Try again."
        }
        return UsernameUpdateException(message, sessionExpired)
    }

    override suspend fun accessToken(forceRefresh: Boolean): String? {
        val state = authState ?: return null
        val current = state.accessToken
        if (!forceRefresh && current != null && !state.needsTokenRefresh) {
            return current
        }
        if (state.refreshToken == null) {
            clearSession()
            return null
        }
        if (forceRefresh) state.needsTokenRefresh = true
        return suspendCancellableCoroutine { continuation ->
            state.performActionWithFreshTokens(authService) { accessToken, _, exception ->
                if (accessToken != null && exception == null) {
                    tokenStore.write(state)
                    continuation.resume(accessToken)
                } else {
                    // Keep the stored session on transient transport/server failures so
                    // cached snapshots remain usable offline. Only an actual token or
                    // authorization rejection clears the session.
                    if (!isTransientTokenRefreshFailure(exception)) {
                        clearSession()
                        uiState = AuthUiState.SignedOut
                    }
                    continuation.resume(null)
                }
            }
        }
    }

    override fun onUnauthorized() {
        clearSession()
        uiState = AuthUiState.SignedOut
    }

    /** Clears local tokens and best-effort ends the Cognito managed login session. */
    fun signOut(activity: Activity?) {
        val wasConfigured = config.isConfigured
        clearSession()
        uiState = AuthUiState.SignedOut
        if (activity != null && wasConfigured) {
            val logoutUri = config.endSessionEndpoint.buildUpon()
                .appendQueryParameter("client_id", config.clientId)
                .appendQueryParameter("logout_uri", config.redirectUri)
                .build()
            runCatching {
                CustomTabsIntent.Builder().build().launchUrl(activity, logoutUri)
            }
        }
    }

    private fun clearSession() {
        authState = null
        tokenStore.clear()
    }

    fun dispose() {
        authService.dispose()
    }

    private class UsernameUpdateException(
        message: String,
        val sessionExpired: Boolean = false,
    ) : Exception(message)

    private companion object {
        const val TIMEOUT_MS = 15_000
    }
}
