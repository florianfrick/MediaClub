# API

The HTTP API contract shared by the local server (`:backend:run`) and the
deployed API Gateway HTTP API v2 Lambda (`ApiGatewayHandler`). `ClubApi` in
`backend/` is the single implementation; route definitions also live in
`infra/lib/mediaclub-stack.ts` for the deployed HTTP API.

This is an implementation reference, not product spec. Product and domain
rules are in `docs/DESIGN.md`; technical and deployment invariants are in
`docs/ARCHITECTURE.md`.

## Conventions

- JSON request/response bodies, ISO-8601 UTC timestamps.
- Errors return `{ "error": "<message>" }` with status `400`, `401`, `403`,
  `404`, `409`, `410`, `502`, or `503`. Unknown routes return `404`.
  `503` means the metadata provider (Hardcover for books, TMDB for movies/TV)
  is unavailable, rate-limited, or not configured; `502` means the provider
  returned an invalid response or rejected its credentials. Chapter metadata
  for books is looked up best-effort from Open Library when a shared `MEDIA#`
  row is first created; later adds of the same book reuse the stored catalogue
  row without external calls. Lookup failures never change a request's status
  and simply leave chapter metadata unset.
- Every route requires an authenticated identity; a missing identity is `401`,
  except the read-only public invite preview `GET /public/invites/{code}`.
- Routes that write club data require an `ACTIVE` membership (`403` otherwise);
  former (`LEFT`/`KICKED`) members with a membership row can still read the
  library, meetings, and proposals.
  - Deployed path: API Gateway JWT authorizer validates the Cognito access
    token (`Authorization: Bearer <token>`); the Lambda reads the `sub` claim.
    `X-Dev-User-Id` is never read by the Lambda.
  - Local server only: `X-Dev-User-Id: <id>` is the dev identity stub.

## Routes

| Method | Path | Success | Result |
| --- | --- | --- | --- |
| GET | `/clubs` | 200 | `{ "clubs": [Club] }` — clubs where the caller has an active membership |
| POST | `/clubs` | 201 | `Club` |
| GET | `/notifications` | 200 | `NotificationsResponse` — caller's inbox across clubs |
| GET | `/notifications/preferences` | 200 | `NotificationPreferences` — caller's enabled kinds |
| PUT | `/notifications/preferences` | 200 | Updated `NotificationPreferences` (body `{"enabledKinds":[...]}`) |
| PUT | `/notifications/{notificationId}/read` | 200 | Updated `NotificationsResponse` |
| POST | `/notifications/read-all` | 200 | Updated `NotificationsResponse` |
| POST | `/notifications/read-item` | 200 | Updated `NotificationsResponse` (body `{"clubId","bookId"}`) |
| POST | `/notifications/device-tokens` | 200 | `{"registered":true}` (body `{"token","platform":"ANDROID"}`) |
| POST | `/notifications/device-tokens/remove` | 200 | `{"registered":false}` (body `{"token"}`) |
| PUT | `/clubs/{clubId}/privacy` | 200 | `Club` |
| GET | `/public/invites/{code}` | 200 | `PublicClubResponse` (no auth, PUBLIC clubs only) |
| POST | `/clubs/join` | 200/201 | `Club` (201 new member, 200 reactivated or already active) |
| GET | `/me/library` | 200 | `PersonalLibraryResponse` — caller's own member-owned items outside any club |
| POST | `/me/items/{mediaId}/revoke` | 200 | Updated `PersonalLibraryResponse` (body `{ "scope": "CLUB" \| "PERSONAL" }`) |
| POST | `/me/items/{mediaId}/share` | 200 | Updated `PersonalLibraryResponse` |
| POST | `/me/clear` | 200 | Updated `PersonalLibraryResponse` (body `{ "scope": "CLUB" \| "PERSONAL" }`) |
| GET | `/clubs/{clubId}/library` | 200 | `LibraryResponse` |
| GET | `/books/search?q=<query>` | 200 | `{ "results": [BookCandidate] }` |
| GET | `/media/search?mediaType=MOVIE\|TV&q=<query>` | 200 | `{ "results": [MediaCandidate] }` |
| POST | `/clubs/{clubId}/books` | 201/200 | Updated `LibraryResponse` (201 new item, 200 already present) |
| POST | `/clubs/{clubId}/media` | 201/200 | Updated `LibraryResponse` (201 new item, 200 already present) |
| PUT | `/clubs/{clubId}/books/{bookId}/progress` | 200 | Updated `LibraryResponse` |
| POST | `/clubs/{clubId}/books/{bookId}/complete` | 200 | Updated `LibraryResponse` |
| POST | `/clubs/{clubId}/books/{bookId}/complete-before-joining` | 200 | Updated `LibraryResponse` |
| DELETE | `/clubs/{clubId}/books/{bookId}/completions` | 200 | Updated `LibraryResponse` (body `{"completedAt":"<instant>"}`) |
| DELETE | `/clubs/{clubId}/books/{bookId}` | 200 | Updated `LibraryResponse` (direct delete for untouched items) |
| PUT | `/clubs/{clubId}/books/{bookId}/rating` | 200 | Updated `LibraryResponse` |
| PUT | `/clubs/{clubId}/books/{bookId}/liked` | 200 | Updated `LibraryResponse` |
| PUT | `/clubs/{clubId}/books/{bookId}/hidden` | 200 | Updated `LibraryResponse` |
| PUT | `/clubs/{clubId}/books/{bookId}/skipped` | 200 | Updated `LibraryResponse` |
| POST | `/clubs/{clubId}/questions` | 201 | Updated `LibraryResponse` |
| PUT | `/clubs/{clubId}/questions/{questionId}` | 200 | Updated `LibraryResponse` |
| PUT | `/clubs/{clubId}/books/{bookId}/answers` | 200 | Updated `LibraryResponse` (batch answers) |
| PUT | `/clubs/{clubId}/books/{bookId}/answers/{questionId}` | 200 | Updated `LibraryResponse` |
| POST | `/clubs/{clubId}/invites` | 201 | `InviteResponse` |
| POST | `/clubs/{clubId}/leave` | 200 | `LeaveResponse` |
| GET | `/clubs/{clubId}/meetings` | 200 | `MeetingsResponse` |
| POST | `/clubs/{clubId}/meetings` | 201 | `MeetingsResponse` |
| PUT | `/clubs/{clubId}/meetings/{meetingId}` | 200 | `MeetingsResponse` |
| POST | `/clubs/{clubId}/meetings/{meetingId}/cancel` | 200 | `MeetingsResponse` |
| PUT | `/clubs/{clubId}/meetings/{meetingId}/rsvp` | 200 | `MeetingsResponse` |
| POST | `/clubs/{clubId}/series` | 201 | `MeetingsResponse` |
| PUT | `/clubs/{clubId}/series/{seriesId}` | 200 | `MeetingsResponse` |
| DELETE | `/clubs/{clubId}/series/{seriesId}` | 200 | `MeetingsResponse` |
| GET | `/clubs/{clubId}/proposals` | 200 | `ProposalsResponse` |
| POST | `/clubs/{clubId}/proposals` | 201 | `ProposalsResponse` |
| PUT | `/clubs/{clubId}/proposals/{proposalId}/vote` | 200 | `ProposalsResponse` |
| POST | `/clubs/{clubId}/proposals/{proposalId}/cancel` | 200 | `ProposalsResponse` |

