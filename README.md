# Media Club

An Android-first club app for books, movies, and TV shows. A club shares one
library; each member tracks their own progress, rates what they finish, and
schedules meetings.

`docs/DESIGN.md` is the specification — read it before changing behavior.
`AGENTS.md` has agent rules and the full command table.

## Map

| Path | Contents |
| --- | --- |
| `docs/DESIGN.md` | Product and domain rules; source of truth |
| `docs/decisions/` | Short records for choices the design leaves open |
| `core/domain/` | Pure Kotlin rules shared by backend and app (JUnit tested) |
| `app/` | Android app: Compose UI, Cognito sign-in via Custom Tabs/AppAuth |
| `backend/` | Kotlin/JVM local API + API Gateway HTTP API v2 Lambda + DynamoDB store |
| `infra/` | AWS CDK v2 TypeScript stack |
| `ios/` | iOS placeholder |
| `design/assets/` | SVG icon masters |

## Quick checks

Run from the repo root (Windows shown; use `./gradlew` on macOS/Linux):

```
.\gradlew.bat build                    # build, lint, all tests (run before reporting)
.\gradlew.bat :core:domain:test        # fast domain tests
.\gradlew.bat :backend:test            # backend API/store tests
.\gradlew.bat :app:assembleDebug       # debug APK
.\gradlew.bat :app:verifyReleaseConfig -Pmediaclub.apiBaseUrl=https://... -Pmediaclub.cognitoDomain=https://... -Pmediaclub.cognitoClientId=...
.\gradlew.bat :backend:buildLambdaArtifact   # stages backend/build/lambda/ for CDK
npm --prefix infra test                # CDK assertion tests (needs npm install in infra/)
```

Requires JDK 21+, Android SDK platform 37, Node.js 18+, and `adb` from the SDK
`platform-tools`.

## Local test loop

Local dev uses DynamoDB Local + the dev-only `X-Dev-User-Id` stub (`alex`,
`maya`, `sam`). The deployed Lambda never trusts that header; it uses the
Cognito JWT `sub`.

1. Start DynamoDB Local:
   ```
   docker run -d --name mediaclub-dynamodb -p 8000:8000 amazon/dynamodb-local
   ```
