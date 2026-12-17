# API

The HTTP API contract shared by the local server (`:backend:run`) and the
deployed API Gateway HTTP API v2 Lambda (`ApiGatewayHandler`). `ClubApi` in
`backend/` is the single implementation; route definitions also live in
`infra/lib/mediaclub-stack.ts` for the deployed HTTP API.

This is an implementation reference, not product spec. Product and domain
rules are in `docs/DESIGN.md`; non-obvious choices are recorded in
`docs/decisions/`.

## Conventions

- JSON request/response bodies, ISO-8601 UTC timestamps.
- Errors return `{ "error": "<message>" }` with status `400`, `401`, `403`,
  `404`, `409`, `410`, `502`, or `503`. Unknown routes return `404`.
  `503` means the book metadata provider is unavailable, rate-limited, or not
  configured; `502` means the provider returned an invalid response or rejected
  its credentials.
- Every route requires an authenticated identity; a missing identity is `401`.
  - Deployed path: API Gateway JWT authorizer validates the Cognito access
    token (`Authorization: Bearer <token>`); the Lambda reads the `sub` claim.
    `X-Dev-User-Id` is never read by the Lambda.
  - Local server only: `X-Dev-User-Id: <id>` is the dev identity stub.

## Routes

| Method | Path | Success | Result |
| --- | --- | --- | --- |
| GET | `/clubs` | 200 | `{ "clubs": [Club] }` — clubs where the caller has an active membership |
| POST | `/clubs` | 201 | `Club` |
| POST | `/clubs/join` | 200/201 | `Club` (201 new member, 200 reactivated or already active) |
| GET | `/clubs/{clubId}/library` | 200 | `LibraryResponse` |
| GET | `/books/search?q=<query>` | 200 | `{ "results": [BookCandidate] }` |
| POST | `/clubs/{clubId}/books` | 201/200 | Updated `LibraryResponse` (201 new item, 200 already present) |
| PUT | `/clubs/{clubId}/books/{bookId}/progress` | 200 | Updated `LibraryResponse` |
| POST | `/clubs/{clubId}/books/{bookId}/complete` | 200 | Updated `LibraryResponse` |
| PUT | `/clubs/{clubId}/books/{bookId}/rating` | 200 | Updated `LibraryResponse` |
| PUT | `/clubs/{clubId}/books/{bookId}/hidden` | 200 | Updated `LibraryResponse` |
| PUT | `/clubs/{clubId}/books/{bookId}/skipped` | 200 | Updated `LibraryResponse` |
| POST | `/clubs/{clubId}/invites` | 201 | `InviteResponse` |
| POST | `/clubs/{clubId}/leave` | 200 | `LeaveResponse` |
| GET | `/clubs/{clubId}/meetings` | 200 | `MeetingsResponse` |
| POST | `/clubs/{clubId}/meetings` | 201 | `MeetingsResponse` |
| PUT | `/clubs/{clubId}/meetings/{meetingId}` | 200 | `MeetingsResponse` |
| PUT | `/clubs/{clubId}/meetings/{meetingId}/skipped` | 200 | `MeetingsResponse` |
| POST | `/clubs/{clubId}/meetings/{meetingId}/cancel` | 200 | `MeetingsResponse` |
| PUT | `/clubs/{clubId}/meetings/{meetingId}/rsvp` | 200 | `MeetingsResponse` |

## Payloads

### Models

