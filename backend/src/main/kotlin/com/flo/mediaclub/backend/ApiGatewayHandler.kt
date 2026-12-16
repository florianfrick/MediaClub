package com.flo.mediaclub.backend

import com.amazonaws.services.lambda.runtime.Context
import com.amazonaws.services.lambda.runtime.RequestHandler
import com.amazonaws.services.lambda.runtime.events.APIGatewayV2HTTPEvent
import com.amazonaws.services.lambda.runtime.events.APIGatewayV2HTTPResponse
import java.time.Clock

/**
 * API Gateway HTTP API v2 Lambda handler. Same [ClubApi] as the local server;
 * only transport conversion lives here.
 */
class ApiGatewayHandler : RequestHandler<APIGatewayV2HTTPEvent, APIGatewayV2HTTPResponse> {
    private val api: ClubApi by lazy {
        val config = BackendConfig.fromEnv()
        val client = DynamoSetup.createClient(config)
        ClubApi(DynamoClubStore(client, config.tableName), Clock.systemUTC())
    }

    override fun handleRequest(
        event: APIGatewayV2HTTPEvent,
        context: Context?,
    ): APIGatewayV2HTTPResponse {
        val request = ApiRequest(
            method = event.requestContext?.http?.method.orEmpty(),
            path = event.rawPath.orEmpty(),
            headers = event.headers.orEmpty(),
            body = event.body?.takeIf { it.isNotBlank() },
        )
        val response = api.handle(request)
        return APIGatewayV2HTTPResponse.builder()
            .withStatusCode(response.status)
            .withHeaders(mapOf("content-type" to "application/json; charset=utf-8"))
            .withBody(response.body)
            .withIsBase64Encoded(false)
            .build()
    }
}
