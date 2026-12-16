package com.flo.mediaclub.backend

import java.time.Instant
import kotlin.system.exitProcess

/** Explicit dev-only seed entry point: `.\gradlew.bat :backend:seedDevClub`. */
fun main() {
    val config = BackendConfig.fromEnv()
    val client = DynamoSetup.createClient(config)
    try {
        DynamoSetup.ensureTable(client, config.tableName)
        val store = DynamoClubStore(client, config.tableName)
        val now = Instant.now()
        DevSeed.seed(store, now)
        println(
            "Seeded dev club '${DevSeed.CLUB_ID}' into ${config.tableName} at ${config.dynamoEndpoint} (now=$now)",
        )
    } catch (e: Exception) {
        System.err.println("Failed to seed dev club: ${e.message}")
        exitProcess(1)
    } finally {
        client.close()
    }
}
