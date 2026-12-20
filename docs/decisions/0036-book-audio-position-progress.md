# 0036 — Book audio-position progress

Date: 2026-12-19
Status: accepted (owner request)

## Context

`docs/DESIGN.md` lists pages, chapters, percent, and audio position as book
progress methods; the first slice implemented only pages and chapters. The
owner wants audio position tracked in seconds on the backend, entered and shown
as hours and minutes in the app, and roughly converted when switching between
pages and audio in the progress dialog. Percentage is not a stored backend
method.

## Decisions

- **Method.** Add `ProgressMethod.AUDIO_POSITION` for books only. Books accept
  `PAGES`, `CHAPTERS`, or `AUDIO_POSITION`; movies and shows are unchanged.
- **No backend `PERCENT` method.** `PERCENT` is not added to the domain enum or
  API. A future percentage-tracking UI remains out of scope and may convert to
  an existing method such as pages.
- **Units.** `current` and `total` for `AUDIO_POSITION` are stored and sent over
  the API as whole seconds (`total > 0`, `0 <= current <= total`). No new
  storage fields, routes, or rows are added; existing participation fields hold
  the method and values.
- **Frontend units.** The progress dialog and raw progress labels use hours and
  minutes. The dialog has Hours and Minutes fields for current and total;
  minutes must be `0..59`, and saving sends `hours * 3600 + minutes * 60`
  seconds. Display truncates stored seconds to whole minutes, so opening and
  saving existing audio progress can discard sub-minute seconds. The default
  audio total comes from the book's `audioSeconds` metadata when present.
- **Pages/audio conversion.** Switching the progress dialog between `PAGES`
  and `AUDIO_POSITION` roughly preserves the completion fraction:
  `round(current / total * targetTotal)`, clamped to `0..targetTotal`. The
  target total defaults to the book's metadata (`totalPages` or
  `audioSeconds`); when metadata has no target total, the dialog starts at 0
  with an empty total for the member to fill in. Conversion is frontend-only;
  the backend stores exactly the method and values it receives. Switches
  involving other methods are unchanged.
- **Docs and tests.** Update `docs/API.md` for the new method and second units.
  Cover the domain method rules, conversion helper, backend acceptance and
  media-type rejection, and app-side repository behavior with tests.

## Rules out

- Adding a backend `PERCENT` method or storing percentage progress.
- Adding seconds-level input or display controls in the Android frontend.
- Converting methods automatically on the server.
- New progress routes, storage fields, or rows.
