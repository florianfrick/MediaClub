# 0027 — TMDB metadata for movies and TV shows

Date: 2026-12-18
Status: accepted (owner request)

## Context

`docs/DESIGN.md` lists "Which metadata and artwork provider should be used for
movies and TV?" as an open question. The first movies/TV slice needs a provider
for search, canonical titles, posters, release years, and overviews. The owner
chose TMDB (The Movie Database). `docs/DESIGN.md` is left unchanged; this record
resolves the open question for implementation.

## Decision

- **Provider and boundary.** TMDB is the metadata and artwork provider for
  movies and TV shows. It is reached only through a server-side
  `MovieTvMetadataProvider` boundary mirroring `BookMetadataProvider`
  (`HardcoverClient`): search by title returns candidates, and add-by-id
  fetches canonical metadata. Clients never call TMDB and never see the token.
- **Server-side token.** The TMDB Read Access Token is read only server-side:
  local dev from `TMDB_API_TOKEN` (environment or git-ignored repo `.env`);
  deployed Lambda from the SSM SecureString `/mediaclub/tmdb-api-token` with
  decryption, cached per process. The app never receives the token. Provider
  failures map to `503` (unavailable, rate-limited, or not configured) or `502`
  (invalid response or rejected credentials), as with Hardcover.
- **Canonical media identity.** TMDB numeric ids are stored with their media
  type because TMDB movie and TV id spaces overlap. Shared catalogue rows use
  `provider = TMDB_MOVIE` / `TMDB_TV` and `mediaId = tmdb_movie:<id>` /
  `tmdb_tv:<id>`. Club item ids are deterministic: `movie-tmdb-<id>` and
  `tv-tmdb-<id>`. Adding the same provider title to a club is idempotent
  (`201` new, `200` already present, no duplicate row). TMDB metadata is stored
  in the shared `MEDIA#` row alongside Hardcover rows; the club item stays a
  `BOOK#` club-owned row referencing `mediaId` (the existing generic club-item
  row layout).
- **Six-month metadata cache limit.** TMDB's terms cap cached metadata at six
  months. Shared media rows store `fetchedAt`; `MediaCache` in `core/domain`
  treats a row as stale after six months. Re-adding a title whose shared media
  row is stale refetches metadata from TMDB and replaces the row before adding
  the club item. Cover/poster URLs are stored, never image files.
- **TMDB terms and attribution.** TMDB is used under its non-commercial terms.
  The product must show the required attribution and TMDB mark/logo wherever
  TMDB metadata is shown (the add/search screen and movie/TV detail view):
  "This product uses the TMDB API but is not endorsed or certified by TMDB."
  Any commercial use of MediaClub requires a separate TMDB commercial agreement.
- **Slice boundary.** This slice adds media type, TMDB search/add, poster,
  release year, and overview to the library. Movie watched/unwatched and show
  season/episode progress, ratings, questions, hide/skip, and per-type
  filters/sorts remain follow-up slices.

## Why

TMDB provides movie and TV search, canonical ids, posters, release years, and
overviews without per-title manual entry, matching the Hardcover pattern for
books. Keeping the token server-side and caching only provider metadata keeps
the API key and client simple.

## Rules out

- Client-side TMDB calls or shipping the Read Access Token in the app.
- Storing poster image files; only the TMDB image URL is stored.
- Sharing a single TMDB id across movie and TV rows without the media type.
- Caching TMDB metadata indefinitely or ignoring the six-month refresh limit.
- Manual movie/TV title entry or provider-less media rows.
- Using TMDB commercially without a separate agreement.
