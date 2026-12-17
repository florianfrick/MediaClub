# Deploy-time IdP secrets via a CloudFormation custom resource

## Decision

Configure the Cognito Google and Apple identity providers through two
`Custom::CognitoIdentityProvider` resources backed by one inline Node.js
Lambda (`mediaclub-idp-config`) and a scoped IAM role, instead of the native
`AWS::Cognito::UserPoolIdentityProvider` constructs.

- The template carries only non-secret IdP IDs (Google client id, Apple
  Services ID, team id, key id, scopes, attribute mapping) and the SSM
  `SecureString` parameter names plus versions (`/mediaclub/google/client-secret`,
  `/mediaclub/apple/private-key`, default version `1`).
- At stack create/update/delete, CloudFormation invokes the handler. On
  create/update it calls `ssm:GetParameter` with `WithDecryption` and then
  `CreateIdentityProvider` / `UpdateIdentityProvider`; on delete it calls
  `DeleteIdentityProvider` and ignores a missing provider. Create is
  idempotent (`DuplicateProviderException` falls through to update).
- The handler returns the provider name pair as `PhysicalResourceId`, never
  returns a secret in response `Data`, and never logs a secret.
- The role allows `ssm:GetParameter` on the two parameter ARNs only (or only
  the Google parameter when Apple federation is omitted; see
  `0009-optional-apple-idp.md`),
  `kms:Decrypt` with the `ssm.<region>.amazonaws.com` via-service condition,
  and `cognito-idp:{Create,Update,Delete}IdentityProvider` on the user pool
  ARN only.
- The Android app client depends on both custom resources because
  `SupportedIdentityProviders` requires the providers to exist first.
- Rotation is explicit: the SSM parameter version is a stack property, so
  updating the version triggers `UpdateIdentityProvider`. Changing a parameter
  value without changing the version does not propagate until a stack update
  re-runs the handler.

This supersedes the SSM dynamic-reference mechanism described under
*Federation* in `0005-cognito-auth.md`.

## Why

CloudFormation does not resolve `{{resolve:ssm-secure:...}}` dynamic references
inside `AWS::Cognito::UserPoolIdentityProvider.ProviderDetails` (a map
property); CDK's CloudFormation validation flags it as `E1027`
(aws-cdk#6819). The previous stack suppressed that warning, which left the
secret unresolved or the deploy failing.

Of the alternatives, this is the only one where the secret appears in no IaC
artifact at all: not in the template, not in CDK context, not in stack state,
not in CI logs. Terraform/Pulumi would keep the secret in encrypted state and
require a toolchain migration; an out-of-band bootstrap script loses
declarative management and rollback; a `NoEcho` parameter or synth-time fetch
leaks the secret into stack state or the template asset.

The inline handler uses only the AWS SDK v3 modules bundled in the Node.js
Lambda runtime, so it adds no npm or Gradle dependency.

## Rules out

- SSM secure dynamic references in `ProviderDetails`.
- Secrets in template literals, CDK context, stack outputs, custom resource
  properties or response attributes, or logs.
- Managing the identity providers outside CloudFormation (console, CLI, or a
  post-deploy script).
- Broad `ssm:*` / `cognito-idp:*` grants or `Resource: "*"` for the Cognito
  calls.

## Trade-off

The IdPs are no longer native `AWS::Cognito::UserPoolIdentityProvider`
resources: CloudFormation sees opaque custom resources, does not know the IdP
schema, detects no drift, and relies on the handler for delete and rollback
semantics. That is accepted in exchange for keeping the secrets out of every
IaC artifact while SSM stays the single secret store.
