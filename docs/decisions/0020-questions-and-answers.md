# Custom questions and answers

`docs/DESIGN.md` says members can answer optional custom questions that are
club-wide, media-type-specific, or item-specific, and that question deletion
needs a unanimous vote. This bundle adds club-wide and item-specific questions
and member answers. Media-type scope, question deletion, and question voting
stay deferred.

## Decision

- **Model and wire shape:** a question is
  `{ id, prompt, scope, bookId, createdBy, createdAt, updatedAt, archivedAt, default }`
  where `scope` is `ITEM` or `CLUB`. `ITEM` requires a `bookId`; `CLUB` forbids
  it. `MEDIA_TYPE` is deferred. Prompts are trimmed and 1–280 characters.
  Answers are trimmed, at most 2000 characters, and blank (or `null` on the
  wire) clears the answer.
- **Storage:** club-owned question rows live at
  `PK = CLUB#<clubId>`, `SK = QUESTION#<question-<uuid>>`. No new AWS resources
  or GSIs are added. Answers are not separate rows: they are an `answers` map
  (question id to answer text) stored on the member-owned
  `PARTICIPATION#<bookId>#<memberId>` row, so they survive rereads and leaving
  the club with the rest of participation data. Legacy participation rows
  without the map read as an empty map.
- **Built-in default:** `default-one-word-review` with prompt
  "Give a one word review", scope `CLUB`, `default: true`, and epoch
  timestamps/`createdBy: "system"` is projected by the backend only. It is
  always first in `LibraryResponse.questions` and in applicable lists, is never
  stored, cannot be edited or deleted, and has no one-word validation.
- **Applicable order:** the default question first, then stored `CLUB`
  questions, then stored `ITEM` questions for that book; archived questions are
  excluded. Adding a question later therefore applies to already-completed
  books, and clients compute missing answers from `LibraryResponse.questions`
  plus the participation's `answers`.
- **Routes:**
  - `POST /clubs/{clubId}/questions` with
    `{"prompt", "scope": "ITEM"|"CLUB", "bookId"?}` returns `201`
    `LibraryResponse`. `ITEM` requires an active club book (`404` when unknown,
    `400` when missing/blank); `CLUB` rejects any `bookId` (`400`).
  - `PUT /clubs/{clubId}/questions/{questionId}` with `{"prompt"}` only returns
    `200` `LibraryResponse`. Scope and book are immutable; extra keys or a
    request to edit the default question are `400`; unknown or archived
    questions are `404`.
  - `PUT /clubs/{clubId}/books/{bookId}/answers/{questionId}` with
    `{"answer": string|null}` returns `200` `LibraryResponse`. The book must be
    completed (`409` otherwise); an `ITEM` question for another book is `400`;
    unknown or archived books/questions are `404`. Bodies reject unknown keys.
- **Membership and activity:** any `ACTIVE` member can add/edit questions
  (`403` otherwise); adding or editing records the caller's `lastWriteAt` but
  does not refresh item activity. Answering requires an `ACTIVE` membership,
  records `lastWriteAt`, and refreshes the book's 7-day activity window like
  rating. Answers are optional, editable, clearable, and visible to the club
  under the same access rules as rating (owner always sees their own).
- **Deferred deletion:** `DELETE_QUESTION` proposals remain rejected (`400`);
  there is no question-delete route, vote, or UI in this bundle.

## Why

Reusing the club partition for questions and the existing participation row
for answers keeps member ownership intact, avoids extra rows for answers, and
makes questions apply retroactively to completed books without migrations.

## Rules out

- `ANSWER#` rows, `MEDIA_TYPE` scope, and question deletion or voting.
- Enforcing a one-word answer for the built-in question.
- Letting non-active members add/edit questions or answer books they have not
  completed.
