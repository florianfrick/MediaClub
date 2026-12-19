# 0032 — Movie card number rating and watch-gated rating/like

Date: 2026-12-19
Status: accepted (owner request)

## Context

The owner refined the movie card from decision
`0031-library-card-actions-and-ongoing-swipe.md`: the rating should be just a
number opened in a dialog instead of an inline text field with Save, rating and
liking should require the movie to be watched, and unselecting watched must
clear the stored rating and heart while the card still shows the previous
rating in a placeholder style so re-watching restores it. This supersedes the
movie-card bullets of `0031`.

## Decisions

- **Number-only rating.** A movie card shows the eye, the heart, and the
  rating number. It has no inline rating text field and no Save button. Tapping
  the number opens the existing rating dialog when the movie is watched.
- **Placeholder display.** When the movie is watched and rated, the card shows
  that rating (`8.5`). When it is unwatched, or watched but not rated, the
  card shows the previous rating (remembered client-side) or `0.0` in a muted
  placeholder style. Tapping the number while unwatched does nothing.
- **Watch required for rating and like.** The heart and rating number are
  disabled while the movie is unwatched. Watching a movie completes it
  (`POST /complete`) when it is not already complete, then restores the
  remembered rating (`PUT /rating`) when present. Rating a watched movie that
  is only at `WATCHED 1/1` completes it first via the existing `completeBook`
  sequence. Toggling the heart uses the existing completion-plus-like sequence.
- **Unwatch clears stored rating and heart.** Unwatching a movie first clears
  the stored rating (`PUT /rating` with `null`) and like (`PUT /liked` with
  `false`) while the item is still completed, then sets `WATCHED 0/1`
  (`PUT /progress`), which clears `completed`. A legacy row that still carries
  stored rating/liked without `completed` is completed briefly first so the
  clear calls succeed, then set to `WATCHED 0/1`. The last rating is remembered
  in the repository's client-side session state and shown in placeholder style
  while unwatched; the heart is not remembered and stays neutral.
- **Consistency in detail.** The movie progress dialog uses the same
  watch/unwatch sequence, so saving Watched or Unwatched follows these rules
  there as well.

## Why

The rating and liked routes only accept currently completed items (`409`
otherwise), and domain `Completion.editProgress` preserves rating/answers when
progress drops; the client therefore orders its existing route calls to clear
member data before unwatching, without changing the server or storage rules.
Remembering the rating only in the client session preserves the requirement to
clear it in stored data while still letting a re-watch restore it without
re-typing.

## Rules out

- Server, route, payload, or storage changes; `docs/API.md` is unchanged.
- Inline rating editing or a card Save button.
- Rating or liking an unwatched movie.
- Persisting the remembered rating across app process restarts.
- Restoring the like automatically; the user taps the heart again.
