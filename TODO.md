# MediaClub — TODO & Roadmap

Owner-maintained status board. Agents must not update this file without explicit permission (see `AGENTS.md`).

## Status map

```mermaid
flowchart TB
    subgraph DONE["Achieved — shipped and deployed"]
        direction LR
        A1["Accounts & auth<br/>Cognito Managed Login · Google · email/password · username aliases · sign-out"]
        A2["Clubs<br/>create · invite links/codes · join · leave · My Clubs"]
        A3["Governance<br/>unanimous proposals: delete item/question · kick · revoke data · delete club"]
        A4["Library<br/>books via Hardcover · movies/TV via TMDB · progress (pages/chapters, watched, seasons/episodes) · completion & reread · ratings · like flag · custom questions & answers · hide/skip (books) · Ongoing vs Club Library"]
        A5["Meetings<br/>one-off · date-only · linked item · RSVP yes/no · month calendar · weekly/monthly series with start date + picker rotation"]
        A6["Member-owned data<br/>one row per user + canonical item · clubs read via membership permission edge · personal library · self-revoke/share · clear/delete · retained after leaving/rejoining"]
        A7["Platform<br/>CDK (DynamoDB, Lambda, HTTP API v2, Cognito, SSM) · 35 routes · local dev loop · CI · JVM + CDK tests · decisions 0001–0030"]
    end

    subgraph TODO["Still to do — ordered by dependency"]
        direction LR
        T1["1 · Finish core media rules<br/>movie/TV hide & skip · per-type filters & sorts · media-type question scope · remaining book methods (percent, audio position)"]
        T2["2 · Public clubs<br/>privacy selection · read-only public view"]
        T3["3 · Notifications<br/>invites · meeting changes/reminders · your turn to pick · weekly digest"]
        T4["4 · Release readiness<br/>Play signing · production config · Apple sign-in enablement"]
        T5["5 · iOS client<br/>Swift app (placeholder only)"]
        T6["Future backlog<br/>public invite requests · Sheets backfill · global-question answer backfill · Wrapped-style analysis"]
    end

    subgraph TRACKS["Cross-cutting tracks"]
        direction LR
        X1["UI/UX/aesthetics<br/>wait for T1: brand palette/typography · states · motion · accessibility · large screens"]
        X2["Offline sync / caching<br/>member-owned data is in place; needs local cache, queued mutations, conflict handling"]
        X3["AI swarm testing<br/>not started; simulated multi-member activity and invariants"]
    end

    DONE --> T1 --> T2 --> T3 --> T4 --> T5
    A6 -.-> X2
    T1 -.-> X1

    classDef done fill:#2e7d32,stroke:#1b5e20,color:#ffffff
    classDef todo fill:#6a1b9a,stroke:#4a148c,color:#ffffff
    classDef track fill:#1565c0,stroke:#0d47a1,color:#ffffff
    class A1,A2,A3,A4,A5,A6,A7 done
    class T1,T2,T3,T4,T5,T6 todo
    class X1,X2,X3 track
```

## Achieved (functional)

- **Accounts & auth:** Cognito Managed Login via Custom Tabs/AppAuth, Google federation, email/password and username-or-email sign-in, secure token storage, sign-out.
- **Clubs:** create, invite links/codes, join, leave, My Clubs list; `PRIVATE`/`PUBLIC` privacy value stored and shown.
- **Governance:** unanimous voting proposals for delete item, delete question, kick member, revoke member data, delete club; change/withdraw/cancel votes; atomic backend effects.
- **Library (books + movies/TV):** Hardcover book search/add and TMDB movie/TV search/add with attribution, pages/chapters progress for books, watched/unwatched for movies, seasons/episodes for shows, completion and reread history, ratings, binary like flag, custom questions (club/item scope) and answers, hide/skip (books), missing-answer dot, Ongoing/Club Library filters, own progress on cards, progress-filled member rows, heart indicators.
- **Meetings:** one-off and date-only meetings, linked item/target date, strict yes/no RSVP, month calendar + selected-day agenda, weekly/monthly recurring series with start date, logical occurrence projection, picker rotation, edit/delete series.
- **Member-owned data:** one member-owned row per user + canonical item, outside any club; clubs read it through the membership permission edge and never hold a copy; personal library across clubs, self-revoke from clubs, deliberate re-share, personal delete, clear-all, and retained data after leaving/rejoining; cloud-verified.
- **Platform:** AWS CDK stack (DynamoDB, Lambda, HTTP API v2, Cognito, SSM SecureString secrets), 35 JWT-authorized routes, local backend + DynamoDB Local dev loop, in-memory fakes, JUnit/Jest tests, GitHub Actions CI, cloud deploy + emulator smoke verification, decision records `0001`–`0030`.