```json
Club = { "id": "club-<uuid>", "name": "...", "privacy": "PRIVATE" }

LibraryResponse = {
  "club": Club,
  "members": [ { "id": "<userId>", "name": "..." } ],
  "currentMemberId": "<userId>",
  "books": [
    {
      "id": "book-hardcover-44767458",
      "title": "...",
      "authors": ["..."],
      "totalPages": 320,
      "totalChapters": 24,
      "audioSeconds": 75600,
      "coverUrl": "https://...",
      "releaseYear": 1965,
      "activity": { "lastActivityAt": "<instant>", "windowDays": 30 },
      "participation": {
        "<memberId>": {
          "progress": { "method": "PAGES", "current": 10, "total": 320 },
          "completed": false,
          "hasCompletedBefore": false,
          "rating": null,
          "completionDates": [],
          "hidden": false,
          "skipped": false
        }
      }
    }
  ]
}

BookCandidate = {
  "hardcoverId": "44767458",
  "title": "...",
  "authors": ["..."],
  "totalPages": 412,
  "audioSeconds": 75600,
  "coverUrl": "https://...",
  "releaseYear": 1965
}

MeetingsResponse = {
  "club": Club,
  "members": [ { "id": "<userId>", "name": "..." } ],
  "currentMemberId": "<userId>",
  "meetings": [
    {
      "id": "meeting-<uuid>",
      "startsAt": "<instant>",
      "bookId": "book-hardcover-44767458" | null,
      "status": "ACTIVE" | "SKIPPED" | "CANCELED",
      "rsvps": { "<memberId>": "YES" | "NO" },
      "createdAt": "<instant>",
      "updatedAt": "<instant>"
    }
  ]
}
```

`rsvps` only contains members who responded; a missing key means no response
and is normal.

`totalPages`, `totalChapters`, `audioSeconds`, `coverUrl`, `releaseYear`,
`progress`, and `rating` may be `null` when unset. `authors` is a list of
author names (empty only if the provider has none).
`rating` is a number from `0.0` to `10.0` with at most one decimal place.
`hidden` is present only for the caller's own participation entry (`true`/`false`)
and is `null` for every other member, so hiding never leaks. `skipped` is
visible to all club members.

### POST /clubs

Body: `{ "name": "...", "memberName": "..."? }`

- `name` is trimmed and must be 1–80 characters; `privacy` defaults to
  `PRIVATE`; the server generates `club-<uuid>`.
- Club, creator membership, and my-clubs index row are written atomically
  (`docs/decisions/0010-club-creation.md`).
- `memberName` is optional, trimmed, 1–80 characters; an explicit blank or
  over-long value is `400`. Omitting it falls back to the user id.
- Errors: `400` invalid body/name/memberName; `409` retry.

### POST /clubs/join

Body: `{ "code": "...", "memberName": "..."? }`

- `code` is trimmed and uppercased, then shape-checked (`400` if malformed).
- Unknown code or club: `404`; expired code: `410`.
- New member: `201`; reactivated `LEFT`/`KICKED` member: `200` on the same
  membership row (revocation flags preserved); already active: idempotent `200`
  with no write. Concurrent membership change: `409`.
- See `docs/decisions/0011-invites-join-leave.md`.

### GET /clubs/{clubId}/library

Returns `LibraryResponse`. `403` if the caller is not a member of the club;
`404` if the club does not exist.

### GET /books/search

Query: `q=<title or author>` (URL-encoded).

- `q` is required and trimmed; blank is `400`. Returns up to 10 Hardcover
  candidates as `{ "results": [BookCandidate] }` (possibly empty).
- Requires an authenticated identity (`401` otherwise); does not require club
  membership.
- Provider unavailable/rate-limited/not configured: `503`. Invalid provider
  response or rejected credentials: `502`. The API token never leaves the server.

### POST /clubs/{clubId}/books

Body: `{ "hardcoverId": "44767458", "totalChapters": 24? }`

- `hardcoverId` is required (trimmed, non-empty). `totalChapters`, when
  present, must be positive; it is the only club-item metadata stored locally
  because Hardcover has no chapter count.
- The server fetches the book from Hardcover; unknown id: `404`. Metadata comes
  from the provider and is stored once in the shared `MEDIA#hardcover:<id>` row;
  the club item uses deterministic id `book-hardcover-<hardcoverId>` and
  references `mediaId = hardcover:<id>` (`docs/decisions/0014-hardcover-book-metadata.md`).
- Any club member may add a book. A new item returns `201`; adding the same
  book to the same club again is idempotent and returns `200` with the updated
  library snapshot, without creating a duplicate row.
- Errors: `400` invalid body/fields; `403` non-member/unknown member; `404`
  unknown club or book; `502`/`503` provider errors as above.

### PUT /clubs/{clubId}/books/{bookId}/progress

Body: `{ "method": "PAGES" | "CHAPTERS", "current": 10, "total": 320 }`

