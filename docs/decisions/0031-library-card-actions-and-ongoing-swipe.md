# 0031 — Library card actions and Ongoing swipe-to-hide

Date: 2026-12-19
Status: accepted (owner request)

## Context

The owner asked for a small feedback pass: movie cards should show an eye and a
heart instead of "Start", with a compact rating field on the same card; the
heart and rating should also complete the item. The Club Library chip and top
bar should both read "Club Archive" with a denser archive list, Invite should
live in club settings, and swiping an Ongoing card should hide it instead of
using the item FAB's Hide action. The progress popup should offer a Complete
action. No backend, route, or storage changes are intended.

## Decisions

- **Movie card controls.** A movie card shows a small eye toggle for
  watched/unwatched, a heart toggle, and a compact `0.0`–`10.0` rating field
  with a Save action. Turning the heart on completes the item first, then sets
  `liked = true`; turning it off only clears the like. Saving a rating
  completes the item first when needed, then sets the rating. When the item is
  already complete, heart and rating changes use the existing like/rating
  routes and do not append another completion date. The eye keeps the existing
  progress toggle, including starting a rewatch from a completed item.
- **Copy and archive density.** The library top bar and the non-Ongoing filter
  chip both read "Club Archive". The archive uses tighter card padding, smaller
  cover art, and a one-line member summary instead of the Ongoing card's
  per-member rows.
- **Swipe to hide.** Swiping an Ongoing card in either direction hides it from
  the caller's Ongoing view and shows a snackbar with Undo. This applies to all
  media types; the existing hidden route is generic. The item remains in the
  Club Archive. The item-detail FAB no longer offers "Hide from Ongoing"; for
  hidden items it offers "Mark as ongoing" instead. Swiping is disabled in the
  archive view.
- **Progress popup.** Book, movie, and TV progress dialogs offer a Complete
  action when the member has not completed the item. It opens the existing
  completion dialog (rating, like, answers) instead of completing silently.
- **Invite placement.** Invite creation and its dialog move from the library
  top bar to club settings.

## Why

These are client-side refinements over existing routes and member-owned data.
Completing before liking/rating preserves decision `0029`'s server rule that
only completed media can be liked or rated, while giving the card the direct
interaction the owner asked for.

## Out of scope

- No new routes, proposal kinds, metadata fields, or storage changes.
- No optimistic RSVP or offline caching; that belongs with the caching track.
- No changes to skip semantics or the 7-day activity window; hide keeps its
  private, non-activity behavior but is now reachable for all media types.
