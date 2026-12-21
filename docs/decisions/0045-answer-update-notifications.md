# 0045 — One answer-update notification per media item

Date: 2026-12-20
Status: accepted (owner request)

## Context

`NotificationKind` had separate `ANSWERED` and `ANSWER_CLEARED` kinds, and
every answer write emitted its own notification. Completing an item with
several answers sent several requests and therefore created one notification
per answer. The owner wants question/answer activity tied to the media item,
not to individual questions or individual answer writes.

## Decisions

- **Single kind.** Replace `ANSWERED` and `ANSWER_CLEARED` with one
  `ANSWERS_UPDATED` kind.
- **One notification per item when any answer changes.** A request that changes
  one or more answers emits one `ANSWERS_UPDATED` notification per recipient
  for that item. Requests whose answers are all unchanged emit no notification.
  The same kind covers setting, changing, and clearing answers.
- **Batch route.** Add `PUT /clubs/{clubId}/books/{bookId}/answers` with body
  `{"answers": {"<questionId>": "<answer>" | null, ...}}`. It validates and
  applies all answer changes in one member-row write and one activity refresh,
  so the Android completion and answers dialogs can save all changed answers
  with one request and at most one notification. The existing single-answer
  route remains and uses the same notification rule.
- **Copy.** In-app and push messages say the actor updated answers for the item
  (e.g. `Alex updated answers on "Dune" in Book Club`); the preferences label
  is `Answers updated`. Default preferences still leave answer notifications
  disabled.

## Why

This keeps notification rows, push outbox rows, and activity semantics atomic
with the answer write while avoiding notification spam when an item has many
applicable questions.

## Rules out

- Per-question notification rows or preferences.
- Separate answered vs cleared notification kinds.
- Emitting answer notifications for unchanged answers or empty batch requests.