## Payloads

### Models

```json
Club = { "id": "club-<uuid>", "name": "...", "privacy": "PRIVATE" }

Member = {
  "id": "<userId>",
  "name": "...",
  "status": "ACTIVE" | "LEFT" | "KICKED"
}

LibraryResponse = {
  "club": Club,
  "members": [Member],
  "currentMemberId": "<userId>",
  "books": [
    {
      "id": "book-hardcover-44767458",
      "mediaId": "hardcover:44767458",
      "title": "...",
      "authors": ["..."],
      "totalPages": 320,
      "totalChapters": 24,
      "chapterStartPages": [1, 15, 31],
      "audioSeconds": 75600,
      "coverUrl": "https://...",
      "releaseYear": 1965,
      "mediaType": "BOOK" | "MOVIE" | "TV",
      "overview": "..." | null,
      "genres": ["..."],
      "totalSeasons": 5 | null,
      "totalEpisodes": 62 | null,
      "seasonEpisodeCounts": [7, 13, 13, 13, 16] | null,
      "activity": { "lastActivityAt": "<instant>", "windowDays": 30 },
      "participation": {
        "<memberId>": {
          "progress": {
            "method": "PAGES", "current": 10, "total": 320,
            "currentSeason": null, "currentEpisode": null,
            "totalSeasons": null, "totalEpisodes": null,
            "seasonEpisodeCounts": null
          },
          "completed": false,
          "hasCompletedBefore": false,
          "rating": null,
          "liked": false,
          "answers": {},
          "completionDates": [],
          "hidden": false,
          "skipped": false
        }
      }
    }
  ],
  "questions": [Question]
}

Question = {
  "id": "question-<uuid>" | "default-one-word-review",
  "prompt": "...",
  "scope": "ITEM" | "CLUB" | "MEDIA_TYPE",
  "bookId": "book-hardcover-44767458" | null,
  "mediaType": "BOOK" | "MOVIE" | "TV" | null,
  "createdBy": "<userId>" | "system",
  "createdAt": "<instant>",
  "updatedAt": "<instant>",
  "archivedAt": "<instant>" | null,
  "default": true | false
}

PersonalLibraryResponse = {
  "currentMemberId": "<userId>",
  "items": [
    {
      "mediaId": "hardcover:44767458",
      "title": "...",
      "authors": ["..."],
      "totalPages": 320 | null,
      "totalChapters": 24 | null,
      "chapterStartPages": [1, 15, 31],
      "audioSeconds": 75600 | null,
      "coverUrl": "https://..." | null,
      "releaseYear": 1965 | null,
      "mediaType": "BOOK" | "MOVIE" | "TV",
      "overview": "..." | null,
      "genres": ["..."],
      "totalSeasons": 5 | null,
      "totalEpisodes": 62 | null,
      "seasonEpisodeCounts": [7, 13, 13, 13, 16] | null,
      "participation": Participation,
      "clubRevokedAt": "<instant>" | null
    }
  ]
}

Participation = {
  "progress": Progress | null,
  "completed": false,
  "hasCompletedBefore": false,
  "rating": null,
  "liked": false,
  "answers": {},
  "completionDates": [],
  "hidden": false | null,
  "skipped": false
}

Progress =
  { "method": "PAGES" | "CHAPTERS" | "AUDIO_POSITION" | "WATCHED",
    "current": 10, "total": 320,
    "currentSeason": null, "currentEpisode": null,
    "totalSeasons": null, "totalEpisodes": null,
    "seasonEpisodeCounts": null }
  | { "method": "SEASON_EPISODE",
      "current": null, "total": null,
      "currentSeason": 2, "currentEpisode": 5,
      "totalSeasons": 5, "totalEpisodes": 62,
      "seasonEpisodeCounts": [7, 13, 13, 13, 16] }

BookCandidate = {
  "hardcoverId": "44767458",
  "title": "...",
  "authors": ["..."],
  "totalPages": 412,
  "audioSeconds": 75600,
  "coverUrl": "https://...",
  "releaseYear": 1965
}

MediaCandidate = {
  "tmdbId": "550",
  "mediaType": "MOVIE" | "TV",
  "title": "...",
  "overview": "..." | null,
  "coverUrl": "https://image.tmdb.org/t/p/w500/..." | null,
  "releaseYear": 1999 | null
}

Series = {
  "id": "series-<uuid>",
  "dayOfWeek": "MONDAY" | ... | "SUNDAY",
  "localTime": "19:30",
  "timeZone": "America/Denver",
  "rotation": ["<memberId>", ...],
  "createdAt": "<instant>",
  "updatedAt": "<instant>",
  "hasTime": true | false,
  "startDate": "2026-12-18",
  "frequency": "WEEKLY" | "MONTHLY"
}

MeetingsResponse = {
  "club": Club,
  "members": [ { "id": "<userId>", "name": "..." } ],
  "currentMemberId": "<userId>",
  "meetings": [
    {
      "id": "meeting-<uuid>" | "meeting-<seriesUuid>-<yyyyMMdd>",
      "startsAt": "<instant>",
      "bookId": "book-hardcover-44767458" | null,
      "status": "ACTIVE" | "CANCELED",
      "rsvps": { "<memberId>": "YES" | "NO" },
      "createdAt": "<instant>",
      "updatedAt": "<instant>",
      "seriesId": "series-<uuid>" | null,
      "pickerId": "<memberId>" | null,
      "virtual": true | false,
      "hasTime": true | false
    }
  ],
  "series": [Series]
}

Proposal = {
  "id": "proposal-<uuid>",
  "kind": "DELETE_ITEM" | "KICK_MEMBER" | "REVOKE_MEMBER_DATA" | "DELETE_CLUB",
  "bookId": "book-hardcover-44767458" | null,
  "targetId": "<userId>" | null,
  "outcome": "PENDING" | "APPROVED" | "REJECTED",
  "eligibleVoterIds": ["<userId>", ...],
  "votes": { "<memberId>": "YES" | "NO" },
  "cancelledBy": "<userId>" | null,
  "createdBy": "<userId>",
  "createdAt": "<instant>",
  "updatedAt": "<instant>"
}

ProposalsResponse = {
  "club": Club,
  "members": [ { "id": "<userId>", "name": "..." } ],
  "currentMemberId": "<userId>",
  "proposals": [Proposal]
}

PublicClubResponse = {
  "club": Club,
  "members": [ { "id": "<userId>", "name": "..." } ],
  "books": [Book],
  "questions": [Question],
  "meetings": [Meeting],
  "series": [Series],
  "proposals": [Proposal]
}

Notification = {
  "id": "notification-<uuid>",
  "clubId": "club-<uuid>",
  "clubName": "...",
  "kind": "ITEM_ADDED" | "PROGRESS_UPDATED" | "PROGRESS_CLEARED" |
          "COMPLETED" | "RATED" | "RATING_CLEARED" | "ANSWERS_UPDATED" |
          "LIKED" | "LIKE_REMOVED" | "SKIPPED" |
          "SKIPPED_UNDONE" | "MEETING_SCHEDULED" | "MEETING_CHANGED" |
          "MEETING_CANCELLED" | "MEMBER_JOINED" | "MEETING_REMINDER" |
          "YOUR_TURN_TO_PICK" | "COMPLETION_FOLLOW_UP",
  "actorId": "<userId>" | "system",
  "actorName": "..." | "system",
  "bookId": "book-hardcover-44767458" | null,
  "bookTitle": "..." | null,
  "meetingId": "meeting-<uuid>" | null,
  "meetingStartsAt": "<instant>" | null,
  "meetingHasTime": true | false | null,
  "meetingTimeZone": "America/Denver" | null,
  "createdAt": "<instant>",
  "read": true | false
}

NotificationsResponse = {
  "notifications": [Notification],
  "unreadCount": 0
}

NotificationPreferences = {
  "enabledKinds": ["COMPLETED", "SKIPPED", "MEETING_SCHEDULED", ...]
}

DeviceTokenRegistration = { "registered": true | false }
```

