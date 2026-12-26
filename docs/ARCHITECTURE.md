# Architecture and technical invariants

Current technical constraints and shipped conventions for MediaClub. Product and
domain behavior lives in `docs/DESIGN.md`; the HTTP contract lives in
`docs/API.md`. This file replaces the former `docs/decisions/` records; git
history preserves the historical “why” for superseded choices.

## Stack and cost boundary

- **AWS backend, low traffic, $0–2/month target:** DynamoDB on-demand (no SQL,
  no provisioned capacity), API Gateway HTTP API v2, Java 21 Lambdas, Amazon
  Cognito, SSM Parameter Store `SecureString` secrets, and SNS/CloudWatch alarms.
- **Infrastructure as code:** AWS CDK v2 with TypeScript in `infra/`. Provision
  AWS resources through the stack; no console/CLI drift, hand-written
  CloudFormation/SAM, or Terraform. Secrets are never written into CDK source,
  context, template literals, stack outputs, or logs.
- **Clients:** Android talks only to the HTTP API and never to DynamoDB. Backend
  and Android share pure rules from `:core:domain`.
- **DynamoDB discipline:** one table, composite keys for uniqueness, optimistic
  `version` attributes, conditional expressions, and `TransactWriteItems` for
  atomic multi-item changes. No GSIs are added. Integrity and access rules live
  in the shared Kotlin domain/API layer and tests, not database features.
- **Current key layout:**
  - `PK = CLUB#<clubId>`: `META` (name, privacy, ownerId, permissions),
    `MEMBER#<memberId>`, `BOOK#<bookId>`, `MEETING#<meetingId>`,
    `RSVP#<meetingId>#<memberId>`, `SERIES#<seriesId>`,
    `PROPOSAL#<proposalId>`, `QUESTION#<questionId>`, and
    `JOIN_REQUEST#<userId>` (one row per user + club; versioned status
    `PENDING`/`APPROVED`/`REJECTED`, requested/decided timestamps, decider).
  - `PK = MEDIA#<provider>:<providerId>`, `SK = META`: shared catalogue row.
  - `PK = USER#<userId>`: `MEMBERSHIP#<clubId>`, `ITEM#<mediaId>` (including
    its first-tracked `createdAt` and optional personal book
    `totalChaptersOverride`), `NOTIFICATION#<createdAt>#<id>` (or
    `NOTIFICATION#SCHEDULED#<dedupeKey>` for scheduled system notifications),
    `NOTIFICATION_PREFS`, `DEVICE#<fid>`.
  - `PK = INVITE#<code>`, `SK = META`.
  - `PK = OUTBOX`, `SK = PUSH#<eligibleEpochMillisPadded>#<outboxId>`;
    `PK = PUSH_FAILURE`, `SK = FAILED#<outboxId>`.
  - `PK = NOTIFICATION_FANOUT`, `SK = FANOUT#<id>`;
    `PK = DEVICE#<fid>`, `SK = META` (device FID owner).
  - `PK = CLUB_INDEX`, `SK = CLUB#<clubId>`: club registry row written and
    deleted with the club `META` row in the same transaction, so the scheduled
    sweep lists clubs with one query instead of a table scan.
- **Club deletion:** `DELETE_CLUB` deletes the club `META` row atomically as the
  route gate, then best-effort removes other club-owned rows, join requests,
  proposals, and invites. It retains `MEMBER#` and `RSVP#` rows, member-owned
  `USER#` rows, and shared `MEDIA#` rows.
- **Links and ownership writes:** invites live at `PK = INVITE#<code>, SK = META`
  with kind (`REQUEST`/`INVITE`) and a 72-hour expiry. Ownership transfer,
  owner leave with replacement owner, join-request decisions, and permissions
  updates are conditional transactions that record the acting member's
  `lastWriteAt`. An auto-join invite clears the user's pending join request in
  the same transaction.
- **Series deletion governance:** `deleteSeries` is the sixth non-owner action
  permission, persisted as `permDeleteSeries` on `META` (missing reads as
  `PROPOSE`); `PUT /permissions` requires all six action fields plus
  `linkPermission`. `DELETE /clubs/{id}/series/{id}` requires the owner or
  `deleteSeries == DIRECT`; `DELETE_SERIES` proposals target `targetId = seriesId`
  and apply `DeleteSeriesEffect` (conditional series delete, future stored
  occurrences, RSVPs, and `MEETING_CANCELLED` notification writes) atomically
  with proposal creation (owner/`DIRECT`) or approval. Club settings exposes the
  permission row, lists regular meetings with recurrence/time summary, edits
  series via the shared compact dialog, and owns Delete/Propose delete (hidden
  for non-owner `OFF`); Meetings regular-meeting rows only edit.
- **Default question tombstone:** the built-in `default-one-word-review`
  question is projected (never stored) unless an archived
  `QUESTION#default-one-word-review` tombstone row exists. `DELETE_QUESTION`
  (direct or approved proposal) writes that tombstone atomically; library/public
  question DTOs and the scheduled follow-up sweep prepend the default only when
  no tombstone exists; answer routes resolve the default through the active
  question list and return `404` once deleted. Client/domain layers no longer
  synthesize the default (`ClubJsonParsing`, `ClubRepository`,
  `Questions.applicable`), so old answers on member rows are ignored rather
  than resurrecting the question.
- **Pre-release data:** legacy/dev rows are disposable; no migrations are written
  for old per-club `PARTICIPATION#` rows, legacy `COMPLETION#` rows, or
  superseded fields.

## Identity, auth, and Android client

- **Cognito pool:** Essentials tier with Managed Login. Alias-mode sign-in
  (`AliasAttributes: [email, preferred_username]`), case-insensitive email and
  username aliases, required auto-verified mutable email, optional mutable
  `preferred_username`. Direct email/password signup/sign-in is enabled alongside
  Google (and optional Apple) federation. Password policy: minimum 8 chars with
  lowercase, uppercase, and digit; no required symbol, no MFA, no SES sender
  customization, no custom password storage.
