# 0033 – Movie card auto-watch on heart/rating and archive label removal

Date: 2026-12-19
Status: accepted (owner request)

## Context

The owner corrected the movie card interaction from decision `0032`:
rating and liking must not be disabled while the movie is unwatched. Instead,
pressing the heart or the rating number while unwatched automatically also
marks the movie watched. The owner also asked to remove the
"Hidden from your Ongoing" label from cards shown in the Club Archive.

This supersedes the watch-gating bullets of
`0032-movie-card-rating-and-watch-gating.md`; the number-only rating display,
placeholder rating, and unwatch clearing rules from `0032` remain.

## Decisions

- **Eye toggle.** The eye is always tappable. Watching from unwatched completes
  the movie (`POST /complete`) when needed and restores the remembered rating
  (`PUT /rating`). Unwatching clears stored rating and heart while still
  complete, then sets `WATCHED 0/1`; the previous rating stays on the card in
  placeholder style.
- **Heart.** The heart is always tappable. While watched it toggles `liked`
  through `PUT /liked`, preserving the rating and completion history. While
  unwatched, tapping it auto-triggers the eye (completes the movie and restores
  the remembered rating if any) and sets `liked = true`.
- **Rating number.** The rating number is always tappable. While watched it
  opens the existing rating dialog. While unwatched, tapping it first
  auto-triggers the eye (completes and restores the remembered rating), then
  opens the rating dialog so the restored rating is editable.
- **Club Archive label.** Movie/book cards no longer show the
  "Hidden from your Ongoing" line in the Club Archive. The hidden state itself
  and its other detail/FAB controls are unchanged.
- **Instant card update.** A multi-route movie action updates the member's
  participation in the local repository once, before the first request, so the
  eye, heart, rating, and missing-answer dot change in the same frame. The
  requests still run in order (completion, then rating, then heart/progress)
  and the final server snapshot replaces the local view when they finish. If a
  request fails, the card rolls back to the previous state and the repository
  error is shown. This is optimistic display of a server-confirmed action, not
  an offline mutation.
- **Client only.** No server route, payload, or storage change; `docs/API.md`
  is unchanged.

## Rules out

- Blocking heart or rating taps while unwatched.
- Restoring the heart when watching; only the remembered rating is restored.
- Letting the card show each route's response one after another, which made the
  eye, rating, and heart visibly update in separate frames.
