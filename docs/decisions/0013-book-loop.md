# Ratings, hide/skip, and Ongoing vs. Club Library

`docs/DESIGN.md` specifies per-member ratings on completed media, private hide
and club-visible skip flags, and Ongoing/Club Library as computed filters, but
leaves the wire shape and storage representation open. This note records the
choices for the "finish the book loop" slice.

## Decision

- **Rating scale and storage:** ratings are `0.0`–`10.0` with at most one
  decimal place. The domain stores exact tenths (`Rating.tenths`, 0..100) so
  values are not floating-point approximations. DynamoDB persists
  `ratingTenths` as a number on the existing `PARTICIPATION#<bookId>#<memberId>`
  row; the API exposes `rating` as a JSON number (or `null` when unset). Only a
  currently completed participation can be rated or cleared (`409` otherwise).
  Setting or clearing a rating refreshes the item activity window to 7 days.
  Lowering progress below 100% still clears completion and keeps the rating.
- **Hide and skip storage:** `hidden` and `skipped` booleans live on the same
  existing participation row (written only when true; absent reads as false).
  No new entities, GSIs, or AWS resources are added. Neither flag refreshes the
  item activity window, and toggling either can create the participation row if
  the member had none.
- **Hide privacy:** the API returns `hidden` only on the caller's own
  participation entries and `null` for every other member. Hiding therefore
  never leaks to other members' responses, and only the caller's Ongoing filter
  excludes the item. `skipped` is returned for all members and is club-visible.
- **Skipped display:** `Participation.displayPercent` returns `null` when
  skipped; the app shows "Intending to skip" instead of progress/percentage.
  The underlying progress stays stored so undoing the skip restores it. Skip
  applies to books (the only media type in this slice).
- **Routes:** `PUT /clubs/{clubId}/books/{bookId}/rating` with
  `{"rating": 8.5 | null}`, `PUT .../hidden` with `{"hidden": true|false}`, and
  `PUT .../skipped` with `{"skipped": true|false}`. Each returns the updated
  `LibraryResponse` like the existing progress/complete routes. Unknown JSON
  keys (such as a spoofed `memberId`) are rejected with `400`, and identity
  always comes from the authenticated caller.
- **Computed views:** Ongoing and Club Library are not stored flags. The app
  computes Ongoing with `core/domain/OngoingView`: items whose activity window
  is still open, excluding only the caller's hidden items, with skip markers
  shown. Club Library shows the full item list, including hidden items and
  retained data from inactive/former members.

## Why

These choices reuse the existing participation row, single-table layout, and
route pattern, add no infrastructure, and preserve the design's member-owned
data and private-hide guarantees.

## Rules out

- A club aggregate rating, rating history, or ratings on incomplete media.
- Storing Ongoing/Library status flags or separate hide/skip tables.
- Leaking a member's hidden flag to other members.
- Counting hide/skip as item activity or refreshing the activity window.
- A separate `DELETE` route for clearing a rating or separate hide/skip routes
  per media type in this books-only slice.