`rsvps` only contains members who responded; a missing key means no response
and is normal. `meetings` contains one-off meetings, stored series occurrences
(`virtual: false`), and projected series occurrences (`virtual: true`) with
deterministic ids. Projected occurrences have no `bookId`, no RSVPs, `ACTIVE`
status, and use the series timestamps for `createdAt`/`updatedAt`. `pickerId`
is the first member in rotation queue order who did not RSVP `NO` to that
occurrence (null when the rotation is empty or every rotation member responded
`NO`). There is no meeting-level skip: RSVP `NO` is how a member declines an
occurrence and defers their picker turn. Existing meeting routes accept a
projected occurrence id and materialize it on write (except clearing an RSVP,
which is a no-op on a projected occurrence).

`hasTime: false` marks a date-only meeting. A date-only one-off meeting stores
its calendar date as 00:00 UTC in `startsAt`; a date-only regular occurrence
uses 00:00 in its series timezone (`localTime` is `"00:00"`). Clients display
only the date, using UTC for one-off meetings and the series timezone for
occurrences so the date is the same for every member. Legacy rows without the
field load as `hasTime: true`.

A meeting links to at most one book through `bookId`; a book can have any
number of linked meetings. There is no goal/intermediate role on meetings: the
target date shown for an item is derived as the furthest-future active linked
meeting (past and canceled meetings are excluded).

`books` holds every item in the club library. Each item carries `mediaId` (the
canonical shared-catalogue id: `hardcover:<id>`, `tmdb_movie:<id>`, or
`tmdb_tv:<id>`) and `mediaType` (`BOOK` default, `MOVIE`, or `TV`); movie/TV
items use TMDB metadata with `coverUrl` as the poster URL, `releaseYear`,
`overview`, `genres`, and empty `authors`; TV items also carry
`totalSeasons`, `totalEpisodes`, and per-season `seasonEpisodeCounts` when
TMDB provides them. Books use Hardcover metadata including its `description`
as `overview` and its `Genre` tags as `genres`. `totalChapters` and optional
`chapterStartPages` (one 1-based start page per chapter, strictly increasing)
come from a best-effort Open Library table-of-contents lookup on add; a
member-supplied `totalChapters` override wins, and the page breakdown is
returned only when its length matches the resolved chapter count. Legacy rows
omit/miss `genres` and read as `[]`, and omit/miss chapter metadata as
`null`/`[]`.
`totalPages`, `totalChapters`, `chapterStartPages`, `audioSeconds`,
`coverUrl`, `releaseYear`, `overview`, `genres`, `totalSeasons`,
`totalEpisodes`, `seasonEpisodeCounts`, `progress`, and `rating` may be
`null` or empty when unset. `authors` is a list of author names (empty only if
the provider has none; empty for TMDB items).
`progress` is `null` when untracked (displayed blank, not 0%). Methods are
media-type specific: books use `PAGES`, `CHAPTERS`, or `AUDIO_POSITION`
(`current` and `total` in seconds); movies use `WATCHED` with `current` 0 or 1
and `total` 1; TV shows use one combined `SEASON_EPISODE` progress with
`currentSeason`/`currentEpisode` and per-season `seasonEpisodeCounts` (TMDB
defaults `totalSeasons`/`totalEpisodes`; season 0/episode 0 is tracked 0%).
Percentages are rounded; TV percent is weighted by actual episode counts;
completion counts as 100%. There is no backend `PERCENT` progress method.
Movie/TV completion, reread, and clearing rules match books except that saving
a movie as Unwatched clears stored rating/like while completed and sets
`WATCHED 0/1`; combined TV progress uses season/episode counts.
`rating` is a number from `0.0` to `10.0` with at most one decimal place.
`liked` is a binary heart flag (`true` = liked, `false` = default neutral, not a
dislike); legacy rows read as `false`. Only completed media can be liked, and,
like rating, it is member-owned, visible under the same access rules, kept
across rereads (except the movie unwatch exception), and refreshes the item
activity window when set or cleared.
`hidden` is present only for the caller's own participation entry (`true`/`false`)
and is `null` for every other member, so hiding never leaks. `skipped` is
visible to all club members.

`questions` always starts with the built-in default question
(`default-one-word-review`, prompt "Give a one word review", scope `CLUB`,
`createdBy: "system"`, `default: true`). It is projected by the server, never
stored, and cannot be edited or deleted; there is no one-word enforcement.
Stored (non-default, non-archived) questions follow, ordered by `createdAt`
then id. `answers` maps question id to the member's current trimmed answer;
legacy rows and unanswered questions have no key. Member-owned answers are
stored once per user + canonical item, but a club response only exposes answers
to that club's applicable questions (the built-in default, club-wide questions,
media-type questions matching the item's media type, and item questions for
that item, in that order); answers to another club's custom questions are
omitted. `mediaType` is set only for `MEDIA_TYPE` questions; legacy rows omit
it. Answers follow the same visibility rules as `rating`:
the owner always sees their own; other members see them only while the
member's item row is club-readable.

### Member-owned data

Member-owned data (progress, completion dates, `hasCompletedBefore`, rating,
`liked`, `hidden`, `skipped`, answers, and the per-item `clubRevokedAt` flag)
is stored once per user + canonical media id, outside any club. Membership is
the permission edge: a club reads a member's row only while access is granted
and never holds a copy. The same canonical item in multiple clubs therefore
always shows the same progress, rating, and answers. A write through one club
updates the single member row, refreshes only the addressed club item's
activity window, and records the caller's `lastWriteAt` in that club; other
clubs see the new data but their item activity windows are untouched. Adding an
item to a club only adds the club item and never copies member data. Leaving or
being kicked retains the row and club read access; rejoining never restores
revoked access.

### POST /clubs

Body: `{ "name": "...", "memberName": "..."?, "privacy": "PRIVATE" | "PUBLIC"? }`

- `name` is trimmed and must be 1–80 characters; `privacy` defaults to
  `PRIVATE`; the server generates `club-<uuid>`.
- Club, creator membership, and my-clubs index row are written atomically.
- `memberName` is optional, trimmed, 1–80 characters; an explicit blank or
  over-long value is `400`. Omitting it falls back to the user id.
- `privacy` must be `PRIVATE` or `PUBLIC` (`400` otherwise).
- Errors: `400` invalid body/name/memberName/privacy; `409` retry.

