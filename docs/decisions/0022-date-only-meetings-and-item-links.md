# Date-only meetings, item meeting links, and "regular meetings" naming

On Dec. 17, 2026 the project owner directed that meetings can be added without
a time, that a media item can link to multiple meetings (the furthest future
one is intuitively the goal date), and that the user-facing term "series" be
renamed to "regular meetings". A first implementation that added a meeting
`role` (`GOAL`/`INTERMEDIATE`) and enforced a 1-to-1 link was rejected. This
note records the replacement choices.

## Decision

- **No meeting role.** Meetings have no goal/intermediate field or type. A
  meeting keeps its optional single `bookId`; a book/item may have any number
  of linked meetings. The target date shown for an item is derived: the
  furthest-future `ACTIVE` linked meeting (past and canceled meetings are
  excluded). Upcoming active linked meetings are listed on the item page in
  date order.
- **Date-only meetings.** Meetings and regular meetings carry `hasTime`
  (default `true`; legacy rows without the field load as `true`). One-off
  date-only meetings store their calendar date as `00:00 UTC` in `startsAt`
  (and the API rejects non-midnight UTC `startsAt` when `hasTime` is false).
  Date-only regular meetings store `localTime = "00:00"`; `localTime` is
  optional/ignored when creating a date-only series and normalized to `00:00`
  when switching an existing series to date-only. Clients display only the
  date: UTC for date-only one-off meetings, and the series timezone for
  date-only occurrences, so every member sees the same calendar date.
  Timed meetings keep the existing rule (UTC instants displayed in the device
  timezone; series store IANA timezone + local wall-clock time).
- **Edit semantics.** Omitting `hasTime` on `PUT /meetings/{id}` preserves the
  current value. Editing a linked meeting from the item page updates the same
  meeting in place (preserving RSVPs and not refreshing activity); unlinking
  uses the same route. Linking an existing unlinked meeting through
  `PUT /meetings/{id}` also does not refresh activity, per the design rule
  that edits never refresh item activity. Creating a new linked meeting
  refreshes the item's 7-day window as before.
- **Occurrence projection/materialization.** Projected occurrences inherit
  `hasTime` from their series; materializing an occurrence (RSVP, edit,
  cancel) keeps it. Changing `hasTime` on a series updates future stored
  occurrences; past stored occurrences are never rewritten. `PUT /series`
  accepts a `hasTime`-only change.
- **Naming.** The app's user-facing copy says "Regular meetings" / "regular
  occurrence" instead of "series"/"recurring". API routes (`/series`),
  storage (`meeting_series`/`SERIES#`), and internal identifiers keep the
  `series` name.

## Why

Removing the role makes the item page simpler and derives the goal date from
the same linked-meeting data the calendar already uses. Allowing multiple
linked meetings per item matches the design's "meetings are not limited to
one per club or per media type". Keeping `bookId` as a single optional field
on a meeting means a meeting links to at most one item and needs no new
storage or migration. Storing date-only one-off dates at UTC midnight and
displaying regular occurrences in the series timezone avoids the date shifting
to a neighbouring day for members in other timezones.

## Rules out

- Any goal/intermediate role or enum on meetings, and 1-to-1 item↔meeting
  enforcement.
- A stored target-date column on club items; the target date is computed.
- Storing date-only meetings as local-midnight instants that shift dates
  across timezones.
- Renaming the `/series` API routes or DynamoDB entity names.
