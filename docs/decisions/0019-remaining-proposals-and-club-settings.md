# Remaining proposal kinds and club settings

Bundle 1 added `DELETE_ITEM` proposals (`0018-proposals-and-delete-item.md`).
This record covers the remaining kinds, their effects, and the club settings
UI. Voting lifecycle rules still come from `0001-voting-lifecycle.md`; product
rules come from `docs/DESIGN.md`.

## Decision

- **Supported kinds:** `DELETE_ITEM`, `KICK_MEMBER`, `REVOKE_MEMBER_DATA`, and
  `DELETE_CLUB`. `DELETE_QUESTION` stays rejected (`400`) until questions and
  answers exist; no question storage or routes are added in this bundle.
- **Wire shape:** `Proposal` adds `targetId` (`<userId>` or `null`) next to
  `bookId`. `POST /clubs/{clubId}/proposals` accepts `kind` plus `bookId` for
  `DELETE_ITEM` or `targetId` for `KICK_MEMBER`/`REVOKE_MEMBER_DATA`; supplying
  the wrong id or an unknown key is `400`. A pending proposal for the same
  action target (same book, same member, or any pending `DELETE_CLUB`) is
  `409`. `DELETE_CLUB` is club-wide, so duplicate pending club deletions
  conflict.
- **Eligibility:**
  - Club-wide kinds (`DELETE_CLUB`, `KICK_MEMBER`, `REVOKE_MEMBER_DATA`) use
    active members (90-day active-member rule), not item relevance. The
    proposal creator counts as active for eligibility because creating the
    proposal records their write.
  - `KICK_MEMBER` target must be another `ACTIVE` member (self-kick is `400`,
    non-active target is `409`, unknown target is `404`); the target never
    votes.
  - `REVOKE_MEMBER_DATA` target may be any existing member. An active
    non-kicked target is added to the eligible set (their own yes is required);
    an inactive or left/kicked target is not eligible and their data can be
    revoked without their vote. A target whose access is already revoked is
    `409`.
  - Item proposals still exclude members whose data the club cannot read
    (`clubDataHiddenAt` set).
- **`KICK_MEMBER` effect:** approval sets the target's membership status to
  `KICKED` (mirrored to the `USER#` index), matching self-leave. The target's
  data access is untouched. Other pending proposals prune the kicked member as
  an inactive voter on their next read/write, like the 90-day inactivity rule.
- **`REVOKE_MEMBER_DATA` effect:** approval sets `clubDataHiddenAt` on the
  target's membership, leaving all member-owned rows untouched. Snapshots hide
  that member's participation from other members; the member still sees their
  own data. An item the target participated in is archived (and its linked
  stored meetings and RSVPs removed) when no other member with club-readable
  access has a participation row on it; otherwise the item stays. Items the
  target did not participate in are unaffected.
- **`DELETE_CLUB` effect:** approval hard-deletes club-owned rows: club `META`,
  `BOOK#`, `MEETING#`, `SERIES#`, `PROPOSAL#`, `VOTE#`, and invites for the
  club. Member-owned rows (`PARTICIPATION#`, `COMPLETION#`, `RSVP#`),
  membership rows/indexes (`MEMBER#`, `USER#`), and shared `MEDIA#` rows are
  retained. No soft-delete flag is added. Deleting the club `META` row in the
  deciding transaction is the atomic gate; the remaining club-owned rows and
  invites are removed best-effort right after so large clubs stay within
  DynamoDB's 100-item transaction limit (leftover rows are unreachable once
  `META` is gone). The approving mutation still returns the updated
  `ProposalsResponse` snapshot; later club routes are `404` and the club
  disappears from `GET /clubs`.
- **Club settings UI:** a settings screen reached from the library lists all
  proposals and lets the caller propose deleting a book, kicking a member,
  revoking a member's data, or deleting the club; vote yes/no, withdraw a vote,
  and cancel a pending proposal when blocking it. Outcomes, votes, and who
  cancelled are shown. Approved `DELETE_CLUB` returns to My Clubs.

## Why

Reuses the club partition and proposal transaction, keeps member-owned data
and the shared catalogue intact, and defers `DELETE_QUESTION` rather than
inventing a question model before the questions feature exists.

## Rules out

- Soft-deleting a club or hard-deleting member-owned data on `DELETE_CLUB`.
- Deleting questions or adding question/answer storage in this bundle.
- Letting a kicked member keep voting or letting revoked data count toward item
  eligibility.
