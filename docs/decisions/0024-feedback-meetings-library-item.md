# 0024 — Feedback pass: recurrence picker, add-book flow, library progress, item edit menu

Date: 2026-12-18
Status: accepted (owner request)

## Context

The owner tried the app and asked for four changes: (1) replace the new
meeting "Repeat weekly" switch with a dropdown anchored on the selected date
("Does not repeat", "Weekly on Friday", "Monthly on the third friday"),
keeping the date visible as the start date; (2) keep the Add book screen open
after adding a book; (3) show the member's own progress in big text under the
Ongoing badge on library cards and let them tap it to edit progress; and
(4) replace the item-detail Add FAB with an edit FAB offering update progress,
add meeting, mark complete, hide from Ongoing, and intending to skip, remove
the duplicate buttons when selecting themselves, and render member rows as
progress-filled indicators with the current member at the top and no "(you)".

This supersedes the "weekly only / no start date" rules in
`0016-meeting-series-picker-rotation.md` for new and edited series.
`docs/DESIGN.md` is left unchanged.

## Decisions

- **Series start date and frequency.** `MeetingSeries` gains `startDate` (the
  selected local date; no occurrence is projected before it) and `frequency`
  (`WEEKLY` or `MONTHLY`). Weekly uses the start date's weekday; monthly uses
  the start date's ordinal weekday (1..5) in each month, skipping months that
  do not have that ordinal weekday. The `SERIES#` row stores `startDate` and
  `frequency`; legacy rows without them load as weekly with `startDate`
  derived from `rotationStartSlot` in the series timezone. `SeriesDto` exposes
  both fields; `POST /series` accepts `startDate`/`frequency` (legacy
  `dayOfWeek` still accepted without `startDate`); `PUT /series` accepts both
  and reschedules future stored occurrences by occurrence offset. Occurrence
  ids keep the `meeting-<seriesUuid>-<yyyyMMdd>` form and monthly ids resolve
  only on valid ordinal-weekday dates.
- **Meeting editor.** The date is always shown and is the start date for a
  recurring series. A "Repeat" dropdown offers "Does not repeat" (default),
  "Weekly on <Weekday>", and "Monthly on the <ordinal> <weekday>", derived from
  the selected date and updated when the date changes. Existing one-off
  meetings keep only "Does not repeat"; existing series can switch between
  weekly and monthly. The picker rotation editor shows for recurring choices.
- **Add book stays open.** A successful add clears the selected candidate and
  chapters field, shows an "Added ... You can add another." message, and keeps
  the dialog and search results open.
- **Library own progress.** Each library card shows the current member's
  progress as large primary-colored text under the Ongoing badge area
  (`N%`, "Intending to skip", or "Track progress"); tapping it opens the same
  progress dialog used on item detail.
- **Item detail actions and member bars.** The item-detail FAB uses the edit
  icon and opens a menu with Update progress, Add meeting, Mark complete (only
  while incomplete), Hide/Unhide from Ongoing, and Intending to skip/Undo skip.
  The duplicate progress/complete/hide/skip buttons in the selected-member
  section are removed (rating and answer actions stay there for completed
  books). Member rows are progress-filled backgrounds proportional to
  `displayPercent` (0 for untracked/skipped), keep the member name inside, put
  the current member first, and drop the "(you)" suffix.

## Out of scope

- No new routes or infrastructure; API Gateway route list is unchanged.
- Existing one-off meetings cannot be converted into series or vice versa.
