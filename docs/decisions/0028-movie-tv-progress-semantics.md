# 0028 — Movie/TV progress semantics

Date: 2026-12-18
Status: accepted (owner request); show-progress bullets superseded by 0042

## Context

`docs/DESIGN.md` specifies movie progress as "watched/unwatched" and show
progress as "season and episode", but the completion, reread, normalization,
and untracked-vs-0% rules are written in book terms. The owner confirmed that
progress is atomic per movie or TV episode (no partial progress within one
episode), chose `SEASONS` + `EPISODES` methods for shows, confirmed movie/TV
use the same completion/reread rules as books, and approved clearing progress
for all media types.

## Decision

- **Movie progress:** `ProgressMethod.WATCHED` with `current` in `0..1` and
  `total = 1`. `1/1` is watched (100%); `0/1` is unwatched (0%); clearing
  progress makes it `Untracked` (blank). Marking complete fills to `1/1` and
  appends a completion date; dropping back to `0/1` after completion starts a
  rewatch at 0% and keeps rating/answers.
- **Show progress:** two member-selected methods, `SEASONS` and `EPISODES`,
  each `current/total` with `total > 0` and `0 <= current <= total`, like
  pages/chapters. Percent is rounded `current * 100 / total`. Members enter
  their own totals (TMDB metadata stores no episode counts).
- **Completion/reread:** the existing `Completion` rules apply unchanged to
  all media types. Marking complete fills progress to the member's total and
  appends a completion date; lowering below the total starts a new watch/read
  at 0% keeping rating and answers; completing an untracked item keeps progress
  untracked and displays 100%.
- **Clear progress:** `PUT /clubs/{clubId}/books/{bookId}/progress` with
  `{ "progress": null }` (or `{ "method": null, "current": null, "total": null }`)
  resets progress to `Untracked` and clears the current `completed` flag while
  preserving completion-date history, `hasCompletedBefore`, rating, and
  answers. It refreshes the item activity window and works for all media
  types.
- **API shape:** reuse the existing progress and complete routes with the
  item's id (`book-hardcover-*`, `movie-tmdb-*`, `tv-tmdb-*`). Methods are
  checked against the item's media type and mismatches are `400`:
  books accept `PAGES`/`CHAPTERS`, movies accept `WATCHED`, shows accept
  `SEASONS`/`EPISODES`.
- **Storage:** no new rows, fields, or indexes. The existing participation row
  stores `progressMethod`/`current`/`total`; new method names are stored in the
  same fields.

## Why

Reusing the `Progress.Tracked(method, current, total)` model and existing
participation row keeps book behavior unchanged, adds no infrastructure, and
lets normalized percentages, member-owned writes, activity refresh, and
completion/reread work identically for all media types.

## Rules out

- Partial progress within a single movie or TV episode.
- Treating untracked progress as 0%.
- New per-media-type progress routes or new storage fields for this slice.
- Clearing progress erasing completion history, rating, or answers.
