# Manual book storage

**Superseded by [0014-hardcover-book-metadata.md](0014-hardcover-book-metadata.md).**

## Decision

Manual books store `title`, `author`, `totalPages`, and `totalChapters` on the
`club_item`, with a generated id and no provider id. No `media` row is written.

## Why

Hardcover integration is not part of this slice, and members must not write to
the shared `media` catalogue, which the backend fills from the metadata
provider.

## Temporary

This is a bridge, not the final schema. When Hardcover lookup creates canonical
`media` rows, migrate existing manual `club_item` metadata into `media` and
replace the embedded fields with a `mediaId` reference.

## Rules out

- Members writing to the shared `media` catalogue.
- Provider-less `media` rows.
- Treating embedded book metadata on `club_item` as the permanent schema.