- **User pool replacement caveat:** alias settings and required schema
  attributes are immutable; changing them requires a new pool. The pool construct
  id is `UserPoolV2` and pools are retained (`RemovalPolicy.RETAIN`); deploy a
  replacement with a new `cognitoDomainPrefix` and remove the old pool manually.
  `ManagedLoginBranding` with `UseCognitoProvidedValues: true` must be attached
  to the app client or Managed Login says “Login pages unavailable”.
- **Android OAuth client:** public client (no secret), authorization-code + PKCE
  only, scopes `openid email profile aws.cognito.signin.user.admin` (admin scope
  enables saving `preferred_username`), redirect/logout
  `com.flo.mediaclub://callback`. Users choose a username after first sign-in if
  `preferred_username` is missing; username is a sign-in alias and preferred
  display name. Rules in `core/domain/Username.kt` (3–30 chars, letters/digits/
  `. _ -`, start/end alphanumeric).
- **IdP secrets and optional Apple:** Google is always required; Apple
  (`appleClientId`, `appleTeamId`, `appleKeyId` + `/mediaclub/apple/private-key`)
  is all-or-nothing and optional per deployment. A deploy-time inline Node.js
  Lambda (`mediaclub-idp-config`) backs one
  `Custom::CognitoIdentityProvider` per configured IdP: it reads SSM SecureString
  parameters with decryption using the configured parameter names/versions
  (`googleClientSecretVersion` / `applePrivateKeyVersion`, default `1`) and
  upserts/deletes the Cognito IdP. The template carries only non-secret IDs and
  SSM parameter names/versions; secrets never appear in responses or logs. The
  role grants `ssm:GetParameter` only on configured parameter ARNs,
  `kms:Decrypt` via the SSM service condition, and Cognito IdP mutations only on
  the current user pool. Rotation requires changing the SSM parameter version
  and updating the stack. The Android app client depends on the IdP custom
  resources so providers exist first.
- **Transport identity:** API Gateway HTTP API uses a Cognito JWT authorizer;
  the Lambda resolves `sub` from
  `requestContext.authorizer.jwt.claims.sub` and never reads `X-Dev-User-Id`.
  Only the local JDK server resolves `X-Dev-User-Id` as a dev stub. Missing
  identity is `401`. The local seed supports `DEV_SEED_MEMBER_IDS` remapping and
  `DEV_SEED_TARGET=local|aws`; only the seeder reads those variables.
- **Android AppAuth/token handling:** AppAuth + Custom Tabs; persist AppAuth
  `AuthState` JSON (access, refresh, ID tokens and responses) in app-private
  SharedPreferences `mediaclub_auth`. Tokens are not copied into the Keystore;
  `mediaclub_auth.xml` and `mediaclub_cache.xml` are excluded from Auto Backup
  and device-to-device transfer.
  Send `Authorization: Bearer <token>`; on `401` force one refresh/retry, then
  clear state and return to sign-in. Transient token-refresh failures (AppAuth
  general/network errors) keep the stored session and cached snapshots and
  surface a connection error; only an OAuth token/authorization rejection
  clears state and returns to sign-in. Sign-out clears local state and
  best-effort opens the Cognito logout endpoint. `SharedPrefsTokenStore`
  discards a stored session issued by a different app client id. Never log
  tokens or store them world-readably.
- **Local snapshot cache:** App-private SharedPreferences `mediaclub_cache`
  (`SharedPrefsSnapshotCache`, schema-tagged keys) store the last successful
  responses for `GET /clubs`, each club library, default meetings, the last
  calendar-range meetings response keyed by exact `from`/`to` bounds, proposals,
  join requests, the personal library, notifications inbox, and notification
  preferences, all scoped by `ApiAuth.cacheOwnerId` (`dev:<userId>` in local
  dev, `cognito:<sub>` from the ID token in real auth).
  `HttpClubsRepository`, `HttpClubRepository`, `HttpPersonalLibraryRepository`,
  and `HttpNotificationsRepository` synchronously apply cached snapshots before
  calling `refresh()`, so the UI renders saved data immediately and revalidates
  in the background. Successful reads and mutations write through to the cache;
  a mutation that changes meetings updates its active meetings cache flavor and
  drops the other flavor, club library mutations drop the cached personal
  library, personal library revoke/share/clear mutations drop cached per-club
  snapshots, and approved meeting-affecting proposals or direct item deletion
  drop cached meetings. Malformed cached JSON is removed and ignored; stale
  in-flight responses cannot overwrite newer mutations for meetings, proposals,
  join requests, personal library, or notifications (and library mutations
  prevent an in-flight refresh response from overwriting them). A `403`/`404`
  library revalidation removes all cached club snapshots and the cached clubs
  entry and clears all club state; meetings/proposals/join-request `403`/`404`
  responses drop their respective cached snapshot and in-memory state;
  personal-library `403`/`404` does the same and leaving or deleting a club
  clears all club caches; ownership transfer drops cached join requests; and
  sign-out clears the whole cache. Repositories capture `SnapshotCache.generation`
  and stop writing after a `clear()`, so responses that were in flight during
  sign-out cannot repopulate the cache. Club privacy/permission/ownership updates
  refresh cached club metadata.
  The cache is read-only UI state: all mutations still require a successful
  server response and there is no offline mutation queue or conflict handling
  yet. The cache schema tag is `v2` (bumped for the `createdAt` /
  `lastReadingActivityAt` library payload replacing the old item `activity`
  window). Public invite previews and search results are intentionally not
  cached.