### PUT /clubs/{clubId}/privacy

Body: `{ "privacy": "PRIVATE" | "PUBLIC" }`

- Any `ACTIVE` member may change the club's privacy (`403` otherwise); no vote
  is required. Records the caller's `lastWriteAt`. `privacy` must be `PRIVATE`
  or `PUBLIC` (`400` otherwise). Returns `200` with the updated `Club`.
- Public clubs expose `GET /public/invites/{code}` read-only; joining always
  requires an invite.

### GET /notifications

Requires an authenticated identity. Returns `NotificationsResponse` for the
caller across all clubs, newest first. Member-action entries are club-visible
actions by another `ACTIVE` member: item added, progress updated/cleared,
completed, rated or rating cleared, answers updated, liked or like removed,
skipped or skip undone, meeting/series scheduled/changed/cancelled, or member
joined. Scheduled personal entries use `actorId`/`actorName` `"system"`: a
`MEETING_REMINDER` is created 24 hours before an active meeting occurrence for
active members without an RSVP; `YOUR_TURN_TO_PICK` is created at the same
24-hour sweep for the assigned picker of a recurring occurrence (including
projected, unmaterialized occurrences); and `COMPLETION_FOLLOW_UP` is created
24 hours after the latest completion for an opted-in active member who still
lacks a rating or has unanswered applicable questions (once per item). Each
scheduled kind respects preferences and is deduplicated by a stable key.
Answer updates emit at most one `ANSWERS_UPDATED` notification per item when any
answer in the request changes; unchanged answers emit no notification.
Private hiding creates no notification and a member is never notified about
their own action. Names, titles, and meeting times are resolved from current
data (projected occurrence times resolve from their deterministic occurrence
id); notifications for archived items or missing clubs are omitted.
Notification rows are written atomically with the primary action, and each
recipient also gets a transactional push outbox row processed by a scheduled
worker with retries/backoff; the same worker sweeps scheduled system
notifications before delivery. See `docs/ARCHITECTURE.md` for outbox/fan-out
invariants.

### GET /notifications/preferences

Returns the caller's `NotificationPreferences`. A member with no saved row gets
the defaults: `COMPLETED`, `SKIPPED`, `MEETING_SCHEDULED`, `MEETING_CHANGED`,
`MEETING_CANCELLED`, `MEETING_REMINDER`, and `YOUR_TURN_TO_PICK`; all other
kinds, including `COMPLETION_FOLLOW_UP`, start disabled.

### PUT /notifications/preferences

Body: `{ "enabledKinds": [NotificationKind, ...] }` (required; complete set).
`enabledKinds` may be empty to disable all kinds. Unknown kind names, missing
`enabledKinds`, or malformed payloads are `400`. Returns the updated
`NotificationPreferences`.

- Preferences are per member across all clubs, stored at
  `PK=USER#<userId>, SK=NOTIFICATION_PREFS`; no new AWS resources are added.
- Preferences filter notifications at creation time for that recipient.
  Existing inbox notifications are unchanged when a kind is disabled.
- Push delivery uses the same emission path, so disabled kinds do not queue
  push outbox rows either.

### POST /notifications/device-tokens

Body: `{ "token": "<FCM token>", "platform": "ANDROID" }` (platform optional,
defaults to `ANDROID`; only `ANDROID` is accepted now). Token is trimmed, must
be non-blank and at most 2048 characters (`400` otherwise). Registers the token
for the caller; a token previously owned by another member moves to the caller
on a shared device. Returns `200` `DeviceTokenRegistration`.

### POST /notifications/device-tokens/remove

Body: `{ "token": "<FCM token>" }`. Removes the token from the caller and, if
owned by the caller, its global owner row. Idempotent; returns `200`
`DeviceTokenRegistration` with `registered: false`.

### PUT /notifications/{notificationId}/read

Marks one caller-owned notification read and returns the updated
`NotificationsResponse`. Unknown id: `404`; already read: idempotent `200`.

### POST /notifications/read-all

Marks every notification owned by the caller read and returns the updated
`NotificationsResponse`.

### POST /notifications/read-item

Body: `{ "clubId": "...", "bookId": "..." }`. Marks all of the caller's
notifications for that club item read and returns the updated
`NotificationsResponse`. Missing/blank fields: `400`.

### GET /public/invites/{code}

No authentication required. Read-only preview of a `PUBLIC` club from an
invite link, intended for the app's pre-sign-in public club view.

- `code` is normalized like `POST /clubs/join`: malformed `400`, unknown `404`,
  expired `410`, private club `403` without club data.
- Returns `PublicClubResponse`: the same club-readable library snapshot
  (`club`, `members` including each member's membership `status`, `books`,
  `questions`), plus `meetings`, `series`, and
  `proposals`. There is no `currentMemberId`; `hidden` is `null` for every
  participation, and member data the club cannot read due to revocation is
  excluded. Raw progress, completion dates, ratings, likes, skipped flags,
  answers, meetings/RSVPs, series, and proposals/votes are visible. The route
  performs no writes.

### POST /clubs/join

Body: `{ "code": "...", "memberName": "..."? }`

- `code` is trimmed and uppercased, then shape-checked (`400` if malformed).
- Unknown code or club: `404`; expired code: `410`.
- New member: `201`; reactivated `LEFT`/`KICKED` member: `200` on the same
  membership row (revocation flags preserved); already active: idempotent `200`
  with no write. Concurrent membership change: `409`.

### GET /clubs/{clubId}/library

Returns `LibraryResponse`. `403` if the caller is not a member of the club;
`404` if the club does not exist. Former (`LEFT`/`KICKED`) members with a
membership row can still read. Each member's `participation` entry is joined
from that member's single member-owned row for the item's canonical `mediaId`
and is included only while the club can read it; a member's own entry is
included while they have not deleted their data. `hidden` is present only for
the caller's own entry. Answers are filtered to the club's applicable
questions.

### GET /me/library

Returns `PersonalLibraryResponse`: the caller's own tracked, completed, rated,
liked, answered, hidden, or skipped items across all clubs (and items no longer
in any club), including completion history in `participation.completionDates`.
Items are sorted by title (case-insensitive) then `mediaId`. `clubRevokedAt` is
set when the item is currently revoked from the club view only. Requires an
authenticated identity (`401` otherwise); operates on the caller only.

### POST /me/items/{mediaId}/revoke

Body: `{ "scope": "CLUB" | "PERSONAL" }` (required; any other value or unknown
key is `400`). `{mediaId}` is the canonical media id (e.g. `hardcover:1`; a
URL-encoded colon is accepted). Unknown item for the caller is `404`.

- `CLUB`: revokes the item from every club view (`clubRevokedAt` set) while
  keeping the data in the caller's personal library. Clubs that contain the
  same canonical item no longer include the caller's participation.
- `PERSONAL`: permanently deletes the caller's item row and completion history
  everywhere.
- After either scope, any club item for which the caller was the only member
  whose club-readable data counted as sharing (tracked progress, completion
  state/history, rating, liked, answers, or skipped; a private hide-only row
  does not count) is archived, and its linked stored meetings and RSVPs are
  removed. Items with another sharing member remain.
