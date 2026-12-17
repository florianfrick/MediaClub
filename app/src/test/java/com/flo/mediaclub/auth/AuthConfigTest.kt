package com.flo.mediaclub.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AuthConfigTest {
    @Test
    fun extractsRegionFromCognitoHostedDomain() {
        assertEquals(
            "us-east-1",
            cognitoRegionFromDomain("https://flo-mediaclub-v2.auth.us-east-1.amazoncognito.com"),
        )
        assertEquals(
            "eu-west-2",
            cognitoRegionFromDomain("https://mediaclub.auth.eu-west-2.amazoncognito.com/"),
        )
    }

    @Test
    fun returnsNullForNonCognitoOrCustomDomains() {
        assertNull(cognitoRegionFromDomain("https://auth.example.com"))
        assertNull(cognitoRegionFromDomain("https://flo-mediaclub.auth.example.com"))
        assertNull(cognitoRegionFromDomain(""))
    }
}