- **Build config:** API base URL, Cognito domain, client ID, redirect URI, club
  ID, dev auth mode come from Gradle properties/env. Debug defaults to the local
  dev path and can opt into Cognito; release is always Cognito, requires HTTPS,
  disables cleartext, never sends the dev header. Release signing reads
  `mediaclub.releaseStoreFile`, `mediaclub.releaseStorePassword`,
  `mediaclub.releaseKeyAlias`, and `mediaclub.releaseKeyPassword` from Gradle
  properties/env (`MEDIACLUB_RELEASE_*`) or a git-ignored root
  `keystore.properties`; no key material is committed. `:app:verifyReleaseConfig`
  checks the API/Cognito/signing config, and `RELEASE.md` documents version
  bumps, signed builds, and phone installation. The app shows its
  `versionName`/`versionCode` in the bottom-right corner of My Clubs. An
  unconfigured release build still compiles and shows a configuration error at
  sign-in.

## Lambda packaging, deployment, and secrets

- **HTTP API invoke permission:** all HTTP API routes share one API-scoped
  `AWS::Lambda::Permission` (`scopePermissionToRoute: false` in CDK, source ARN
  `*/*/*`) so route growth does not exceed Lambda's 20 KB function policy limit.
- **Lambda artifact:** `:backend:buildLambdaArtifact` stages an unpacked directory
  at `backend/build/lambda/` with runtime classes at the root and dependency jars
  under `lib/` (including `:core:domain`) using a plain Gradle `Sync` task. CDK
  points at the directory and asserts the layout (no nested zip, required handler
  classes, jars under `lib/`). Do not add fat-jar/Shadow plugins or nest a zip.
  Handlers: `com.flo.mediaclub.backend.ApiGatewayHandler`,
  `com.flo.mediaclub.backend.PushOutboxHandler`, and
  `com.flo.mediaclub.backend.ScheduledNotificationHandler` on Java 21.
- **Runtime config:** `TABLE_NAME` and `MEDIACLUB_REGION` are Lambda env vars.
  `DYNAMODB_ENDPOINT` is absent in deployed Lambda and ignored by
  `BackendConfig.fromEnv(localDefaults = false)`; only local runs override the
  endpoint with dummy credentials.
- **Secret handling:** API tokens are referenced by SSM parameter name
  (`HARDCOVER_API_TOKEN_PARAMETER`, `TMDB_API_TOKEN_PARAMETER`,
  `FIREBASE_SERVICE_ACCOUNT_PARAMETER`), never passed as values. Local dev reads
  `HARDCOVER_API_TOKEN` / `TMDB_API_TOKEN` from env or git-ignored `.env`; the
  deployed Lambda reads SSM SecureStrings with decryption, cached per process.
  Provider failures map to `503` (unavailable/rate-limited/not configured) or
  `502` (invalid response/rejected credentials).
- **Deploy verification:** stage the artifact, synth, ask the owner before
  deploy, build/install the cloud-configured debug APK, run scripted lambda smoke
  (`node scripts/smoke.mjs ... --target lambda`) and check deployed-path UI/auth.
  Local DynamoDB Local + dev header is optional and disposable; automated tests
  use in-memory fakes.

## Metadata providers and shared catalogue

- **Shared catalogue:** `media` rows are written only by the backend from
  metadata providers; members never author catalogue metadata, and there is no
  manual/provider-less title entry. Deterministic ids:
  `hardcover:<id>`, `tmdb_movie:<id>`, `tmdb_tv:<id>`; club item ids
  `book-hardcover-<id>`, `movie-tmdb-<id>`, `tv-tmdb-<id>`. Store provider URLs,
  never image files. Re-adding the same provider title to a club is idempotent
  (`201`/`200`).
- **Hardcover books:** Hardcover-only search and metadata fetch (title, authors,
  cover, pages, audio duration, release year, description, genres, ISBNs, and
  the book `rating` (0–5) + `ratings_count`, normalized to 0–10 tenths on the
  shared row).
  Shared `MEDIA#hardcover:<id>` rows are reused directly when present without
  calling Hardcover/Open Library; a manual `totalChapters` club-item override
  wins over automatic metadata. Provider genres are trimmed, deduplicated
  case-insensitively in first-seen order, and capped at 3 for both Hardcover
  and TMDB metadata. Offline `:backend:backfillGenres` fills missing genres
  from Hardcover/TMDB and normalizes legacy over-cap rows in place without
  touching club or member data.
- **Open Library chapter metadata:** best-effort, tokenless Books API lookup on
  first shared media creation tries ISBN-13 then ISBN-10. When neither yields a
  table of contents and title/author metadata is available, it falls back to a
  bounded Open Library title/author search (one search plus at most two batched
  edition-detail requests, exact normalized title match only). Parse chapter
  markers (including combined TOC title lists separated by dashes) and optional
  strictly increasing page starts, accept `pagenum`/`page` and
  `number_of_pages`/`pagination` variants, require at least two chapters, and
  scale page starts to Hardcover `totalPages` when needed; failures or missing
  TOC data leave metadata unset and never fail the add. Offline `:backend:backfillChapters`
  uses the same title/author-aware lookup and upgrades existing rows without
  request-path migration.
- **TMDB movies/TV:** server-side provider for search and metadata (poster,
  release year, overview, genres, TV season/episode counts, and
  `vote_average`/`vote_count` normalized to 0–10 tenths on the shared row;
  genres capped at 3 like Hardcover). Missing, non-finite, out-of-range, or
  zero-count provider ratings are stored as null. TMDB movie/TV ids keep type prefixes because id spaces
  overlap. Enforce the six-month metadata cache limit: fresh shared rows are
  reused; stale rows refetch and replace.
  TMDB is used non-commercially with the required attribution and logo shown
  once in the Home settings menu; commercial use needs a separate agreement.

## Member-owned data and sharing invariants

- **One copy:** progress/totals/method, single completion state and optional
  `completedAt`, rating, liked, hidden/skipped, answers, and per-item share
  flags live in `USER#<userId>/ITEM#<mediaId>`, never copied into clubs. There
  is one current completion per member + item and no completion-history rows;
  "completed before joining" sets `completed` with a null `completedAt`.
  Clearing a completion (reset progress, lowering below 100%, movie unwatch)
  clears rating, liked, and answers; the app confirms first when that data
  exists. Completed items cannot be skipped, and completion/tracked progress
  clears `skipped`. RSVPs are one per member and club-scoped meeting in the club
  partition (member-only writes, club-readable).