- Returns `200` with the updated `PersonalLibraryResponse`. `409` on a
  concurrent member-data change (reload and retry).

### POST /me/items/{mediaId}/share

No body. Deliberately re-shares the item: clears the item's `clubRevokedAt`
flag and clears whole-member revocation flags (`clubDataHiddenAt`,
`memberDeletedAt`) on the caller's memberships, making the item readable by
clubs again. Archived club items are not unarchived. Unknown item is `404`;
`409` on a concurrent change. Returns `200` with the updated
`PersonalLibraryResponse`.

### POST /me/clear

Body: `{ "scope": "CLUB" | "PERSONAL" }` (required; any other value or unknown
key is `400`).

- `CLUB`: sets `clubRevokedAt` on every item row the caller owns; personal data
  is retained.
- `PERSONAL`: removes every item row and completion row and sets
  `memberDeletedAt` on every membership row. Rejoining never restores the data.
- Club items for which the caller was the only sharing member are archived as
  for a single-item revoke.
- A later member-data write through a club starts fresh data and clears the
  whole-member `memberDeletedAt` flag so the new row is readable by clubs again;
  previously deleted rows are never restored.
- Returns `200` with the updated `PersonalLibraryResponse`. `409` on a
  concurrent member-data change.

### GET /books/search

Query: `q=<title or author>` (URL-encoded).

- `q` is required and trimmed; blank is `400`. Returns up to 10 Hardcover
  candidates as `{ "results": [BookCandidate] }` (possibly empty).
- Requires an authenticated identity (`401` otherwise); does not require club
  membership.
- Provider unavailable/rate-limited/not configured: `503`. Invalid provider
  response or rejected credentials: `502`. The API token never leaves the server.

### GET /media/search

Query: `mediaType=MOVIE|TV` and `q=<title>` (URL-encoded).

- `mediaType` is required and must be `MOVIE` or `TV` (`400` otherwise; books
  use `/books/search`). `q` is required and trimmed; blank is `400`. Returns up
  to 10 TMDB candidates as `{ "results": [MediaCandidate] }` (possibly empty).
- Requires an authenticated identity (`401` otherwise); does not require club
  membership.
- Provider unavailable/rate-limited/not configured: `503`. Invalid provider
  response or rejected credentials: `502`. The TMDB Read Access Token never
  leaves the server.

### POST /clubs/{clubId}/books

Body: `{ "hardcoverId": "44767458", "totalChapters": 24? }`

- `hardcoverId` is required (trimmed, non-empty). `totalChapters`, when
  present, must be positive and acts as an optional manual override; the
  Android add-book dialog offers an optional field for it alongside automatic
  chapter metadata.
- If the shared `MEDIA#hardcover:<id>` row already exists, the server reuses it
  directly without calling Hardcover or Open Library, so repeated adds across
  clubs hit the stored catalogue. Otherwise the server fetches the book from
  Hardcover; unknown id: `404`. Metadata comes from the provider and is stored
  once in the shared `MEDIA#hardcover:<id>` row; the club item uses deterministic
  id `book-hardcover-<hardcoverId>` and references `mediaId = hardcover:<id>`.
  It then performs a
  best-effort Open Library `jscmd=details` lookup using the Hardcover default
  physical edition's ISBN (preferring ISBN-13) and stores `totalChapters` plus
  optional `chapterStartPages` on the shared media row. Lookup failures, missing
  ISBNs, or absent tables of contents leave chapter metadata unset without
  failing the add. A manual `totalChapters` override is stored on the club item
  and wins; start pages remain exposed only when their count matches the resolved
  chapter total.
- Any `ACTIVE` member may add a book. A new item returns `201`; adding the same
  book to the same club again is idempotent and returns `200` with the updated
  library snapshot, without creating a duplicate row. Adding an item only adds
  the club item; it never copies or creates member-owned data.
- Errors: `400` invalid body/fields; `403` non-member/unknown member; `404`
  unknown club or book; `502`/`503` provider errors as above.

### POST /clubs/{clubId}/media

Body: `{ "mediaType": "MOVIE" | "TV", "tmdbId": "550" }`

- `mediaType` must be `MOVIE` or `TV` (`400` otherwise); `tmdbId` is required
  and must be a positive TMDB numeric id (`400` otherwise).
- The server fetches the title from TMDB; unknown id: `404`. Metadata comes
  from the provider and is stored in the shared catalogue row
  (`MEDIA#tmdb_movie:<id>` or `MEDIA#tmdb_tv:<id>`); the club item uses
  deterministic id `movie-tmdb-<id>` or `tv-tmdb-<id>` and references that
  `mediaId`. TMDB metadata older than six months is refetched and replaced when
  re-added; fresh rows are reused.
- Any `ACTIVE` member may add a title. A new item returns `201`; adding the same
  media type and TMDB id to the same club again is idempotent and returns `200`
  with the updated library snapshot, without creating a duplicate row. Adding
  an item only adds the club item; it never copies or creates member-owned data.
- Errors: `400` invalid body/fields; `403` non-member/unknown member; `404`
  unknown club or title; `502`/`503` provider errors as above.

### PUT /clubs/{clubId}/books/{bookId}/progress

Body: `{ "method": "PAGES" | "CHAPTERS" | "AUDIO_POSITION" | "WATCHED", "current": 10, "total": 320 }`
or `{ "progress": null }` (also accepts an all-null progress body) to clear.
TV shows use
`{ "method": "SEASON_EPISODE", "currentSeason": 2, "currentEpisode": 5, "seasonEpisodeCounts": [7, 13, 13, 13, 16] }`.
`seasonEpisodeCounts` may be omitted when the show has TMDB metadata counts or
when `totalSeasons`/`totalEpisodes` are supplied instead (uniform counts are
built).

- Writes the caller's own member-owned row for the item's canonical `mediaId`
  (the same row is shared by every club that contains the item); updates the
  addressed club item's activity window to 7 days and records the caller's
  `lastWriteAt` in that club. Other clubs' item activity windows are not
  touched.
- Methods must match the item's `mediaType` (`400` otherwise): books accept
  `PAGES`, `CHAPTERS`, or `AUDIO_POSITION` (`current` and `total` in seconds),
  movies accept `WATCHED` (`total` must be 1, `current` 0 or 1), TV shows accept
  `SEASON_EPISODE`. `PERCENT` is not a backend method (`400`).
- For non-TV methods `current` must be `0..total` and `total` positive
  (`400` otherwise). For TV, counts must be positive, `currentSeason` 0 means
  `currentEpisode` 0, otherwise `currentEpisode` must be within that season's
  episode count; `currentSeason` cannot exceed total seasons.
- Clearing resets progress to untracked (`progress: null`) and clears the
  current `completed` flag while preserving completion-date history,
  `hasCompletedBefore`, rating, and answers. It works for all media types.
- `400` invalid method/progress/mismatched media type; `404` unknown
  club/book; `409` concurrent participation change (reload and retry).

### POST /clubs/{clubId}/books/{bookId}/complete

No body. Marks the caller's participation complete for any media type (fills
tracked progress to 100% and appends a completion date; untracked progress
stays untracked and displays 100%). Records the caller's `lastWriteAt`. `409`
if already completed; `404` unknown club/book; `409` concurrent change.

