# 0038 — In-app notifications and activity

Date: 2026-12-19
Status: accepted (owner request); emission rule superseded by 0040 (atomic with the primary action)

## Context

`docs/DESIGN.md` lists notifications as future work: invite accepted,
meeting scheduled/changed/cancelled, new media/activity, completion/rating/
questions, weekly digest, with channels and preferences TBD. The owner wants
in-app notifications first: media-item activity indicators and a notification
inbox, plus meeting notifications stored in a way that push delivery can be
added later (push is mainly wanted for meetings). Preferences will come later;
for media items the future default should be completion and intending-to-skip,
so event kinds must already distinguish each action.

## Decisions

- **Per-member notification rows.** Every club-visible action creates one
  `NotificationRecord` for each other `ACTIVE` member of the addressed club in
  the existing single table at `PK = USER#<userId>`,
  `SK = NOTIFICATION#<createdAt>#<notificationId>`. Rows store `clubId`,
  `kind`, `actorId`, optional `bookId`/`meetingId`, `createdAt`, and optional
  `readAt`. No new AWS resources, GSIs, or dependencies are added. Names and
  titles are resolved from current data when read, not copied into rows.
- **Event kinds.** `NotificationKind` has distinct values for sets, clears, and
  undos: `ITEM_ADDED`, `PROGRESS_UPDATED`, `PROGRESS_CLEARED`, `COMPLETED`,
  `RATED`, `RATING_CLEARED`, `LIKED`, `LIKE_REMOVED`, `SKIPPED`,
  `SKIPPED_UNDONE`, `MEETING_SCHEDULED`, `MEETING_CHANGED`,
  `MEETING_CANCELLED`, and `MEMBER_JOINED`. Answer notifications were later
  consolidated into one `ANSWERS_UPDATED` kind per item by decision `0045`.
  Private hiding never creates a notification. A member's own action never
  notifies that member.
- **Emission (superseded by 0040).** This slice originally wrote notification
  rows best-effort after the primary action committed and ignored failures.
  Decision `0040` and the Notifications section of `docs/DESIGN.md` replace
  that rule: notification rows and push outbox rows are written atomically in
  the same DynamoDB transaction as the primary action, so a rollback creates
  no notification/push work and a write failure fails the action.
- **Meetings and push readiness.** Meeting create/change/cancel and recurring
  series create/change/delete emit meeting notifications, with `meetingId`
  for stored/occurrence meetings and optional linked `bookId`. Push delivery
  later added in `0040` uses this same centralized emission path; no
  push/device-token/email implementation was added in this slice.
- **Read state.** `GET /notifications` returns the caller's notifications
  (newest first), enriched with current club name, member names, item titles,
  and meeting times; notifications for archived items or deleted clubs are
  omitted. `PUT /notifications/{notificationId}/read` marks one read,
  `POST /notifications/read-all` marks all read, and
  `POST /notifications/read-item` with `{"clubId","bookId"}` marks that item's
  activity read for the caller. All three return the updated
  `NotificationsResponse`.
- **In-app UI.** Library cards show a "New activity: <member names>" line for
  unread notifications tied to that item; opening item detail marks that
  item's notifications read and lists recent item activity with actor and
  action. A Notifications screen reachable from the club library menu shows
  all unread/recent notifications across clubs, including meetings; tapping an
  unread notification marks it read. No write controls are added to
  notifications.
- **Scope.** Questions, proposals/votes, RSVPs, upcoming reminders, and weekly
  digests do not emit notifications in this slice. Public preview responses do
  not include notifications.

## Rules out

- Push/email delivery, device tokens, external notification services, or new
  AWS resources in this slice.
- Notification preferences/UI or changing defaults before preferences exist.
- Notifying a member about their own action, or notifying on private hide.
- Copying member display names, item titles, or progress values into
  notification rows.
