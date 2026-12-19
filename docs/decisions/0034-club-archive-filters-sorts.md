# 0034 — Club Archive filters, sorts, and search

Date: 2026-12-19
Status: accepted (owner request)

## Context

`docs/DESIGN.md` requires the full Club Library to support filters and sorts,
separated by type by default, and `FEEDBACK.md` asks for member and media-type
filters plus search in the club view. The current Club Archive only switches
between Ongoing and a flat list ordered by the server. The exact filter, sort,
and search semantics are not fixed by the design, so this record pins them
down before implementation.

## Decisions

- **Scope.** Filters, sorts, and search apply only to the Club Archive view.
  Ongoing keeps its existing activity-window filtering, own-activity-first
  ordering, and swipe-to-hide behavior.
- **Media type filter and sections.** Archive items are presented in media-type
  sections in the fixed order Books, Movies, TV shows; empty sections are
  hidden. The default filter is **All types**, which shows the sections. A
  single-type filter shows only that section. This satisfies "separated by type
  by default".
- **Member filter.** The default is **All members**. Choosing a member narrows
  the archive to items where that member has club-readable shared data, using
  `ItemSharing.hasSharedData`: tracked progress, completion state or history,
  rating, like, answers, or intending to skip. A private hide-only row does
  not match. Members the club cannot read due to revocation are already absent
  from the library response and therefore do not match. The member picker
  lists the club's members as returned by the library response, including
  retained former members.
- **Search.** A trimmed, case-insensitive substring match over the item title
  and author/creator names. A blank query applies no restriction.
- **Sort.** Two options within each section:
  - **Recent activity** (default): `lastActivityAt` descending, then title
    case-insensitively ascending, then id ascending for determinism.
  - **Title**: title case-insensitively ascending, then id ascending.
- **Combining filters.** Media type, member, and search combine with logical
  AND. Filters are local UI state only; nothing is persisted server-side or
  across app restarts. A "Clear filters" action restores the defaults (All
  types, All members, blank query, Recent activity).
- **Client only.** No server route, query parameter, payload, or storage
  change; `docs/API.md` is unchanged. Domain rules live in `core/domain` as
  pure functions with JUnit tests.

## Rules out

- Server-side filtering or search endpoints.
- Changing Ongoing filtering, ordering, or swipe behavior.
- Persisting filter preferences.
- Changing archive card density or the one-line member summary from decision
  `0031`.
