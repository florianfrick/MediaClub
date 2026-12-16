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

| Task | Command |
| --- | --- |
| Build, lint, test | `.\gradlew.bat build` (Windows) or `./gradlew build` |
| Android debug APK | `.\gradlew.bat :android:app:assembleDebug` |
| Domain tests | `.\gradlew.bat :core:domain:test` |
| Android lint | `.\gradlew.bat :android:app:lint` |
| Screenshot | `cmd /c "adb exec-out screencap -p > shot.png"` |

Always run the build and the tests you touched before reporting. Paste the
output rather than summarizing it as passing.

## Layout

- `core/domain` is a plain Kotlin/JVM module with no Android imports and no I/O.
  All rules belong here as pure functions with JUnit tests.
- `android/app` is the Android app: Compose UI, navigation, wiring. It depends on
  `:core:domain`.
- `ios/`, `backend/`, and `infra/` do not exist yet. Create them only when a task
  asks.
- Gradle module paths: `:core:domain` and `:android:app`. The version catalog is
  `gradle/libs.versions.toml`; never hardcode a dependency version in a module.

## Hard rules

- Do not change behavior that `docs/DESIGN.md` does not describe.
- Do not add dependencies, DI frameworks, or new Gradle modules without asking.
- One vertical slice per change. Keep diffs small enough to review.
- Never commit secrets. `HARDCOVER_API_TOKEN` comes from `.env` and the cloud
  secret store in production.
- Members own their data; a club gains read access, never a copy. Only the owning
  member writes their progress, ratings, and answers. See *Data Model* in the
  design and `core/domain/Access.kt`.

## Style

- Kotlin official style, Compose with Material3, package `com.flo.mediaclub`.
- Test domain rules with JVM JUnit. Do not use emulator tests for logic.
- Prefer the existing theme and the icon masters in `design/assets/`.
