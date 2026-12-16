# IaC: AWS CDK

## Decision

Use AWS CDK v2 with TypeScript for `infra/`. The CDK app provisions the AWS
resources from `docs/decisions/0002-backend-stack.md`: DynamoDB (on-demand),
API Gateway HTTP API, the Kotlin Lambda, and the SSM Parameter Store
`SecureString` reference for `HARDCOVER_API_TOKEN`. Cognito is added when auth
lands.

Secrets are never written into CDK source or committed; the stack references
the SSM parameter, and the token is set outside the repo.

## Why

CDK defines the whole stack in one typed language with high-level constructs,
so the small serverless setup stays readable and reviewable. TypeScript is the
best-supported CDK language and keeps `infra/` independent of the Kotlin/JVM
backend and Android app.

## Rules out

- Manually creating or changing AWS resources in the console.
- Hand-written CloudFormation or SAM templates.
- Terraform or other IaC tools.
- Storing `HARDCOVER_API_TOKEN` in CDK code, stack outputs, or the repository.
