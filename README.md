# Media Club

An Android-first club app for books, movies, and TV shows. A club shares one
library; each member tracks their own progress, rates what they finish, and
schedules meetings.

The design is the specification. Read [docs/DESIGN.md](docs/DESIGN.md) before
changing behavior.

## Map

| Path | Contents |
| --- | --- |
| `docs/DESIGN.md` | Product and domain rules; the source of truth |
| `docs/decisions/` | Short records for choices the design does not cover |
| `core/domain/` | Pure Kotlin rules, shared by every client and the backend |
| `app/` | Android app: Compose UI, Cognito sign-in via Custom Tabs/AppAuth |
| `backend/` | Kotlin/JVM local API, API Gateway HTTP API v2 Lambda handler, DynamoDB store |
| `infra/` | AWS CDK v2 TypeScript stack: DynamoDB, Lambda, HTTP API, Cognito, SSM references |
| `ios/` | iOS app: Swift, later |
| `design/assets/` | SVG icon masters; Android vector drawables are in `app/src/main/res/drawable` |

## Build

Run from the repository root:

```
.\gradlew.bat build                  # Windows: build, lint, and test everything
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :backend:test
.\gradlew.bat :backend:buildLambdaArtifact   # stages backend/build/lambda/ for the CDK asset
.\gradlew.bat :core:domain:test
npm --prefix infra test              # CDK assertion tests
./gradlew build                      # macOS and Linux
```

Needs a JDK (21 or newer) and an Android SDK with platform 37. The CDK app also
needs Node.js 18+ and `npm install` in `infra/`.

## Local backend (books-only slice)

Local development still uses DynamoDB Local and the dev-only identity stub:
every local request sends `X-Dev-User-Id` (the debug app sends `alex`). The
deployed Lambda never trusts that header; it uses the verified Cognito JWT
`sub` claim.

1. Start DynamoDB Local:

   ```
   docker run -d --name mediaclub-dynamodb -p 8000:8000 amazon/dynamodb-local
   ```

2. Seed the dev club `book-club` with members `alex`, `maya`, `sam` and the
   three seeded books (explicit dev-only seed; replaces existing rows for the
   club). Each seeded member gets an active membership row, so `GET /clubs`
   returns `book-club` for `alex` and the debug app opens it directly:

   ```
   .\gradlew.bat :backend:seedDevClub
   ```

3. Run the local HTTP server on port 8080 (auto-creates the on-demand table
   `MediaClub` if missing):

   ```
   .\gradlew.bat :backend:run
   ```

   Environment overrides: `DYNAMODB_ENDPOINT` (default `http://localhost:8000`),
   `AWS_REGION` / `MEDIACLUB_REGION` (default `us-east-1`), `TABLE_NAME`
   (default `MediaClub`), `PORT` (default `8080`). Local dev uses dummy AWS
   credentials.

4. Install and launch the debug app. Debug builds default to the local dev path
   (`http://10.0.2.2:8080`, `X-Dev-User-Id: alex`, no sign-in), so the local
   server must be running. Debug builds allow cleartext only to `10.0.2.2` and
   `localhost` via a debug network security config and request Android 17's
   `ACCESS_LOCAL_NETWORK` runtime permission on first launch.

API (JSON, ISO-8601 UTC timestamps):

| Method | Path | Result |
| --- | --- | --- |
| GET | `/clubs` | 200, `{ clubs }` — clubs where the caller has an active membership |
| POST | `/clubs` | 201, created `{ id, name, privacy }` |
| GET | `/clubs/{clubId}/library` | `{ club, members, currentMemberId, books }` |
| POST | `/clubs/{clubId}/books` | 201, updated library snapshot |
| PUT | `/clubs/{clubId}/books/{bookId}/progress` | 200, updated library snapshot |
| POST | `/clubs/{clubId}/books/{bookId}/complete` | 200, updated library snapshot |

