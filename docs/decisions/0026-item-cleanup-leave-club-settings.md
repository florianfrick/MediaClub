# 0026 — Item views cleanup and Leave club in settings

Date: 2026-12-18
Status: accepted (owner request)

## Context

The owner asked for three UI cleanups: remove "Shown to the club as N%" from
the item view, remove the "Ongoing" bubble from items in the library and item
views because it does not convey useful information, and move the "Leave club"
button from the bottom of the library list to the top right of the club
settings screen. `docs/DESIGN.md` is left unchanged; the Ongoing activity
window still drives the Ongoing filter and is unaffected.

## Decisions

- **Item view selected-member details.** The "Shown to the club as N%" line is
  removed. Raw progress, method, completion date, rating, and answers remain.
- **No Ongoing badge on items.** The "Ongoing" badge is removed from library
  cards and from the item-detail header; the `OngoingBadge` composable is
  deleted. The Ongoing/Club Library filter chips on the library screen stay.
  The missing-answers dot is unaffected.
- **Leave club in club settings.** The "Leave club" action and its confirmation
  dialog move from the bottom of the library list to a text action in the
  club settings top bar (top right, error-colored, disabled while another
  settings action or a leave request is in flight). The flow and copy are
  unchanged; the navigation callback moves from `LibraryScreen` to
  `ClubSettingsScreen`.

## Out of scope

- No backend, route, or data model changes.
- The item view's "Hidden from your Ongoing view" notice and the skipped
  member's "Shown to the club instead of progress" note stay.