- Writes the caller's own participation only; updates the item activity window.
- `400` invalid method/progress; `404` unknown club/book; `409` concurrent
  participation change (reload and retry).

### POST /clubs/{clubId}/books/{bookId}/complete

No body. Marks the caller's participation complete (fills progress to 100% and
appends a completion date). `409` if already completed; `404` unknown
club/book; `409` concurrent change.

### PUT /clubs/{clubId}/books/{bookId}/rating

Body: `{ "rating": 8.5 }` or `{ "rating": null }` to clear.

- Writes only the caller's own participation; the book must be currently
  completed (`409` otherwise). Setting or clearing a rating refreshes the item
  activity window to 7 days.
- `rating` must be a JSON number from `0.0` to `10.0` with at most one decimal
  place; missing or invalid values are `400`. `404` unknown club/book; `409`
  concurrent participation change.

### PUT /clubs/{clubId}/books/{bookId}/hidden

Body: `{ "hidden": true }` or `{ "hidden": false }`.

- Private to the caller: removes the book only from the caller's Ongoing view;
  other members' responses never reveal it (`hidden` is `null` for them).
- Does not refresh the item activity window. `400` missing/non-boolean flag;
  `404` unknown club/book; `409` concurrent change.

### PUT /clubs/{clubId}/books/{bookId}/skipped

Body: `{ "skipped": true }` or `{ "skipped": false }` (undo).

- Visible to the club; keeps the book in Ongoing and replaces progress display
  with "Intending to skip". Books only. Does not refresh the item activity
  window. `400` missing/non-boolean flag; `404` unknown club/book; `409`
  concurrent change.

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

Returns `MeetingsResponse`. `403` if the caller is not a member of the club;
`404` if the club does not exist. Former (`LEFT`/`KICKED`) members with a
membership row can still read, like the library.

### POST /clubs/{clubId}/meetings

Body: `{ "startsAt": "<ISO-8601 UTC instant>", "bookId": "<bookId>"? }`

- One-off meetings only; multiple per club and per book are allowed. No title
  or owner field; the server generates `meeting-<uuid>` with `ACTIVE` status.
- `startsAt` is required and must be an ISO-8601 instant; invalid/missing is
  `400`. Unknown JSON keys are rejected with `400`. `bookId`, when non-null,
  must be a non-blank id of a book in the club (`404` otherwise).
- If linked, the book's activity window is refreshed to 7 days at creation time
  (reviving stale items) atomically with the meeting write. Unlinked meetings
  reset nothing.
- Requires an `ACTIVE` membership (`403` otherwise); records the caller's
  `lastWriteAt`. Returns `201` `MeetingsResponse`. `409` on retryable conflict.

### PUT /clubs/{clubId}/meetings/{meetingId}

Body: `{ "startsAt": "<ISO-8601 UTC instant>", "bookId": "<bookId>" | null }`

- Replaces the schedule and optional link; omitting `bookId` or sending `null`
  unlinks the meeting. Edits never refresh or rewind item activity, including
  when they add or change a link. Unknown keys/fields are `400`.
- Canceled meetings cannot be edited (`409`). Unknown meeting or book is `404`;
  non-member/inactive member is `403`; unknown club is `404`; concurrent change
  is `409`. Returns `200` `MeetingsResponse`.

### PUT /clubs/{clubId}/meetings/{meetingId}/skipped

Body: `{ "skipped": true }` or `{ "skipped": false }` (undo skip).

- Skip is reversible; the meeting stays visible with `SKIPPED` state and
  `ACTIVE` when undone. Does not refresh item activity. Canceled meetings
  cannot be skipped (`409`). `400` missing/non-boolean flag; `403` non-member or
  inactive member; `404` unknown club/meeting; `409` concurrent change.

### POST /clubs/{clubId}/meetings/{meetingId}/cancel

No body.

- Cancels the meeting (`CANCELED` status). Cancel is terminal and idempotent;
  the meeting stays visible and can no longer be edited, skipped, or given
  RSVPs (`409`). Does not refresh item activity. `403` non-member or inactive
  member; `404` unknown club/meeting; `409` concurrent change. Returns `200`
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
