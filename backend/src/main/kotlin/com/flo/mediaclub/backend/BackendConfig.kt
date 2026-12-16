package com.flo.mediaclub.backend

data class BackendConfig(
    val port: Int = 8080,
    val dynamoEndpoint: String = DEFAULT_ENDPOINT,
    val region: String = "us-east-1",
    val tableName: String = "MediaClub",
) {
    companion object {
        const val DEFAULT_ENDPOINT = "http://localhost:8000"

        fun fromEnv(env: Map<String, String> = System.getenv()): BackendConfig = BackendConfig(
            port = env["PORT"]?.toIntOrNull() ?: 8080,
            dynamoEndpoint = env["DYNAMODB_ENDPOINT"]?.takeIf { it.isNotBlank() } ?: DEFAULT_ENDPOINT,
            region = env["AWS_REGION"]?.takeIf { it.isNotBlank() } ?: "us-east-1",
            tableName = env["TABLE_NAME"]?.takeIf { it.isNotBlank() } ?: "MediaClub",
        )
    }
}
