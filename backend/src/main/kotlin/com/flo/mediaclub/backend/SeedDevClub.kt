package com.flo.mediaclub.backend

import java.time.Instant
import kotlin.system.exitProcess

/**
 * Explicit dev-only seed entry point: `.\gradlew.bat :backend:seedDevClub`.
 *
 * Local target (default): seeds DynamoDB Local and creates the table if needed.
 * `DEV_SEED_TARGET=aws`: seeds the deployed table (no endpoint override, uses
 * the default AWS credential chain, expects the CDK-created table to exist).
 * `DEV_SEED_MEMBER_IDS`: optional `alex=<sub>,maya=<sub>,sam=<sub>` mapping so
 * seeded members line up with configured Cognito test users for deployed smoke
 * testing. Never used by the app or API at runtime.
 */
fun main() {
    val env = System.getenv()
    val target = env["DEV_SEED_TARGET"]?.trim()?.lowercase().orEmpty().ifEmpty { "local" }
    val config = BackendConfig.fromEnv(env, localDefaults = target != "aws")
    val memberIdMap = try {
        DevSeed.parseMemberIdMap(env["DEV_SEED_MEMBER_IDS"])
    } catch (e: IllegalArgumentException) {
        System.err.println("Invalid DEV_SEED_MEMBER_IDS: ${e.message}")
        exitProcess(1)
    }
    val client = DynamoSetup.createClient(config)
    try {
        if (target != "aws") {
            DynamoSetup.ensureTable(client, config.tableName)
        }
        val store = DynamoClubStore(client, config.tableName)
        val now = Instant.now()
        DevSeed.seed(store, now, memberIdMap)
        val targetLabel = config.dynamoEndpoint ?: "AWS region ${config.region}"
        val mappedLabel = if (memberIdMap.isEmpty()) {
            "default ids (alex, maya, sam)"
        } else {
            memberIdMap.entries.joinToString { "${it.key}->${it.value}" }
        }
        println(
            "Seeded dev club '${DevSeed.CLUB_ID}' into ${config.tableName} at $targetLabel " +
                "(now=$now, members=$mappedLabel)",
        )
    } catch (e: Exception) {
        System.err.println("Failed to seed dev club: ${e.message}")
        exitProcess(1)
    } finally {
        client.close()
    }
}
