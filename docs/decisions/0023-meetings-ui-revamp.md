# 0023 — Meetings and library UI revamp

Date: 2026-12-17
Status: accepted (owner request)

## Context

The owner asked for a UI pass over adding books, scheduling/editing meetings,
and the Meetings page. `docs/DESIGN.md` line 23 still describes the Meetings
page as a month calendar with month navigation; the owner explicitly replaced
that with a docked Material3 date picker. `DESIGN.md` is left unchanged.

## Decisions

- **Add FAB menu.** Library, Meetings, and item detail use one expandable FAB
  menu that keeps the add icon and offers "Add book" and "Add meeting". The
  old internal add buttons (library FAB that only added books, "Add meeting"
  on item detail, "New regular meeting" on Meetings) are gone. From item
  detail, "Add meeting" opens the editor pre-linked to that item.
- **One meeting editor.** A single full-screen editor creates and edits
  one-time meetings and weekly regular meetings. A "Repeat weekly" switch
  turns a new meeting into a regular meeting with day-of-week chips and the
  picker rotation editor; existing meetings and series keep their kind. The
  date uses a Material3 date dialog (calendar, year selection, manual input);
  the time uses a Material3 time picker dialog (dial and keyboard input). The
  linked-book options are a fixed-height scrollable list of the club library
  plus "No linked book".
- **Custom calendar on Meetings (replaces the Material3 date picker).** The
  Meetings page uses a locally rendered month grid (Mon-first, six-week span)
  so calendar days can be decorated: days with meetings get a pale circular
  background (primary-tinted for active meetings, error-tinted when only
  canceled meetings remain), the selected day gets the filled primary circle,
  and today gets an outline. Month navigation and Today are kept; tapping the
  month/year label opens a jump dialog with manual `YYYY-MM-DD` entry and
  year/month pickers (this preserves the earlier zoom-out/manual-edit
  requirement without relying on M3 `DatePicker`, which has no per-day
  decoration slot). Calendar loading still requests only the displayed
  month's range from the API. The meeting editor still uses Material3 date
  and time picker dialogs.
- **Wording.** Deleting/canceling a meeting is labelled "Delete" (backend
  semantics stay terminal cancel; canceled meetings stay visible). Regular
  meetings are labelled "Edit" and "Delete regular meeting" (previously
  "Edit regular meeting" / "Stop regular meeting"). The delete dialog copy
  follows the same wording.
- **RSVP.** Yes/No is a single-choice segmented button; tapping the selected
  option clears the response (no separate Clear button).
- **Unlink and delete live in the editor.** Item detail lists linked meetings
  with only an Edit button. The editor for a linked meeting holds "Unlink"
  and "Delete".
- **Add book.** Full-screen search flow with a Material3 `SearchBar` at the
  top, a scrollable result list, and the "Total chapters (optional)" field
  shown only after a result is selected.

## Out of scope

- No API, storage, domain, or Lambda changes.
- Editing an existing meeting cannot convert it into a regular meeting (or
  the reverse); the API has no such operation.