## Still to do (functional)

Recommended order: **finish core media rules first**, then public clubs/notifications, then release readiness; UI/UX/aesthetics polish should wait until the remaining media rules settle.

- [ ] **Core media rules:** hide/skip semantics for movies/TV, per-type filters and sorts, media-type question scope; remaining book progress methods (percent and audio position).
- [ ] **Public clubs:** privacy selection in create/settings; public read-only club view; invite required to join.
- [ ] **Notifications:** in-app activity indicators, inbox, scheduled/changed/cancelled meeting notifications, per-kind notification preferences/defaults, transactional notification/outbox writes, FCM push delivery through the scheduled outbox worker, async large-club fan-out with chunked events/claim leases/idempotent expansion, dead-letter rows, and SNS-wired alarms are implemented (decisions 0038–0040). Still to do: upcoming reminders, "your turn to pick", completion/rating/question prompts, weekly digest, invite received via targeted invites, and migrating the Android FCM token flow to Firebase Installation ID registration when backend FID targeting is supported.
- [ ] **Release readiness:** Play Store signing/upload, production config/`verifyReleaseConfig`, Apple sign-in enablement (optional IdP currently omitted).
- [ ] **iOS client:** Swift app; rules currently live in Kotlin `core/domain` and would be reimplemented or moved to Kotlin Multiplatform first.
- [ ] **Future backlog:** public invite requests (one email/day), Google Sheets club backfill, backfill answers for global questions, "Spotify Wrapped"-style club/individual analysis.

## Cross-cutting tracks

- **UI/UX/aesthetics:** today the app uses the default Material3 template palette plus Android 12+ dynamic color (`ui/theme/`), with icon masters in `design/assets/` and dark-mode screenshots. Wait for the remaining core media rules before investing in brand palette/typography, light/dark review, spacing/components, motion, loading/empty/error states, accessibility, and large-screen layouts, because item and filter screens will change.
- **Offline sync / caching:** not started. The app is network-only — `HttpClubRepository` fetches on demand into in-memory state (only auth tokens persist). With the member-owned model in place, the next step is a local cache of the member's own data, queued mutations with retry/backoff, conflict handling against backend `version`/`lastWriteAt`, and visible sync state.
- **AI swarm testing:** not started (listed in DESIGN Future as "AI-powered tests of multiple users simulating activity at the same time"). Needs a multi-agent harness that drives several simulated members concurrently through progress, votes, RSVPs, rotation, invites, and leave/rejoin, with invariant checks (single membership row, access/revocation rules, picker rotation, vote outcomes), flake detection, and CI/nightly runs against a disposable stack.

## Open decisions / design gaps

- **Q1:** no club-owner role conflicts with some data-model/relevance wording.
- **Q3:** "untracked shows blank, not 0%" in DESIGN vs own-card `0%` (decision `0025`).
- **Q4:** inactive non-kicked member's data revocation consent wording conflicts with decision `0001`.
- **Untouched items:** a book nobody has tracked/completed/rated has no eligible voters, so delete-item proposals stay pending — needs an owner decision.
- **Question scope:** media-type-specific question scope is deferred (decision `0020`).
