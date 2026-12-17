# AGENTS.md

Instructions for coding agents working in this repository. Read this file and  
`docs/DESIGN.md` before making any change.

## Source of truth

- `docs/DESIGN.md` is the specification. Do not edit it while implementing.
- If code and design disagree, the design wins. Stop and report the conflict  
  instead of guessing.
- If a decision is missing from the design, record it in `docs/decisions/` and  
  ask before building on it. This includes choosing between tools and technologies (such as backend services).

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
- Tap with `adb shell input tap <x> <y>` using physical pixels (check  
  `adb shell wm size`); go back with `adb shell input keyevent 4`.
- Store screenshots in the git-ignored `screenshots/` folder and inspect them  
  before reporting.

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
- One vertical slice per change. Keep diffs small enough to review.
- Never commit secrets. `HARDCOVER_API_TOKEN` comes from `.env` and the cloud
  secret store (SSM SecureString) in production. Never trust `X-Dev-User-Id` in
  the deployed Lambda; only the local server resolves it as a dev stub.
- Members own their data; a club gains read access, never a copy. Only the owning  
  member writes their progress, ratings, and answers. See *Data Model* in the  
  design and `core/domain/Access.kt`.

## Style

- Kotlin official style, Compose with Material3, package `com.flo.mediaclub`.
- Test domain rules with JVM JUnit. Do not use emulator tests for logic.
- Prefer the existing theme and the icon masters in `design/assets/`.
