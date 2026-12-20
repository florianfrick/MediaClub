package com.flo.mediaclub.domain

/**
 * Club-visible actions that create per-member in-app notifications.
 *
 * Kinds are deliberately separate so future notification preferences can
 * default to important item events (completion and intending to skip) while
 * still allowing a member to opt into the rest. Push delivery can hook into
 * the same notifications later, especially for meeting events.
 */
enum class NotificationKind {
    ITEM_ADDED,
    PROGRESS_UPDATED,
    PROGRESS_CLEARED,
    COMPLETED,
    RATED,
    RATING_CLEARED,
    ANSWERED,
    ANSWER_CLEARED,
    LIKED,
    LIKE_REMOVED,
    SKIPPED,
    SKIPPED_UNDONE,
    MEETING_SCHEDULED,
    MEETING_CHANGED,
    MEETING_CANCELLED,
    MEMBER_JOINED,
}

/** Important media events plus all meeting events are enabled by default. */
val DEFAULT_NOTIFICATION_KINDS: Set<NotificationKind> = setOf(
    NotificationKind.COMPLETED,
    NotificationKind.SKIPPED,
    NotificationKind.MEETING_SCHEDULED,
    NotificationKind.MEETING_CHANGED,
    NotificationKind.MEETING_CANCELLED,
)

data class NotificationPreferences(
    val enabledKinds: Set<NotificationKind> = DEFAULT_NOTIFICATION_KINDS,
) {
    fun allows(kind: NotificationKind): Boolean = kind in enabledKinds
}
