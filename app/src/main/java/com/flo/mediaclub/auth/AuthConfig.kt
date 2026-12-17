package com.flo.mediaclub.auth

import android.net.Uri
import com.flo.mediaclub.BuildConfig

/**
 * Extracts the region from a Cognito hosted UI domain such as
 * `https://flo-mediaclub.auth.us-east-1.amazoncognito.com`. Returns null for
 * custom domains, which do not carry a region.
 */
fun cognitoRegionFromDomain(domain: String): String? {
    val host = domain.trim()
        .removePrefix("https://")
        .removePrefix("http://")
        .substringBefore('/')
        .substringBefore(':')
        .lowercase()
    val labels = host.split('.')
    val authIndex = labels.indexOf("auth")
    if (authIndex < 0 || authIndex + 1 >= labels.size) return null
    if (labels.getOrNull(authIndex + 2) != "amazoncognito") return null
    val region = labels[authIndex + 1]
    return region.takeIf { it.isNotBlank() }
}

/** Cognito Managed Login / OAuth2 PKCE configuration supplied by build config. */
data class AuthConfig(
    val domain: String,
    val clientId: String,
    val redirectUri: String,
    val scopes: List<String> = DEFAULT_SCOPES,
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

    /** Cognito Identity Provider endpoint used to update user attributes. */
    val cognitoIdpEndpoint: Uri?
        get() = cognitoRegionFromDomain(domain)
            ?.let { Uri.parse("https://cognito-idp.$it.amazonaws.com/") }

    companion object {
        const val ADMIN_SCOPE = "aws.cognito.signin.user.admin"

        val DEFAULT_SCOPES = listOf("openid", "email", "profile", ADMIN_SCOPE)

        fun fromBuildConfig(): AuthConfig = AuthConfig(
            domain = BuildConfig.COGNITO_DOMAIN.trim(),
            clientId = BuildConfig.COGNITO_CLIENT_ID.trim(),
            redirectUri = BuildConfig.COGNITO_REDIRECT_URI.trim(),
        )
    }
}
