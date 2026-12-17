# Invites, joining, leaving, and member display names

`docs/DESIGN.md` specifies invite links, join/leave, reactivation without
duplicate rows, permanent revocation, and no owner role, but leaves the invite
format/expiry/reuse/storage shape, the display-name source, and exact
join/reactivate/leave semantics open. This note records the minimal choices for
the "make it a club actually shared" slice.

## Decision

- **Member display names:** Cognito access tokens carry only the subject, so
  the app derives a display name from the ID token claims (full `name`, then
  `given_name` + `family_name`, then the email local part, fallback `Member`).
  Local dev capitalizes the dev user id (`alex` -> `Alex`). The client sends it
  as `memberName` on club creation, join, and invite creation. The server trims
  it and requires 1 to 80 characters when present; an explicit blank or
  over-long value is a 400. Omitting `memberName` keeps the legacy fallback (the
  user id on create/join, the stored name on reactivation) for older clients.
  Existing rows whose name is a raw sub are not bulk-rewritten; the caller's
  stored name is refreshed when they next create or join a club or create an
  invite.
- **Invite codes:** 8 characters from the unambiguous uppercase alphabet
  `ABCDEFGHJKLMNPQRSTUVWXYZ23456789` (no `I`, `O`, `0`, `1`), generated
  server-side with `SecureRandom` and stored uppercase. Redemption trims and
  uppercases the input, then validates the shape (400 when malformed).
- **Expiry and reuse:** an invite expires 14 days after creation (UTC). It is
  reusable by any number of people until then; it is not single-use. An
  unknown code returns 404 and an expired code returns 410. Expired rows are
  harmless and need no cleanup job.
- **Invite storage:** one item in the existing single table at
  `PK = INVITE#<code>, SK = META` with `code`, `clubId`, `createdBy`,
  `createdAt`, and `expiresAt`. This gives direct lookup by code without a GSI
  or any new AWS resource. The link is
  `com.flo.mediaclub://join?code=<code>`.
- **Who may invite:** any member whose membership status is `ACTIVE`; a
  non-member gets 403 and a `LEFT`/`KICKED` member gets 403. Creating an invite
  records `lastWriteAt = now` on the creator's membership (invite is a write
  action) and optionally refreshes their display name in the same transaction
  as the invite put. The 90-day active-member rule remains about voting
  relevance; the route gate is membership status `ACTIVE`.
- **Join / reactivate:** `POST /clubs/join` takes `{"code", "memberName"?}`.
  A new member gets an `ACTIVE` membership with `lastWriteAt = now` and no
  revocation flags; the membership row and `USER#<userId>/MEMBERSHIP#<clubId>`
  index row are written atomically with `attribute_not_exists` conditions
  (201 with the club). An existing `LEFT` or `KICKED` membership is reactivated
  in place by rewriting the same membership row and index row in one
  transaction (200 with the club); `clubDataHiddenAt` and `memberDeletedAt` are
  preserved, so rejoining never restores revoked access, and the member's data
  rows are untouched. An already-`ACTIVE` member is an idempotent 200 with no
  write. A concurrent membership race returns 409. The invite must exist, be
  unexpired, and its club must still exist.
- **Self-leave:** `POST /clubs/{clubId}/leave` is only for the caller's own
  active membership; no vote is needed. It atomically sets the membership
  `LEFT` with `lastWriteAt = now` and mirrors `LEFT` to the `USER#` index row
  (200, `{"clubId","status":"LEFT"}`). Revocation flags and all member-owned
  data are retained; the club remains readable to the former member through
  the existing member routes. Leaving again when already `LEFT` is an
  idempotent 200; a `KICKED` member gets 409; a non-member gets 403.
- **Read timeout:** the Android HTTP client uses a 15 s read timeout (up from
  5 s) so the ~7 s Java Lambda cold start does not surface as a connection
  error.

## Why

These choices add no new AWS resources, GSIs, dependencies, or IAM
permissions, keep the single-table lookup pattern, and preserve the design's
member-owned data and permanent-revocation guarantees. Client-supplied display
names are the smallest way to avoid showing raw Cognito subs without trusting
token claims the API authorizer does not carry.

## Rules out

- Invite codes that encode the club id, are stored on the club partition, or
  need a GSI/scan to redeem.
- Single-use invite links, invite expiry longer than 14 days, or client-chosen
  codes.
- Duplicating membership rows on rejoin, or clearing revocation flags when a
  membership is reactivated.
- Bulk-rewriting existing membership rows to fix raw-sub names.
- A vote for self-leave, or allowing a kicked member to self-leave.
- Adding `email`/`name` claims to the access token or new API authorizer IAM
  permissions just to show member names.
