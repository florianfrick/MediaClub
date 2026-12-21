## Open feedback / needs info

- Add Hardcover API logo if necessary (TMDB attribution is already shown wherever TMDB metadata appears).
- Meeting button placement feels weird.
- Rename "club proposal" wording (UI currently uses "Proposals").
- Should be able to tap an item in My Library to open the item detail screen.
- Movies should show runtime/length; replace or extend the summary/bio text.
- FAB menu feels ugly, especially on the item view.
- Brainstorm Club Archive layouts and what information each card should show.
- Heart should be next to rating on movies, to match books and show. Heart and rating are too easy to accidentally press for book and show which don't have an easy undo.
- Don't see chapters on (m)any books?
- How might you show searches as user types without being expensive
- Make media description minimizable (and default minimized)
- Media item fab and overall ui super messy. Heart, rating and progress should probably be similar to ongoing card.
- No way to delete specific completion events?

## Acknowledged / needs design or implementation work

- When an RSVP option is picked, the UI response should be immediate even if the request is still in flight.
- Slow to launch: cache the library locally (network-only today; only auth tokens persist).
- Slow to load library on launch.

## Recent audit fixes verified (2026-12-20)

- TV season/episode progress is included in reset-progress, shared-data, relevance, and personal-library rules; malformed stored TV progress loads as untracked.
- Reset progress is available for tracked TV progress in item detail.
- Date-only meeting edits/series occurrences use the series timezone; public preview and notifications keep date-only calendar dates.
- Invite deep-link consumption survives rotation/process restore and clears consumed intent data.
- Skipped member details in public preview display "Intending to skip" instead of progress.
- Add-book/add-media dialogs clear stale selections and chapter overrides; comma-decimal rating input works.
- Notification preferences no longer race initial loading; empty inbox errors offer Retry.
- No redundant rating/liked clear requests on completion/unwatch; TMDB attribution added to personal library and public preview.
- Answer saves use one batch request and emit one `ANSWERS_UPDATED` notification per item when any answer changes.
- Revocation/deletion scope confirmed in design finalization: keep self-revoke, personal delete, clear-all, and club-vote data revocation.
