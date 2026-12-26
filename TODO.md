# MediaClub — TODO & Roadmap

Status board updated by the owner and coding agents as work completes (see `AGENTS.md`).

## Status map

```mermaid
flowchart TB
    subgraph DONE["Achieved — shipped and deployed"]
        direction LR
        A1["Accounts & auth<br/>Cognito Managed Login · Google · email/password · username aliases · sign-out"]
        A2["Clubs<br/>create · owner + permissions · request/invite links (72h) · join requests · join · leave/transfer · My Clubs · private/public preview"]
        A3["Governance<br/>owner-approved proposals + direct actions: delete item/question/series · kick · revoke data · delete club"]
        A4["Library<br/>books via Hardcover (descriptions/genres) + Open Library chapter metadata · movies/TV via TMDB (overviews/genres) · progress (combined pages/chapters + translation, audio, watched, combined season/episode + metadata) · completion state & date · ratings · like flag · questions (club/media-type/item) & answers · hide/skip (skip books/shows) · Club Activity vs Club Archive filters/sorts/search"]
        A5["Meetings<br/>one-off · date-only · linked item · RSVP yes/no · month calendar · weekly/monthly series with start date + picker rotation"]
        A6["Member-owned data<br/>one row per user + canonical item · clubs read via membership permission edge · personal library · self-revoke/share · clear/delete · retained after leaving/rejoining"]
        A7["Notifications<br/>inbox/activity indicators · preferences & defaults · one answers-updated notification per item · transactional outbox · FCM FID worker · large-club fan-out · dead-letter rows · alarms"]
        A8["Platform<br/>CDK (DynamoDB, Lambda, HTTP API v2, Cognito, SSM) · 61 JWT routes + 1 public route · local dev loop · CI · JVM/CDK/Compose tests · cloud deploy + smoke verification · finalized DESIGN/API/ARCHITECTURE docs"]
    end

    subgraph TODO["Still to do — ordered by dependency"]
        direction LR
        T2["1 · Notification & product follow-ups<br/>targeted invites (deferred) · push RSVP actions (deferred)"]
        T3["2 · Release readiness<br/>Play listing/upload (AAB) · production config · Apple sign-in enablement"]
        T4["3 · iOS client<br/>Swift app (placeholder only)"]
        T5["Future backlog<br/>personal tracking · Sheets backfill · question backfill · Wrapped-style analysis · optional goal-date UI"]
    end

    subgraph TRACKS["Cross-cutting tracks"]
        direction LR
        X1["UI/UX/aesthetics<br/>brand palette/typography · states · motion · accessibility · large screens"]
        X2["Offline sync / caching<br/>read cache shipped · queued mutations · conflict handling · sync status"]
        X3["AI swarm testing<br/>not started; simulated multi-member activity and invariants"]
    end

    DONE --> T2 --> T3 --> T4 --> T5
    A6 -.-> X2

    classDef done fill:#2e7d32,stroke:#1b5e20,color:#ffffff
    classDef todo fill:#6a1b9a,stroke:#4a148c,color:#ffffff
    classDef track fill:#1565c0,stroke:#0d47a1,color:#ffffff
    class A1,A2,A3,A4,A5,A6,A7,A8 done
    class T2,T3,T4,T5 todo
    class X1,X2,X3 track
```

## Achieved (functional)