### POST /clubs/{clubId}/books/{bookId}/complete-before-joining

No body. Marks the caller's participation complete when they finished the item
before joining, for any media type: fills tracked progress to 100%, sets
`completed` and `hasCompletedBefore`, and does not invent or append a completion
date. Refreshes the item activity window to 7 days, records the caller's
`lastWriteAt`, and emits the normal completion notification. `409` if already
completed; `404` unknown club/book; `409` concurrent change; `403` non-member or
former member.

### DELETE /clubs/{clubId}/books/{bookId}/completions

Body: `{ "completedAt": "<ISO-8601 UTC instant>" }` (required; unknown keys or
malformed timestamps are `400`). Deletes that completion-date row from the
caller's own history. Removing the most recent read also clears the current
`completed` flag; removing an older date leaves it set. `hasCompletedBefore`,
progress, rating, like, and answers are unchanged. Does not refresh the item
activity window; records the caller's `lastWriteAt`. `404` unknown club/book or
when the caller has no completion on that instant; `409` concurrent change;
`403` non-member or former member.

### DELETE /clubs/{clubId}/books/{bookId}

No body. Directly archives an item only when it has no member club-readable
data: no participation passing `ItemSharing.sharesWithClub` (tracked progress,
completion state/history, rating, liked, answers, or skipped for a membership
and share the club can read; private hide-only rows do not count). Any `ACTIVE`
member may call it; it records the caller's `lastWriteAt` and removes stored
linked meetings and RSVPs in the same transaction, leaving member-owned rows
and shared catalogue rows intact. Returns `200` with the updated
`LibraryResponse`. `409` when member data exists (use a `DELETE_ITEM`
proposal), when the item is already archived, or on a concurrent change; `404`
unknown club/book; `403` non-member or former member.

### PUT /clubs/{clubId}/books/{bookId}/rating

Body: `{ "rating": 8.5 }` or `{ "rating": null }` to clear.

- Writes only the caller's own member-owned item row; the book must be currently
  completed (`409` otherwise). Setting or clearing a rating refreshes the
  addressed club item's activity window to 7 days and records the caller's
  `lastWriteAt`. Other clubs containing the same item see the rating.
- `rating` must be a JSON number from `0.0` to `10.0` with at most one decimal
  place; missing or invalid values are `400`. `404` unknown club/book; `409`
  concurrent participation change.

### PUT /clubs/{clubId}/books/{bookId}/liked

Body: `{ "liked": true }` or `{ "liked": false }` (false returns to neutral).

- Writes only the caller's own participation; the item must be currently
  completed (`409` otherwise). Setting or clearing a like refreshes the item
  activity window to 7 days and records the caller's `lastWriteAt`. Works for
  books, movies, and TV shows through the item id.
- `liked` must be a JSON boolean; missing, null, non-boolean, or unknown keys
  are `400`. `404` unknown club/item; `409` concurrent participation change.
  `liked` is visible to the club like `rating` and survives rereads.

### PUT /clubs/{clubId}/books/{bookId}/hidden

Body: `{ "hidden": true }` or `{ "hidden": false }`.

- Private to the caller: removes the item only from the caller's Ongoing view;
  other members' responses never reveal it (`hidden` is `null` for them).
- Does not refresh the item activity window; records the caller's `lastWriteAt`.
  `400` missing/non-boolean flag; `404` unknown club/book; `409` concurrent change.

### PUT /clubs/{clubId}/books/{bookId}/skipped

Body: `{ "skipped": true }` or `{ "skipped": false }` (undo).

- Visible to the club; keeps the item in Ongoing and replaces progress display
  with "Intending to skip". Books and TV shows only; movies return `400`. Does
  not refresh the item activity window; records the caller's `lastWriteAt`.
  `400` missing/non-boolean flag; `404` unknown club/book; `409` concurrent
  change.

### POST /clubs/{clubId}/questions

Body: `{ "prompt": "...", "scope": "ITEM" | "CLUB" | "MEDIA_TYPE", "bookId": "<bookId>"?, "mediaType": "BOOK" | "MOVIE" | "TV"? }`

- Any `ACTIVE` member may add a question (`403` otherwise); records the
  caller's `lastWriteAt` but does not refresh any item's activity window.
  Unknown JSON keys are `400`.
- `prompt` is trimmed and must be 1–280 characters (`400` otherwise). `scope`
  must be `ITEM`, `CLUB`, or `MEDIA_TYPE`. `CLUB` forbids both `bookId` and
  `mediaType` (`400`); `MEDIA_TYPE` requires a valid `mediaType` and forbids
  `bookId` (`400`); `ITEM` requires a non-blank `bookId` of a book in the club
  and forbids `mediaType` (`400` missing/blank, `404` unknown book). The server
  generates `question-<uuid>` and stores it at
  `PK=CLUB#<clubId>, SK=QUESTION#<questionId>`.
- Returns `201` `LibraryResponse`. `401` missing identity; `404` unknown club;
  `409` retryable conflict.

### PUT /clubs/{clubId}/questions/{questionId}

Body: `{ "prompt": "..." }` only.

- Only `prompt` is accepted; any other key (including `scope`, `bookId`, or
  `mediaType`) is `400`. Scope, bookId, and mediaType are immutable. Prompt is
  trimmed, 1–280 characters (`400` otherwise).
- The built-in default question cannot be edited or deleted (`400`); an unknown
  or archived question is `404`. Any `ACTIVE` member may edit (`403`
  otherwise); records the caller's `lastWriteAt` and does not refresh item
  activity. Deleting a stored question requires a `DELETE_QUESTION` proposal.
- Returns `200` `LibraryResponse`. `401` missing identity; `404` unknown club;
  `409` concurrent change.

### PUT /clubs/{clubId}/books/{bookId}/answers

Body: `{ "answers": { "<questionId>": "..." | null, ... } }`

- Saves multiple answer changes in one participation write. Each value must be
  a JSON string or `null`; answers are trimmed and blank/`null` clears them.
  Unknown outer keys or malformed values are `400`.
- The book must be currently completed (`409` otherwise). Every question id
  must be the built-in default question or a non-archived stored question
  applicable to the item (`404` unknown; `400` not applicable). An empty
  `answers` object returns the current snapshot without writing.
- Setting or clearing an answer refreshes the book's 7-day activity window and
  records the caller's `lastWriteAt`. If any answer actually changes, emits one
  `ANSWERS_UPDATED` notification per item; unchanged answers emit none.
- Returns `200` `LibraryResponse`. `401` missing identity; `403` non-`ACTIVE`
  membership; `409` concurrent participation change.

### PUT /clubs/{clubId}/books/{bookId}/answers/{questionId}

Body: `{ "answer": "..." }` or `{ "answer": null }` to clear.

- Only `answer` is accepted; it must be a JSON string or `null` (`400`
  otherwise). The answer is trimmed; blank or `null` clears it; values longer
  than 2000 characters are `400`.
- Writes only the caller's own participation; the book must be currently
  completed (`409` otherwise). `questionId` must be the built-in default
  question or a non-archived stored question (`404` otherwise); an `ITEM`
  question that belongs to another item or a `MEDIA_TYPE` question for another
  media type is `400`. Unknown book is `404`.
