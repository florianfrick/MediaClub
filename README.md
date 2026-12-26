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
| `docs/API.md` | HTTP API contract: routes, payloads, errors |
| `docs/ARCHITECTURE.md` | Current technical invariants: stack, storage, auth, providers, push, client conventions |
| `core/domain/` | Pure Kotlin rules shared by backend and app (JUnit tested) |
| `app/` | Android app: Compose UI, Cognito sign-in (Google, Apple, email/password, username) via Custom Tabs/AppAuth |
| `backend/` | Kotlin/JVM local API + API Gateway HTTP API v2 Lambda + DynamoDB store |
| `infra/` | AWS CDK v2 TypeScript stack |
| `scripts/smoke/` | Scripted multi-user smoke harness and custom scenario docs |
| `RELEASE.md` | Signed APK release workflow and side-load install steps (Play Store not configured yet) |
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
.\gradlew.bat :backend:backfillChapters     # offline backfill of chapter metadata on shared MEDIA rows (DEV_SEED_TARGET=aws for cloud)
npm --prefix infra test                # CDK assertion tests (needs npm install in infra/; the asset-layout test also needs :backend:buildLambdaArtifact, which CI stages)
.\gradlew.bat :app:connectedDebugAndroidTest # app JSON/HTTP contract + Compose UI tests (needs device/emulator)
node scripts/device-matrix/matrix.mjs --dry-run # sequential emulator matrix plan; see scripts/device-matrix/README.md
node scripts/device-matrix/matrix.mjs --profiles compact_api34 # one-profile UI screenshot + test pass (one emulator at a time)
node scripts/device-matrix/review.mjs --run screenshots/device-matrix/<runId> --open # manual Pass/Fail screenshot queue
node scripts/smoke.mjs baseline --target local   # scripted smoke journey (see scripts/smoke/README.md)
```

Requires JDK 21+, Android SDK platform 37, Node.js 18+, and `adb` from the SDK
`platform-tools`. Backend tests also include a DynamoDB Local integration
suite that runs automatically when `localhost:8000` (or `DYNAMODB_ENDPOINT`) is
reachable and is skipped otherwise, so `.\gradlew.bat build` still works without
Docker. Set `MEDIACLUB_REQUIRE_DYNAMO_INTEGRATION=1` to fail instead of skip
when the endpoint is missing (CI does this against its DynamoDB Local service
container). The CI workflow also runs `npm --prefix infra test`. App
instrumentation tests are a local check before important releases or major UI
changes, not a CI job: they need a connected emulator/device and take several
minutes.

## Local test loop (optional)

This is a fast manual loop for iterating on the backend/UI without deploying or
signing in. Automated tests (`./gradlew build`, CI) use in-memory fakes and
JUnit and do **not** require Docker or DynamoDB Local locally; an optional
integration suite exercises real DynamoDB Local semantics when it is reachable
(CI runs it against a service container). App contract/UI tests run on an
emulator via `:app:connectedDebugAndroidTest`, and the deployed stack is the
target for slice verification.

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
   Put `HARDCOVER_API_TOKEN=...` in the git-ignored repo-root `.env` (or set
   the environment variable) for Hardcover search/add, and `TMDB_API_TOKEN=...`
   for movie/TV search/add. Env overrides:
   `DYNAMODB_ENDPOINT`, `AWS_REGION`/`MEDIACLUB_REGION`, `TABLE_NAME`, `PORT`.
   Quick check: `curl -H "X-Dev-User-Id: alex" http://localhost:8080/clubs`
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

### On another machine

The repo is not fully self-contained for cloud testing, because machine-local
and account-specific values are deliberately not committed:

- **Toolchain (all paths):** JDK 21+, Android SDK platform 37, Node.js 18+,
  `adb`, and (for the local loop) Docker. `local.properties` with `sdk.dir` is
  machine-local.
- **Infra deps:** run `npm install` in `infra/` (`node_modules/` is ignored).
- **Firebase push config:** `app/google-services.json` is committed and required
  by the Android Google Services plugin for debug/release builds. FCM push
  delivery uses the Firebase service-account JSON stored in the account-specific
  SSM `SecureString` `/mediaclub/firebase/service-account`; it is not committed.
- **Cloud deploy/verify:** AWS credentials for the target account/region, the
  non-secret Google OAuth web client id (`-c googleClientId=...`), and the
  Cognito domain prefix (`flo-mediaclub`). SSM secrets already live in the
  account; stack outputs (`UserPoolClientId`, `ApiBaseUrl`, etc.) come from
  `aws cloudformation describe-stacks --stack-name MediaClubStack` or the deploy
  output.
- **Emulator cloud testing:** a Chrome-capable emulator (Custom Tabs). Google
  sign-in needs a Google account in the browser; email/password testing needs a
  user in the pool (create one in the console, or via
  `aws cognito-idp admin-create-user` + `admin-set-user-password`).
