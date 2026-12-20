# 0040 — Reliable notification outbox and FCM push delivery

Date: 2026-12-20
Status: accepted (owner request); atomic emission confirmed as the final policy

## Context

Decision `0038` originally emitted notification rows best-effort after the
primary action, and TODO tracked reliable delivery plus push (meetings first).
The owner supplied a Firebase project (`app/google-services.json`) and stored
the service-account JSON in SSM SecureString
`/mediaclub/firebase/service-account`. The owner confirmed atomic emission
with the primary action as the permanent rule, recorded in the Notifications
section of `docs/DESIGN.md` and superseding `0038`'s best-effort rule. This
slice makes notification writes transactional with the action and delivers
push via an outbox worker.

## Decisions

- **Atomic notification/outbox writes.** The relevant store operations (add
  item, join club, participation action, meeting create/update/cancel, series
  create/update/delete) write the per-recipient `NOTIFICATION#` rows and
  per-recipient `PUSH#` outbox rows in the same DynamoDB transaction as the
  primary action. Preference filtering happens before the transaction; if the
  action conflicts/rolls back, no notifications or push work are created.
- **Push outbox.** Outbox rows live at `PK=OUTBOX`,
  `SK=PUSH#<eligibleEpochMillisPadded>#<outboxId>` where the eligible time is
  the next attempt time or creation time, with notification id, recipient,
  club, kind, actor, optional item/meeting, attempts, next attempt time, last
  error, and delivered device tokens. The key range lets the worker query only
  due rows; advancing a retry moves the row to its new due key in one
  transaction. No new table or GSI is added.
- **Retry worker.** A new Lambda `mediaclub-push-outbox`
  (`com.flo.mediaclub.backend.PushOutboxHandler`) is invoked every minute by an
  EventBridge rule. It expands pending fan-out events, loads only due outbox
  rows, sends FCM HTTP v1 messages to each not-yet-delivered registered device
  token (bounded concurrency of 4), records delivered tokens to avoid resending
  on partial multi-device failure, deletes the outbox row on success (or when
  there are no tokens / the club is gone), removes invalid tokens and retries
  transient failures with exponential backoff up to 5 attempts. Token removal
  covers FCM `404`/`UNREGISTERED` and `400` responses whose message identifies
  an invalid registration token; other `400 INVALID_ARGUMENT` payload/config
  errors stay retryable. A row that still fails on its fifth attempt is logged
  with an embedded CloudWatch EMF `PermanentFailures` metric and recorded as a
  `FailedPushRecord` dead-letter row at `PK=PUSH_FAILURE`, `SK=FAILED#<outboxId>`
  before the outbox row is deleted. Worker failures log stack traces and are
  rethrown so Lambda error metrics and the CloudWatch alarm see them; the stack
  publishes both push-outbox alarms to an SNS topic (`mediaclub-alerts`, with
  optional `alertEmail` subscription) and outputs its ARN.
- **Device tokens.** Members register their FCM token via
  `POST /notifications/device-tokens` and remove it via
  `POST /notifications/device-tokens/remove`. Registration stores a per-user
  row (`USER#<userId> / DEVICE#<token>`) and a global owner row
  (`DEVICE#<token> / META`) so a token moves to the newest signed-in member on
  a shared device. Owner moves and removals use conditional transactions with
  retry on conflict. Sign-out unregisters the token before clearing the session
  and deletes the local FCM registration; session expiry and signed-out state
  also clear any cached token and delete the FCM registration so a signed-out
  device cannot receive pushes for the previous member.
- **Push content and preferences.** FCM uses HTTP v1 with OAuth2 JWT signed by
  the service account read from SSM (no Firebase Admin SDK dependency). Push
  uses the same per-kind preferences as in-app notifications; disabled kinds
  never create outbox rows. Payload includes a notification title/body, the
  `mediaclub` Android channel, and data fields (`kind`, `clubId`,
  `notificationId`, optional `bookId`/`meetingId`).
- **Android client.** Adds the Google Services Gradle plugin and
  `firebase-messaging` via version catalog. The app creates the `mediaclub`
  notification channel, uses a dedicated white status-bar icon (also set as
  `default_notification_icon` for background FCM notifications), and prompts
  for Android 13+ notification permission once per install; after a denial the
  notification preferences screen shows the system permission status and opens
  Android notification settings instead of prompting repeatedly. It registers
  the FCM token on launch/sign-in, hands rotated tokens from
  `MediaClubMessagingService.onNewToken` to the active signed-in UI immediately
  via a process bridge (falling back to cached registration on next launch),
  and shows foreground notification messages locally via `onMessageReceived`.
  Notification taps carry `clubId`/`bookId`/`meetingId`/`notificationId`/`kind`
  extras and open the matching club item detail, meetings screen, or club
  library while marking the notification read; a stale push whose notification
  row no longer exists is refreshed quietly instead of surfacing a 404 error.
  Sign-out bounds the server unregister wait and persists a pending local FCM
  token deletion flag, retried on later signed-out launches if local deletion
  fails (for example offline). Legacy FCM token APIs remain in use while
  Installation ID messaging is disabled, with deprecation diagnostics
  suppressed locally until a server-side FID migration is planned.
- **Large-club fan-out.** Notification fan-out writes two rows per recipient
  inline up to `min(35, remaining DynamoDB transaction capacity)` recipients, so
  series updates/cancellations with many stored occurrences or RSVPs fan out
  earlier instead of exceeding DynamoDB's 100-item transaction limit. Any
  remaining recipients are split into `NotificationFanoutRecord` chunk rows of
  at most 500 recipient ids each at `PK=NOTIFICATION_FANOUT`, written atomically
  with the action, keeping each row well under DynamoDB's 400 KB item limit and
  letting completed chunks make progress independently. The scheduled worker
  claims each chunk with a 2-minute lease before expanding it so overlapping
  workers do not duplicate work; a crashed worker's claim expires and is
  retried. Expansion skips deterministic notification/outbox keys that already
  exist before writing, uses `BatchWriteItem` batches of 25 with
  `UnprocessedItems` retries, preserves existing read state and outbox retry
  bookkeeping on retry, and then deletes the chunk row. Preference filtering
  still happens before the action transaction.

## Rules out

- Best-effort notification emission: reporting an action as successful after
  losing a notification/outbox write, or creating notification/push rows for an
  action that rolled back.
- Failing large-club actions on DynamoDB's 100-item transaction limit.
- Sending push for kinds disabled in preferences, or pushing to a signed-out
  previous account on a shared device.
- Adding DynamoDB Streams, a second table, or Firebase Admin SDK backend
  dependencies in this slice.
- Upcoming reminders, "your turn to pick", prompts, weekly digest, or targeted
  invite-received notifications (still TODO).