Errors return `{ "error": "..." }` with 400/401/403/404/409. `POST /clubs`
takes `{ "name": "..." }`; the name is trimmed and must be 1-80 characters,
the privacy defaults to `PRIVATE`, and the server generates the club id
(`club-<uuid>`). There is no club-owner role: creating a club writes the club
item, the creator's active membership row with a last-write timestamp, and a
my-clubs index row in one DynamoDB transaction with conditional writes (409 on
conflict). See `docs/decisions/0010-club-creation.md`. Mutations write
member-owned participation rows plus the book's activity window (and a
completion-date row on complete) in one DynamoDB transaction with version
checks. Manual books store title/author/totals on the club item with no media
row (see `docs/decisions/0004-manual-book-storage.md`).

## Cloud deployment (AWS CDK v2)

`infra/` provisions one `MediaClubStack` (region `us-east-1` by default,
overridable with CDK context `region` or `CDK_REGION`/`AWS_REGION`/
`CDK_DEFAULT_REGION`): the on-demand DynamoDB table `MediaClub` (`PK`/`SK`
strings), the Kotlin Lambda (`com.flo.mediaclub.backend.ApiGatewayHandler`,
   Java 21), an API Gateway HTTP API v2 with the six routes above behind a
   Cognito JWT authorizer (payload format 2.0), and a Cognito Essentials user pool
with Google/Apple OIDC federation (Apple is optional at deploy time, see
`docs/decisions/0009-optional-apple-idp.md`; providers are configured at deploy
time by a custom resource that reads the SSM `SecureString` secrets; see
`docs/decisions/0008-deploy-time-idp-secrets.md`), Managed Login domain, and a public Android
app client (authorization code + PKCE, no secret, scopes `openid email
profile`, callback `com.flo.mediaclub://callback`). `HARDCOVER_API_TOKEN` is
referenced only as an SSM SecureString parameter name and IAM read grant.

### Before deploying

1. Create the Google OAuth web client and (only if you deploy with Apple
   federation) the Apple Services ID / key, then store secrets in SSM Parameter
   Store as `SecureString` (default parameter names, overridable via
   context/env):

   - `/mediaclub/google/client-secret` — Google OAuth client secret
   - `/mediaclub/apple/private-key` — Apple `.p8` private key contents (required
     only when the Apple IDs are configured)
   - `/mediaclub/hardcover-api-token` — `HARDCOVER_API_TOKEN` (referenced only;
     not needed by the books-only slice yet)

   Register the app redirect URL `com.flo.mediaclub://callback` with Google and
   Apple, and in the Cognito app client's hosted domain settings if prompted.

2. Stage the unpacked Lambda artifact before synth/deploy (classes at root, dependency jars in `lib/`; the CDK stack rejects a nested zip):

   ```
   .\gradlew.bat :backend:buildLambdaArtifact
   ```

3. Install dependencies and run the CDK tests:

   ```
   cd infra
   npm install
   npm test
   ```

4. Synthesize (non-secret IDs come from CDK context `-c key=value` or env vars;
   never commit them). Required: `googleClientId`. Optional: the Apple trio
   `appleClientId` (Apple Services ID), `appleTeamId`, `appleKeyId` — pass all
   three to enable Sign in with Apple, or omit all three for a Google-only
   deployment (see `docs/decisions/0009-optional-apple-idp.md`). Other optional
   keys: `region`, `cognitoDomainPrefix` (globally unique, default
   `mediaclub-auth`), `callbackUrl`, `logoutUrl`, `tableName`, and the SSM
   parameter name overrides `googleClientSecretParam`, `applePrivateKeyParam`,
   `hardcoverApiTokenParam`.

   ```
   npx cdk synth \
     -c googleClientId=<google-web-client-id> \
     -c appleClientId=<apple-services-id> \
     -c appleTeamId=<apple-team-id> \
     -c appleKeyId=<apple-key-id> \
     -c cognitoDomainPrefix=<globally-unique-prefix>
   ```

   Stack outputs include `ApiBaseUrl`, `UserPoolId`, `UserPoolClientId`,
   `CognitoDomain`, `CognitoDomainPrefix`, `LambdaFunctionName`, `TableName`,
   and `Region`.

