# AGENTS.md

Instructions for coding agents working in this repository. Read this file,
`docs/DESIGN.md`, and `docs/ARCHITECTURE.md` before making any change; read
`docs/API.md` when touching HTTP routes or payloads.

## Development status

As of 12/20/2026 this app is in pre-release development with no users. Do not
spend effort on migration or backward-compatibility with existing data, cloud
table contents, or previously installed development builds unless a task
explicitly requires it. This assumption may become stale if real users are
onboarded later; re-check it when working far in the future.

## Source of truth

- `docs/DESIGN.md` is the product/domain specification. Do not edit it while
  implementing unless the user explicitly asks.
- `docs/API.md` is the HTTP API contract (routes, payloads, status codes).
  Update it with any route or payload change, alongside `ClubApi` in
  `backend/` and the route list in `infra/lib/mediaclub-stack.ts`.
- `docs/ARCHITECTURE.md` records current technical invariants (stack, storage,
  auth/token handling, providers, notifications/push, client conventions).
  Update it alongside structural, security, deployment, or client-convention
  changes. Do not create a parallel decision-log directory; old historical
  decisions live only in git history.
- If code and design disagree, the design wins. Stop and report the conflict
  instead of guessing.
- If behavior or a technical choice is missing from the current docs, ask the
  user before building on it. This includes choosing between tools and
  technologies (such as backend services).

## Commands

Run from the repository root:

| Task              | Command                                              |
| ----------------- | ---------------------------------------------------- |
| Build, lint, test | `.\gradlew.bat build` (Windows) or `./gradlew build` |
| Android debug APK | `.\gradlew.bat :app:assembleDebug`                   |
| Release config    | `.\gradlew.bat :app:verifyReleaseConfig -Pmediaclub.apiBaseUrl=https://... -Pmediaclub.cognitoDomain=https://... -Pmediaclub.cognitoClientId=...` |
| Domain tests      | `.\gradlew.bat :core:domain:test`                    |
| Backend tests     | `.\gradlew.bat :backend:test`                        |
| Lambda artifact   | `.\gradlew.bat :backend:buildLambdaArtifact`         |
| Seed dev club     | `.\gradlew.bat :backend:seedDevClub`                 |
| Local backend     | `.\gradlew.bat :backend:run`                         |
| Android lint      | `.\gradlew.bat :app:lint`                            |
| App instrumentation tests | `.\gradlew.bat :app:connectedDebugAndroidTest` (local pre-release/UI-change check; needs device/emulator; not a CI job; JSON/HTTP contract + Compose UI tests) |
| Scripted smoke    | `node scripts/smoke.mjs baseline --target local\|lambda` (custom feature: `node scripts/smoke.mjs run <module.mjs> --target ...`; see `scripts/smoke/README.md`) |
| Device matrix UI pass | `node scripts/device-matrix/matrix.mjs --profiles compact_api34` (sequential; add profiles in `profiles.json`; see `scripts/device-matrix/README.md`) |
| Manual screenshot review | `node scripts/device-matrix/review.mjs --run screenshots/device-matrix/<runId> --open` (one-at-a-time Pass/Fail/Unsure queue) |
| Infra tests       | `npm --prefix infra test`                            |
| CDK synth         | `cd infra && npx cdk synth -c googleClientId=... [-c appleClientId=... -c appleTeamId=... -c appleKeyId=...]` |
| Screenshot        | `adb exec-out screencap -p > screenshots/shot.png`   |

The CDK app reads required non-secret IdP IDs from context or env (see
`README.md`); secrets come from SSM SecureString references. Do not run
`cdk deploy` unless the user explicitly confirms.

Always run the build and the tests you touched before reporting. Paste the  
output rather than summarizing it as passing.

## Android Emulator

- `ANDROID_HOME` and `platform-tools` are on `PATH`; `adb` should work from a  
  fresh terminal. If `adb devices` lists a device, don't reconfigure or start a new one.