- Setting or clearing an answer refreshes the book's 7-day activity window and
  records the caller's `lastWriteAt`. Answers are optional, editable,
  clearable, and survive rereads. Emits `ANSWERS_UPDATED` when the answer value
  changes.
- Returns `200` `LibraryResponse`. `401` missing identity; `403` non-`ACTIVE`
  membership; `409` concurrent participation change.

### POST /clubs/{clubId}/invites

Body: optional `{ "memberName": "..."? }`

- Only an `ACTIVE` member may create an invite (`403` otherwise).
- Returns `201` `{ "code": "ABCD2345", "link": "com.flo.mediaclub://join?code=ABCD2345", "expiresAt": "<instant>" }`.
- Codes are 8 characters from `ABCDEFGHJKLMNPQRSTUVWXYZ23456789`, reusable, and
  valid 14 days (`PK=INVITE#<code>, SK=META`).
- If `memberName` is supplied, the caller's stored display name is refreshed
  and `lastWriteAt` is updated.
- `400` invalid memberName; `409` could not allocate a code, retry.

### POST /clubs/{clubId}/leave

No body. Self-leave only.

- Returns `200` `{ "clubId": "...", "status": "LEFT" }`.
- Already `LEFT`: idempotent `200`; `KICKED`: `409`; non-member: `403`; unknown
  club: `404`. Membership row and `USER#` index are mirrored to `LEFT`;
  revocation flags and member-owned data are retained.

### GET /clubs/{clubId}/meetings

Query: optional `from=<instant>&to=<instant>` (both ISO-8601 UTC, URL-encoded)
to select a calendar window; omit both for the default view.

- Without a range: returns `MeetingsResponse` with stored one-off meetings,
  stored occurrences, and projected occurrences for the next 8 weeks (extended
  to cover stored future rows).
- With a range: both `from` and `to` are required together, `to` must be after
  `from`, the span must not exceed 366 days, and `to` must be within 10 years
  of now (`400` otherwise). Recurring occurrences are projected logically across
  the whole window without storing rows, and one-off meetings and stored
  occurrences are filtered by their effective `startsAt`.
- `403` if the caller is not a member of the club; `404` if the club does not
  exist. Former (`LEFT`/`KICKED`) members with a membership row can still read,
  like the library. A best-effort cleanup removes stored meetings more than 7
  days past and folds the series rotation anchor forward first.

### POST /clubs/{clubId}/meetings

Body: `{ "startsAt": "<ISO-8601 UTC instant>", "bookId": "<bookId>"?, "hasTime": true | false? }`

- One-off meetings only; multiple per club and per book are allowed. No title
  or owner field; the server generates `meeting-<uuid>` with `ACTIVE` status.
- `startsAt` is required and must be an ISO-8601 instant; invalid/missing is
  `400`. `hasTime` defaults to `true`; when `false`, `startsAt` must be
  midnight UTC (`00:00:00Z`) representing the calendar date (`400` otherwise).
  Unknown JSON keys are rejected with `400`. `bookId`, when non-null,
  must be a non-blank id of a book in the club (`404` otherwise).
- If linked, the book's activity window is refreshed to 7 days at creation time
  (reviving stale items) atomically with the meeting write. Unlinked meetings
  reset nothing.
- Requires an `ACTIVE` membership (`403` otherwise); records the caller's
  `lastWriteAt`. Returns `201` `MeetingsResponse`. `409` on retryable conflict.

### PUT /clubs/{clubId}/meetings/{meetingId}

Body: `{ "startsAt": "<ISO-8601 UTC instant>", "bookId": "<bookId>" | null, "hasTime"?: true | false }`

- Replaces the schedule and optional link; omitting `bookId` or sending `null`
  unlinks the meeting. Omitting `hasTime` or sending `null` keeps the meeting's
  current value; when `hasTime` is `false`, `startsAt` must be midnight UTC
  for one-off meetings or 00:00 in the series timezone for regular
  occurrences (`400` otherwise). Edits never refresh or rewind item activity, including
  when they add or change a link. Unknown keys/fields are `400`. Editing a
  projected series occurrence materializes it; editing a stored occurrence
  overrides its `startsAt`/`bookId` while keeping its series slot and picker.
  Clearing a linked book or changing the date does not change the rotation.
  (The meeting stays the same logical event; any change is stored on its
  override row.)
- Canceled meetings cannot be edited (`409`). Unknown meeting or book is `404`;
  non-member/inactive member is `403`; unknown club is `404`; concurrent change
  is `409`. Returns `200` `MeetingsResponse`.

### POST /clubs/{clubId}/meetings/{meetingId}/cancel

No body.

- Cancels the meeting (`CANCELED` status). Cancel is terminal and idempotent;
  the meeting stays visible and can no longer be edited or given RSVPs (`409`).
  Does not refresh item activity. `403` non-member or inactive member; `404`
  unknown club/meeting; `409` concurrent change. Returns `200`
  `MeetingsResponse`.

### PUT /clubs/{clubId}/meetings/{meetingId}/rsvp

Body: `{ "response": "YES" | "NO" | null }`

- Sets, changes, or clears the caller's own RSVP; `null` clears so absence is
  normal again. Strictly `YES` or `NO`; missing/invalid values or unknown keys
  (such as a spoofed `memberId`) are `400`. Identity always comes from the
  authenticated caller.
- Member-owned, one row per member and meeting; the club can read all members'
  responses in `MeetingsResponse`. Canceled meetings cannot receive RSVPs
  (`409`). Requires an `ACTIVE` membership (`403` otherwise) and records the
  caller's `lastWriteAt`. `404` unknown club/meeting; `409` concurrent change.
  Returns `200` `MeetingsResponse`.
- For a series occurrence, `NO` is the only way to decline and it skips the
  caller's picker turn for that occurrence (see the rotation rules under
  `POST /clubs/{clubId}/series`); clearing the RSVP or changing it to `YES`
  removes that skip. RSVPing to a projected occurrence materializes it;
  clearing the RSVP on a projected occurrence is a no-op that stores no row.

### POST /clubs/{clubId}/series

Body: `{ "startDate": "2026-12-18", "frequency": "WEEKLY" | "MONTHLY"?, "localTime": "19:30", "timeZone": "America/Denver", "rotation": ["<memberId>"]?, "hasTime"?: true | false }`

- Creates an open-ended recurring series (`series-<uuid>`) starting on
  `startDate` (YYYY-MM-DD in `timeZone`); no occurrence is projected before
  the start date. `frequency` defaults to `WEEKLY` (same weekday as
  `startDate`); `MONTHLY` repeats on the ordinal weekday of `startDate` (e.g.
  `2026-12-18` is the third Friday, so occurrences are the third Friday of each
  month; months without that ordinal weekday are skipped). `dayOfWeek` is
  accepted as a legacy alternative when `startDate` is omitted (the start date
  is then the first occurrence date); when both are sent they must agree.
  `localTime` is 24h `HH:mm`; `timeZone` is a valid IANA region id. `rotation`
  is an optional ordered list of unique `ACTIVE` member ids (empty or omitted
  means no picker; unknown/inactive/blank/duplicate ids are `400`). `hasTime`
  defaults to `true`; when `false` the series is date-only and `localTime` is
  optional and stored as `00:00`. Unknown JSON keys are `400`.