- **Accounts & auth:** Cognito Managed Login via Custom Tabs/AppAuth, Google federation, email/password and username-or-email sign-in, secure token storage, sign-out.
- **Clubs:** create with a single owner (creator), ownership transfer, owner-leave with active replacement owner, non-owner action/link permissions (`OFF`/`PROPOSE`/`DIRECT`, `NONE`/`REQUEST`/`INVITE`), request links and auto-join invite links expiring after 72 hours, owner-only join-request queue with approve/reject and 7-day rejected retry cooldown, join, leave, My Clubs list; `PRIVATE`/`PUBLIC` privacy selection and read-only pre-auth public invite preview (private links expose no club data; public preview omits proposals).
- **Governance:** owner-approved pending proposals for non-owner `PROPOSE` requests and immediately recorded `APPROVED` direct actions for delete item, delete question (including the built-in default via archived tombstone), delete regular meeting/series, kick member, revoke member data, and delete club; non-owner proposals visible only to creator and owner; creator cancel; atomic backend effects; no member voting.
- **Library (books + movies/TV):** Hardcover book search/add with descriptions and genres plus best-effort Open Library chapter metadata (count and optional page-start breakdown) auto-filled on add; TMDB movie/TV search/add with attribution, overviews, and genres; book progress by combined pages/chapters (auto-translated with a valid breakdown), audio (seconds; percent intentionally not a backend method), movie watched/unwatched, combined TV season/episode progress with TMDB season/episode metadata; completion state and date, ratings, binary like flag, custom questions (club-wide/media-type/item) and answers (including deletable built-in default question with tombstone), hide/skip (skip applies to books/shows, not movies), missing-answer dot, auto-start on item add, Club Activity reading-activity view with time-range (1d/3d/7d default/1mo/6mo/1yr/all time) and active-member dropdown filters (progress/completion-only member timestamps with capped embedded history, no club-item activity window), Club Archive filters/sorts/search, own progress/heart/rating controls on cards, progress-filled member rows.
- **Meetings:** one-off and date-only meetings, linked item/target date, strict yes/no RSVP, month calendar + selected-day agenda, weekly/monthly recurring series with start date, logical occurrence projection, picker rotation, edit/delete series.
- **Member-owned data:** one member-owned row per user + canonical item, outside any club; clubs read it through the membership permission edge and never hold a copy; full personal library with its own Activity/Archive/Charts tabs, add/progress/completion/rating/like/skip controls, personal item detail with single-item revoke/delete, bulk clear/delete in Home settings, self-revoke from clubs, deliberate re-share, and retained data after leaving/rejoining; cloud-verified.
- **Notifications:** in-app notification rows and activity indicators, inbox/read state, per-kind preferences and defaults, meeting/item/member event kinds (including one `ANSWERS_UPDATED` notification per item for changed answers via the batch answers route), actionable `JOIN_REQUESTED`, `JOIN_REQUEST_APPROVED`, `JOIN_REQUEST_REJECTED`, and `PROPOSAL_SUBMITTED` notices, scheduled personal meeting reminders, "your turn to pick" notifications, and post-completion follow-up prompts, transactional notification/outbox writes with deduplicated scheduled sends, scheduled FCM HTTP v1 push worker targeting Firebase Installation IDs (FIDs) with retries/backoff/dead-letter rows, large-club chunked fan-out with claim leases, and SNS-wired alarms.
- **Platform:** AWS CDK stack (DynamoDB, Lambda, HTTP API v2, Cognito, SSM SecureString secrets), 61 JWT-authorized routes plus one public invite-preview route, local backend + DynamoDB Local dev loop, in-memory fakes, JUnit/Jest/Compose tests, GitHub Actions CI, cloud deploy + emulator smoke verification, and finalized `DESIGN.md` / `API.md` / `ARCHITECTURE.md` docs.

## Still to do (functional)

Core media rules, public clubs, and notifications foundations are in place. Recommended next focus: release readiness, remaining notification/action follow-ups, and the offline-sync/UI tracks.

- [x] **Notification follow-ups:** upcoming meeting reminders, "your turn to pick", and post-completion rating/question follow-up prompts. (Weekly digest was dropped in the Dec. 20 design finalization.)
- [x] **Ownership redesign (2026-12-21):** single club owner with transfer and owner-leave replacement; non-owner action permissions `OFF`/`PROPOSE`/`DIRECT` (default `PROPOSE`) and link permission `NONE`/`REQUEST`/`INVITE` (default `REQUEST`); request-only links with one join-request row per user+club, owner approve/reject queue, and 7-day rejected-request retry; 72-hour request/auto-join links; private-club link data privacy; public preview omits proposals; owner approval replaces member voting while direct actions are recorded `APPROVED`; new actionable notification kinds default on; `lastWriteAt` timestamps retained without 90-day voter pruning.
- [ ] **Notification/action follow-ups:** invite received via targeted invites (deferred; needs a targeted-invite flow), and Yes/No push RSVP action buttons without opening the app (deferred). (Android push now registers Firebase Installation IDs (FIDs) and sends with FCM HTTP v1 `fid` targets.)
- [x] **Design follow-ups:** delete-completion-date undo control/route; explicit "completed before joining" action; hide former (`LEFT`/`KICKED`) participants in Club Activity; direct delete for untouched items with no eligible voters instead of a stuck proposal. (Persistent unhide already ships via the hidden item’s “Show in Club Activity” action.)
- [x] **Destructive action follow-ups (2026-12-23):** regular-meeting deletion (`DELETE_SERIES` permission/proposal and settings UI) and built-in default-question deletion through `DELETE_QUESTION` (archived tombstone row; omitted from library/public previews, answer routes `404`, old answers ignored); `DELETE_QUESTION` and `DELETE_SERIES` both use the shared settings permission gating.
- [x] **Accessibility pass (2026-12-25):** WCAG-guarded Editorial Paper/Carbon Forest palettes (4.5:1 text, 3:1 option outlines, no reduced-alpha meaningful text), labeled Switch semantics and 48dp touch targets, single-line top-bar titles, flow-wrapped filter/action rows for 2.0x font scale, shared Compose accessibility audit on the 21-screen visual tour, `AccessibilityTest`, `PaletteContrastTest`, and a default `phone_maxfont_api34` (2.0x font) device-matrix profile. Remaining manual check: real-device TalkBack/Accessibility Scanner walkthrough.
- [ ] **Release readiness:** Play Store listing/upload setup (AAB, Play Console account/compliance/listing, upload-key/Play App Signing; new personal accounts also need the 12-tester/14-day closed test and production-access review), production config, and Apple sign-in enablement (optional IdP currently omitted). The signed APK release workflow, `mediaclub-release.jks`, and git-ignored `keystore.properties` are in place; current releases are side-loaded from GitHub Releases and Play Store publishing is not configured yet. The My Clubs screen shows the app version in its bottom-right corner.
- [ ] **iOS client:** Swift app; rules currently live in Kotlin `core/domain` and would be reimplemented or moved to Kotlin Multiplatform first.
- [ ] **Future backlog:** personal tracking outside clubs, Google Sheets club backfill, backfill answers for club-wide questions, "Spotify Wrapped"-style club/individual analysis, optional goal-date-specific meeting UI, and AI swarm concurrency tests.

