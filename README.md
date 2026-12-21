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
| `docs/decisions/` | Short records for choices the design leaves open |
| `core/domain/` | Pure Kotlin rules shared by backend and app (JUnit tested) |
| `app/` | Android app: Compose UI, Cognito sign-in (Google, Apple, email/password, username) via Custom Tabs/AppAuth |
| `backend/` | Kotlin/JVM local API + API Gateway HTTP API v2 Lambda + DynamoDB store |
| `infra/` | AWS CDK v2 TypeScript stack |
| `scripts/smoke/` | Scripted multi-user smoke harness and custom scenario docs |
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
node scripts/smoke.mjs baseline --target local   # scripted smoke journey (see scripts/smoke/README.md)
```

Requires JDK 21+, Android SDK platform 37, Node.js 18+, and `adb` from the SDK
`platform-tools`. Backend tests also include a DynamoDB Local integration
suite that runs automatically when `localhost:8000` (or `DYNAMODB_ENDPOINT`) is
reachable and is skipped otherwise, so `.\gradlew.bat build` still works without
Docker. Set `MEDIACLUB_REQUIRE_DYNAMO_INTEGRATION=1` to fail instead of skip
when the endpoint is missing (CI does this against its DynamoDB Local service
container). The CI workflow also runs `npm --prefix infra test` and the app
instrumentation tests on an Android emulator.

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
all-or-nothing: `0009-optional-apple-idp.md`), Managed Login with direct
email/password sign-in and username/email aliases
(`0012-username-and-email-signin.md`), and public PKCE Android client
(`com.flo.mediaclub://callback`). IdP secrets live in SSM `SecureString` and
are configured by a deploy-time custom resource
(`0008-deploy-time-idp-secrets.md`). A scheduled Java 21 Lambda
`mediaclub-push-outbox` (EventBridge every minute) delivers FCM push via
Firebase HTTP v1 using the Firebase service-account JSON in SSM SecureString
(decision `0040`).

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
   `alertEmail` / `ALERT_EMAIL` (subscribes an email to the push-outbox alarms;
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
(Google federation, direct email/password signup/sign-in, and a chosen
username that works as a sign-in alias for email/password accounts), create/pick
clubs, create reusable invites, join by code or deep link, leave/rejoin without
duplicate rows, member display names (username preferred), search Hardcover and
add books with fetched cover/author/page/audio metadata and an optional chapter
count (idempotent per club), track progress by pages, chapters, or audio
position (entered in hours and minutes, stored in seconds), mark complete, rate completed books
(0.0–10.0), hide items from your own Ongoing view, mark books and shows as
"Intending to skip" (undoable), switch between the computed Ongoing view and
the full Club Archive with filters for media type and member, title/author
search, and recent-activity or title sorting, and view meetings on a month
calendar (navigate months, select a day, see recurring occurrences projected
logically without stored rows) where you can schedule/edit/cancel one-off
meetings with an optional linked book and
strictly yes/no RSVP (a linked meeting refreshes the book's activity window),
configure weekly recurring meeting series with picker rotation (set/change
order, exclude members, RSVP no advances the rotation and defers members,
reschedule future occurrences on series edits), prune stored meetings
older than a 7-day grace period, and vote on club proposals from club
settings (delete a book, delete a question, kick a member, revoke a member's
data, delete the club; unanimous yes, change/withdraw a vote, cancel as a
blocking voter, see outcomes and who cancelled), and manage custom questions
in club settings (club-wide, media-type-specific, or item-specific questions,
edit prompts, built-in "Give a one word review" default first) with optional,
editable, clearable answers on completed items (shown with ratings, editable from item detail,
saved in the completion dialog, and flagged with a dot when a completed book
has unanswered questions; answers refresh the book's activity window). Movies
and TV shows can be searched on TMDB and added to a club with media type,
poster, release year, and overview, and appear in the library and detail view
with the required TMDB attribution (decision 0027). Members can track movie
watched/unwatched progress and show season/episode progress, see normalized
percentages on library cards and item detail rows, inspect raw values per
member, and adjust or clear their own progress (decision 0028). Movies and TV
shows share the item detail/card flow with books for completion, ratings,
optional questions/answers, and the binary heart/like flag (decision 0029),
which also applies retroactively to books. Clubs can be private (the default)
or public: a public club is viewable read-only before sign-in from an invite
link, with the same library/meetings/proposals data as members, while joining
still requires an invite (decision 0037). Members receive in-app notifications
for club-visible item activity, meeting scheduled/changed/cancelled, and
member joins, with library-card unread activity indicators, a per-item recent
activity list, and a notification inbox; event kinds are split for
preferences and push delivery (decision 0038). Per-member notification
preferences are configurable per event kind from the Notifications screen,
defaulting to completion, intending to skip, and all meeting notifications,
and filter future notifications only (decision 0039). Notification rows and
push outbox rows are written atomically with the action; a scheduled outbox
worker delivers FCM push through Firebase HTTP v1 (service account in SSM
SecureString), retrying transient failures and removing invalid tokens
(decision 0040). Not yet implemented: goal-date-specific meeting UI, upcoming
reminders/digest, and targeted invite-received notifications.

Read [AGENTS.md](AGENTS.md) before touching code.
