package com.flo.mediaclub.backend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BackendConfigTest {
    @Test
    fun `local defaults use DynamoDB Local and honor endpoint override`() {
        val defaults = BackendConfig.fromEnv(emptyMap())
        assertEquals(BackendConfig.DEFAULT_ENDPOINT, defaults.dynamoEndpoint)
        assertEquals("us-east-1", defaults.region)
        assertEquals("MediaClub", defaults.tableName)

        val overridden = BackendConfig.fromEnv(
            mapOf(
                "DYNAMODB_ENDPOINT" to "http://localhost:9000",
                "MEDIACLUB_REGION" to "eu-west-1",
                "TABLE_NAME" to "ClubTable",
            ),
        )
        assertEquals("http://localhost:9000", overridden.dynamoEndpoint)
        assertEquals("eu-west-1", overridden.region)
        assertEquals("ClubTable", overridden.tableName)
    }

    @Test
    fun `deployed mode ignores DYNAMODB_ENDPOINT`() {
        val config = BackendConfig.fromEnv(
            mapOf(
                "DYNAMODB_ENDPOINT" to "http://localhost:8000",
                "AWS_REGION" to "us-west-2",
                "TABLE_NAME" to "MediaClub",
            ),
            localDefaults = false,
        )
        assertNull(config.dynamoEndpoint)
        assertEquals("us-west-2", config.region)
        assertEquals("MediaClub", config.tableName)
    }
}
