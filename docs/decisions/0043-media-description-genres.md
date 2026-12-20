# 0043 — Description and genres for all media

Date: 2026-12-20
Status: accepted (owner request)

## Context

Book detail requested an available description and genre, consistent with
movie/TV metadata. Hardcover exposes `description` and genre tags; TMDB details
expose `overview` and `genres`. The existing unified `overview` field was
populated only for TMDB titles and no genre field existed.

## Decisions

- **Unified description field.** Reuse the existing media `overview` field for
  all media: Hardcover `description` for books, TMDB `overview` for movies/TV.
  No separate description field or API key is added.
- **Genres.** Add `genres: List<String>` to shared media records, club/personal
  library payloads, and Android models. Hardcover books use the `Genre` tags
  under `cached_tags` (deduplicated labels; search documents also expose a
  flat `genres` array in metadata parsing). TMDB movies/TV use detail-response
  `genres[].name`. Legacy rows read as an empty list.
- **Storage and provider queries.** Store non-empty genres as a string list on
  the shared `MEDIA#` row; no new tables, indexes, routes, or dependencies.
  Hardcover detail selection adds `description` and `cached_tags`; TMDB detail
  parsing adds `genres`. Search behavior is unchanged.
- **Android detail UI.** Item detail shows a **Description** section for any
  media type when `overview` is nonblank, followed by a **Genres** section
  when genres exist. Movie/TV card behavior (no overview on cards) and book
  chapter metadata stay out of scope.

## Rules out

- Separate description/genre fields on club-owned rows or member rows.
- Provider-less/client-authored metadata or paid metadata providers.
- Adding Open Library chapter metadata in this slice.
