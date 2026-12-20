# 0042 — Combined TV season/episode progress and TMDB metadata

Date: 2026-12-20
Status: accepted (owner request); supersedes show-progress bullets of 0028

## Context

The owner rejected decision `0028`'s two separate `SEASONS`/`EPISODES`
methods: season and episode are one position, not alternate granularities.
The owner asked for one season+episode progress control and for TMDB metadata
to supply the TV totals. This slice replaces the show progress model and adds
TV metadata to the shared catalogue/library payloads.

## Decisions

- **Combined TV progress.** `ProgressMethod` drops `SEASONS`/`EPISODES` and
  adds `SEASON_EPISODE`. `Progress.SeasonEpisode` stores `currentSeason`,
  `currentEpisode`, and per-season `seasonEpisodeCounts` (positive counts,
  index 0 is season 1). Season 0/episode 0 is the real tracked 0% state;
  otherwise `currentEpisode` is `1..count[currentSeason]`. Percent is exact:
  `completedEpisodes * 100 / totalEpisodes`, where completed episodes are full
  earlier seasons plus the current episode. Completion fills the final season's
  last episode; restart returns to 0/0. TV-only validation remains `400` for
  other media, and old `SEASONS`/`EPISODES` progress is not migrated.
- **API.** `ProgressDto` carries optional `currentSeason`, `currentEpisode`,
  `totalSeasons`, `totalEpisodes`, and `seasonEpisodeCounts` alongside the
  existing fields (which are null for `SEASON_EPISODE`). `PUT
  /clubs/{clubId}/books/{bookId}/progress` accepts `SEASON_EPISODE` with
  `currentSeason`, `currentEpisode`, and either `seasonEpisodeCounts`, uniform
  `totalSeasons`/`totalEpisodes`, or the item's TMDB metadata counts. Clearing
  works as before with `{ "progress": null }` or an all-null body.
- **TMDB TV metadata.** TMDB TV detail fetches `number_of_seasons`,
  `number_of_episodes`, and positive season entries from `seasons[]` sorted by
  `season_number` into `seasonEpisodeCounts`. The shared `MEDIA#` row stores
  `totalSeasons`, `totalEpisodes`, and `seasonEpisodeCounts`; library and
  personal item DTOs expose them (`null` for non-TV/legacy rows). No new AWS
  resources, GSIs, tables, or dependencies are added.
- **Storage.** Member-owned `USER#<userId>/ITEM#<mediaId>` rows store
  `progressMethod=SEASON_EPISODE`, `currentSeason`, `currentEpisode`, and a
  number-list `seasonEpisodeCounts`; existing `current`/`total` attributes are
  omitted. Media rows store the three TV metadata attributes only when present.
  Missing legacy/invalid progress loads as untracked.
- **Android UI.** TV cards show `SxEy` (or `0%` for 0/0); item-detail raw
  labels show `SxEy / STS ELast`. The TV update-progress dialog replaces the
  method radio buttons with two rows of fields: Current season/Current episode
  and Total seasons/Total episodes, prefilled from existing progress or TMDB
  metadata and still member-editable. Saving builds counts from the existing
  template or uniform distribution; item header shows TMDB season/episode
  totals. Start from an untracked show uses TMDB counts to save 0/0
  immediately, falling back to the dialog when metadata has no totals.

## Why

Storing season+episode together gives a single unambiguous position, exact
episode-weighted normalized percentages, and correct completion/restart rules
while keeping the shared-catalogue/member-owned boundary and the existing
progress route shape.

## Rules out

- Separate `SEASONS` and `EPISODES` progress methods.
- Treating season and episode as independent granularities or partial
  progress within one episode.
- Copying TMDB metadata into club-owned item rows or trusting client-written
  metadata.
- Migrating legacy dev data or adding routes, resources, indexes, or tables.
