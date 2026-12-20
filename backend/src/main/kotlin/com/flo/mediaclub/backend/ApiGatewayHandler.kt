package com.flo.mediaclub.backend

import com.amazonaws.services.lambda.runtime.Context
import com.amazonaws.services.lambda.runtime.RequestHandler
import com.amazonaws.services.lambda.runtime.events.APIGatewayV2HTTPEvent
import com.amazonaws.services.lambda.runtime.events.APIGatewayV2HTTPResponse
import java.time.Clock

/**
 * Resolves the authenticated user for the deployed Lambda path from the API
 * Gateway HTTP API v2 JWT authorizer context. The persisted user id is the
 * Cognito `sub` claim. `X-Dev-User-Id` is never read here, even if a caller
 * sends it.
 */
object LambdaIdentity {
    const val USER_ID_CLAIM = "sub"

    fun fromEvent(event: APIGatewayV2HTTPEvent): String? =
        event.requestContext?.authorizer?.jwt?.claims
            ?.get(USER_ID_CLAIM)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    fun toRequest(event: APIGatewayV2HTTPEvent): ApiRequest = ApiRequest(
        method = event.requestContext?.http?.method.orEmpty(),
        path = event.rawPath.orEmpty(),
        headers = event.headers.orEmpty(),
        body = event.body?.takeIf { it.isNotBlank() },
        authenticatedUserId = fromEvent(event),
        rawQuery = event.rawQueryString,
    )
}

/**
 * API Gateway HTTP API v2 Lambda handler. Same [ClubApi] as the local server;
 * only transport conversion and identity resolution live here.
 */
class ApiGatewayHandler internal constructor(
    private val apiProvider: () -> ClubApi,
) : RequestHandler<APIGatewayV2HTTPEvent, APIGatewayV2HTTPResponse> {
    constructor() : this({
        val config = BackendConfig.fromEnv(localDefaults = false)
        val client = DynamoSetup.createClient(config)
        val token = SsmHardcoverToken(
            parameterName = config.hardcoverTokenParameter
                ?: BackendConfig.DEFAULT_HARDCOVER_TOKEN_PARAMETER,
            region = config.region,
        )
        val tmdbToken = SsmTmdbToken(
            parameterName = config.tmdbTokenParameter
                ?: BackendConfig.DEFAULT_TMDB_TOKEN_PARAMETER,
            region = config.region,
        )
        ClubApi(
            DynamoClubStore(client, config.tableName),
            Clock.systemUTC(),
            HardcoverClient(tokenProvider = token),
            TmdbClient(tokenProvider = tmdbToken),
            OpenLibraryChapterClient(),
        )
    })

    private val api: ClubApi by lazy { apiProvider() }

    override fun handleRequest(
        event: APIGatewayV2HTTPEvent,
        context: Context?,
    ): APIGatewayV2HTTPResponse {
        val response = api.handle(LambdaIdentity.toRequest(event))
        return APIGatewayV2HTTPResponse.builder()
            .withStatusCode(response.status)
            .withHeaders(mapOf("content-type" to "application/json; charset=utf-8"))
            .withBody(response.body)
            .withIsBase64Encoded(false)
            .build()
    }
}
