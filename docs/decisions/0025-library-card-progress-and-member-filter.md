# 0025 — Library card: untracked own progress shows 0%, hide self and empty members

Date: 2026-12-18
Status: accepted (owner request)

## Context

After the feedback pass in `0024`, the owner reviewed the library card again:
"Track progress" was too wide for the large progress text, while percentages
read well; the viewer's own row in the card's member list repeats the large
progress shown at the top of the card; and rows for members with nothing
tracked (no percentage, rating, or skip) add clutter without information.

`docs/DESIGN.md` says untracked progress displays as blank, not 0%, and an
untracked member who has not completed shows no percentage. That rule is about
what *other members* see. This decision refines the viewer's own card text and
the card's member list; `docs/DESIGN.md` is left unchanged.

## Decisions

- **Own progress text.** On library cards, the current member's large progress
  text shows `N%` when tracked, "Intending to skip" when skipped, and `0%`
  when untracked (replacing "Track progress"). Tapping it still opens the
  progress dialog.
- **Card member list.** The card's member rows exclude the current member
  (their progress is already shown at the top of the card) and exclude members
  whose participation has no visible data (`displayPercent == null`, no
  rating, and not intending to skip). Members with a rating but no tracked
  progress remain visible. When no rows remain, the divider above the list is
  omitted too.

## Out of scope

- Item detail member rows are unchanged; they still list every member with a
  progress-filled bar.
- The "Members: ..." summary line in the library header and "(you)" labels on
  other screens (meetings, club settings) are unchanged.