- **Access flags:** whole-member `clubDataHiddenAt` (owner-approved or direct
  `REVOKE_MEMBER_DATA` revocation) and `memberDeletedAt` (personal clear-all)
  live on memberships; per-item `clubDeletedAt` / `personalDeletedAt` live on
  the member item row.
  `Access.clubCanRead` gates every club read; the owner always sees their own
  data unless personally deleted. A club never gets a copy; self-revoke/delete
  affects the owner row.
- **Sharing/archiving:** “shares data” means row exists, club can read it, and
  it has progress/completion/reading timestamp or history/rating/liked/
  answers/skipped. A private hide-only
  row does not count. After self-revoke, personal delete, clear-all, or an
  owner-approved/direct `REVOKE_MEMBER_DATA`, archive items where the caller/target was the
  only sharing member and cascade stored linked meetings/RSVPs. `share` clears
  per-item `clubDeletedAt` and whole-member revocation flags; archived club items
  are never unarchived. Rejoining reactivates the same membership row and
  preserves revocation flags.
- **Personal library routes:** `GET /me/library` plus `POST /me/books`,
  `POST /me/media`, `PUT /me/items/{mediaId}/progress`,
  `POST /me/items/{mediaId}/complete`, `PUT /me/items/{mediaId}/rating`,
  `PUT /me/items/{mediaId}/liked`, `PUT /me/items/{mediaId}/hidden`, and
  `PUT /me/items/{mediaId}/skipped` use the same member-owned row and
  validation/domain rules as club actions, without a club context or
  notifications. `ClubStore.upsertMemberItem` writes the row conditionally,
  preserves its `createdAt` and chapter override, clears whole-member
  `memberDeletedAt` flags so fresh data becomes club-readable, and throws
  `MemberDataConflictException` on version races. Personal search reuses the
  same `/books/search` and `/media/search` routes, whose candidates now include
  `providerRating`/`providerRatingCount`; personal responses also include the
  shared provider rating and `createdAt`.