5. Deploy only when you explicitly intend to create AWS resources:

   ```
   npx cdk bootstrap   # first time in the account/region only
   npx cdk deploy <same -c options>
   ```

### Android against deployed auth

Release builds are Cognito-only, require HTTPS, disable cleartext, and never
send `X-Dev-User-Id`. Configure them with Gradle properties or environment
variables (no secrets):

```
.\gradlew.bat :app:assembleRelease \
  -Pmediaclub.apiBaseUrl=https://<api-id>.execute-api.us-east-1.amazonaws.com \
  -Pmediaclub.cognitoDomain=https://<prefix>.auth.us-east-1.amazoncognito.com \
  -Pmediaclub.cognitoClientId=<app-client-id>
```

Before shipping a release, run the same properties through
`.\gradlew.bat :app:verifyReleaseConfig`; it fails if the API URL or Cognito
values are missing or not HTTPS. A plain `.\gradlew.bat build` still compiles
the unconfigured release variant so a fresh checkout builds without
environment-specific values; an unconfigured release app shows an explicit
configuration error at sign-in. Auth tokens in `mediaclub_auth` are excluded
from Android Auto Backup and device transfer.

Debug builds can opt into Cognito while keeping the local server URL, for
example `-Pmediaclub.authMode=cognito -Pmediaclub.cognitoDomain=...
-Pmediaclub.cognitoClientId=... -Pmediaclub.debugApiBaseUrl=https://...` (or
`http://10.0.2.2:8080` for a local backend). The default debug build remains
the local dev path. Other properties/env vars: `mediaclub.cognitoRedirectUri`
(`MEDIACLUB_COGNITO_REDIRECT_URI`, default `com.flo.mediaclub://callback`),
`mediaclub.devUserId` (`MEDIACLUB_DEV_USER_ID`, default `alex`),
`mediaclub.debugApiBaseUrl` (`MEDIACLUB_DEBUG_API_BASE_URL`, default
`http://10.0.2.2:8080`).

After sign-in the app loads "my clubs" from `GET /clubs` instead of assuming a
fixed club. With no clubs it shows a "Create a club" empty state that posts to
`POST /clubs` and opens the new club's library; with one club (including the
seeded local `book-club`) it opens that club directly; with several it shows a
club picker. Release builds are Cognito-only and HTTPS-only.

### Deployed smoke-test seed

The local seed keeps members `alex`, `maya`, `sam`. For a deployed smoke test,
map them to the `sub` of your Cognito test users and seed the deployed table
(this is an explicit dev-only seeder; never used at runtime):

```
DEV_SEED_TARGET=aws TABLE_NAME=MediaClub AWS_REGION=us-east-1 \
DEV_SEED_MEMBER_IDS="alex=<sub>,maya=<sub>,sam=<sub>" \
.\gradlew.bat :backend:seedDevClub
```

`DEV_SEED_TARGET` accepts only `local` (default) or `aws` and fails fast on
anything else. The `aws` target ignores any exported `DYNAMODB_ENDPOINT` and
uses the default AWS credential chain, so the deployed table is seeded even if
a local endpoint variable is still set in the shell.

## Contributing

Read [AGENTS.md](AGENTS.md) before touching code, whether you are a person or an
agent. Build and test commands live there.

## Status

The books-only slice works end to end locally (Android app, local API, DynamoDB
Local, dev identity stub) and has a CDK stack for the deployed path with
Cognito Managed Login (Google/Apple federation) and Bearer-authenticated API
calls. Signed-in users can create a club and pick from their clubs; the app
opens the new or only club's library. Hardcover metadata, invites, other media
types, ratings, answers, questions, meetings, hide/skip, and voting UI are not
implemented yet.