## Cross-cutting tracks

- **UI/UX/aesthetics:** Editorial paper light + Carbon Forest dark theme foundation and first full visual pass are in place (`ui/theme/`: fixed brand palettes with sage-green-leading dark mode, serif/sans typography, shapes, themed system-bar icons, brand window backgrounds; shared primitives in `ui/components/`). Applied across Library/Club Activity, Item detail (progress card with confirm-first heart/rating, slider/exact progress dialogs, no FABs), Club Archive, Meetings/editor, Club settings, Clubs, Notifications/preferences, Public club, My Library, and Sign in/username. Remaining: states, motion, large-screen layouts, and manual real-device TalkBack/Accessibility Scanner checks (automated labels, touch bounds, Switch semantics, contrast, and 2.0x font layouts are covered). Icon masters live in `design/assets/`.
- **Scheduled notification sweep (done 2026-12-21):** the sweep moved off the minute worker onto its own `mediaclub-scheduled-notifications` Lambda on a 15-minute schedule and reads the club list from `PK = CLUB_INDEX` instead of scanning the table, so push delivery keeps its one-minute latency. Remaining scale step (deferred, not needed at current size): due-work schedule rows keyed by due time so the sweep only loads clubs with due work.
- **Offline sync / caching:** read-only local snapshot cache shipped 2026-12-22 and expanded 2026-12-23 — `SharedPrefsSnapshotCache` caches the per-user clubs list, each club library, default meetings, the last calendar-range meetings response (exact bounds), proposals, join requests, personal library, notifications inbox, and notification preferences; repositories render cached data immediately before background revalidation, write through on successful reads/mutations, clear invalid or revoked snapshots appropriately, and sign-out clears the cache (see `docs/ARCHITECTURE.md`). Still not started: queued mutations with retry/backoff, conflict handling against backend `version`/`lastWriteAt`, and visible offline/sync state. Public invite previews and search results are intentionally not cached.
- **AI swarm testing:** not started (listed in DESIGN Future as "AI-powered tests of multiple users simulating activity at the same time"). Needs a multi-agent harness that drives several simulated members concurrently through progress, proposals/owner approvals, RSVPs, rotation, invites/join requests, and leave/rejoin, with invariant checks (single membership row, owner protection and permissions, access/revocation rules, picker rotation, proposal outcomes), flake detection, and CI/nightly runs against a disposable stack.

## Open decisions / design gaps

- **Design finalized (2026-12-20; ownership/join-request update 2026-12-21):** `docs/DESIGN.md` was reconciled with the owner’s decisions; old decision records were folded into `DESIGN.md`, `API.md`, and `ARCHITECTURE.md` and removed from the active reading path. Earlier open items (no-owner wording, 90-day vs. former-member writes, revocation consent, untouched-item deletion, percent progress) and the ownership/permissions/request-link redesign are resolved there; remaining implementation gaps are listed under *Still to do* above.
