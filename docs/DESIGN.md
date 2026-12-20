# Media Club

- Florian Frick
- Last updated: Dec. 17, 2026

### Overview / Goal
- Users create or join a club that supports multiple kinds of media (books, movies, TV shows) all at once. Members can schedule meetings, track progress, rate media, and add/answer optional custom questions.

### Functional Requirements
- Account creation, login, signout.
- Club creation, privacy settings (e.g. public view), deletion, join, leave, kick, and invite links. There is no club-owner role; all members can generate invite links and add items.
- Public club views are read-only; public viewers must receive an invite from a member to join.
- Destructive actions live in club settings and require unanimous agreement from the relevant active members. Kicking a member and revoking the club's access to a member's data are separate club-wide votes.
- Add media to a club. Multiple items can be active at once; completion is tracked per member.
- Track progress per member with a member-selected method. Progress tracking is optional; members can complete and rate without it. Members can adjust their own totals; other members see normalized percentages, and selecting a member shows their raw values. No club aggregate is computed.
  - Books: pages, chapters, percent, or audio position (first slice: pages and chapters).
  - Movies: watched/unwatched.
  - Shows: season and episode.
- Members can hide an item from their own Ongoing view or mark it skipped. Hiding is private and affects only that member's Ongoing view. Skipping keeps the item in Ongoing but shows "Intending to skip" to the club instead of progress. Both can be undone.
- Rate completed media and answer optional custom questions. Questions can be club-wide, media-type-specific, or item-specific.
- See ongoing items and recent activity from active members (7d).
- View the full Club Library with filters and sorts, separated by type by default.
- Schedule, edit, or cancel meetings. Meetings are not limited to one per club or per media type; they can be one-off, tied to a goal date, or recurring (e.g. intermediate check-ins for a book). A meeting can optionally link to a media item. Meetings are shown as a month calendar with month navigation and a selected-day agenda; recurring occurrences appear on future months logically and only become stored events once a member changes something (RSVP, linked media, date, or cancel).
- Configure recurring meeting picker rotation: set the order at creation, change it later, and exclude members. The picker is the member whose turn it is to choose the media. Declining an occurrence is an RSVP "no": each member can respond no to an occurrence individually, the first member in rotation order who has not responded no picks that occurrence, and members who responded no defer their turn to later occurrences (e.g. with rotation A→B→C→D and B's pick this week, if B and C respond no, D picks this week, then B, then C; if B also responds no next week, C picks next week, then B, then A). Canceling an occurrence does not advance the rotation. There is no separate meeting skip; RSVP no is the only decline.
- RSVP is strictly yes/no and optional; no response is normal and expected.
- For a specific media item, update your own progress and view the club's progress and ratings.

### Domain Rules
- **Completion:** Completion belongs to a member's participation, not to the media item. Each member has one row per item, so ratings and answers are current values. Every finished read appends its date to a completion list, which keeps history for year-end analysis without a table of separate completions. Marking complete fills progress to the member's total (100%) and appends the date; a `has_completed_before` flag records that they finished the item at some point, including before joining or in an earlier read. There is no undo: a completion made by mistake is removed by deleting its date, which clears the completion only if that was the most recent read. Lowering progress below 100% after completing starts a new read and keeps the rating and answers. A member who completed an item before joining is set to 100% with the flag on.
- **Activity:** A newly added item gets a 30-day activity window. Progress updates, completions (including ratings/answers), and creating a meeting linked to an item reset that item's window to 7 days and revive stale items. Unlinked meetings reset nothing. If a linked meeting is later unlinked, its original reset stands.
- **Ongoing vs. Club Library:** Ongoing and Club Library are filters, not stored status flags. The Club Library is the full club item list, like a full spreadsheet, and includes retained data from inactive and former members. Ongoing is the subset whose activity window is still open. The window is a timestamp on the item that member actions refresh and time otherwise expires, so it needs no scheduled cleanup and does not depend on whether the acting member is still active. Inactive and former members are not shown as participants in Ongoing, but their past actions can keep an item there until its window runs out. An item can appear in both views. Skipped items appear in Club Library like an empty spreadsheet cell.
- **Item removal:** When an item is archived or removed, meetings linked to it are removed as well. Unlinked meetings are unaffected.
- **Media identity:** Use one canonical title-level item per title. Avoid separate editions/versions where possible.
- **Progress:** Each member can adjust their own totals and choose their own progress method; methods can differ between members. Other members see normalized percentages; selecting a member shows that member's raw values. There is no club aggregate. Untracked progress displays as blank, not 0%; an untracked member who has not completed shows no percentage. Completion counts as 100%; starting a reread puts the member at 0% for the new read. The first slice supports pages and chapters.
- **Hide vs. skip:** Hiding is private and removes the item only from that member's Ongoing view. Skipping is visible to the club, keeps the item in Ongoing, displays "Intending to skip" instead of progress, and can be undone. Skipping applies to books and shows, not movies. Hide and skip do not count as activity for an item's archival countdown.
- **Permissions:** No club-owner role. All members can create invite links and add items. Destructive actions are hidden in settings and require unanimous agreement from members relevant to the action. For club-wide actions, relevant means members active within 90 days. For an item, relevant means members active within 90 days who also tracked or rated it and are still in the club; for a question, relevant means members active within 90 days who also answered it and are still in the club. Kicking a member and revoking the club's access to their data are separate club-wide votes and do not use item relevance. Only active members vote. The target does not vote on their own kick or on revocation of their own data. Exception: if the target is a non-kicked active member, their own yes vote is also required to revoke the club's access to their data. An inactive non-kicked member's data can be revoked without their vote.
- **Voting lifecycle:** A proposal passes only when every eligible voter has said yes and the eligible set is not empty. A no vote does not reject; the proposal stays open. While pending, a blocking eligible voter (one who has not said yes) may cancel it, recording who cancelled; voters may change or withdraw their vote. When a voter leaves the club or becomes inactive, they and their vote are removed and the outcome is recomputed. An empty eligible set stays pending. See `docs/decisions/0001-voting-lifecycle.md`.
- **Active member:** A member is active if they performed any write action within the last 90 days, such as progress, completion, rating, answer, meeting, RSVP, invite, hide, skip, or vote.
- **Member-owned data:** Progress, completion dates, ratings, and answers belong to the member, not the club. Being in a club grants that club read access to the member's data; the club never holds its own copy. Leaving or being kicked marks the membership inactive but does not remove access. Former members' data remains visible in the Club Library by default, but is not shown as participation in Ongoing. Rejoining reactivates the existing membership, so the member's data and club items are the same rows, never duplicated. A member can revoke a single item's access without a vote, either from the club view only or from their personal view too, and can clear everything the same way; clearing everything is the natural bulk action when leaving. A club can separately vote to revoke its access to a member's data, which leaves the member's data untouched. Revocation is permanent for the club: rejoining never restores access, though the member may deliberately re-share afterwards. Deleting personally removes the data permanently everywhere. If no other member still shares data or activity on an item after a revocation, the item becomes inactive/removed from the Club Library; otherwise it remains. A former member can later view their own retained data.
- **Public access:** Public clubs are view-only; joining requires an invite. Public invite requests are not in the MVP. Public viewers see the same read-only data club members can see, including raw values when selecting a member, excluding anything the club cannot read due to revoked access.
- **Time:** The backend stores timestamps in UTC. Recurring meetings store their IANA timezone and local wall-clock time, so a 7:30pm America/Denver meeting stays at 7:30pm local across daylight saving changes. Clients display times in the device's local timezone.

### Data Model
- **Shared catalogue, no owner:** `media` holds canonical titles, provider IDs, and metadata, unique per provider ID. The backend writes it from the metadata provider; members do not edit it.
- **Club-owned, any member writes:** `clubs` (name, privacy), `club_items` (which titles the club tracks, last-activity timestamp, archived timestamp), `questions`, `meetings`, and `meeting_series`. Any member can add or edit; deleting an item or question needs a vote of the engaged members. `club_items` is unique per club and media, and an item's target date is a linked goal-date meeting rather than a column. A recurring occurrence is projected from its series and is only stored as an override row (its series slot, assigned picker, and UTC start time) once a member changes something from the default, so changing the rotation never rewrites past occurrences.
- **Governance records:** `proposals` and `votes`, created by a member, voted on by eligible active members, and finalized by the backend.
- **Membership, the permission edge:** `memberships` links a `user` to a club and records active/left/kicked status, a last-write timestamp, and the whole-member access flags `club_data_hidden_at` and `member_deleted_at`. Unique per club and user; rejoining reactivates the row.
- **Member-owned, one copy:** `member_item_data` (progress, totals, unit, method, hidden/skipped, current completion state, `has_completed_before`, rating, and the per-item `club_deleted_at` / `personal_deleted_at`), `completion_dates` (one row per finished read, in order), `answers`, and `rsvps`. The member is the only writer; the club reads them only while access is granted.
- **Activity log:** `activity_events`, written by the backend for member activity and item activity windows.
- A club never gets a copy of member data. Joining grants the club read access; deleting is revoking that access, and for the club it is permanent. Only a member deleting personally removes the row. Items are club-owned and have no creator; they stay in the club when members leave. Archive a club item once no other member still shares data or activity on it.

### Nonfunctional Requirements
- No friction or duplicates if multiple club members add the same canonical item at the same time.
- It should be easy to add app features and database fields during development. For example, maybe every completed movie should prompt a one-word review, which then has to be stored.
- Member-owned data must survive leaving and rejoining a club, so membership rows are retained rather than deleted or duplicated.

### Open Questions
- Which metadata and artwork provider should be used for movies and TV? Books use Hardcover initially.

### Development Goals
- Be responsible / offload responsibility with any sensitive user data (e.g. passwords) and follow best practices.
- CI/CD, Docker, emulators, and automated tests. Vertical slices.
- Kotlin/Compose for Android and Swift for iOS; both are target clients, Android first.
- Cloud storage - see decisions/0002-backend-stack.md.
- Auth: Amazon Cognito with Google and Apple federation; no custom password storage. Offer Apple sign-in on iOS alongside Google.
- Book metadata: Hardcover API initially, including audiobook duration; add fallbacks only when needed. Keep the token server-side in AWS SSM Parameter Store (SecureString), never in clients.
- Minimize app cost (free tier or serverless services when possible; assume very low traffic).
- Document non-obvious choices and intent, not syntax.

### Milestones
- Start with an Android, books-only vertical slice using pages and chapters; add iOS, remaining progress methods, movies, and shows afterward.

### Notifications
- **Emission and delivery:** In-app notification rows and push outbox rows are written atomically in the same transaction as the primary club action; preference filtering happens before the transaction. A rolled-back action creates no notifications or push work, and a notification/outbox write failure fails the action. Up to 35 recipients are written inline with the action (or fewer when the action transaction needs room for its own writes); remaining recipients are written as atomic chunked async fan-out event rows (bounded for DynamoDB item limits), and the scheduled worker claims and expands them into recipient notifications and outbox rows without exceeding DynamoDB's 100-item transaction limit.
- **Preferences:** Per-member notification preferences filter which kinds create both inbox rows and push work at creation time; existing inbox rows are unchanged when a kind is disabled. Defaults are completion, intending to skip, and all meeting notifications.
- **Push delivery:** Firebase Cloud Messaging HTTP v1 via a scheduled outbox worker with retries/backoff up to 5 attempts, dead-letter rows, permanent-failure metric/alarming, partial-delivery tracking across multiple devices, invalid-token cleanup, and a per-kind preference filter.
- **Implemented kinds:** Item added/activity (progress, completion, rating, answers, likes, skipping), member joined, and meeting/series scheduled, changed, or cancelled.
- **Future:** invite received via targeted invites, upcoming meeting reminders, "your turn to pick" reminder, completion/rating/custom-question prompts, weekly digest, and channel-specific notification preferences.

## Future
- Public invite requests, limited to one email request per day.
- Personal view of retained data after leaving a club.
- AI-powered tests of multiple users simulating activity at the same time.
- Backfill a club's data from Google Sheets.
- When "global" custom questions are added, give members the optional ability to backfill answers for all completed items, one at a time.
- Personal tracking and retained personal data outside of a club.
- Create fun "Spotify Wrapped"-style features/analysis of a club and an individual based on ratings, answers, and read history from completion dates, with graphs, natural language, outliers, averages, etc.
