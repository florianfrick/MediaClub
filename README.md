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
| `app/` | Android app: Compose UI |
| `backend/` | Kotlin/JVM local API, API Gateway HTTP API v2 Lambda handler, DynamoDB store |
| `ios/` | iOS app: Swift, later |
| `infra/` | Cloud resources: auth, database, deployment (CDK, later) |
| `design/assets/` | SVG icon masters; Android vector drawables are in `app/src/main/res/drawable` |

## Build

Run from the repository root:

```
.\gradlew.bat build                  # Windows: build, lint, and test everything
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :core:domain:test
.\gradlew.bat :backend:test
./gradlew build                      # macOS and Linux
```

Needs a JDK (21 or newer) and an Android SDK with platform 37.

## Local backend (books-only slice)

The backend is local-only in this slice: no `infra/`, no AWS deployment, and no
Cognito/auth yet. Identity is a dev stub: every request must send
`X-Dev-User-Id` (the app sends `alex`).

1. Start DynamoDB Local:

   ```
   docker run -d --name mediaclub-dynamodb -p 8000:8000 amazon/dynamodb-local
   ```

2. Seed the dev club `book-club` with members `alex`, `maya`, `sam` and the
   three seeded books (explicit dev-only seed; replaces existing rows for the
   club):

   ```
   .\gradlew.bat :backend:seedDevClub
   ```

3. Run the local HTTP server on port 8080 (auto-creates the on-demand table
   `MediaClub` if missing):

   ```
   .\gradlew.bat :backend:run
   ```

   Environment overrides: `DYNAMODB_ENDPOINT` (default `http://localhost:8000`),
   `AWS_REGION` (default `us-east-1`), `TABLE_NAME` (default `MediaClub`),
   `PORT` (default `8080`). Local dev uses dummy AWS credentials.

4. Install and launch the debug app. It talks to `http://10.0.2.2:8080` (host
   loopback from the emulator), so the local server must be running. Debug
   builds allow cleartext only to that host via a debug network security config
   and request Android 17's `ACCESS_LOCAL_NETWORK` runtime permission on first
   launch.

API (JSON, ISO-8601 UTC timestamps):

| Method | Path | Result |
| --- | --- | --- |
| GET | `/clubs/{clubId}/library` | `{ club, members, currentMemberId, books }` |
| POST | `/clubs/{clubId}/books` | 201, updated library snapshot |
| PUT | `/clubs/{clubId}/books/{bookId}/progress` | 200, updated library snapshot |
| POST | `/clubs/{clubId}/books/{bookId}/complete` | 200, updated library snapshot |

Errors return `{ "error": "..." }` with 400/401/403/404/409. Mutations write
member-owned participation rows plus the book's activity window (and a
completion-date row on complete) in one DynamoDB transaction with version
checks. Manual books store title/author/totals on the club item with no media
row (see `docs/decisions/0004-manual-book-storage.md`).

## Contributing

Read [AGENTS.md](AGENTS.md) before touching code, whether you are a person or an
agent. Build and test commands live there.

## Status

The books-only slice works end to end: the Android app persists the Club
Library, item detail, manual add book, progress updates, completion, and
new-read edits through the local backend API and DynamoDB Local. Auth/Cognito,
Hardcover metadata, other media types, ratings, answers, questions, meetings,
hide/skip, and voting UI are not implemented yet. Cloud infrastructure is a
later slice per `docs/decisions/0003-iac-cdk.md`.
