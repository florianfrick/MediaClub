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
        A4["Books library<br/>Hardcover add · pages/chapters progress · completion & reread · ratings · custom questions & answers · hide/skip · Ongoing vs Club Library"]
        A5["Meetings<br/>one-off · date-only · linked book · RSVP yes/no · month calendar · weekly/monthly series with start date + picker rotation"]
        A6["Platform<br/>CDK (DynamoDB, Lambda, HTTP API v2, Cognito, SSM) · 28 routes · local dev loop · CI · JVM + CDK tests"]
    end

    subgraph TODO["Still to do"]
        direction LR
        T1["Movies & TV shows<br/>media types · metadata provider (open question) · watched/season-episode progress · per-type filters & sorts"]
        T2["Book progress methods<br/>percent · audio position"]
        T3["Public clubs<br/>privacy settings · read-only public view"]
        T4["Member data self-service<br/>self-revoke item/club access · clear everything · view retained data after leaving"]
        T5["Notifications<br/>invites · meeting changes/reminders · your turn to pick · weekly digest"]
        T6["iOS client<br/>Swift app (placeholder only)"]
        T7["Release readiness<br/>Play signing · release config · Apple sign-in enablement"]
        T8["Future backlog<br/>public invite requests · Sheets backfill · global-question answer backfill · personal tracking · Wrapped-style analysis"]
    end

    subgraph TRACKS["Cross-cutting tracks"]
        direction LR
        X1["Theme / aesthetics<br/>default M3 template + dynamic color; needs brand/visual polish"]
        X2["Offline sync / caching<br/>network-only today; needs local cache and conflict handling"]
        X3["AI swarm testing<br/>not started; simulated multi-member activity"]
    end

    DONE --> TODO
    TRACKS -.-> TODO

    classDef done fill:#2e7d32,stroke:#1b5e20,color:#ffffff
    classDef todo fill:#6a1b9a,stroke:#4a148c,color:#ffffff
    classDef track fill:#1565c0,stroke:#0d47a1,color:#ffffff
    class A1,A2,A3,A4,A5,A6 done
    class T1,T2,T3,T4,T5,T6,T7,T8 todo
    class X1,X2,X3 track
```

## Achieved (functional)

- **Accounts & auth:** Cognito Managed Login via Custom Tabs/AppAuth, Google federation, email/password and username-or-email sign-in, secure token storage, sign-out.
- **Clubs:** create, invite links/codes, join, leave, My Clubs list; `PRIVATE`/`PUBLIC` privacy value stored and shown.
- **Governance:** unanimous voting proposals for delete item, delete question, kick member, revoke member data, delete club; change/withdraw/cancel votes; atomic backend effects.
- **Library (books):** Hardcover search/add, pages and chapters progress, completion and reread history, ratings, custom questions (club/item scope) and answers, hide/skip, missing-answer dot, Ongoing/Club Library filters, own progress on cards, progress-filled member rows.
- **Meetings:** one-off and date-only meetings, linked book/target date, strict yes/no RSVP, month calendar + selected-day agenda, weekly/monthly recurring series with start date, logical occurrence projection, picker rotation, edit/delete series.
- **Platform:** AWS CDK stack (DynamoDB, Lambda, HTTP API v2, Cognito, SSM SecureString secrets), 28 JWT-authorized routes, local backend + DynamoDB Local dev loop, in-memory fakes, JUnit/Jest tests, GitHub Actions CI, cloud deploy + emulator smoke verification, decision records `0001`–`0026`.

## Still to do (functional)

- [ ] **Movies & TV shows:** media types in domain/API/UI; choose metadata/artwork provider (DESIGN open question); movie watched/unwatched and show season/episode progress; skipping not offered for movies; Club Library separated/filtered/sorted by type.
- [ ] **Remaining book progress methods:** percent and audio position (pages and chapters exist today).
- [ ] **Public clubs:** privacy selection in create/settings; public read-only club view; invite required to join.
- [ ] **Member data self-service:** self-revoke an item's or the whole club's access (club view or personal view), clear everything on leaving, view retained personal data after leaving.
- [ ] **Notifications:** invite received/accepted, meeting scheduled/changed/cancelled/upcoming, "your turn to pick", new media/activity, completion/rating/question prompts, weekly digest; channels and preferences TBD.
- [ ] **iOS client:** Swift app; rules currently live in Kotlin `core/domain` and would be reimplemented or moved to Kotlin Multiplatform first.
- [ ] **Release readiness:** Play Store signing/upload, `verifyReleaseConfig` pass with production values, Apple sign-in enablement (optional IdP currently omitted).
- [ ] **Future backlog:** public invite requests (one email/day), Google Sheets club backfill, backfill answers for global questions, personal tracking outside a club, "Spotify Wrapped"-style club/individual analysis.

## Cross-cutting tracks

- **Theme / aesthetics:** today the app uses the default Material3 template palette plus Android 12+ dynamic color (`ui/theme/`), with icon masters in `design/assets/` and dark-mode screenshots. Still needs a real brand palette/typography, light/dark review, consistent spacing and components, motion, loading/empty/error state polish, accessibility (contrast, touch targets, content descriptions), and large-screen/tablet layouts.
- **Offline sync / caching:** not started. The app is network-only — `HttpClubRepository` fetches on demand into in-memory state (only auth tokens persist). Needs a local snapshot cache (Room/SQLite or file-based), offline reads, queued mutations with retry/backoff, conflict handling against backend `version`/`lastWriteAt`, and visible sync state.
- **AI swarm testing:** not started (listed in DESIGN Future as "AI-powered tests of multiple users simulating activity at the same time"). Needs a multi-agent harness that drives several simulated members concurrently through progress, votes, RSVPs, rotation, invites, and leave/rejoin, with invariant checks (single membership row, access/revocation rules, picker rotation, vote outcomes), flake detection, and CI/nightly runs against a disposable stack.

## Open decisions / design gaps

- **Q1:** no club-owner role conflicts with some data-model/relevance wording.
- **Q3:** "untracked shows blank, not 0%" in DESIGN vs own-card `0%` (decision `0025`).
- **Q4:** inactive non-kicked member's data revocation consent wording conflicts with decision `0001`.
- **Q8:** metadata/artwork provider for movies and TV is undecided.
- **Untouched items:** a book nobody has tracked/completed/rated has no eligible voters, so delete-item proposals stay pending — needs an owner decision.
- **Question scope:** media-type-specific question scope is deferred (decision `0020`).