- Occurrences are not stored: the response projects upcoming occurrences as
  `virtual: true` with deterministic ids. Picker rotation: occurrences are
  processed in order against the rotation queue. A canceled occurrence consumes
  no one (front of queue stays picker, queue unchanged); otherwise the first
  member in queue order who has not RSVP'd `NO` to that occurrence is its
  picker and moves to the back of the queue, while members who RSVP'd `NO`
  keep their place so their turn is deferred to a later occurrence (rotation
  A→B→C→D with B's pick: if B and C RSVP `NO`, D picks this week, then B, then
  C; if B also RSVPs `NO` next week, C picks next week, then B, then A). If
  every rotation member RSVP'd `NO` (or the rotation is empty), `pickerId` is
  null, the queue does not advance, and the occurrence stays `ACTIVE`. The
  series stores its current queue (`rotationOrder`) anchored at
  `rotationStartSlot` so the next picker is stable as time passes. No item
  activity is refreshed. Requires an `ACTIVE` membership (`403`); records the
  caller's `lastWriteAt`. Returns `201` `MeetingsResponse`; `409` on retryable
  conflict.

### PUT /clubs/{clubId}/series/{seriesId}

Body: `{ "startDate"?: "YYYY-MM-DD", "frequency"?: "WEEKLY" | "MONTHLY", "dayOfWeek"?: "...", "localTime"?: "HH:mm", "rotation"?: ["<memberId>"], "hasTime"?: true | false }`

- Omitted fields stay unchanged; an empty body (no field at all) is `400`.
  `hasTime: false` normalizes `localTime` to `00:00`; switching back to `true`
  without `localTime` keeps the current time (so callers should send a time
  when enabling it).
- Changing `startDate`/`frequency`/`dayOfWeek`/`localTime` (or switching
  `hasTime` to `false`, which moves the time to `00:00`) reschedules every
  stored future occurrence of the series to the new schedule by preserving its
  occurrence offset from the next occurrence (status, book, RSVPs and rotation
  queue are kept); stored future occurrences take the series' new `hasTime`.
  `dayOfWeek` is a legacy alias that shifts the start date within the same
  week (weekly) or to the same ordinal weekday (monthly). Past stored
  occurrences are never rewritten.
  Changing `rotation` resets the queue to the new order starting with its
  first member at the next upcoming occurrence and recomputes future pickers.
  No item activity is refreshed.
- `400` invalid fields/rotation; `403` non-member/inactive; `404` unknown
  club/series; `409` concurrent change. Returns `200` `MeetingsResponse`.

### DELETE /clubs/{clubId}/series/{seriesId}

- Stops the series: deletes the series row and its future stored occurrences
  and their RSVPs; past occurrences stay until cleaned up. No item activity is
  refreshed. `403` non-member/inactive; `404` unknown club/series; `409`
  concurrent change. Returns `200` `MeetingsResponse`.

### GET /clubs/{clubId}/proposals

Returns `ProposalsResponse` for club members (including former members with a
membership row, like the library). Pending proposals prune voters who left,
were kicked, or have been inactive for more than 90 days; the outcome is
recomputed and an approved effect for any kind is applied (`DELETE_ITEM`
archive/cascade, `DELETE_QUESTION` archive, `KICK_MEMBER`,
`REVOKE_MEMBER_DATA`, or `DELETE_CLUB`; an approved `DELETE_CLUB` still returns
the updated snapshot and later routes are `404`). `403` non-member; `404`
unknown club.

### POST /clubs/{clubId}/proposals

Body: `{ "kind": "<kind>", "bookId": "<bookId>"?, "targetId": "<userId>"?, "questionId": "<questionId>"? }`

- Supported kinds: `DELETE_ITEM` (requires `bookId`, rejects `targetId` and
  `questionId`), `DELETE_QUESTION` (requires `questionId`, rejects `bookId` and
  `targetId`), `KICK_MEMBER` and `REVOKE_MEMBER_DATA` (require `targetId`,
  reject `bookId` and `questionId`), and `DELETE_CLUB` (takes none).
  Missing/unknown `kind`, unknown keys, wrong or blank ids, deleting the
  built-in default question, and self-kick are `400`; unknown book, target
  member, or question is `404`; an archived question is `404`.
- A pending proposal for the same action target (same book, same question, same
  member, or any pending `DELETE_CLUB`) is `409`. `KICK_MEMBER` requires an
  `ACTIVE` target (`409` otherwise); `REVOKE_MEMBER_DATA` rejects a target
  whose access is already revoked or whose data was deleted (`409`).
- Eligible voters for `DELETE_ITEM` are `ACTIVE` members with a write within
  90 days whose club-readable participation is tracked, completed, or rated.
  Eligible voters for `DELETE_QUESTION` are `ACTIVE` members with a write
  within 90 days whose club-readable data includes a non-blank answer to that
  question (answers live on participation rows). Club-wide kinds use all active
  members, counting the creator as active. The target is never eligible for a
  kick; for a data revocation an active non-kicked target is eligible (their
  own yes is required) while an inactive or former target is not. The eligible
  set is fixed at creation and never grows; empty sets stay pending except that
  an untouched item with no member club-readable data can be directly removed
  with `DELETE /clubs/{clubId}/books/{bookId}` by any active member.
- Requires an `ACTIVE` membership (`403` otherwise) and records the caller's
  `lastWriteAt`. Returns `201` `ProposalsResponse`.

### PUT /clubs/{clubId}/proposals/{proposalId}/vote

Body: `{ "vote": "YES" | "NO" | null }`

- Casts/changes the caller's vote, or withdraws it with `null`. Identity comes
  from the caller; unknown keys or other values are `400`.
- Only eligible active members may vote (`403` otherwise); withdrawing without
  a vote and voting on a decided proposal are `409`; unknown proposal is `404`.
- Inactive/left/kicked voters are pruned before the vote; if the remaining
  eligible voters have all said yes the proposal is approved and its effect is
  applied in the same transaction: `DELETE_ITEM` archives the book and removes
  its linked stored meetings/RSVPs; `DELETE_QUESTION` archives the question
  row (it leaves `LibraryResponse.questions`, cannot be edited or answered, and
  its answers stay on member-owned participation rows); `KICK_MEMBER` marks the
  target `KICKED`;
  `REVOKE_MEMBER_DATA` sets `clubDataHiddenAt` and archives items with no other
  club-readable member still sharing data (the member's own row is untouched);
  `DELETE_CLUB` hard-deletes club-owned rows while keeping member-owned rows
  (stored outside the club partition), memberships, and the shared catalogue
  (the club `META` row is deleted in the transaction and the remaining
  club-owned rows are cleaned up best-effort). Records the caller's `lastWriteAt`.
  Returns `200` `ProposalsResponse` (an approved `DELETE_CLUB` still returns the
  updated snapshot).

### POST /clubs/{clubId}/proposals/{proposalId}/cancel

No body.

- Only an eligible active member who has not voted `YES` (blocking the vote)
  may cancel (`403` ineligible; `409` if they voted yes or the proposal is
  decided; `404` unknown club/proposal). Records `cancelledBy` and the caller's
  `lastWriteAt`. Returns `200` `ProposalsResponse`.
