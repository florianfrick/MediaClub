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
    /** SSM parameter name for the Hardcover token in deployed mode. */
    val hardcoverTokenParameter: String? = null,
    /** SSM parameter name for the TMDB Read Access Token in deployed mode. */
    val tmdbTokenParameter: String? = null,
    /** SSM SecureString parameter name for the Firebase service-account JSON. */
    val firebaseServiceAccountParameter: String? = null,
) {
    companion object {
        const val DEFAULT_ENDPOINT = "http://localhost:8000"
        const val DEFAULT_HARDCOVER_TOKEN_PARAMETER = "/mediaclub/hardcover-api-token"
        const val DEFAULT_TMDB_TOKEN_PARAMETER = "/mediaclub/tmdb-api-token"
        const val DEFAULT_FIREBASE_SERVICE_ACCOUNT_PARAMETER = "/mediaclub/firebase/service-account"

        /**
         * Local server and dev seeder default to DynamoDB Local. The deployed
         * Lambda and the AWS seed target pass [localDefaults] = false so
         * `DYNAMODB_ENDPOINT` is ignored entirely; the client always talks to
         * the real regional DynamoDB endpoint with the default credential chain.
         */
        fun fromEnv(
            env: Map<String, String> = System.getenv(),
            localDefaults: Boolean = true,
        ): BackendConfig = BackendConfig(
            port = env["PORT"]?.toIntOrNull() ?: 8080,
            dynamoEndpoint = if (localDefaults) {
                env["DYNAMODB_ENDPOINT"]?.takeIf { it.isNotBlank() } ?: DEFAULT_ENDPOINT
            } else {
                null
            },
            region = (env["MEDIACLUB_REGION"] ?: env["AWS_REGION"] ?: env["AWS_DEFAULT_REGION"])
                ?.takeIf { it.isNotBlank() } ?: "us-east-1",
            tableName = env["TABLE_NAME"]?.takeIf { it.isNotBlank() } ?: "MediaClub",
            hardcoverTokenParameter = if (localDefaults) {
                null
            } else {
                env["HARDCOVER_API_TOKEN_PARAMETER"]?.takeIf { it.isNotBlank() }
                    ?: DEFAULT_HARDCOVER_TOKEN_PARAMETER
            },
            tmdbTokenParameter = if (localDefaults) {
                null
            } else {
                env["TMDB_API_TOKEN_PARAMETER"]?.takeIf { it.isNotBlank() }
                    ?: DEFAULT_TMDB_TOKEN_PARAMETER
            },
            firebaseServiceAccountParameter = if (localDefaults) {
                null
            } else {
                env["FIREBASE_SERVICE_ACCOUNT_PARAMETER"]?.takeIf { it.isNotBlank() }
                    ?: DEFAULT_FIREBASE_SERVICE_ACCOUNT_PARAMETER
            },
        )
    }
}
