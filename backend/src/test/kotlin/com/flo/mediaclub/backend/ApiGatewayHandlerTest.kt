package com.flo.mediaclub.backend

import com.amazonaws.services.lambda.runtime.events.APIGatewayV2HTTPEvent
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class ApiGatewayHandlerTest {
    private class FixedClock(private val now: Instant) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
        override fun instant(): Instant = now
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val start = Instant.parse("2026-03-01T18:00:00Z")
    private lateinit var api: ClubApi
    private lateinit var handler: ApiGatewayHandler

    @Before
    fun setUp() {
        val store = InMemoryClubStore()
        DevSeed.seed(store, start)
        api = ClubApi(store, FixedClock(start))
        handler = ApiGatewayHandler { api }
    }

    @Test
    fun `resolves Cognito sub from the authorizer context`() {
        val event = getLibraryEvent(sub = "alex")

        val response = handler.handleRequest(event, null)

        assertEquals(200, response.statusCode)
        val library = json.decodeFromString(LibraryResponse.serializer(), response.body)
        assertEquals("alex", library.currentMemberId)
    }

    @Test
    fun `ignores X-Dev-User-Id even when it names another member`() {
        val event = getLibraryEvent(
            sub = "alex",
            headers = mapOf("X-Dev-User-Id" to "maya", "x-dev-user-id" to "sam"),
        )

        val response = handler.handleRequest(event, null)

        assertEquals(200, response.statusCode)
        val library = json.decodeFromString(LibraryResponse.serializer(), response.body)
        assertEquals("alex", library.currentMemberId)
    }

    @Test
    fun `my clubs route resolves the Cognito sub and ignores the dev header`() {
        val event = APIGatewayV2HTTPEvent.builder()
            .withRawPath("/clubs")
            .withHeaders(mapOf("X-Dev-User-Id" to "maya"))
            .withRequestContext(
                APIGatewayV2HTTPEvent.RequestContext.builder()
                    .withHttp(
                        APIGatewayV2HTTPEvent.RequestContext.Http.builder()
                            .withMethod("GET")
                            .withPath("/clubs")
                            .build(),
                    )
                    .withAuthorizer(
                        APIGatewayV2HTTPEvent.RequestContext.Authorizer.builder()
                            .withJwt(
                                APIGatewayV2HTTPEvent.RequestContext.Authorizer.JWT.builder()
                                    .withClaims(mapOf("sub" to "alex"))
                                    .build(),
                            )
                            .build(),
                    )
                    .build(),
            )
            .build()

        val response = handler.handleRequest(event, null)

        assertEquals(200, response.statusCode)
        val clubs = json.decodeFromString(ClubsResponse.serializer(), response.body)
        assertEquals(listOf("book-club"), clubs.clubs.map { it.id })
    }

    @Test
    fun `dev header alone is rejected with unauthorized`() {
        val event = getLibraryEvent(
            sub = null,
            headers = mapOf("X-Dev-User-Id" to "alex"),
        )

        val response = handler.handleRequest(event, null)

        assertEquals(401, response.statusCode)
        assertTrue(response.body.contains("Authentication"))
    }

    @Test
    fun `missing authorizer context is unauthorized`() {
        val event = getLibraryEvent(sub = null)
        val response = handler.handleRequest(event, null)
        assertEquals(401, response.statusCode)
        assertNull(LambdaIdentity.fromEvent(event))
    }

    @Test
    fun `adapter carries method path headers and body`() {
        val event = APIGatewayV2HTTPEvent.builder()
            .withRawPath("/clubs/book-club/books")
            .withHeaders(mapOf("content-type" to "application/json"))
            .withBody("""{"hardcoverId":"101"}""")
            .withRawQueryString("q=dune")
            .withRequestContext(
                APIGatewayV2HTTPEvent.RequestContext.builder()
                    .withHttp(
                        APIGatewayV2HTTPEvent.RequestContext.Http.builder()
                            .withMethod("POST")
                            .withPath("/clubs/book-club/books")
                            .build(),
                    )
                    .withAuthorizer(
                        APIGatewayV2HTTPEvent.RequestContext.Authorizer.builder()
                            .withJwt(
                                APIGatewayV2HTTPEvent.RequestContext.Authorizer.JWT.builder()
                                    .withClaims(mapOf("sub" to "alex", "email" to "alex@example.com"))
                                    .build(),
                            )
                            .build(),
                    )
                    .build(),
            )
            .build()

        val request = LambdaIdentity.toRequest(event)

        assertEquals("POST", request.method)
        assertEquals("/clubs/book-club/books", request.path)
        assertEquals("alex", request.authenticatedUserId)
        assertEquals("""{"hardcoverId":"101"}""", request.body)
        assertEquals("q=dune", request.rawQuery)
    }

    private fun getLibraryEvent(
        sub: String?,
        headers: Map<String, String> = emptyMap(),
    ): APIGatewayV2HTTPEvent {
        val authorizer = sub?.let {
            APIGatewayV2HTTPEvent.RequestContext.Authorizer.builder()
                .withJwt(
                    APIGatewayV2HTTPEvent.RequestContext.Authorizer.JWT.builder()
                        .withClaims(mapOf("sub" to it))
                        .build(),
                )
                .build()
        }
        val contextBuilder = APIGatewayV2HTTPEvent.RequestContext.builder()
            .withHttp(
                APIGatewayV2HTTPEvent.RequestContext.Http.builder()
                    .withMethod("GET")
                    .withPath("/clubs/book-club/library")
                    .build(),
            )
        if (authorizer != null) contextBuilder.withAuthorizer(authorizer)
        return APIGatewayV2HTTPEvent.builder()
            .withRawPath("/clubs/book-club/library")
            .withHeaders(headers)
            .withRequestContext(contextBuilder.build())
            .build()
    }
}
