package com.flo.mediaclub.backend

data class BackendConfig(
    val port: Int = 8080,
    /**
     * Overrides the DynamoDB endpoint and uses dummy credentials for DynamoDB
     * Local. Null in the deployed Lambda so the AWS SDK uses the regional
     * endpoint and the default credential chain.
     */
    val dynamoEndpoint: String? = DEFAULT_ENDPOINT,
    val region: String = "us-east-1",
    val tableName: String = "MediaClub",
) {
    companion object {
        const val DEFAULT_ENDPOINT = "http://localhost:8000"

        /**
         * Local server and dev seeder default to DynamoDB Local. The deployed
         * Lambda passes [localDefaults] = false so `DYNAMODB_ENDPOINT` is never
         * defaulted in the cloud path; if it is absent the client talks to the
         * real regional DynamoDB endpoint with the Lambda execution role.
         */
        fun fromEnv(
            env: Map<String, String> = System.getenv(),
            localDefaults: Boolean = true,
        ): BackendConfig = BackendConfig(
            port = env["PORT"]?.toIntOrNull() ?: 8080,
            dynamoEndpoint = env["DYNAMODB_ENDPOINT"]?.takeIf { it.isNotBlank() }
                ?: if (localDefaults) DEFAULT_ENDPOINT else null,
            region = (env["MEDIACLUB_REGION"] ?: env["AWS_REGION"] ?: env["AWS_DEFAULT_REGION"])
                ?.takeIf { it.isNotBlank() } ?: "us-east-1",
            tableName = env["TABLE_NAME"]?.takeIf { it.isNotBlank() } ?: "MediaClub",
        )
    }
}
