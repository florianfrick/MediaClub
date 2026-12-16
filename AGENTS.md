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

Run from `android/`:

| Task | Command |
| --- | --- |
| Build | `.\gradlew.bat :app:assembleDebug` (Windows) or `./gradlew :app:assembleDebug` |
| Unit tests | `.\gradlew.bat :core:domain:test` (once that module exists) |
| Lint | `.\gradlew.bat lint` |
| Screenshot | `cmd /c "adb exec-out screencap -p > shot.png"` |

Always run the build and the tests you touched before reporting. Paste the
output rather than summarizing it as passing.

## Layout

- `android/app` is the only Gradle module today: Compose UI, navigation, wiring.
- `android/core/domain` is planned: pure Kotlin rules, no Android imports, no
  I/O, no network. All domain logic belongs here once it exists.
- `android/core/data` is planned: repositories, local cache, API client.
- `backend/` and `infra/` do not exist yet. Create them only when a task asks.

## Hard rules

- Do not change behavior that `docs/DESIGN.md` does not describe.
- Do not add dependencies, DI frameworks, or new Gradle modules without asking.
- One vertical slice per change. Keep diffs small enough to review.
- Never commit secrets. `HARDCOVER_API_TOKEN` comes from `.env` locally and AWS
  SSM in production.
- Members own their data; a club gains read access, never a copy. Only the owning
  member writes their progress, ratings, and answers. See *Data Model* in the
  design.

## Style

- Kotlin official style, Compose with Material3, package `com.flo.mediaclub`.
- Test domain rules with JVM JUnit. Do not use emulator tests for logic.
- Prefer the existing theme and the icon masters in `design/assets/`.
