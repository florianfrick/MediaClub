package com.flo.mediaclub.auth

import net.openid.appauth.AuthorizationException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthManagerSessionTest {
    @Test
    fun `network and general refresh failures keep the stored session`() {
        val networkError = AuthorizationException(
            AuthorizationException.TYPE_GENERAL_ERROR,
            AuthorizationException.GeneralErrors.NETWORK_ERROR.code,
            null,
            "Network error",
            null,
            null,
        )
        assertTrue(isTransientTokenRefreshFailure(networkError))
        assertFalse(isTransientTokenRefreshFailure(null))
    }

    @Test
    fun `oauth token rejection clears the stored session`() {
        val invalidGrant = AuthorizationException(
            AuthorizationException.TYPE_OAUTH_TOKEN_ERROR,
            AuthorizationException.TokenRequestErrors.INVALID_GRANT.code,
            "invalid_grant",
            null,
            null,
            null,
        )
        assertFalse(isTransientTokenRefreshFailure(invalidGrant))
    }
}
