# Cognito auth and transport identity

## Decision

Use Amazon Cognito as the only real identity provider for the deployed path:

- **User Pool tier:** Essentials (`FeaturePlan.ESSENTIALS`), not Lite. The
  Essentials tier includes Managed Login (hosted OAuth2 endpoints and branding)
  and Google/Apple OIDC federation, which this slice needs. Lite lacks Managed
  Login and is limited to simpler username/password-style pools; the app stores
  no passwords, so Lite provides no useful cost advantage for this feature set.
- **Federation:** Google and Apple OIDC identity providers. Client IDs and
  non-secret Apple identifiers come from CDK context/env; the Google client
  secret and Apple private key are read from SSM `SecureString` parameters by a
  deploy-time CloudFormation custom resource, never committed or written to the
  template. See `0008-deploy-time-idp-secrets.md` (supersedes the earlier
  dynamic-reference mechanism, which CloudFormation does not support in
  `ProviderDetails`). Apple federation is optional at deploy time: omitting the
  three Apple values deploys Google-only (`0009-optional-apple-idp.md`).
- **Email/password and usernames:** the pool uses alias-mode sign-in
  (`AliasAttributes: [email, preferred_username]`) and the app client enables
  the `COGNITO` provider, so Managed Login also offers direct email/password
  sign-up and sign-in. Members choose a username (`preferred_username`) after
  their first sign-in; it is a sign-in alias and the preferred club display
  name. See `0012-username-and-email-signin.md`.
- **Android client:** public app client (no secret) with authorization-code +
  PKCE only, scopes `openid email profile aws.cognito.signin.user.admin`
  (the admin scope lets the app save `preferred_username`), redirect/logout URI
  `com.flo.mediaclub://callback`. Managed Login is served from a Cognito domain.
- **API authorization:** API Gateway HTTP API v2 routes use a Cognito JWT
  authorizer (`Authorization: Bearer <access token>`).
- **Persisted user id:** the Cognito `sub` claim from the verified JWT
  authorizer context (`requestContext.authorizer.jwt.claims.sub`). No custom
  claim is used.
- **Identity boundary:** `ClubApi` reads `ApiRequest.authenticatedUserId`, which
  the transport resolves. The local JDK HTTP server resolves `X-Dev-User-Id`
  (dev-only stub); the Lambda adapter resolves the JWT `sub` and never reads
  `X-Dev-User-Id`. A request without a resolved identity returns 401.
- **Dev seed mapping:** the local seed keeps `alex`, `maya`, `sam`. An explicit
  `DEV_SEED_MEMBER_IDS=alex=<sub>,maya=<sub>,sam=<sub>` option remaps seeded
  members to configured Cognito test users for deployed smoke testing. It is
  only read by the dev seeder, never by the API or app. `DEV_SEED_TARGET`
  accepts only `local` (default) or `aws` and fails fast on anything else; the
  `aws` target ignores `DYNAMODB_ENDPOINT`.

## Why

Cognito is already the design's auth choice and keeps identity in AWS without
managing passwords. Resolving identity in the transport keeps `ClubApi`
transport-agnostic and makes it impossible for a deployed request to
impersonate a member with a dev header.

## Rules out

- Trusting `X-Dev-User-Id` in the deployed Lambda or API Gateway path.
- Storing IdP secrets in the repository, CDK context, or CloudFormation template
  literals.
- Confidential client secrets in the Android app.
- Username/password storage in the app.
