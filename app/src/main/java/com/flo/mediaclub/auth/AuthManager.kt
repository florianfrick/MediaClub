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
import kotlinx.coroutines.suspendCancellableCoroutine
import net.openid.appauth.AuthState
import net.openid.appauth.AuthorizationException
import net.openid.appauth.AuthorizationRequest
import net.openid.appauth.AuthorizationResponse
import net.openid.appauth.AuthorizationService
import net.openid.appauth.AuthorizationServiceConfiguration
import net.openid.appauth.ResponseTypeValues
import org.json.JSONObject
import java.util.Base64
import kotlin.coroutines.resume

sealed interface AuthUiState {
    data object Loading : AuthUiState
    data object SignedOut : AuthUiState
    data object SigningIn : AuthUiState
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
    private val tokenStore: TokenStore = SharedPrefsTokenStore(context),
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

    /**
     * Reads a display name from the Google-mapped ID token claims: full name,
     * then given/family name, then the email local part. The API access token
     * only carries the subject, so the client supplies the name on create/join.
     */
    override fun displayName(): String? = displayNameFromIdToken(authState?.idToken)

    private fun displayNameFromIdToken(idToken: String?): String? {
        val payload = idToken?.split('.')?.getOrNull(1) ?: return null
        return runCatching {
            val claims = JSONObject(
                String(Base64.getUrlDecoder().decode(payload), Charsets.UTF_8),
            )
            val fullName = claims.optString("name").trim()
            if (fullName.isNotEmpty()) return@runCatching fullName
            val composed = listOf(
                claims.optString("given_name").trim(),
                claims.optString("family_name").trim(),
            ).filter { it.isNotEmpty() }.joinToString(" ")
            if (composed.isNotEmpty()) return@runCatching composed
            val email = claims.optString("email").trim()
            if (email.isNotEmpty()) return@runCatching email.substringBefore('@')
            null
        }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun initialState(): AuthUiState = when {
        !config.isConfigured -> AuthUiState.Error(
            "Sign-in is not configured for this build. Set the Cognito domain and client id.",
        )
        hasSession() -> AuthUiState.SignedIn
        else -> AuthUiState.SignedOut
    }

    private fun hasSession(): Boolean {
        val state = authState ?: return false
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
            uiState = if (hasSession()) AuthUiState.SignedIn else AuthUiState.SignedOut
            return
        }
        val response = runCatching { AuthorizationResponse.fromIntent(intent) }.getOrNull()
        val exception = runCatching { AuthorizationException.fromIntent(intent) }.getOrNull()
        if (response == null && exception == null) {
            uiState = if (hasSession()) AuthUiState.SignedIn else AuthUiState.SignedOut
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
                uiState = AuthUiState.SignedIn
            } else {
                uiState = AuthUiState.Error(
                    tokenException?.errorDescription ?: "Could not finish sign-in.",
                )
            }
        }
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
                    clearSession()
                    uiState = AuthUiState.SignedOut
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
}
