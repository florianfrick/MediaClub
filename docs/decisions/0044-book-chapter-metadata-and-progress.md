# 0044 — Book chapter metadata and combined pages/chapters progress

Date: 2026-12-20
Status: accepted (owner request)

## Context

Books had manual `totalChapters` entry at add time because Hardcover exposes no
chapter metadata, and the book progress dialog used a single method choice with
pages and chapters on separate selections. The owner asked for chapter metadata
to be filled automatically, for pages and chapters inputs to appear together on
the progress screen (either may be filled without the other), and for automatic
pages/chapters translation when the chapter metadata includes a page breakdown.

## Decisions

- **Free chapter source.** Add a tokenless Open Library Books API lookup
  (`https://openlibrary.org/api/books?bibkeys=ISBN:<isbn>&format=json&jscmd=details`)
  behind an injectable `ChapterMetadataProvider`. Hardcover's
  `default_physical_edition` now selects `isbn_13`/`isbn_10`; the server
  prefers ISBN-13 and falls back to ISBN-10. No token, AWS resource, or
  dependency is added.
- **Best-effort automatic fill.** `POST /clubs/{clubId}/books` performs the
  lookup when creating a new shared `MEDIA#` row. Missing ISBN/chapter data,
  non-2xx responses, malformed JSON, or timeouts are swallowed and never fail
  the add; existing provider error mapping for Hardcover is unchanged.
  `BookMetadata` keeps the ISBNs internal to the backend. The Android add-book
  dialog offers an optional positive `totalChapters` manual override (restored
  by owner request); when present, it is stored on the club item and wins over
  automatic provider metadata.
- **Catalogue cache and offline backfill.** A shared `MEDIA#` row is the
  catalogue cache: adding a book already present there reuses the stored row
  (including chapter metadata) without calling Hardcover or Open Library.
  Legacy book rows missing chapter metadata can be upgraded outside the request
  path with `:backend:backfillChapters` (paced provider calls; only fills rows
  where metadata is found and never fails active requests). Book-media rows
  without provider TOC data remain unset rather than guessing from another
  edition.
- **TOC normalization.** Open Library `table_of_contents` entries are parsed
  from `title`/`label`/`pagenum` (or plain strings). Entries explicitly
  matching a chapter marker (`Chapter N`/`Ch. N`) win when present; otherwise
  at least two numbered leading chapter entries win; otherwise every nonblank
  entry counts. Count is the selected entry count, clamped only by requiring at
  least one entry. Optional page starts require every selected entry to have a
  positive page (`pagenum`, or the numeric `title` fallback when `label` is
  prose), strictly increasing; the final entry need not be the last page.
- **Page-breakdown scaling and storage.** When Open Library supplies its own
  `number_of_pages` and the Hardcover page total differs, positive starts are
  proportionally rounded to the book's `totalPages` and kept only if still
  strictly increasing and in range; otherwise only the chapter count is kept.
  Shared `MEDIA#` rows store `totalChapters` and non-empty `chapterStartPages`
  (number list). Club item `BOOK#` rows keep an optional manual `totalChapters`
  override; resolved book DTOs return the override when present and expose
  `chapterStartPages` only when its length equals the resolved chapter count.
  `PersonalItemDto`/Android `PersonalItem` also expose `totalChapters` and
  `chapterStartPages`. Legacy rows read as `null`/empty until upgraded by the
  offline backfill tool; no request-path migration is added.
- **Combined pages/chapters dialog.** The book `ProgressDialog` shows Pages and
  Chapters current/total fields together whenever a non-audio method is
  selected, pre-filled from existing progress and metadata totals. Either
  section can be filled without the other; editing a field selects that section
  as the active saved method, and Save validates/saves only the active method.
  Audio remains a selectable method with its existing hours/minutes fields.
  Storage still has one member-selected method per item, so no backend schema
  or API shape changes.
- **Automatic translation.** A pure domain helper
  (`convertedBookPagesAndChapters`) translates Pages ↔ Chapters only when
  `chapterStartPages` is a valid strictly increasing 1-based list for the
  chapter total within the page total. Pages → Chapters maps 0 to 0, the final
  page to the final chapter, pages before the first recorded start to 0
  chapters, and otherwise to the last chapter whose start is at or before the
  current page. Chapters → Pages maps 0 to 0, the final chapter
  to the final page, and an earlier chapter to its start page. Editing either
  section updates the other when valid; without a valid breakdown the fields
  remain independent.

## Rules out

- Paid metadata services, chapter-title display, or storing a full TOC list.
- Failing book adds when Open Library is unavailable or rate-limited.
- Storing both a pages and a chapters method simultaneously on a member row.
- Backend-side progress conversion or automatic method switching on save.
- Request-path migration of legacy media rows, cross-edition chapter fallback
  at add time, or adding tables, indexes, routes, or secrets.
