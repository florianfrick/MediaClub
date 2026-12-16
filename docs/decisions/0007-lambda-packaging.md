# Lambda artifact packaging

## Decision

Package the Kotlin Lambda artifact with a plain Gradle `Zip` task
(`:backend:buildLambdaArtifact`) that writes
`backend/build/lambda/mediaclub-backend.zip`: backend runtime classes at the
zip root and every runtime dependency jar (including `:core:domain` and the
AWS SDK) under `lib/`. The CDK Lambda asset points at that directory and uses
handler `com.flo.mediaclub.backend.ApiGatewayHandler` on the Java 21 runtime.

Table name and region are passed to the Lambda via `TABLE_NAME` and
`MEDIACLUB_REGION` environment variables. `DYNAMODB_ENDPOINT` is absent in the
deployed path, so the AWS SDK uses the real regional endpoint and the Lambda
execution role's default credentials; only local runs override the endpoint
with dummy credentials. `HARDCOVER_API_TOKEN` is referenced only by SSM
parameter name (`HARDCOVER_API_TOKEN_PARAMETER`) with an IAM read grant; its
value is never resolved at synth time.

## Why

The slice forbids adding unapproved Gradle plugins, so no Shadow/fat-jar plugin
is used. Lambda's Java runtime puts jars under `lib/` on the classpath, which
avoids merging signed jars and `META-INF/services` files. Setting the table and
region explicitly keeps the same handler code usable for local and cloud
deployments without a build-time branch.

## Rules out

- Third-party Gradle packaging plugins or fat-jar merging of service files.
- Defaulting `DYNAMODB_ENDPOINT` to DynamoDB Local inside the deployed Lambda.
- Embedding the Hardcover token value in the template, environment, or repo.
