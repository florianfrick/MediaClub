# 0029 — Optional like (heart) flag

Date: 2026-12-18
Status: accepted (owner request)

## Context

`docs/DESIGN.md` lets members rate completed media and answer optional custom
questions, but has no binary "like" or "heart" signal. The owner asked for an
optional flag similar to rating, but binary — liked vs. the default neutral
state, not a dislike — recorded as a decision and applied to all media types
including existing books. The next slice adds movie/TV completion, rating, and
questions, so the flag is defined once for books, movies, and shows.

## Decision

- **Meaning and ownership.** `liked` is a member-owned boolean on the existing
  participation row. `false` is the default neutral state ("not liked"), not a
  dislike; `true` means the member liked (hearted) the item. There is no
  dislike/downvote state, no history, and no club aggregate.
- **Completion rule.** Like rating, only a currently completed participation
  can set or clear `liked` (`409` otherwise). Setting or clearing it refreshes
  the item's activity window to 7 days and records the caller's `lastWriteAt`.
  The flag is kept when progress drops below 100%, on a reread, or when
  progress is cleared, matching rating and answers.
- **Visibility.** `liked` is returned for every club-readable participation
  entry under the same access rules as `rating` and `answers` (the owner always
  sees their own; other members see it only while access is granted).
- **API.** `Participation.liked` is always a JSON boolean (`false` for legacy
  rows). `PUT /clubs/{clubId}/books/{bookId}/liked` accepts only
  `{"liked": true|false}` (unknown keys, missing/non-boolean values are `400`)
  and returns the updated `LibraryResponse`. It works for every media type
  through the item id (`book-hardcover-*`, `movie-tmdb-*`, `tv-tmdb-*`).
- **Storage.** The flag is a `liked` boolean on the existing
  `PARTICIPATION#<itemId>#<memberId>` row, written only when `true` (absent
  reads as `false`). No new rows, indexes, or migrations are added.
- **UI.** A heart toggle shows liked (filled) vs. neutral (outline) for the
  caller on completed items, appears in the completion dialog, and is shown
  alongside progress and rating on member rows and library cards. Books and
  movies/TV share the same control.

## Why

Reusing the participation row and the rating rules keeps the data model and UI
cohesive across books, movies, and shows, requires no migration for existing
books, and avoids storing a second per-member value in a separate table.

## Rules out

- A dislike/downvote state or a three-way like/dislike rating.
- Liking incomplete media, like history, or club-level like counts.
- Separate book vs. movie/TV like storage or routes.
- Treating `false` as a dislike in the UI.
