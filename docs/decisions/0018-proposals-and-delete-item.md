# Proposals and DELETE_ITEM voting

`docs/DESIGN.md` specifies unanimous voting for destructive actions and that
item removal cascades to linked meetings, and its data model gives `club_items`
an `archived timestamp`. The wire shape, storage keys, and exact removal effect
for the first voting bundle are recorded here. Voting lifecycle rules come from
`0001-voting-lifecycle.md`.

## Decision

- **Storage keys:** under `PK = CLUB#<clubId>`:
  - `SK = PROPOSAL#<proposalId>` — `proposalId` (`proposal-<uuid>`), `kind`,
    optional `bookId`, `eligibleVoterIds` list, `createdBy`, `createdAt`,
    `updatedAt`, optional `cancelledBy`, and optimistic `version`.
  - `SK = VOTE#<proposalId>#<memberId>` — `proposalId`, `memberId`, `vote`
    (`YES`/`NO`), `updatedAt`. One row per voter and proposal; withdrawing
    deletes the row. No new AWS resources or GSIs are added.
- **Wire shape and routes:** a proposal is
  `{ id, kind, bookId, outcome, eligibleVoterIds, votes, cancelledBy, createdBy, createdAt, updatedAt }`
  where `outcome` is `PENDING`, `APPROVED`, or `REJECTED` and `votes` maps
  member id to `YES`/`NO`. Routes:
  - `POST /clubs/{clubId}/proposals` with `{"kind":"DELETE_ITEM","bookId":"..."}`
    (`201`, `409` if a pending `DELETE_ITEM` for that item exists).
  - `GET /clubs/{clubId}/proposals` (`200`).
  - `PUT /clubs/{clubId}/proposals/{proposalId}/vote` with
    `{"vote":"YES"|"NO"|null}` (`null` withdraws).
  - `POST /clubs/{clubId}/proposals/{proposalId}/cancel`.
  Reads and mutations return `ProposalsResponse = { club, members,
  currentMemberId, proposals }`. Only `DELETE_ITEM` is supported in this
  bundle; unknown kinds are `400`.
- **Eligibility:** item voters are members with `ACTIVE` membership, a
  `lastWriteAt` within 90 days, and a participation that is tracked, completed,
  or rated. The eligible set is fixed at creation and only shrinks when a voter
  leaves/is kicked or becomes inactive (>90 days without a write); removed
  votes are deleted and the outcome recomputed on proposal reads/writes and on
  leave. Empty eligible sets stay pending. Any active member may create a
  proposal; only eligible active members may vote or cancel. Each vote, cancel,
  and proposal creation records the caller's `lastWriteAt`.
- **DELETE_ITEM effect:** archive, never hard-delete, the item. Approval sets
  `archivedAt` on the `BOOK#` row in the same transaction as the deciding vote;
  archived items are omitted from library snapshots. Member-owned
  `PARTICIPATION#`/`COMPLETION#` rows are retained untouched (only the owning
  member deletes their data personally). The shared `MEDIA#` row stays as the
  canonical catalogue row for other clubs. Every stored `MEETING#` row linked
  to the item is hard-deleted together with its `RSVP#` rows; unlinked meetings
  and `SERIES#` rows are unaffected (projected occurrences carry no link).
- **Responses and errors:** decided proposals reject further votes/cancels
  (`409`); withdrawing without a vote is `409`; a yes voter cannot cancel
  (`409`); ineligible voters are `403`; unknown club/proposal/item is `404`;
  malformed bodies/unknown keys are `400`.

## Why

This reuses the club partition, optimistic versioning, and transaction
patterns, honors member ownership of participation data, keeps the shared
catalogue intact, and makes approval plus its item/meeting cascade atomic.

## Rules out

- Hard-deleting `BOOK#`, `MEDIA#`, or member-owned rows, or adding an
  unarchive/restore route in this bundle.
- Cascading to unlinked meetings or deleting recurring series definitions.
- Kick, data-revocation, question, and club deletion proposal routes here.
- Letting inactive/former members vote or letting the eligible set grow after
  creation.
