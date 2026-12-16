package com.flo.mediaclub.backend

import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.dynamodb.DynamoDbClient
import software.amazon.awssdk.services.dynamodb.model.AttributeDefinition
import software.amazon.awssdk.services.dynamodb.model.BillingMode
import software.amazon.awssdk.services.dynamodb.model.CreateTableRequest
import software.amazon.awssdk.services.dynamodb.model.DescribeTableRequest
import software.amazon.awssdk.services.dynamodb.model.KeySchemaElement
import software.amazon.awssdk.services.dynamodb.model.KeyType
import software.amazon.awssdk.services.dynamodb.model.ResourceInUseException
import software.amazon.awssdk.services.dynamodb.model.ResourceNotFoundException
import software.amazon.awssdk.services.dynamodb.model.ScalarAttributeType
import software.amazon.awssdk.services.dynamodb.model.TableStatus
import java.net.URI

/** DynamoDB connection setup. Local mode overrides endpoint and uses dummy credentials. */
object DynamoSetup {
    fun createClient(config: BackendConfig): DynamoDbClient {
        val builder = DynamoDbClient.builder().region(Region.of(config.region))
        val endpoint = config.dynamoEndpoint
        if (endpoint != null) {
            builder.endpointOverride(URI.create(endpoint))
                .credentialsProvider(
                    StaticCredentialsProvider.create(AwsBasicCredentials.create("local", "local")),
                )
        }
        return builder.build()
    }

    /** Creates the on-demand single table with PK/SK string keys if it is missing. */
    fun ensureTable(client: DynamoDbClient, tableName: String) {
        if (tableExists(client, tableName)) return
        try {
            client.createTable(
                CreateTableRequest.builder()
                    .tableName(tableName)
                    .billingMode(BillingMode.PAY_PER_REQUEST)
                    .attributeDefinitions(
                        AttributeDefinition.builder()
                            .attributeName("PK")
                            .attributeType(ScalarAttributeType.S)
                            .build(),
                        AttributeDefinition.builder()
                            .attributeName("SK")
                            .attributeType(ScalarAttributeType.S)
                            .build(),
                    )
                    .keySchema(
                        KeySchemaElement.builder()
                            .attributeName("PK")
                            .keyType(KeyType.HASH)
                            .build(),
                        KeySchemaElement.builder()
                            .attributeName("SK")
                            .keyType(KeyType.RANGE)
                            .build(),
                    )
                    .build(),
            )
        } catch (_: ResourceInUseException) {
            // Another process created it concurrently.
        }

        repeat(30) {
            val status = client.describeTable(
                DescribeTableRequest.builder().tableName(tableName).build(),
            ).table()?.tableStatus()
            if (status == TableStatus.ACTIVE) return
            Thread.sleep(200)
        }
        error("Table $tableName did not become ACTIVE")
    }

    private fun tableExists(client: DynamoDbClient, tableName: String): Boolean = try {
        client.describeTable(DescribeTableRequest.builder().tableName(tableName).build())
        true
    } catch (_: ResourceNotFoundException) {
        false
    }
}
