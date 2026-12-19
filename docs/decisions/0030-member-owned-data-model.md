# Member-owned, one-copy data model

The design makes member-owned data (`member_item_data`, completion dates,
answers) live outside any club, with memberships as the permission edge. This
record fixes the storage layout and the HTTP surface used to implement it.

## Storage layout

Member-owned item rows move from the club partition (`CLUB#<clubId>` /
`PARTICIPATION#<bookId>#<memberId>`, `COMPLETION#<bookId>#<memberId>#<instant>`)
to the member's partition, keyed by the canonical media id so the same title in
several clubs is one row:

- `PK = USER#<userId>`, `SK = ITEM#<mediaId>` — `member_item_data`: progress
  method/current/total, `completed`, `hasCompletedBefore`, `ratingTenths`,
  `liked`, `hidden`, `skipped`, `answers` map, `version`, and the per-item
  sharing flags `clubDeletedAt` / `personalDeletedAt`. Domain names remain
  `ItemShare.clubHiddenAt` / `ItemShare.personalDeletedAt`; the stored
  attributes follow the design's `club_deleted_at` / `personal_deleted_at`.
- `PK = USER#<userId>`, `SK = COMPLETION#<mediaId>#<instant>` — one row per
  finished read, carrying `mediaId` and `completedAt`.
- `PK = USER#<userId>`, `SK = MEMBERSHIP#<clubId>` — the existing my-clubs index
  row, also used to find all clubs a member belongs to (including former
  members) when archiving after a revocation.

Club partitions keep club-owned rows (`META`, `BOOK#`, `MEETING#`, `SERIES#`,
`PROPOSAL#`, `VOTE#`, `QUESTION#`), memberships (`MEMBER#`), and RSVP rows.
RSVPs are keyed by a club-owned meeting and have no cross-club identity, so they
stay where they are in this slice even though only the member writes them.
Deleting a club keeps `MEMBER#` and `RSVP#` rows and never touches member data
outside the club partition.

There is no migration of existing `CLUB#/PARTICIPATION#` or
`CLUB#/COMPLETION#` rows: the app is still in development and the old rows are
ignored on read and disposable. `loadClub` reads each member's `USER#` partition
and joins `ITEM#<mediaId>` rows to the club's books by `mediaId`.

## Reading and writing through a club

- A club reads a member's row only while `Access.clubCanRead(membership, share)`
  is true; the owner sees their own row while `Access.ownerCanRead` is true.
  Former (`LEFT`/`KICKED`) members keep their membership row and data, so their
  retained data stays visible in the Club Library.
- Answers are member-owned and stored once, but a club response only exposes
  answers to that club's questions (the built-in default plus its non-archived
  stored questions).
- A club-route write updates the single `USER#<memberId>/ITEM#<mediaId>` row.
  It refreshes the addressed club item's activity window and that club
  membership's `lastWriteAt`; other clubs containing the same title immediately
  see the new progress/rating/answers but their own item activity windows are not
  touched by a write made through another club.
- Adding an item to a club only inserts the club item row; it never copies or
  creates member data.
- Rejoining reactivates the existing membership and preserves whole-member
  revocation flags (`clubDataHiddenAt`, `memberDeletedAt`). Per-item flags live
  on the global member row, so rejoining never restores item access either.

## Personal library and self-revoke API

All routes require an authenticated identity and operate on the caller only.

| Method | Path | Result |
| --- | --- | --- |
| GET | `/me/library` | `PersonalLibraryResponse` — the caller's own tracked/completed/rated/liked/answered items and completion history, outside any club |
| POST | `/me/items/{mediaId}/revoke` | Body `{ "scope": "CLUB" \| "PERSONAL" }`; returns updated `PersonalLibraryResponse` |
| POST | `/me/items/{mediaId}/share` | Deliberate re-share; returns updated `PersonalLibraryResponse` |
| POST | `/me/clear` | Body `{ "scope": "CLUB" \| "PERSONAL" }`; returns updated `PersonalLibraryResponse` |

`scope` is required and must be `CLUB` or `PERSONAL` (`400` otherwise). Unknown
items are `404`.

- `revoke` with `CLUB` sets `clubDeletedAt` on the member's row. The member keeps
  the data in their personal library, but no club can read it.
- `revoke` with `PERSONAL` permanently removes the member's `ITEM#` and
  `COMPLETION#` rows (personal delete everywhere).
- `clear` with `CLUB` sets `clubDeletedAt` on every item row the member owns.
- `clear` with `PERSONAL` removes every `ITEM#`/`COMPLETION#` row and sets
  `memberDeletedAt` on every membership row, matching the design's
  `member_deleted_at` whole-member flag.
- `share` clears `clubDeletedAt` on the item and clears whole-member revocation
  flags (`clubDataHiddenAt`, `memberDeletedAt`) on the caller's memberships,
  which is the deliberate re-share allowed after revocation. Archived club items
  are not unarchived.

## Archiving after revocation

After a self-revoke, personal delete, or clear, a club item is archived (and its
linked stored meetings/RSVPs removed, as for `DELETE_ITEM`) when the caller was
the only member whose data that club could read for the item. "Shares data"
means the member row exists, the club can read it (`Access.clubCanRead`), and it
contains progress, completion state/history, rating, liked, answers, or
skipped. A private hide-only row does not keep an item alive for the club. This
matches the existing club-vote `REVOKE_MEMBER_DATA` rule; club-vote revocation
still leaves the member's row untouched and only sets the membership's
`clubDataHiddenAt`.

## Decisions not fixed by the design

- Per-item share flags are global to the user + canonical item (there is no
  per-club share edge in the data model), so self-revoking an item revokes it
  from every club that has it, and re-sharing makes it visible to clubs again.
- Self clear-everything from the club view uses the per-item `clubDeletedAt`
  flags rather than `clubDataHiddenAt`, so a member can later re-share items
  individually; `clubDataHiddenAt` remains the club-vote whole-member flag.
- The personal library lists every existing member item row with member data,
  sorted by title then media id.
- Archiving only considers club-readable member data, not the club item's
  activity timestamp or unlinked meetings.
- Whole-member clear-all is a single transaction, which is fine for typical
  personal libraries but is bounded by DynamoDB's 100-item transaction limit.
- A member-data write after `clear PERSONAL` clears `memberDeletedAt` on the
  caller's memberships, so fresh data is club-readable. Previously deleted rows
  and completion dates are never restored; only newly written data appears.
