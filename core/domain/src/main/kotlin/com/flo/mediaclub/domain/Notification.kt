package com.flo.mediaclub.domain

import java.time.Duration

/** Actor id used by scheduled system notifications that have no member actor. */
const val SYSTEM_ACTOR_ID = "system"

/** Upcoming meeting reminders (and picker reminders) run 24 hours before start. */
val MEETING_REMINDER_LEAD: Duration = Duration.ofHours(24)

/** Post-completion follow-up prompts fire 24 hours after the latest completion. */
val COMPLETION_FOLLOW_UP_DELAY: Duration = Duration.ofHours(24)

/**
 * Notification kinds delivered per member in-app and by push. Member actions
 * produce club-visible activity; scheduled system notifications (reminders,
 * picker turns, post-completion prompts) use [SYSTEM_ACTOR_ID] and are personal.
 */
enum class NotificationKind {
    ITEM_ADDED,
    PROGRESS_UPDATED,
    PROGRESS_CLEARED,
    COMPLETED,
    RATED,
    RATING_CLEARED,
    ANSWERS_UPDATED,
    LIKED,
    LIKE_REMOVED,
    SKIPPED,
    SKIPPED_UNDONE,
    MEETING_SCHEDULED,
    MEETING_CHANGED,
    MEETING_CANCELLED,
    MEMBER_JOINED,
    MEETING_REMINDER,
    YOUR_TURN_TO_PICK,
    COMPLETION_FOLLOW_UP,
}

/** Important media events plus all meeting events (including reminders) default on. */
val DEFAULT_NOTIFICATION_KINDS: Set<NotificationKind> = setOf(
    NotificationKind.COMPLETED,
    NotificationKind.SKIPPED,
    NotificationKind.MEETING_SCHEDULED,
    NotificationKind.MEETING_CHANGED,
    NotificationKind.MEETING_CANCELLED,
    NotificationKind.MEETING_REMINDER,
    NotificationKind.YOUR_TURN_TO_PICK,
)

data class NotificationPreferences(
    val enabledKinds: Set<NotificationKind> = DEFAULT_NOTIFICATION_KINDS,
) {
    fun allows(kind: NotificationKind): Boolean = kind in enabledKinds
}