- **Local loop only:** no AWS credentials are needed — just Docker, the repo,
  and the toolchain above.

## API

JSON over HTTPS; all routes require auth (Cognito Bearer token in the cloud,
dev header locally). See [docs/API.md](docs/API.md) for routes, payloads,
status codes, and rules.

## Cloud deployment & verification plan

One stack: `MediaClubStack` (default `us-east-1`) with DynamoDB `MediaClub`
(`PK`/`SK`), Java 21 Lambda `mediaclub-api`, HTTP API v2 with Cognito JWT
authorizer, Cognito Essentials pool + Google/Apple OIDC (Apple optional,
all-or-nothing), Managed Login with direct email/password sign-in and
username/email aliases, and public PKCE Android client
(`com.flo.mediaclub://callback`). IdP secrets live in SSM `SecureString` and
are configured by a deploy-time custom resource. A scheduled Java 21 Lambda
`mediaclub-push-outbox` (EventBridge every minute) delivers FCM push via
Firebase HTTP v1 using the Firebase service-account JSON in SSM SecureString,
targeting registered Firebase Installation IDs (FIDs);
and `mediaclub-scheduled-notifications` (EventBridge every 15 minutes) runs the
reminder/picker/follow-up sweep (see `docs/ARCHITECTURE.md`).

### Prerequisites (once)

- SSM `SecureString` params: `/mediaclub/google/client-secret`,
  `/mediaclub/apple/private-key` (only when deploying Apple),
  `/mediaclub/hardcover-api-token` (read with decryption by the Lambda for
  Hardcover metadata), `/mediaclub/tmdb-api-token` (read with decryption by
  the Lambda for TMDB movie/TV metadata), and
  `/mediaclub/firebase/service-account` (Firebase service-account JSON for
  FCM HTTP v1 push, read with decryption by the outbox Lambda).
- Google OAuth web client redirect `com.flo.mediaclub://callback` registered.
- `npm install` in `infra/`; CDK bootstrapped once per account/region.

### Per-feature deploy checklist

1. **Full checks pass:** `.\gradlew.bat build`, `npm --prefix infra test`, and
   with an emulator connected, `.\gradlew.bat :app:connectedDebugAndroidTest`.
2. **Stage Lambda artifact:** `.\gradlew.bat :backend:buildLambdaArtifact`
   (the stack rejects a missing/nested-zip asset).
3. **Synth** with non-secret context (never commit secrets or env-specific IDs):
   ```
   cd infra
   npx cdk synth -c googleClientId=<google-web-client-id> -c cognitoDomainPrefix=<prefix>
   ```
   Add `-c appleClientId=... -c appleTeamId=... -c appleKeyId=...` only to
   enable Apple. Optional keys: `region`, `callbackUrl`, `logoutUrl`,
   `googleClientSecretVersion` / `GOOGLE_CLIENT_SECRET_VERSION` and
   `applePrivateKeyVersion` / `APPLE_PRIVATE_KEY_VERSION` (SSM SecureString
   versions for IdP secret rotation, default `1`), `tableName`,
   `alertEmail` / `ALERT_EMAIL` (subscribes an email to the scheduled-worker alarms;
   stack output `AlertsTopicArn` can also be subscribed later), SSM param name
   overrides, and Firebase overrides
   (`firebaseServiceAccountParam` / `FIREBASE_SERVICE_ACCOUNT_PARAM`,
   `firebaseServiceAccountKmsKeyArn` / `FIREBASE_SERVICE_ACCOUNT_KMS_KEY_ARN`).
   The pool's sign-in aliases and required schema attributes are immutable, so
   changing them replaces the user pool. Its RETAIN policy keeps the old pool
   and old domain prefix, so deploy the replacement with a **new**
   `cognitoDomainPrefix` (e.g. `flo-mediaclub-v2`) and delete the old pool by
   hand afterwards; existing `sub`-keyed rows are not migrated. The pool
   construct id is `UserPoolV2` so CloudFormation creates a new pool resource
   instead of attempting an in-place `AliasAttributes` update.
