package com.flo.mediaclub.backend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import software.amazon.awssdk.core.exception.SdkClientException
import software.amazon.awssdk.services.ssm.SsmClient
import software.amazon.awssdk.services.ssm.model.GetParameterRequest
import software.amazon.awssdk.services.ssm.model.GetParameterResponse
import software.amazon.awssdk.services.ssm.model.Parameter
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Proxy

class SsmHardcoverTokenTest {
    @Test
    fun `reads the parameter with decryption and caches the value`() {
        var calls = 0
        var requestedName: String? = null
        var requestedDecryption: Boolean? = null
        val client = ssmClient { request ->
            calls += 1
            requestedName = request.name()
            requestedDecryption = request.withDecryption()
            GetParameterResponse.builder()
                .parameter(Parameter.builder().value("hardcover-token").build())
                .build()
        }
        val token = SsmHardcoverToken("/mediaclub/hardcover-api-token", "us-east-1") { client }

        assertEquals("hardcover-token", token())
        assertEquals("hardcover-token", token())
        assertEquals(1, calls)
        assertEquals("/mediaclub/hardcover-api-token", requestedName)
        assertEquals(true, requestedDecryption)
    }

    @Test
    fun `rejects an empty or missing parameter value`() {
        val blank = SsmHardcoverToken("/mediaclub/hardcover-api-token", "us-east-1") {
            ssmClient {
                GetParameterResponse.builder()
                    .parameter(Parameter.builder().value("   ").build())
                    .build()
            }
        }
        val blankError = assertThrows(MetadataUnavailableException::class.java) { blank() }
        assertTrue(blankError.message.orEmpty().contains("empty"))

        val missing = SsmHardcoverToken("/mediaclub/hardcover-api-token", "us-east-1") {
            ssmClient { GetParameterResponse.builder().build() }
        }
        val missingError = assertThrows(MetadataUnavailableException::class.java) { missing() }
        assertTrue(missingError.message.orEmpty().contains("empty"))
    }

    @Test
    fun `wraps SSM failures without leaking the failure detail`() {
        val token = SsmHardcoverToken("/mediaclub/hardcover-api-token", "us-east-1") {
            ssmClient {
                throw SdkClientException.builder()
                    .message("access denied for super-secret-token")
                    .build()
            }
        }

        val error = assertThrows(MetadataUnavailableException::class.java) { token() }

        assertTrue(error.message.orEmpty().contains("Could not load"))
        assertFalse(error.message.orEmpty().contains("super-secret-token"))
    }

    @Test
    fun `SSM token failure makes the API return 503 without leaking details`() {
        val metadataProvider = HardcoverClient(
            tokenProvider = SsmHardcoverToken("/mediaclub/hardcover-api-token", "us-east-1") {
                ssmClient {
                    throw SdkClientException.builder()
                        .message("access denied for super-secret-token")
                        .build()
                }
            },
            transport = HardcoverTransport { _, _, _ ->
                throw AssertionError("Hardcover transport must not be called without a token")
            },
        )
        val api = ClubApi(InMemoryClubStore(), metadataProvider = metadataProvider)

        val response = api.handle(
            ApiRequest(
                method = "GET",
                path = "/books/search",
                rawQuery = "q=dune",
                authenticatedUserId = "alex",
            ),
        )

        assertEquals(503, response.status)
        assertTrue(response.body.contains("Could not load"))
        assertFalse(response.body.contains("super-secret-token"))
    }

    private fun ssmClient(
        onGetParameter: (GetParameterRequest) -> GetParameterResponse,
    ): SsmClient {
        val handler = InvocationHandler { proxy, method, args ->
            when (method.name) {
                "getParameter" -> onGetParameter(args!![0] as GetParameterRequest)
                "serviceName" -> "ssm"
                "close" -> null
                "toString" -> "FakeSsmClient"
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.get(0)
                else -> throw UnsupportedOperationException(
                    "Unexpected SsmClient method: ${method.name}",
                )
            }
        }
        return Proxy.newProxyInstance(
            SsmClient::class.java.classLoader,
            arrayOf(SsmClient::class.java),
            handler,
        ) as SsmClient
    }
}
