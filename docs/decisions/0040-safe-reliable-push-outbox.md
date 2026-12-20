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
  `SK=PUSH#<createdAt>#<outboxId>` with notification id, recipient, club,
  kind, actor, optional item/meeting, attempts, next attempt time, and last
  error. No new table or GSI is added.
- **Retry worker.** A new Lambda `mediaclub-push-outbox`
  (`com.flo.mediaclub.backend.PushOutboxHandler`) is invoked every minute by an
  EventBridge rule. It loads pending outbox rows, sends FCM HTTP v1 messages to
  each registered device token, deletes the outbox row on success (or when
  there are no tokens / the club is gone), removes invalid tokens, and retries
  transient failures with exponential backoff up to 5 attempts.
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
  notification channel, requests Android 13+ notification permission on
  sign-in, registers the FCM token on launch/sign-in, caches token changes
  from `MediaClubMessagingService.onNewToken` for registration on the next
  launch, and shows foreground notification messages locally via
  `onMessageReceived`.
- **Documented limit.** Fan-out writes two rows per recipient inside the action
  transaction (DynamoDB transaction limit is 100 items). Very large clubs will
  need a single-event outbox row with async fan-out; normal small clubs are
  covered now. This is noted in `TODO.md`.

## Rules out

- Best-effort notification emission: reporting an action as successful after
  losing a notification/outbox write, or creating notification/push rows for an
  action that rolled back.
- Sending push for kinds disabled in preferences, or pushing to a signed-out
  previous account on a shared device.
- Adding DynamoDB Streams, a second table, or Firebase Admin SDK backend
  dependencies in this slice.
- Upcoming reminders, "your turn to pick", prompts, weekly digest, or targeted
  invite-received notifications (still TODO).
