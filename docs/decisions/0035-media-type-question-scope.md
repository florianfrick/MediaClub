# 0035 — Media-type question scope

Date: 2026-12-19
Status: accepted (owner request)

## Context

`docs/DESIGN.md` requires custom questions to be club-wide,
media-type-specific, or item-specific, but `docs/decisions/0020-questions-and-answers.md`
deferred `MEDIA_TYPE` scope. The existing question model and API carry only
`CLUB` and `ITEM` scopes with an optional `bookId`.

## Decisions

- **Model and wire shape.** `QuestionScope` gains `MEDIA_TYPE`. A question has
  an optional `mediaType` (`BOOK`, `MOVIE`, or `TV`); `MEDIA_TYPE` requires it
  and forbids `bookId`, while `CLUB` and `ITEM` forbid it. `ITEM` still
  requires `bookId`. Legacy stored rows without `mediaType` remain valid.
- **Storage.** The existing club-owned `QUESTION#<questionId>` row gains an
  optional `mediaType` attribute. No new routes, rows, indexes, or AWS
  resources are added.
- **Applicable order.** For an item, applicable questions are the built-in
  default first, then club-wide, then media-type questions matching the item's
  `mediaType`, then item questions matching its `bookId`; archived questions
  are excluded.
- **Answers.** Answers remain on member-owned participation rows. An answer is
  accepted only when the question applies to the item (except the default);
  `MEDIA_TYPE` questions reject items of another media type with `400`.
  Responses filter answers to applicable questions for each item.
- **Editing.** As with `scope` and `bookId`, `mediaType` is immutable after
  creation; editing accepts only `prompt`.

## Rules out

- New question routes or separate media-type question tables.
- Per-item media-type overrides or changing scope/mediaType after creation.
- Enforcing question scope in a server-side background migration.