2. Seed `book-club` (replaces that club's rows; members `alex`, `maya`, `sam`):
   ```
   .\gradlew.bat :backend:seedDevClub
   ```
3. Run the local API on `:8080` (auto-creates table `MediaClub` if missing):
   ```
   .\gradlew.bat :backend:run
   ```
   Env overrides: `DYNAMODB_ENDPOINT`, `AWS_REGION`/`MEDIACLUB_REGION`,
   `TABLE_NAME`, `PORT`. Quick check:
   `curl -H "X-Dev-User-Id: alex" http://localhost:8080/clubs`
4. Install and launch the default debug build (local dev path,
   `http://10.0.2.2:8080`, no sign-in):
   ```
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   adb shell am start -W -n com.flo.mediaclub/.MainActivity
   ```
   Screenshots go in the git-ignored `screenshots/` folder
   (`adb exec-out screencap -p > screenshots/shot.png`). On Android 17+ debug
   builds request `ACCESS_LOCAL_NETWORK` on first launch.

Local dev tricks: rebuild with `-Pmediaclub.devUserId=maya` to act as another
member; debug builds allow cleartext only to `10.0.2.2`/`localhost`.

## API

JSON, ISO-8601 UTC timestamps. Errors: `{ "error": "..." }` with
400/401/403/404/409/410. All routes require auth (dev header locally, Cognito
Bearer token in the cloud).

| Method | Path | Result |
| --- | --- | --- |
| GET | `/clubs` | 200, `{ clubs }` — clubs with an active membership |
| POST | `/clubs` | 201, `{ id, name, privacy }` |
| POST | `/clubs/join` | 200/201, joined `{ id, name, privacy }` |
| GET | `/clubs/{clubId}/library` | `{ club, members, currentMemberId, books }` |
| POST | `/clubs/{clubId}/books` | 201, updated library snapshot |
| PUT | `/clubs/{clubId}/books/{bookId}/progress` | 200, updated library snapshot |
| POST | `/clubs/{clubId}/books/{bookId}/complete` | 200, updated library snapshot |
| POST | `/clubs/{clubId}/invites` | 201, `{ code, link, expiresAt }` (active members) |
| POST | `/clubs/{clubId}/leave` | 200, `{ clubId, status }` (self only) |

Key rules (details in `docs/decisions/`):

- `POST /clubs` takes `{ name, memberName? }`; name trimmed 1–80 chars, privacy
  defaults `PRIVATE`, server generates `club-<uuid>`; creator + membership +
  my-clubs index written atomically. See `0010-club-creation.md`.
- `memberName` (optional, 1–80 chars) is stored on the membership row and
  avoids showing raw Cognito subs. Invite creation refreshes the caller's name.
- Invites are reusable 8-char codes valid 14 days at
  `PK=INVITE#<code>, SK=META`, link `com.flo.mediaclub://join?code=<code>`.
- `POST /clubs/join` takes `{ code, memberName? }`: creates or reactivates the
  same membership row + `USER#` index row, preserves revocation flags, active
  member is idempotent. `leave` marks `LEFT`, mirrors the index, retains data.
  See `0011-invites-join-leave.md`.
- No owner role; no GSIs/new AWS resources without asking. Books store manual
  metadata on the club item (`0004-manual-book-storage.md`).

## Cloud deployment & verification plan

One stack: `MediaClubStack` (default `us-east-1`) with DynamoDB `MediaClub`
(`PK`/`SK`), Java 21 Lambda `mediaclub-api`, HTTP API v2 with Cognito JWT
authorizer, Cognito Essentials pool + Google/Apple OIDC (Apple optional,
all-or-nothing: `0009-optional-apple-idp.md`), Managed Login, and public PKCE
Android client (`com.flo.mediaclub://callback`). IdP secrets live in SSM
`SecureString` and are configured by a deploy-time custom resource
(`0008-deploy-time-idp-secrets.md`).

### Prerequisites (once)

- SSM `SecureString` params: `/mediaclub/google/client-secret`,
  `/mediaclub/apple/private-key` (only when deploying Apple), and
  `/mediaclub/hardcover-api-token` (referenced only).
- Google OAuth web client redirect `com.flo.mediaclub://callback` registered.
- `npm install` in `infra/`; CDK bootstrapped once per account/region.

### Per-feature deploy checklist

1. **Full checks pass:** `.\gradlew.bat build` and `npm --prefix infra test`.
2. **Stage Lambda artifact:** `.\gradlew.bat :backend:buildLambdaArtifact`
   (the stack rejects a missing/nested-zip asset).
3. **Synth** with non-secret context (never commit secrets or env-specific IDs):
   ```
   cd infra
   npx cdk synth -c googleClientId=<google-web-client-id> -c cognitoDomainPrefix=<prefix>
   ```
   Add `-c appleClientId=... -c appleTeamId=... -c appleKeyId=...` only to
   enable Apple. Optional keys: `region`, `callbackUrl`, `logoutUrl`,
   `tableName`, SSM param name overrides.
4. **Ask the user before deploying** (`AGENTS.md` rule). Then:
   ```
   npx cdk deploy MediaClubStack --require-approval never \
     -c googleClientId=<google-web-client-id> -c cognitoDomainPrefix=<prefix>
   ```
   Note stack outputs: `ApiBaseUrl`, `CognitoDomain`, `UserPoolId`,
   `UserPoolClientId`, `TableName`, `Region`.
5. **Build cloud debug APK** (Cognito mode, HTTPS API):
   ```
   .\gradlew.bat :app:assembleDebug \
     -Pmediaclub.authMode=cognito \
     -Pmediaclub.cognitoDomain=https://<prefix>.auth.us-east-1.amazoncognito.com \
     -Pmediaclub.cognitoClientId=<app-client-id> \
     -Pmediaclub.debugApiBaseUrl=https://<api-id>.execute-api.us-east-1.amazonaws.com
   ```
6. **Install and smoke-test** (`adb install -r` preserves the stored Cognito
   session; `am start -W -n com.flo.mediaclub/.MainActivity`):
   - First request after idle must survive the Lambda cold start (client read
     timeout is 15 s); if it errors, that is a regression.
   - Exercise the new journey on the deployed table. **Never delete or
     bulk-rewrite existing rows.** For invite/join/leave, a safe smoke test on
     an existing club is: create invite (verify member name is no longer a raw
     sub), leave, rejoin with the same code, and confirm the club/book data is
     still present.
   - Verify rows read-only when relevant:
     ```
     aws dynamodb query --region us-east-1 --table-name MediaClub \
       --key-condition-expression "PK = :pk" \
       --expression-attribute-values '{":pk":{"S":"CLUB#<clubId>"}}'
     aws dynamodb query --region us-east-1 --table-name MediaClub \
       --key-condition-expression "PK = :pk" \
       --expression-attribute-values '{":pk":{"S":"USER#<sub>"}}'
     ```
     Check exactly one membership row per user/club and one index row.
   - Record results (and any new decision in `docs/decisions/`) before
     reporting the slice done.

### Seeding deployed data (dev-only)

Map seed members to Cognito test-user subs; never used at runtime:

```
DEV_SEED_TARGET=aws TABLE_NAME=MediaClub AWS_REGION=us-east-1 \
DEV_SEED_MEMBER_IDS="alex=<sub>,maya=<sub>,sam=<sub>" \
.\gradlew.bat :backend:seedDevClub
```

`DEV_SEED_TARGET` accepts only `local` (default) or `aws`; the `aws` target
ignores `DYNAMODB_ENDPOINT` and uses the default AWS credential chain.

## Android build config

Configured via Gradle properties or env vars (no secrets):

| Property | Env | Default / notes |
| --- | --- | --- |
| `mediaclub.authMode` | `MEDIACLUB_AUTH_MODE` | `dev` for debug; release is always Cognito |
| `mediaclub.debugApiBaseUrl` | `MEDIACLUB_DEBUG_API_BASE_URL` | `http://10.0.2.2:8080` |
| `mediaclub.apiBaseUrl` | `MEDIACLUB_API_BASE_URL` | required for release, must be HTTPS |
| `mediaclub.cognitoDomain` | `MEDIACLUB_COGNITO_DOMAIN` | required for release, must be HTTPS |
| `mediaclub.cognitoClientId` | `MEDIACLUB_COGNITO_CLIENT_ID` | required for release |
| `mediaclub.cognitoRedirectUri` | `MEDIACLUB_COGNITO_REDIRECT_URI` | `com.flo.mediaclub://callback` |
| `mediaclub.devUserId` | `MEDIACLUB_DEV_USER_ID` | `alex` (debug dev mode only) |

Release builds are Cognito-only, HTTPS-only, disable cleartext, and never send
`X-Dev-User-Id`. A plain `.\gradlew.bat build` still compiles the unconfigured
release variant; run `:app:verifyReleaseConfig` with release properties before
shipping. Auth tokens in `mediaclub_auth` are excluded from backup/transfer.
The app deep-links `com.flo.mediaclub://join?code=...`; invite UI also offers
copy code/link and share.

## Status

Books-only slice works end to end locally and on the deployed stack: sign in
(Cognito Google federation), create/pick clubs, create reusable invites, join
by code or deep link, leave/rejoin without duplicate rows, member display
names, add books, track progress, mark complete. Not yet implemented: Hardcover
metadata, movies/shows, ratings, answers, questions, meetings, hide/skip,
voting UI, public club views.

Read [AGENTS.md](AGENTS.md) before touching code.
