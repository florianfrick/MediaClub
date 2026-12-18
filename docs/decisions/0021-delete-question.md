# Question deletion (DELETE_QUESTION)

`docs/DESIGN.md` says deleting a question needs a vote of the engaged members,
and defines relevant voters for a question as "members active within 90 days
who also answered it and are still in the club". Questions and answers exist
(`0020-questions-and-answers.md`) and the proposal framework supports the other
kinds (`0018-proposals-and-delete-item.md`,
`0019-remaining-proposals-and-club-settings.md`). This record implements
`DELETE_QUESTION` and supersedes the deferred-deletion notes in those records.

## Decision

- **Wire shape:** `Proposal` adds `questionId` (null for other kinds).
  `POST /clubs/{clubId}/proposals` accepts
  `{"kind":"DELETE_QUESTION","questionId":"<questionId>"}`; `bookId` and
  `targetId` are rejected (`400`), as is `questionId` for other kinds.
  `ProposalDto` carries `questionId` next to `bookId` and `targetId`.
- **Validation:** `questionId` is required and non-blank (`400`). The built-in
  default question cannot be deleted (`400`), whether named by id or present as
  a stored row. Unknown or archived questions are `404`. A pending
  `DELETE_QUESTION` for the same question is `409`.
- **Eligibility:** eligible voters are `ACTIVE` members with a write within 90
  days (the 90-day active-member rule) whose club-readable data includes a
  non-blank answer to that question on any participation row in the club.
  Members whose club access was revoked (`clubDataHiddenAt` set) and members
  who left or were kicked are not eligible. The proposal creator counts as
  active for eligibility (creating the proposal records their write), but
  still must have answered the question to be eligible. Any active member may
  create the proposal; an empty eligible set stays pending, and voters are
  pruned as usual when they leave, are kicked, or become inactive.
- **Storage:** the `PROPOSAL#<proposalId>` row stores `questionId`. No new
  routes, AWS resources, or GSIs are added.
- **Effect:** approval archives the `QUESTION#<questionId>` row by setting
  `archivedAt` in the same transaction as the deciding vote, mirroring
  `DELETE_ITEM`. Archived questions leave `LibraryResponse.questions` and are
  `404` for edit, answer, and new deletion proposals. Answers are member-owned
  data on `PARTICIPATION#` rows and are left untouched, so they survive and are
  never rewritten by the club.
- **App:** club settings adds a "Delete a question" action and picker for
  stored (non-default) questions, shows the question prompt in the proposal
  title, and removes an approved question from the local list.

## Why

Reusing the existing proposal transaction and the question row's `archivedAt`
keeps question deletion consistent with item archival, atomic with the deciding
vote, and respectful of member ownership of answers.

## Rules out

- Hard-deleting `QUESTION#` rows or stripping answers from member-owned
  participation rows.
- Deleting the built-in default question or letting members who never answered
  a question vote on its deletion.
- A separate question-delete route outside proposals.
