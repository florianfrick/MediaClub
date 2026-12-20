# 0041 — Client feedback controls and card layout

Date: 2026-12-20
Status: accepted (owner request)

## Context

Personal-test feedback asked for six client/UI-only refinements: a fixed
missing-answer dot slot, no movie/show descriptions on Ongoing cards, skip and
complete button styles in book/show progress dialogs, heart/rating controls for
books and shows, always-visible top controls on item detail, and a book **Start**
button that records real 0% progress without opening a dialog. The owner
confirmed that Start supersedes decision `0025`'s own-card `0%` rule and that
completed-only server rules stay while heart/rating auto-complete like movie
cards (extending decision `0033` to books and shows).

## Decisions

- **Missing-answer slot.** Each library card reserves a fixed 8dp slot above the
  progress/heart/rating controls, whether or not the dot is shown, so controls
  never shift vertically.
- **Ongoing cards.** Movie and TV show overviews are not rendered on Ongoing or
  archive cards (they remain on item detail).
- **Progress dialogs.** Book and TV progress dialogs offer **Intending to skip**
  in the error color (or **Undo intending to skip** when already skipped) and
  **Complete** in green; movies keep no skip action.
- **Book/show heart and rating.** Non-movie cards show the heart and rating
  number alongside progress. Tapping either on an incomplete item auto-completes
  it first, using optimistic local participation updates with rollback on
  failure and the existing complete/liked/rating routes.
- **Item detail top controls.** The current progress control (movie eye toggle;
  book/TV progress button with raw pages/chapters/audio or season/episode text),
  heart, rating, and **Answers** button sit above Meetings and are always visible
  even when incomplete. Heart/rating auto-complete as above. Answers opens the
  answers dialog for completed items and the completion dialog for incomplete
  items; server completed-only rules are unchanged. Duplicate lower detail
  action buttons are removed, keeping reset progress and clear rating.
- **Start behavior.** Untracked books and shows show **Start** on the progress
  control. Tapping it immediately saves a tracked 0% progress using metadata
  pages (then chapters, then audio) for books and combined TV season/episode
  metadata counts for shows (see decision 0042); no progress dialog opens. If
  the item has no positive metadata total, the progress dialog remains the
  fallback. Marking tracked 0% is distinct from untracked/blank.

## Rules out

- Server route, payload, storage, or `docs/API.md` changes.
- Combined TV season/episode tracking, metadata description/genre expansion,
  or book chapter metadata in this slice (separate follow-up decisions).
- Rating, liking, or answering while incomplete on the server; auto-complete
  client sequences preserve completed-only server rules.
- Allowing movies to skip.
