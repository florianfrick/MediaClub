package com.flo.mediaclub.auth

import android.net.Uri
import com.flo.mediaclub.BuildConfig

/** Cognito Managed Login / OAuth2 PKCE configuration supplied by build config. */
data class AuthConfig(
    val domain: String,
    val clientId: String,
    val redirectUri: String,
    val clubId: String,
    val scopes: List<String> = listOf("openid", "email", "profile"),
) {
    val isConfigured: Boolean
        get() = domain.startsWith("https://") &&
            clientId.isNotBlank() &&
            redirectUri.isNotBlank()

    val authorizationEndpoint: Uri
        get() = Uri.parse("${domain.trimEnd('/')}/oauth2/authorize")

    val tokenEndpoint: Uri
        get() = Uri.parse("${domain.trimEnd('/')}/oauth2/token")

    val endSessionEndpoint: Uri
        get() = Uri.parse("${domain.trimEnd('/')}/logout")

    companion object {
        fun fromBuildConfig(): AuthConfig = AuthConfig(
            domain = BuildConfig.COGNITO_DOMAIN.trim(),
            clientId = BuildConfig.COGNITO_CLIENT_ID.trim(),
            redirectUri = BuildConfig.COGNITO_REDIRECT_URI.trim(),
            clubId = BuildConfig.CLUB_ID.trim(),
        )
    }
}