- **Atomic writes:** club actions update the member item row (including
  `lastReadingActivityAt` and capped reading history for progress clears and
  completions), membership `lastWriteAt`, and notifications/outbox in one
  transaction where applicable. Progress-update/clear and completion record
  reading activity; rating, like, answers, hide/skip, meeting scheduling, and
  item creation never write a club-item activity window (there is none), and
  `complete-before-joining` records no new reading event.
  Adding a club item writes the adder's starter member-owned row (tracked 0%
  from metadata totals, or untracked reading activity when no positive total
  exists) in the same transaction when the member has no existing row for that
  canonical media; an existing member item row is never overwritten. A
  member-data write after `clear PERSONAL`
  clears `memberDeletedAt` on the caller's memberships atomically, so fresh data
  becomes club-readable; deleted rows are never restored. Whole-member
  clear-all is a single transaction (bounded by DynamoDB's 100-item limit).
  Reading history is embedded as compact strings on the existing member item
  row (capped at 2,000 newest events), so personal delete/clear-all needs no
  cascade rows and the library response exposes only `lastReadingActivityAt`,
  never history.

## Notifications, push outbox, and fan-out

- **Rows:** notification rows live per user (`NOTIFICATION#`), preferences per
  user (`NOTIFICATION_PREFS`), device FIDs per user (`DEVICE#`) plus a global
  owner row (`DEVICE#<fid>/META`) so a FID moves to the newest signed-in
  member. Notification rows store ids/kinds/times/optional item or meeting ids;
  names/titles/meeting times are resolved when read, not copied (a non-member
  join requester's name resolves from the club's `JOIN_REQUEST#<userId>` row).
  Scheduled system rows use `actorId = "system"` and a deterministic
  `NOTIFICATION#SCHEDULED#<dedupeKey>` sort key; projected series occurrence
  times resolve from the deterministic occurrence id without materializing a
  meeting row.
- **Scheduled sweep:** `mediaclub-scheduled-notifications` runs every 15
  minutes (60-second timeout) and reads the club list from `PK = CLUB_INDEX`
  instead of scanning the table, then loads each club partition and runs the
  scheduled notification processor: 24-hour meeting
  reminders for active members without an RSVP, 24-hour picker notifications for
  the assigned picker of recurring occurrences, and 24-hour post-completion
  follow-ups for opted-in active members with missing rating or unanswered
  applicable questions. Reminder timing is therefore accurate to the 15-minute
  tick. Each notification and its push outbox row are written
  atomically under the dedupe key, so repeated or overlapping sweeps cannot
  duplicate them.
- **Atomic emission and fan-out:** notification rows and push outbox rows are
  written in the primary action transaction after preference filtering. Up to 35
  recipients are inline (or fewer to fit DynamoDB's 100-item transaction limit);
  remaining recipients become chunked fan-out event rows (≤500 recipient ids per
  row) expanded by the scheduled worker. Fans out with deterministic keys,
  `BatchWriteItem` batches of 25 with `UnprocessedItems` retries, preserving
  existing read state/outbox bookkeeping, then deletes the chunk. The worker
  claims fan-out chunks and outbox rows with 2-minute leases; expansion/claim
  state prevents overlapping workers from duplicating work, and expired claims
  are retried. If the primary action rolls back, no notification/push work
  exists.
- **Outbox delivery:** `mediaclub-push-outbox` runs every minute (60-second
  timeout), expands fan-out chunks and loads due rows from the key range
  (no sweep work, keeping transactional push latency at one minute), sends
  FCM HTTP v1 using a service-account OAuth2 JWT from SSM (no Firebase Admin
  SDK dependency), targeting registered Firebase Installation IDs (the `fid`
  field instead of the deprecated registration-token field), and
  tracks `deliveredTokens` across multiple devices to avoid re-sending after
  partial failure. Bounded concurrency 4. Retry transient failures with
  exponential backoff up to 5 attempts; fifth failure records a
  `PUSH_FAILURE` dead-letter row, emits a CloudWatch EMF `PermanentFailures`
  metric, and deletes the outbox row. Remove invalid FIDs for FCM
  404/UNREGISTERED and invalid-FID 400s; other payload/config 400s
  stay retryable. Worker errors log and rethrow so Lambda errors/SNS alarms see
  them. `alertsTopic` (`mediaclub-alerts`) wires both alarms; optional
  `alertEmail` adds an email subscription.
- **Push content/Android:** payload includes title/body, `mediaclub` channel, and
  data fields (`kind`, `clubId`, `notificationId`, optional `bookId`/`meetingId`).
  Disabled preference kinds create neither inbox nor outbox rows. The app
  creates the notification channel, uses a dedicated white status icon, asks
  notification permission once on Android 13+ (then shows system status/settings
  in preferences), enables FID registration via
  `firebase_messaging_installation_id_enabled`, uploads the FID from
  `FirebaseMessagingService.onRegistered` on launch/sign-in/rotation, hands
  registrations from the messaging service into the active UI, shows foreground
  notifications locally, and routes taps to the matching club/item/meetings
  screen while marking read. Meeting reminders, picker-turn notifications, and
  post-completion follow-ups are personal inbox/push messages with their own
  preference kinds. Sign-out clears the cached FID, disables FCM auto-init and
  unregisters the FID locally within a bounded wait, removes the server
  registration, and retries a pending local unregistration on later signed-out
  launches if needed; legacy FCM registration-token APIs are no longer used.

## Client/UI conventions worth preserving

- **Visual system (Editorial paper light · Carbon Forest dark):**
  `MediaClubTheme` uses fixed brand palettes instead of Material dynamic color
  or template purple. Light mode is warm Editorial
  paper with brick red leading (`#9E3B2C`) and sage green supporting
  (`#3F5F53`); dark mode is neutral carbon with the red/green roles inverted:
  sage green leads (`#8DC2AA`) and brick red supports (`#E87A67`). Theme choice
  follows the system dark theme until toggled; the home-settings Dark mode
  switch persists an explicit light/dark override in app-private
  SharedPreferences (`mediaclub_theme`). Clay/ochre
  is the tertiary accent; headings are serif with sans body/label text and
  compact editorial shapes (3/5/9/14/20 dp). Prefer flat surface cards with a
  1 dp `outlineVariant` border and no elevation, and inline progress without an
  inner progress container. Status/navigation bar icon appearance follows the
  active theme. Interaction borders use `outline` (at least 3:1 against
  surfaces/backgrounds in both palettes; light `outline` is `#8B806E`), while
  card borders stay subtle `outlineVariant`. Palette text pairs meet WCAG 4.5:1
  and UI-control pairs meet 3:1, guarded by `PaletteContrastTest`; meaningful
  muted text uses `onSurfaceVariant` without reduced alpha. Production screens use the shared flat outlined
  `MediaClubCard`, selectable pill filters (`MediaClubFilterPill`), rounded
  rectangle dropdown triggers (shared `MediaClubDropdownFilterPill` and
  progress/method dropdowns), pill
  actions (`MediaClubPillButton`), circular heart controls, compact 32 dp eye
  watch controls on Activity/archive cards (Watched/Unwatched text on item
  detail), pill rating
  badges, `MediaClubProgressBar`, and compact `MediaClubTag` labels from
  `ui/components/MediaClubComponents.kt`. Floating action buttons are not used
  except for a single Add FAB on the club library screen (`LibraryScreen`);
  other add/create actions live in header pill rows or settings actions. The
  debug-only Style Lab stays in the debug source set (excluded from release)
  for visual experiments.
- **App mark and launcher icon:** the brand mark lives in the generic
  `ic_app_logo` vector (carbon squircle with the salmon diagonal filmstrip
  bookmark) and renders through `ui/components/AppLogo.kt` in the home and
  home-settings top bars and on the sign-in card. The adaptive launcher icon
  uses generic `ic_launcher_background` (carbon), `ic_launcher_foreground`
  (mark scaled into the safe zone), and `ic_launcher_monochrome`; legacy
  `mipmap-*` PNGs mirror the mark. Keep these resource names generic so the
  logo can be swapped without touching call sites.
- **Compose/Material3, package `com.flo.mediaclub`; test logic in JVM JUnit.**
  The app uses a shared repository boundary with in-memory fakes for tests.
  Accessibility conventions: clickables expose text/content descriptions;
  Switch rows are whole-row `toggleable(Role.Switch)` controls with the inner
  `Switch` non-interactive so TalkBack announces one labeled on/off target;
  touch targets use `defaultMinSize`/48dp boxes; top-bar titles stay single-line
  with ellipsis; filter/action rows use `FlowRow` to survive 2.0x font scale.
  The deterministic device tour runs `AccessibilityAudit.kt` on every captured
  screen/theme, and normal instrumentation includes `AccessibilityTest.kt`.
- **Home screen:** top bar title is the app name with the settings cog at the
  top right (no sign-out icon); a full-width My Library card sits at the top,
  followed by a My Clubs heading, create/join controls, and club cards. My
  Library also has the settings cog at the top right (no sign-out icon). Home
  settings has a Dark mode switch card above the Notifications card, a Personal
  library data card with confirmation-gated “Clear from clubs” and “Delete
  all” actions (bulk clear/delete live only here, not in My Library),
  and shows the TMDB logo/attribution at the bottom; the Notifications card
  opens notification preferences directly; club-specific notification overrides
  are not implemented. Sign out is an icon in the top right of settings screens
  and always asks for confirmation before signing out (the username chooser
  keeps its sign-out icon).
- **Back and library-tab memory:** back or a left-to-right edge swipe from the
  club library root (including any library tab) returns to the My Clubs home
  screen instead of exiting the app. The selected Club Library tab (`Club Activity`,
  `Club Archive`, or `Charts`) and the selected My Library tab (`Activity`,
  `Archive`, or `Charts`) are held in app-level `rememberSaveable` state so
  opening an item detail and swiping/going back returns to the same tab. Both
  My Library and club library screens use Material 3 pull-to-refresh
  (`PullToRefreshBox`) to call the repository refresh across all their tabs.
  The redundant in-page “Library” heading was removed above the tab pills on
  both activity/archive/charts views.
- **My Library:** the personal library is a full media library with its own
  Activity, Archive, and Charts tabs, Add FAB/full-screen add-media flow,
  progress/completion/rating/like/skip/hide actions, own recent-activity range
  filter, full archive search/media-type/sort filters, and personal Charts that
  compare the viewer (“You”) with the provider’s general rating (ratings
  scatter, You vs public, Your rating vs public, Your timeline, Genre
  comparison; member-pair/divisive charts are omitted for one viewer). It has
  no members, meetings, permissions, or questions. Personal cards/items open a
  dedicated personal item page with the shared progress/rating/like/complete
  controls (no Questions control); its cog menu holds hide/skip/reset/clear
  rating plus single-item “Revoke from clubs”/“Share with clubs again” and
  “Delete personally” confirmation actions, so revoke/delete no longer live on
  library cards. The personal chart/item models map onto the club card/chart
  models for a single `me` viewer. General/provider ratings appear on item
  pages and add-media search result cards via the shared
  `providerRatingLabel`/`generalRatingLabel` helpers.
- **Library cards:** The Club Activity tab has a horizontally scrollable filter row
  with two shared `MediaClubDropdownFilterPill` controls: a reading-time range
  dropdown (`1 day`, `3 days`, default `7 days`, `1 month`, `6 months`,
  `1 year`, `All time`) and an active-member dropdown (`All Members` by
  default), plus `Clear filters` when either differs from its default. Club
  Activity shows items whose latest matching active-member reading timestamp is
  within the range, excludes the viewer's own hidden items, excludes former
  members as participants, and sorts newest matching reading activity first;
  items with no reading activity (including skipped-only or rated-only items)
  are not in Club Activity, while adding an item auto-starts the adder's
  starter member row so new items appear immediately unless the member already
  has a row for that title. Activity ordering is frozen while items are
  updated (the visible order is kept in screen/app state) and is re-sorted only
  by an explicit pull-to-refresh/retry or a time-range/member filter change,
  including across item-detail navigation; the same stable ordering applies to
  My Library Activity. Club Activity cards are flat outlined surfaces with cover and
  title/meta/author on top and heart/rating beside the title/meta; the current
  member's progress text (`N%`, `S1 E2`, `S1 E0` at season zero, or `Start`,
  with raw/totals detail) sits below with a fixed-height progress/Questions
  row so the Questions button never changes card height or shifts the progress
  bar. Tapping progress text opens the progress dialog. Movies use the shared
  compact 32 dp eye icon control in both Activity and archive cards: pressing
  the muted eye marks watched; pressing the primary eye asks for confirmation
  when rating, like, or answers exist, then unwatches. Activity progress text
  uses the larger `titleLarge` style to match the eye icon; Activity timestamps
  are omitted for uncompleted 0% / unstarted rows. Club Activity cards show a Questions action for
  completed items, highlighted with the primary color when an answer is
  pending (popup contains the default plus custom questions only). Untracked books/shows **Start**
  immediately saves tracked 0% using metadata totals (pages, then chapters,
  then audio; TV season/episode counts), falling back to the dialog if no
  positive total exists. On Club Activity cards, tapping heart or rating on an
  incomplete item opens a confirmation step instead of completing immediately;
  the rating dialog takes the rating in the same step, and confirming completes
  the item and applies the like or rating (server routes stay completed-only).
  There is no swipe-to-hide gesture on Club Activity cards; hiding is done from the
  item-detail cogwheel menu (“Hide from Club Activity”), and hidden items have a
  persistent “Show in Club Activity” action in that same menu. Archive cards are denser and
  show only average completion percentage and average rating below the action
  cluster (no per-member scores/progress list) with no “Hidden from Club Activity”
  label; the Club
  Archive top bar uses the club name with inbox, a plain calendar (`event`)
  Meetings icon, and rightmost settings cog icons (no sign-out icon, no overflow
  menu); meetings are no longer a library card, and add media uses a single FAB.
  Archive groups items into Books/Movies/TV sections (`All` shows all three
  sections). A third `Charts` library pill shows a flow-wrapped top row with
  intrinsic-width chart selector, media-type, and `All Members` dropdowns, all
  using the shared `MediaClubDropdownFilterPill` that anchors
  menus strictly below the button and scrolls long lists; the Add FAB is hidden
  on that tab. A one-sentence description of what the selected chart tells you
  sits under the top row. Seven charts are implemented with pure aggregations in
  `ClubCharts` (domain):
  - **Ratings scatter** (default): Compose-Canvas 0–10 scatter with selectable
    X/Y rating axes (default `Club rating` on X, `General rating` on Y), snap
    grid/layer caching, media-type colors and legend, y=x reference line,
    summary/excluded counts, tap-selected item card with axes' rating lines,
    cover/genres/title link, and all member scores. The X/Y axis selectors are
    the primary-colored axis names in the `X vs Y` chart title (no separate axis
    buttons); each opens a dropdown offering general/provider rating, club
    average rating, or any club member's rating. `ClubRatingComparison` plots
    only items rated on both selected axes (e.g., member-vs-member requires both
    members' ratings, regardless of provider), and changing an axis clears
    selection and resets zoom. Pinch zoom 1x–4x, one-finger pan while zoomed
    clamped to 0–10, adaptive ticks, and `Reset zoom` remain; single-finger
    drags at 1x do not consume pointer events so the library page still scrolls.
  - **Member taste matrix**: compact heatmap of each member pair's average
    rating gap over shared items, showing the gap and shared-item count as a
    bare number (no "shared" label) with diagonal average ratings.
  - **Most divisive items**: ranked horizontal bars for items with at least two
    member ratings by highest−lowest spread.
  - **Club vs public**: diverging bars of club average minus provider rating
    (top/bottom 5 when many items), sorted from club favorites to public
    favorites.
  - **Members vs public**: diverging bars of each member's average rating minus
    the provider average across items both cover, showing who tends to be more
    critical or positive than the public.
  - **Club pulse timeline**: stacked monthly bars of book/movie/TV completions
    over the last six months from completion timestamps.
  - **Genre comparison**: dumbbell rows for media types and top genres comparing
    provider average to club average rating.
  The Club Library no longer shows a "Signed in as ..." line. Archive controls
  place a compact 44 dp search field first, followed by one horizontally
  scrollable row with the media-type dropdown (default `All media`), `Member:
  All`, the sort dropdown (`A-Z`, `Z-A`, `Newest first`, `Oldest first`; labels with no "Sort:" prefix;
  `ArchiveSort.TITLE_AZ`, `TITLE_ZA`, `NEWEST_FIRST`, `OLDEST_FIRST`), and
  `Clear filters` (resets filters only) next to each other. Newest/oldest sorts
  use the latest member reading activity on the item and fall back to club
  item `createdAt`; there is no stored club-item activity window. All dropdown
  triggers use rounded-rectangle shapes rather than full oval pills. The multi-choice
  `MediaTypeSegmentedButton` used by meeting filter and question editor and
  `MediaTypeFilterSegmentedButton` share one border color (`outline`) on active
  and inactive segments so every segment boundary shows a vertical divider line.
  Archive compact cards share one action row across all media types:
  progress label in `titleLarge` primary sits to the left of the heart and
  rating on the same vertical level (movies use a 48 dp eye
  icon button instead of `Watched`/`Unwatched` text in both club and personal
  archives and Activity cards: `visibility` in primary
  when watched, `visibility_off` muted when unwatched, with the existing
  confirm-first unwatch logic; unwatching from a club or personal archive shows
  a snackbar with an `Undo` action that restores watched state and its rating,
  like, and club answers), with the larger `bodyLarge` rating text. TV season/episode labels always put a space between counts (`S2 E5`,
  `S2 E5 / S5 E16`) everywhere. Club Activity card member rows omit the current
  member, former (`LEFT`/`KICKED`) members, and empty members, and show each
  member's most recent activity timestamp in compact form (`Dec. 26, 26`) or
  `before joining`; member rows are one horizontal line with the member name,
  then the fixed-width rating + filled/unfilled heart group, a middot,
  percentage, a middot, and timestamp, with fixed-width columns keeping both
  middots horizontally aligned across all members, items, and 1–3-character
  percentages (the current member's own progress line also shows its activity
  timestamp). The Club
  Archive card shows only average completion
  (`ClubArchive.averageCompletionPercent`, ignoring untracked/skipped members
  and rounding half-up) and average rating
  (`ClubRatingComparison.averageRating`). Item-detail member rows retain
  former members and use progress-filled backgrounds with the current member
  first and no “(you)”. Completed member rows show their heart and rating
  instead of 100%,
  plus a small answers button when they have answers to applicable questions
  (opening a popup of their answers). Clicking the member summary opens a
  non-modal tooltip/popup with their actual method/progress (no selected-member
  detail/reset card).
- **Movie unwatch:** the archive/Activity eye control clears the current
  completion along with its rating, liked, and answers, then sets `WATCHED
  0/1`; there is no remembered-rating placeholder or restore on rewatch.
  Pressing the muted eye immediately sets watched; pressing the primary eye
  asks for confirmation before unwatching when completion data would be
  removed. Item detail keeps the Watched/Unwatched text control. Multi-route
  movie actions update the card optimistically once before requests and roll
  back on failure.
- **Item detail:** No FAB. The top bar shows the club name by the back arrow,
  a calendar-add-on icon (plus rendered in the leading theme accent: brick red
  in light mode, sage green in dark) for Add meeting, and a cogwheel menu.
  Add meeting opens an
  add-to-calendar date/time dialog for one new meeting non-optionally linked to
  the current item (item title shown, no linked-book chooser, no recurrence,
  selected date shown read-only above a calendar with no text input mode, optional
  “Pick a time” button opening the standard Material 3 time picker with clock
  dial and optional keyboard-input mode; saving creates the linked meeting). Linked-meeting rows use a calendar-with-
  pencil icon instead of an Edit text button; it opens the same compact
  date/time dialog to change that meeting's date and time in place without a
  separate editor screen. The
  cogwheel menu holds "Completed before joining" when incomplete, "Hide from
  Club Activity" when visible, "Show in Club Activity" when hidden, skip/undo skip for
  incomplete books/shows, Reset progress, Clear rating, and (for the member's
  shared data) Revoke from clubs and Delete personally; destructive revoke/delete
  actions exist only there. A
  progress card reuses the Club Activity footer cluster: tapping the progress text
  opens update progress (movies toggle watched/unwatched), the progress label
  is vertically centered with the actions, and Watched/Unwatched click targets
  wrap their text rather than filling the remaining width. Questions sits to
  the left of heart and rating, highlighted with the primary color when an
  answer is pending, and heart/rating use the Confirm-first flow on incomplete
  items. The progress/action cluster flow-wraps onto multiple lines when large
  font scales need the width. Books/shows also show Update progress and
  reversible completion toggle actions (`Mark complete` / `Mark in progress`);
  they sit side by side at normal font scale and stack full-width above 1.1x
  font scale so labels stay readable. Movies have no separate completion button
  and toggle watched state via their Watched/Unwatched progress label. `Mark in progress` restarts progress from
  the beginning and confirms first
  when rating, like, or answers would be cleared; movie unwatch does the same.
  Update progress shows the current value above a thin-handle slider; while
  dragging, the percentage appears in a tooltip near the handle. Below the
  slider, a right-aligned row holds the total, the book method dropdown (pages,
  chapters, or audio), and a pencil that opens a popup for editing that
  method's total; shows use the same slider and total editor for
  seasons/episodes. When a method has no total, the slider is disabled until
  one is entered. Switching methods carries the remembered percentage across,
  while editing a known total within the same method keeps the current
  absolute position. The “Drag to set progress…” hint text is omitted. Movie
  progress keeps the Watched/Unwatched choice. The progress dialog contains
  only Cancel/Save, not skip/complete shortcuts, since those live on the card
  and cogwheel menu.
  `Questions` opens the questions dialog for both incomplete and completed
  items; the popup contains the built-in default question first while present
  plus applicable custom questions, with no rating or like fields. On an
  incomplete item its confirm action is “Complete & answer”, which completes
  the item and saves the answers; on a completed item it is “Save”. The rating dialog keeps
  the 0.0–10.0 text input and adds 5 interactive stars with half-star options
  that auto-fill the input (5 stars = 10.0, half star = 1.0) while still
  allowing one-decimal manual entry. The hero shows title, author/meta, the
  provider general rating when available, genres, and the missing-answer dot
  (the default question while present plus applicable custom questions are
  included in Questions); description is a two-line card with Show more. Add
  media search result cards also show the provider general rating when the
  search result includes one. The current member's detail section shows the completion state and
  single completion date (no history list). Clearing completion via reset,
  progress below 100%, or unwatch confirms first when rating/like/answers exist.
  Missing-answer dots appear on completed items with unanswered applicable
  questions. User-facing UI labels the feature “Questions” while routes and
  payloads remain `/answers`. Add media opens from the library FAB into one
  full-screen flow with `MediaClubFilterPill` type buttons (Book, Movie, TV
  show) and a `SearchBar`; Book searches Hardcover (`searchBooks`) and offers an
  optional total-chapters override after selection, while Movie/TV search TMDB
  (`searchMedia`). Switching types cancels any
  in-flight search and resets results/selection while keeping the typed query;
  a successful add keeps the flow open with an “added — add another” message.
- **Meetings UI:** top bar shows the club name by the back arrow on the
  meetings calendar and the shared compact meeting dialog (no separate
  “Meetings” or “New meeting” title); the calendar-plus-badge (plus at bottom
  right) button opens the compact add-meeting dialog used on item detail
  (read-only selected date above the calendar, optional time picker, no repeat
  option) with an optional searchable linked-media dropdown (“Linked media
  (optional)”, search-only with no ongoing or media-type filters; opening the
  dropdown focuses the search field and shows the keyboard). The same compact
  dialog edits existing one-off meetings
  (prefilled linked-media dropdown) and regular
  meetings (prefilled Repeat and picker rotation controls); adding a regular
  meeting is an infrequent workflow in club settings alongside question
  management, with repeat (weekly/monthly) and rotation controls added to the
  compact dialog. Club Library’s Add flow only adds media (no Add meeting
  entry); month calendar
  (Monday-first six-week grid) with day
  dots, selected day agenda, month navigation/Today, and a month/year jump
  dialog (manual `YYYY-MM-DD` or year/month pickers); the app fetches the
  displayed month range. A Repeat dropdown derives Weekly/Monthly labels from
  the selected start date; regular meetings called “Regular meetings” in UI;
  deleting/canceling uses “Delete” UI wording while backend cancel is terminal;
  RSVP is a pair of selectable Yes/No filter pills where tapping the selected
  option clears, and the selected option responds optimistically. Agenda
  meeting rows and regular-meeting rows use the calendar-pencil
  `CalendarEditIcon` instead of Edit text pills; regular-meeting deletion and
  proposal creation live in Club settings (`owner`/`DIRECT` Delete, `PROPOSE`
  Propose delete, `OFF` hidden) rather than on Meetings. Current
  meeting/target-date presentation stays in place; visual redesign is deferred.
- **Settings/navigation:** home and club settings top bars have their sign-out
  icon at the top right; club settings keeps Invite and error-colored Leave
  club pills in a flow-wrapped action row at the top of the settings list so
  large font scales never squeeze the title; a leaving owner must pick an active replacement
  owner; Invite lives in settings and lets the member choose a request link or
  auto-join invite link (only kinds their permission allows, both 72 hours);
  owners see pending join requests with approve/reject actions and can
  configure non-owner action/link permissions and transfer ownership; deleting
  an untouched item directly archives it only for the owner or members with
  `DELETE_ITEM == DIRECT`, while `PROPOSE` creates a pending proposal; proposal
  wording remains "Proposals" in current UI, showing only proposals the caller
  may see (owner sees all, other members see their own) with owner
  approve/reject and creator cancel actions; custom question rows use a pencil
  icon to open `QuestionEditorDialog`, which also holds the question's Delete
  (owner/`DIRECT`) or Propose delete (non-owner `PROPOSE`, disabled with a hint
  while a `DELETE_QUESTION` proposal is already pending) action below a divider.
  Both go through `createProposal(DELETE_QUESTION, questionId = ...)` (backend
  auto-approves and executes for owner/`DIRECT`); hidden entirely for non-owner
  `OFF`, and the old "Delete a question" entry was removed from the Actions card.
  The built-in default question row shows the Built-in label with no prompt
  rename and exposes the same Delete / Propose delete action directly (also via
  `createProposal(DELETE_QUESTION)`), writing an archived tombstone row on
  deletion; backend responses omit the default and public previews omit it once
  deleted, while old answers stay on member rows and are ignored.
  New questions use the same multi-select media-type
  segmented selector as the meeting filter (all three media types selected =
  club-wide; exactly one selected = that media type; other subsets are rejected
  on save); an
  item's "Add club question" button below its member list adds an item-scoped
  question for that item; Club settings lists regular meetings with
  recurrence/time summary, calendar-pencil Edit through the compact
  `AddMeetingDialog`, and Delete / Propose delete (hidden for non-owner `OFF`);
  notifications screen and
  preferences are reachable from library; personal library and club
  notifications UI follow the current route shapes in `docs/API.md`.
- **Auth/account UI:** post-sign-in username chooser, device notification
  permission prompt once per install, sign-out confirmation dialog, and sign-out
  flow follow the invariants above.
