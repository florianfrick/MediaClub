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
| `android/` | Android app: Kotlin, Compose |
| `ios/` | iOS app: Swift, later |
| `backend/` | Serverless API, later |
| `infra/` | AWS resources: Cognito, database, deployment |
| `design/assets/` | SVG icon masters; Android vector drawables are in `android/app/src/main/res/drawable` |

## Build

```
cd android
.\gradlew.bat :app:assembleDebug   # Windows
./gradlew :app:assembleDebug       # macOS and Linux
```

Needs a JDK (21 or newer) and an Android SDK with platform 37.

## Contributing

Read [AGENTS.md](AGENTS.md) before touching code, whether you are a person or an
agent. Build and test commands live there.

## Status

Design is settled. The Android scaffold builds and shows an empty shell. No
backend, auth, or data yet.
