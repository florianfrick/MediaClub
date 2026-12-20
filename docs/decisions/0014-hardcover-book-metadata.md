# Hardcover book metadata

Supersedes [0004-manual-book-storage.md](0004-manual-book-storage.md).
Chapter metadata is now filled automatically from Open Library
([0044](0044-book-chapter-metadata-and-progress.md)); the optional
`totalChapters` request field remains as a manual override.

## Decision

Book entry is Hardcover-only. `GET /books/search?q=...` returns Hardcover search
candidates; `POST /clubs/{clubId}/books` accepts
`{ "hardcoverId": "...", "totalChapters": int? }`. The server fetches canonical
metadata from Hardcover and stores it once in the shared catalogue at
`PK = MEDIA#hardcover:<hardcoverBookId>, SK = META` using a conditional put.
A club item lives at `SK = BOOK#book-hardcover-<hardcoverBookId>` with
`mediaId = hardcover:<id>` and club-owned `totalChapters` (Hardcover has no
chapter count). Adding the same provider book to the same club is idempotent:
`201` when created, `200` when already present, never a duplicate row.

The API token is read only server-side: local dev from `HARDCOVER_API_TOKEN`
(environment or git-ignored `.env`); deployed Lambda from the SSM SecureString
`/mediaclub/hardcover-api-token` with decryption, cached per process. The app
never sees the token. Provider failure maps to `503` (unavailable, rate-limited,
or not configured) or `502` (invalid response or rejected credentials).

Existing manual `BOOK#` rows without `mediaId` are ignored by `loadClub`. They
are disposable dev data and are not migrated into `media` rows.

## Why

Members must not author shared catalogue metadata; Hardcover provides titles,
authors, covers, page counts, audio durations, and release years. Shared media
rows keep the club item small and let covers/details come from one provider
record.

## Rules out

- Manual title/author/pages entry and the old `{title, author}` add-book body.
- Provider-less `media` rows or client-written metadata.
- Migrating legacy manual books.
- Storing a cover image file; only the provider URL is stored.