4. **Ask the user before deploying** (`AGENTS.md` rule). Then:
   ```
   npx cdk deploy MediaClubStack --require-approval never \
     -c googleClientId=<google-web-client-id> -c cognitoDomainPrefix=<prefix>
   ```
   Note stack outputs: `ApiBaseUrl`, `CognitoDomain`, `UserPoolId`,
   `UserPoolClientId`, `TableName`, `Region`, `AlertsTopicArn`.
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
   - Scripted baseline: `node scripts/smoke.mjs baseline --target lambda` drives
     the core club lifecycle against the deployed Lambda with disposable
     `smoke-<runId>-*` fake users and cleans up its rows. For a new feature,
     write a custom module and run
     `node scripts/smoke.mjs run <scenario.mjs> --target lambda` (see
     `scripts/smoke/README.md`). The harness intentionally bypasses Cognito, so
     still check auth-visible UI changes in the emulator.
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
   - Record results (and update `docs/API.md` / `docs/ARCHITECTURE.md` when
     behavior or technical invariants changed; ask the owner before editing
     `docs/DESIGN.md`) before reporting the slice done.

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
`X-Dev-User-Id`. Release signing reads its keystore path/passwords/alias from
Gradle properties or environment variables (`MEDIACLUB_RELEASE_*`) or a
git-ignored root `keystore.properties`; see [RELEASE.md](RELEASE.md). A plain
`.\gradlew.bat build` still compiles the unconfigured release variant; run
`:app:verifyReleaseConfig` with the release API/Cognito/signing properties
before shipping. Auth tokens in `mediaclub_auth` are excluded from
backup/transfer.
The app deep-links `com.flo.mediaclub://join?code=...`; invite UI also offers
copy code/link and share.

## Status

The Android app and deployed stack cover the core club lifecycle end to end:
Cognito Managed Login (Google federation, direct email/password, username/email
aliases, secure token storage, sign-out), club create/pick/leave/rejoin with a
single owner (ownership transfer and owner-leave replacement owner), configurable
non-owner action/link permissions, 72-hour request links with owner
join-request approval and 72-hour auto-join invite links,
`com.flo.mediaclub://join?code=...` deep links, `PRIVATE` clubs and read-only
pre-auth previews for `PUBLIC` clubs (private links expose no club data; public
previews omit private proposals), and member-owned data stored once per user +
canonical item outside any club (one-copy progress, single completion state and date, rating,
like, hidden/skip, answers; personal library with self-revoke, re-share, personal
delete, clear-all, and retention across leaving/rejoining).

Library support covers books, movies, and TV shows: Hardcover book search/add
with descriptions and genres plus best-effort Open Library chapter metadata,
TMDB movie/TV search/add with attribution, overviews, genres, and TV season
metadata; progress by pages/chapters (combined, translatable), audio position
(seconds stored, hours/minutes shown), movie watched/unwatched, and combined
TV season/episode with weighted percentages; completion state and date,
ratings (0.0–10.0), binary like/heart, built-in one-word-review question,
which is deletable through `DELETE_QUESTION` and hidden by an archived tombstone,
plus club-wide/media-type/item custom questions with optional editable answers,
private hide and club-visible skip (books/shows), Club Activity vs full Club Archive
with type/member/title/search filters, sorts, member progress rows, and a
missing-answer indicator.

Meetings support one-off, date-only, linked-item, and weekly/monthly recurring
"regular meetings" with logical occurrence projection, picker rotation, strict
optional yes/no RSVP, month calendar/agenda, edit/cancel, and 7-day cleanup.
Deleting a regular meeting requires the owner or the `DELETE_SERIES`
permission/proposal path. Club settings expose owner-approved proposals for
non-owner `PROPOSE` requests and immediately recorded `APPROVED` direct actions
for delete item, delete question (including the built-in default tombstone),
delete regular meeting, kick member, revoke member data, and delete club;
non-owner proposals are visible only to their creator and the owner, and effects
are atomic.

Notifications include in-app inbox/read state, per-kind preferences and defaults
(completion, intending to skip, all meetings, and actionable join-request /
proposal notices), atomic notification/outbox writes, one `ANSWERS_UPDATED`
notification per item for changed answer batches, large-club chunked fan-out,
and a scheduled FCM HTTP v1 push worker targeting Firebase Installation IDs
(FIDs) with retries/backoff, partial-delivery tracking, dead-letter rows,
invalid-FID cleanup, and SNS-wired alarms; a
separate 15-minute sweep handles meeting reminders, picker turns, and
post-completion follow-ups (`docs/ARCHITECTURE.md`). The app also ships a
read-only local snapshot cache for the clubs list, club library, default and
last-viewed-range meetings, proposals, join requests, personal library,
notifications inbox, and notification preferences.

Not yet implemented or still open: targeted invite-received notifications
(deferred), push RSVP action buttons (deferred), optional goal-date-specific
meeting UI, queued offline mutations,
conflict handling and sync status (the read-only local snapshot cache covers
the main reading screens), UI polish, iOS client, Apple sign-in enablement, and
Play Store listing/upload setup (signed APK release signing is in place; see
[RELEASE.md](RELEASE.md)).
`docs/DESIGN.md` was finalized and reconciled with the accepted decisions on
Dec. 20, 2026, updated for ownership, permissions, and join-request links on
Dec. 21, 2026, and updated through the destructive-action/question-deletion
slices on Dec. 23, 2026; current technical invariants live in
`docs/ARCHITECTURE.md` and remaining product follow-ups are tracked in
`TODO.md`.

Read [AGENTS.md](AGENTS.md) before touching code.