- Install and launch the debug build explicitly:  
  `adb install -r app/build/outputs/apk/debug/app-debug.apk`  
  `adb shell am start -W -n com.flo.mediaclub/.MainActivity`  
  (`monkey` can launch Compose's `PreviewActivity` instead of `MainActivity`.)
- Leave the app ready for the owner to inspect when finishing emulator work:
  the cloud-configured debug APK installed and `MainActivity` in the
  foreground. `:app:connectedDebugAndroidTest` installs the default local-dev
  debug build and can clear/uninstall the app; rebuilding the cloud debug build
  with the quoted `-Pmediaclub.*` flags and reinstalling/launching it as the
  final step keeps the owner's session and app available.
- Tap with `adb shell input tap <x> <y>` using physical pixels (check  
  `adb shell wm size`); go back with `adb shell input keyevent 4`.
- Store screenshots in the git-ignored `screenshots/` folder and inspect them  
  before reporting.

## Cloud smoke-test identity

- Use the dedicated Cognito user `mediaclub-test` (`sub`
  `74a82458-20f1-7074-c9e0-e600b29b09cf`, pool `us-east-1_xY0tXWhyy`) for
  deployed-path sign-in checks. It is not a personal account; never ask the
  owner for their Google password, Cognito password, or AWS credentials.
- The generated password is only in the git-ignored repo-root `.env` as
  `MEDIACLUB_TEST_PASSWORD`. Never put it in `AGENTS.md`, `TODO.md`, `docs/`,
  commits, screenshots, or agent memory. Do not print it in reports.
- For emulator sign-in, use Managed Login email/password with this user via
  Custom Tabs. Public app client `USER_PASSWORD_AUTH` and
  `ADMIN_USER_PASSWORD_AUTH` are disabled, so programmatic password flows are
  not available; for backend-only checks, invoke the deployed Lambda with
  crafted HTTP API v2 events and fake `sub` values instead.
- Smoke data must be disposable: prefix test clubs/names with `smoke-`/`test-`,
  delete rows created by smoke tests when finished, and never clear, revoke,
  or bulk-rewrite pre-existing club or member data. The test user's `sub` above
  identifies its `USER#<sub>` rows for cleanup. Do not delete this Cognito user
  without explicit owner permission.

## Layout

- `core/domain` is a plain Kotlin/JVM module with no Android imports and no I/O.  
  All rules belong here as pure functions with JUnit tests.
- `app` is the Android app: Compose UI, navigation, wiring, Cognito Managed
  Login via Custom Tabs/AppAuth. It depends on `:core:domain`.
- `backend` is the Kotlin/JVM local API and API Gateway HTTP API v2 Lambda
  handler. It depends on `:core:domain` and uses DynamoDB Local in dev
  (`DYNAMODB_ENDPOINT`, default `http://localhost:8000`). In the deployed path
  the Lambda resolves identity from the Cognito JWT `sub`; only the local
  server resolves `X-Dev-User-Id`.
- `infra/` is the AWS CDK v2 TypeScript stack (DynamoDB, Lambda, HTTP API,
  Cognito, SSM references). `ios/` is a placeholder.
- Gradle module paths: `:core:domain`, `:app`, and `:backend`. The version
  catalog is `gradle/libs.versions.toml`; never hardcode a dependency version in
  a module.

## Hard rules

- Do not change behavior that `docs/DESIGN.md` does not describe.
- Do not add dependencies, DI frameworks, or new Gradle modules without asking.
- One user journey per change; see *Slice sizing* below. Keep diffs reviewable in one sitting.
- Never commit secrets. `HARDCOVER_API_TOKEN` comes from `.env` and the cloud
  secret store (SSM SecureString) in production. Never trust `X-Dev-User-Id` in
  the deployed Lambda; only the local server resolves it as a dev stub.
- Members own their data; a club gains read access, never a copy. Only the owning  
  member writes their progress, ratings, and answers. See *Data Model* in the  
  design and `core/domain/Access.kt`.
- `TODO.md` may be updated to reflect completed, newly identified, or materially changed work; keep edits concise and factual.

## Slice sizing

Size a change by one user journey, not by one endpoint. Bundle features that are
cheap to change later and reuse existing storage and access patterns; keep
structural or hard-to-reverse work on its own.

- **Bundle freely:** UI flows, CRUD on existing rows, and behavior `docs/DESIGN.md`
  already specifies that shares existing key patterns, endpoints, and screens.
  Several related routes or screens are fine when they serve the same journey.
- **Keep solo:** DynamoDB key/index/transaction changes, new entity types,
  auth/IAM/secrets and external-service integrations (e.g. Hardcover),
  voting/revocation semantics, and anything that would need a migration once
  data exists.
- **Bundle size:** one sentence describing the journey, one deploy, one emulator
  verification pass, no undecided design questions mixed in, diff reviewable in
  one sitting (roughly under 600 lines). If verification needs two deploy
  cycles, split it.
- Resolve any design gap with the user before building on it; after the owner
  confirms, update the relevant doc (`DESIGN.md`, `API.md`, or
  `ARCHITECTURE.md`) with permission and do not mix an undecided rule into a
  bundle.

## Local vs deployed

Local DynamoDB Local + the dev identity stub is an optional fast inner loop for
manual development and integration checks; it is disposable and seed-driven.
Automated tests and CI use in-memory fakes and do not need Docker. The
deployed AWS stack is the target and the source of truth for shared data.
A slice is not finished until it also passes the deployed path: build and
install the cloud-configured debug APK and smoke-test it on the emulator
against the real API, then seed or create data in the cloud table as needed.
Ask for explicit confirmation before running `cdk deploy` (see *Commands*).

## Style

- Kotlin official style, Compose with Material3, package `com.flo.mediaclub`.
- Test domain rules with JVM JUnit. Do not use emulator tests for logic.
- Prefer the existing theme and the icon masters in `design/assets/`.
