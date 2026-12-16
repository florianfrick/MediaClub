# Voting lifecycle

## Decision

- A proposal passes only when every eligible voter has said yes, and the
  eligible set is not empty. A no vote does not reject on its own; the proposal
  stays open so the voter can change their mind.
- While a proposal is pending, any eligible voter who has not said yes
  (including one who has not voted or voted no) is blocking it and may cancel
  it. Cancelling rejects the proposal and records who cancelled it.
- A voter may change or withdraw their vote at any time while the proposal is
  pending.
- When a voter leaves the club or becomes inactive, they and their vote are
  removed from the proposal. The outcome is then recomputed: if the remaining
  eligible voters have all said yes, the proposal passes; otherwise it stays
  open.
- An empty eligible set stays pending: it is neither approved nor rejected
  (now documented in `docs/DESIGN.md` under *Voting lifecycle*).
- Target eligibility follows `docs/DESIGN.md`: the target never votes on their
  own kick, and an active non-kicked target's own yes is required to revoke the
  club's access to their data.

## Why

Unanimous consent should not be lost to a momentary no, and a member who is
making a proposal impossible should be able to end it deliberately rather than
waiting for everyone else. Dropping inactive or departed voters keeps a former
member from holding a vote open forever. These rules were confirmed by the
project owner on Dec. 16, 2026.

## Rules out

- Rejecting a proposal immediately on a single no.
- Irreversible or single-cast votes.
- Approving a proposal with no eligible voters.
- Letting a member who has left or become inactive keep blocking a vote.
