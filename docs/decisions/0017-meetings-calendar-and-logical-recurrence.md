# Meetings calendar, logical recurrence, and RSVP NO replacing skip

On Dec. 17, 2026 the project owner directed that meetings be shown as a
calendar instead of a list, that recurring occurrences stay logical in the
backend (no stored rows until a member changes something), and that meeting
skip be removed because RSVP `NO` already means declining an occurrence. This
note records those choices. It refines `0015-meetings-rsvp.md` and
`0016-meeting-series-picker-rotation.md`; `docs/DESIGN.md` was updated to
match.

## Decision

- **Calendar UI.** The Meetings screen is a month calendar (weeks start on
  Monday, six week rows) with previous/next month and "Today" controls, dots
  on days with meetings, and an agenda for the selected day below the grid.
  Series cards and their editor stay at the bottom of the screen.
- **Logical recurrence over any window.** Creating or editing a series still
  stores only the `SERIES#` row; no occurrence rows are written. `GET
  /clubs/{clubId}/meetings` accepts an optional `from`/`to` pair of ISO-8601
  UTC instants to project recurring occurrences logically across an arbitrary
  calendar window (for future months the user navigates to). Both parameters
  are required together, `to` must be after `from`, the span may not exceed
  366 days, and `to` must end within 10 years of now (`400` otherwise).
  Without a range the response keeps the previous 8-week horizon. One-off
  meetings and stored occurrences are filtered by their effective `startsAt`
  when a range is given.
- **Occurrences materialize only on change.** A projected occurrence becomes a
  stored override row (deterministic id `meeting-<seriesUuid>-<yyyyMMdd>`,
  carrying `occurrenceSlot` and `pickerId`) only when a member changes
  something from the default: RSVP `YES`/`NO`, editing the date or linked
  media, or canceling. A far-future projected id is resolved back to its series
  slot so it can be materialized on write. Clearing an RSVP on a projected
  occurrence is a no-op that stores no row.
- **RSVP `NO` replaces skip.** Meeting skip is removed: `MeetingStatus` is
  only `ACTIVE` or `CANCELED`, the `skippedBy` field is gone from the API and
  storage, and the route `PUT /clubs/{clubId}/meetings/{meetingId}/skipped` is
  removed (21 routes remain). Declining an occurrence is an RSVP `NO`; for a
  series occurrence those `NO` rows drive the picker rotation described in
  `0016` (the first member in queue order who did not respond `NO` picks and
  moves to the back; members who responded `NO` keep their place and are
  deferred; clearing the RSVP or changing it to `YES` restores their turn). If
  every rotation member responds `NO` the occurrence has no picker, stays
  `ACTIVE`, and the queue does not advance. Canceling still holds the queue.
  One-off meetings have no skip state; declining is only an RSVP.
- **Legacy rows.** Existing DynamoDB meeting rows with `status = SKIPPED` load
  as `ACTIVE`, and any stored `skippedBy` attribute is ignored and no longer
  written. No migration is needed.
- **App client.** `ClubRepository.loadCalendar(from, to)` fetches a calendar
  window; the HTTP client remembers the visible range and re-fetches it after
  meeting/series mutations so projections and rotation updates stay current.
  The in-memory repository mirrors range projection for tests.

## Why

Keeping occurrences logical avoids writing rows for dates nobody has touched,
makes future-month navigation exact without pre-generating occurrences, and
keeps series edits cheap. RSVP `NO` already carries the member's intent, so a
second skip flag duplicated state and made rotation depend on two sources of
truth.

## Rules out

- Meeting-level skip/undo, a `SKIPPED` status, or a `skippedBy` field.
- Storing occurrences on series creation or pre-generating rows for future
  months.
- Calendar ranges longer than 366 days or starting more than 10 years ahead.
- Per-occurrence notes or RSVP responses other than `YES`/`NO`/none.
