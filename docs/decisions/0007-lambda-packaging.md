# Lambda artifact packaging

## Decision

Package the Kotlin Lambda artifact with a plain Gradle `Sync` task
(`:backend:buildLambdaArtifact`) that stages an unpacked directory at
`backend/build/lambda/`: backend runtime classes at its root and every runtime
dependency jar (including `:core:domain` and the AWS SDK) under `lib/`. The CDK
Lambda asset points at that directory (never at a pre-built zip inside it, which
would make CDK create a zip-of-zip), and the stack asserts the staged layout
before synth. Handler: `com.flo.mediaclub.backend.ApiGatewayHandler` on the
Java 21 runtime.

Table name and region are passed to the Lambda via `TABLE_NAME` and
`MEDIACLUB_REGION` environment variables. `DYNAMODB_ENDPOINT` is absent in the
deployed path, and `BackendConfig.fromEnv(localDefaults = false)` ignores it
even if it leaks into the environment, so the AWS SDK uses the real regional
endpoint and the Lambda execution role's default credentials; only local runs
override the endpoint with dummy credentials. `HARDCOVER_API_TOKEN` is
referenced only by SSM parameter name (`HARDCOVER_API_TOKEN_PARAMETER`) with an
IAM read grant; its value is never resolved at synth time.

## Deferred

The books-only slice never reads the Hardcover token, so the Lambda has only
`ssm:GetParameter*` on the parameter and no `kms:Decrypt` grant. The slice that
actually resolves the token must add `kms:Decrypt` for the parameter's KMS key
when it uses a customer-managed key. The two SSM SecureString dynamic
references in the identity providers are acknowledged for CDK validator E1027;
deploy-time resolution is verified only when a real deploy is approved.

## Why

The slice forbids adding unapproved Gradle plugins, so no Shadow/fat-jar plugin
is used. Lambda's Java runtime puts jars under `lib/` on the classpath, which
avoids merging signed jars and `META-INF/services` files. Staging an unpacked
directory lets CDK create the single deployment zip itself; a pre-built zip in
the asset directory would be wrapped inside another zip and the handler class
would not be found at the Lambda root. Setting the table and
region explicitly keeps the same handler code usable for local and cloud
deployments without a build-time branch.

## Rules out

- Third-party Gradle packaging plugins or fat-jar merging of service files.
- Defaulting `DYNAMODB_ENDPOINT` to DynamoDB Local inside the deployed Lambda.
- Embedding the Hardcover token value in the template, environment, or repo.
