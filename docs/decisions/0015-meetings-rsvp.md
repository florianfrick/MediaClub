# One-off meetings, RSVP, and linked-item activity reset

`docs/DESIGN.md` specifies club-owned meetings, reversible skip, optional item
links, strictly yes/no optional RSVP, and creation-time item activity reset,
but leaves the wire shape, storage keys, edit/cancel semantics, and RSVP
representation open. This note records the choices for Meetings Bundle A
(one-off meetings only; recurring series and picker rotation are out of scope).

## Decision

- **Meeting fields and validation:** a one-off meeting has a server-generated
  `meeting-<uuid>` id, a required `startsAt` ISO-8601 UTC instant, an optional
  `bookId` link to a club book, and status `ACTIVE` / `CANCELED` (the original
  `SKIPPED` status and `PUT .../skipped` route were removed on Dec. 17, 2026;
  see `0017-meetings-calendar-and-logical-recurrence.md`). There is no title
  or owner column. Multiple meetings per club and per book are allowed. Invalid
  or missing `startsAt` (or a blank `bookId` string) is `400`; unknown club,
  book, or meeting is `404`. Times are stored in UTC and the Android client
  renders them in the device's local timezone.
- **Cancel:** `POST .../cancel` is terminal and idempotent: the meeting stays
  visible with `CANCELED` state, and cannot be edited or given RSVPs (`409`).
  Edits replace the schedule and optional link; an omitted `bookId` unlinks.
  Declining a meeting is an RSVP `NO`; there is no meeting-level skip.
- **Activity reset:** only creating a meeting with a non-null `bookId`
  refreshes that book's activity to `ActivityWindow.AFTER_ACTIVITY` (7 days) at
  creation time, reviving stale items. Unlinked meetings reset nothing. Edits
  never refresh activity, even when they add or change a link; unlinking never
  rewinds the original reset. The meeting row, linked book update, and caller
  membership `lastWriteAt` are written in one DynamoDB transaction (mirrored in
  the in-memory store).
- **Goal dates:** a linked meeting's `startsAt` is the item's goal/target date;
  no `targetDate` column is added to `club_items`. Goal-date-specific UI
  (sorting/filtering by target date or showing a goal badge on a book) is
  deferred and can be computed from linked meetings later without a migration.
- **RSVP:** strictly `YES` or `NO`; no row/absent entry means no response and is
  normal. `PUT .../rsvp` takes `{"response": "YES"|"NO"|null}` (null clears);
  unknown keys or other values are `400`. Identity always comes from the
  authenticated caller, never the body. RSVP rows are member-owned and stored
  one per member and meeting; only the member writes their own row, and every
  club member can read all responses. Responses for inactive/former members are
  retained like other member-owned data.
- **Membership and writes:** reading meetings requires a membership row (same
  as the library); creating, editing, canceling, and RSVP writes require an
  `ACTIVE` membership (`403` for non-members and `LEFT`/`KICKED` members; `401`
  unauthenticated). Each meeting or RSVP write records the caller's membership
  `lastWriteAt` in the same transaction. Meeting writes use an optimistic
  `version` check; a race returns `409`.
- **Storage and routes:** under `PK = CLUB#<clubId>`, meeting rows live at
  `SK = MEETING#<meetingId>` and member-owned RSVP rows at
  `SK = RSVP#<meetingId>#<memberId>`. No new AWS resources or GSIs are added.
  The meeting row stores `bookId` so future item removal can cascade to linked
  meetings (item removal is not part of this bundle). Routes:
  `GET/POST /clubs/{clubId}/meetings`,
  `PUT /clubs/{clubId}/meetings/{meetingId}`,
  `POST /clubs/{clubId}/meetings/{meetingId}/cancel`, and
  `PUT /clubs/{clubId}/meetings/{meetingId}/rsvp`. Meeting reads and mutations
  return the `MeetingsResponse` snapshot (201 on create).

## Why

These choices reuse the existing club partition, transaction, error, and
snapshot conventions, add no infrastructure, and preserve member-owned RSVP
ownership and the design's activity-reset rule.

## Rules out

- Recurring series, picker rotation, per-meeting titles, or owner-only meeting
  permissions in this bundle.
- A `targetDate` column on `club_items` or automatic activity refresh on
  meeting edits/unlinks.
- An "undecided"/"maybe" RSVP value or storing RSVPs on the club meeting row.
- Undoing cancel, hard-deleting canceled meetings, or exposing RSVP writes for
  inactive/former members.
- Implementing item removal/archival or cascade deletion here.
