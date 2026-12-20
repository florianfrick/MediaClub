# 0039 — Notification preferences and defaults

Date: 2026-12-20
Status: accepted (owner request)

## Context

Notifications currently emit every club-visible event kind (decision 0038), but
the owner wants per-member preferences later, with media-item notifications
defaulting to only the important events. Preferences are also needed before
push delivery/reminders can be designed cleanly. This is the first follow-up
slice from TODO's notification list.

## Decisions

- **Per-kind controls.** Each member has one enabled/disabled toggle per
  `NotificationKind`, grouped in the UI into Media activity, Meetings, and
  Membership sections. All kinds are independently selectable.
- **Defaults for members with no saved preferences.** Enabled:
  `COMPLETED`, `SKIPPED`, `MEETING_SCHEDULED`, `MEETING_CHANGED`, and
  `MEETING_CANCELLED`. Everything else starts disabled, including progress
  updates/clears, ratings, likes, answers, item added, skip undo, and member
  joined.
- **Storage.** One row per user at `PK = USER#<userId>, SK = NOTIFICATION_PREFS`
  stores the enabled kind names. Missing rows use the defaults; no migration or
  new AWS resources/GSIs are added.
- **API.** `GET /notifications/preferences` returns
  `{"enabledKinds":[...]}`; `PUT /notifications/preferences` replaces the set
  with a complete `enabledKinds` array. Unknown kind names, missing fields, or
  malformed payloads are `400`. Both routes require authentication and return
  the updated preferences.
- **Filtering.** Preferences filter at notification creation time for that
  recipient, before the action transaction. Existing inbox rows are untouched.
  The same emission path also creates push outbox rows (decision `0040`), so
  disabled kinds create neither inbox rows nor push outbox rows.
- **App UI.** Notification preferences are reachable from the Notifications
  screen, using switches per kind and an explanation that changes apply to
  future notifications. The screen shows load/save errors and keeps the
  current saved state on failure.

## Rules out

- Channel-specific preferences (in-app vs push) in this slice.
- Retroactively hiding or deleting existing notifications when a kind is
  disabled.
- Per-club preferences; preferences are per member across all clubs.
- Weekly digests, reminders, or push delivery itself in this slice (push
  delivery was later added in `0040`).
