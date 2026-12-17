# Recurring meeting series and picker rotation

`docs/DESIGN.md` specifies open-ended recurring meetings, an IANA timezone with
local wall-clock time, `meeting_series`, a per-occurrence assigned picker, and
picker rotation that can be set and changed later. This note records the
choices for Meetings Bundle B (recurring series + picker rotation) and
supersedes the one sentence in `docs/DESIGN.md` about skipping and rotation, as
directed by the project owner on Dec. 17, 2026. Updated the same day: meeting
skip was removed and replaced by RSVP `NO` (see
`0017-meetings-calendar-and-logical-recurrence.md`).

## Decision

- **Recurrence is weekly and open-ended.** A `meeting_series` row stores
  `dayOfWeek` (`MONDAY`..`SUNDAY`), `localTime` (`HH:mm`), `timeZone` (IANA
  region id) and a `rotation` (ordered member ids; empty means no picker).
  There is no end date, count, or interval. Goal-date meetings remain one-off
  linked meetings. Occurrences are generated weekly at that local wall-clock
  time; DST gaps shift forward and overlaps use the earlier offset (standard
  `ZonedDateTime` rules).
- **Occurrences are lazy.** No meeting rows are created for future occurrences.
  `GET .../meetings` projects occurrences with deterministic ids
  `meeting-<seriesUuid>-<yyyyMMdd>` (local occurrence date): the next 8 weeks
  by default, or an arbitrary calendar window when `from`/`to` are supplied
  (`0017-meetings-calendar-and-logical-recurrence.md`). A projected occurrence
  is returned with `virtual: true`, `seriesId`, `pickerId`, no `bookId`, no
  RSVPs and `ACTIVE` status. The first write that needs a row (edit, cancel,
  RSVP) materializes it with that id. One-off meetings are unchanged
  (`seriesId`/`pickerId` null, `virtual: false`).
- **Stored occurrences** carry `seriesId`, `occurrenceSlot` (the series slot
  they override) and `pickerId`. Editing a single occurrence changes its
  `startsAt`/`bookId` only; `occurrenceSlot` stays the series slot.
- **Rotation rules (owner override of DESIGN.md line 24, confirmed Dec. 17,
  2026).** Declining an occurrence is an RSVP `NO` (meeting skip was removed;
  see `0017`). Each member can respond `NO` to an occurrence individually; a
  stored occurrence's `NO` responses live in its member-owned `RSVP#` rows and
  drive the rotation. Occurrences are processed in order against a rotation
  queue: a canceled occurrence consumes no one (the front of the queue stays
  picker and the queue is unchanged); otherwise the first member in queue order
  who did not respond `NO` to that occurrence is its picker and moves to the
  back of the queue, while members who responded `NO` stay in place so their
  turn is deferred to a later occurrence. Example: rotation A→B→C→D with B's
  pick this week — if B and C both respond `NO`, D picks this week, then B,
  then C, then A; if B also responds `NO` next week, C picks next week, then B,
  then A. If everyone in the rotation responds `NO` (or the rotation is empty),
  the occurrence has no picker, stays `ACTIVE`, and the queue does not advance.
  Clearing the RSVP or changing it to `YES` removes that member's `NO` and
  restores their turn. A series stores its current rotation queue
  (`rotationOrder`) anchored at `rotationStartSlot` so the next picker is
  stable as time passes; past stored occurrences keep their stored picker.
- **Editing a series changes future occurrences.** Changing `dayOfWeek` or
  `localTime` reschedules every stored future occurrence of the series by
  preserving its week offset from the next occurrence, keeping its status,
  book, RSVPs and picker relative order; future occurrences therefore move
  together (e.g. Fridays become Thursdays). Changing `rotation` resets the
  order to start with the first member at the next upcoming occurrence (the
  queue resets to the new rotation) and recomputes future pickers. Omitted fields in `PUT .../series/{id}` stay
  unchanged. `DELETE .../series/{id}` stops the series and removes its future
  stored occurrences (and their RSVPs); past rows stay until pruned. New
  members are not added to the rotation automatically. If the current picker
  leaves, the rotation is left as-is until edited.
- **Rotation membership validation:** rotation ids must be unique and belong to
  `ACTIVE` members at create/edit time (`400` otherwise).
- **Cleanup:** on `GET .../meetings`, stored meetings whose `startsAt` is more
  than 7 days in the past (one-offs) or whose `occurrenceSlot` is before the
  first series occurrence after that cutoff are deleted with their RSVPs; the
  series rotation base is folded forward first so picker assignment is
  preserved. Cleanup is best-effort and does not record a member write.
- **Activity reset:** only `POST /clubs/{clubId}/meetings` with a linked book
  refreshes item activity, as before. Series creation, materialization and
  occurrence edits never refresh activity.
- **Storage and routes:** under `PK = CLUB#<clubId>`, series rows live at
  `SK = SERIES#<seriesId>` with `rotation`, `rotationOrder`, and
  `rotationStartSlot`; no new AWS resources or GSIs. Routes:
  `POST /clubs/{clubId}/series`, `PUT /clubs/{clubId}/series/{seriesId}`,
  `DELETE /clubs/{clubId}/series/{seriesId}`, all returning the
  `MeetingsResponse` snapshot (201 on create). `MeetingsResponse` gains a
  `series` list; `MeetingDto` gains `seriesId`, `pickerId`, and `virtual`.
  Existing meeting routes accept projected occurrence ids and materialize them
  on write; `PUT .../rsvp` with `{"response": "NO"}` is the per-member decline
  that drives the rotation, and clearing the RSVP on a projected occurrence is
  a no-op that stores no row.

## Why

Lazy projection keeps future rows out of DynamoDB, makes series edits simple
and predictable, and reuses the club partition, transaction, error and snapshot
conventions without new infrastructure.

## Rules out

- Non-weekly cadences, end dates/counts, per-occurrence exceptions/skips of
  individual weeks, or multiple simultaneous occurrences per series.
- Rewriting past occurrences or past pickers when a series changes.
- Pre-materializing future occurrences or a background scheduler for pruning.
- Per-occurrence titles or owner-only meeting permissions.
