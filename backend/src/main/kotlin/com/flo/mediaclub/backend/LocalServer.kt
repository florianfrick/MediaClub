package com.flo.mediaclub.backend

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.time.Clock
import java.util.concurrent.Executors
import kotlin.system.exitProcess

/** Local-only HTTP entry point sharing [ClubApi] with the Lambda handler. */
fun main() {
    val config = BackendConfig.fromEnv()
    val client = DynamoSetup.createClient(config)
    try {
        DynamoSetup.ensureTable(client, config.tableName)
        val metadataProvider = HardcoverClient(tokenProvider = { LocalDevEnv.hardcoverToken() })
        val tmdbProvider = TmdbClient(tokenProvider = { LocalDevEnv.tmdbToken() })
        val api = ClubApi(
            DynamoClubStore(client, config.tableName),
            Clock.systemUTC(),
            metadataProvider,
            tmdbProvider,
            OpenLibraryChapterClient(),
        )
        val server = HttpServer.create(InetSocketAddress("0.0.0.0", config.port), 0)
        server.createContext("/") { exchange -> handleExchange(exchange, api) }
        server.executor = Executors.newFixedThreadPool(8)
        Runtime.getRuntime().addShutdownHook(
            Thread {
                server.stop(0)
                client.close()
            },
        )
        server.start()
        println(
            "MediaClub backend listening on http://localhost:${config.port} " +
                "(DynamoDB Local: ${config.dynamoEndpoint}, table: ${config.tableName})",
        )
    } catch (e: Exception) {
        System.err.println("Failed to start MediaClub backend: ${e.message}")
        client.close()
        exitProcess(1)
    }
}

private fun handleExchange(exchange: HttpExchange, api: ClubApi) {
    try {
        val requestBody = exchange.requestBody.use { it.readBytes().toString(Charsets.UTF_8) }
        val headers = exchange.requestHeaders.entries.associate { it.key to it.value.joinToString(",") }
        val request = ApiRequest(
            method = exchange.requestMethod,
            path = exchange.requestURI.rawPath ?: exchange.requestURI.path,
            headers = headers,
            body = requestBody.takeIf { it.isNotEmpty() },
            authenticatedUserId = DevIdentity.fromHeaders(headers),
            rawQuery = exchange.requestURI.rawQuery,
        )
        val response = api.handle(request)
        val bytes = response.body.toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
        exchange.sendResponseHeaders(response.status, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    } catch (e: Exception) {
        val bytes = """{"error":"Internal server error"}""".toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
        exchange.sendResponseHeaders(500, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    } finally {
        exchange.close()
    }
}
