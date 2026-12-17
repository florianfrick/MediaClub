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
  `404`, `409`, or `410`. Unknown routes return `404`.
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
| POST | `/clubs/{clubId}/books` | 201 | Updated `LibraryResponse` |
| PUT | `/clubs/{clubId}/books/{bookId}/progress` | 200 | Updated `LibraryResponse` |
| POST | `/clubs/{clubId}/books/{bookId}/complete` | 200 | Updated `LibraryResponse` |
| POST | `/clubs/{clubId}/invites` | 201 | `InviteResponse` |
| POST | `/clubs/{clubId}/leave` | 200 | `LeaveResponse` |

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
      "id": "book-<uuid>",
      "title": "...",
      "author": "...",
      "totalPages": 320,
      "totalChapters": 24,
      "activity": { "lastActivityAt": "<instant>", "windowDays": 30 },
      "participation": {
        "<memberId>": {
          "progress": { "method": "PAGES", "current": 10, "total": 320 },
          "completed": false,
          "hasCompletedBefore": false,
          "completionDates": []
        }
      }
    }
  ]
}
```

`totalPages`, `totalChapters`, and `progress` may be `null` when unset.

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

### POST /clubs/{clubId}/books

Body: `{ "title": "...", "author": "...", "totalPages": 320?, "totalChapters": 24? }`

- `title` and `author` are required (trimmed, non-empty).
- `totalPages`/`totalChapters`, when present, must be positive.
- Manual metadata only for now (`docs/decisions/0004-manual-book-storage.md`).
- Any club member may add a book. Returns the updated library snapshot.

### PUT /clubs/{clubId}/books/{bookId}/progress

Body: `{ "method": "PAGES" | "CHAPTERS", "current": 10, "total": 320 }`

- Writes the caller's own participation only; updates the item activity window.
- `400` invalid method/progress; `404` unknown club/book; `409` concurrent
  participation change (reload and retry).

### POST /clubs/{clubId}/books/{bookId}/complete

No body. Marks the caller's participation complete (fills progress to 100% and
appends a completion date). `409` if already completed; `404` unknown
club/book; `409` concurrent change.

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
