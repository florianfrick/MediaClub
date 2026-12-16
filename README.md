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
| `docs/schema.sql` | Database DDL, added when the backend starts |
| `core/domain/` | Pure Kotlin rules, shared by every client and the backend |
| `android/app/` | Android app: Compose UI |
| `ios/` | iOS app: Swift, later |
| `backend/` | Serverless API, later |
| `infra/` | Cloud resources: auth, database, deployment |
| `design/assets/` | SVG icon masters; Android vector drawables are in `android/app/src/main/res/drawable` |

## Build

Run from the repository root:

```
.\gradlew.bat build                  # Windows: build, lint, and test everything
.\gradlew.bat :android:app:assembleDebug
.\gradlew.bat :core:domain:test
./gradlew build                      # macOS and Linux
```

Needs a JDK (21 or newer) and an Android SDK with platform 37.

## Contributing

Read [AGENTS.md](AGENTS.md) before touching code, whether you are a person or an
agent. Build and test commands live there.

## Status

The domain rules are being implemented as tested pure Kotlin. The Android app
builds and shows an empty shell. No backend, auth, or persistence yet.
