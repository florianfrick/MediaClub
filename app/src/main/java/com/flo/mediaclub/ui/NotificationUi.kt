package com.flo.mediaclub.ui

import com.flo.mediaclub.data.ClubNotification
import com.flo.mediaclub.domain.NotificationKind
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

fun ClubNotification.actionPhrase(): String = when (kind) {
    NotificationKind.ITEM_ADDED -> "added an item"
    NotificationKind.PROGRESS_UPDATED -> "updated progress"
    NotificationKind.PROGRESS_CLEARED -> "cleared progress"
    NotificationKind.COMPLETED -> "completed"
    NotificationKind.RATED -> "rated"
    NotificationKind.RATING_CLEARED -> "cleared the rating"
    NotificationKind.ANSWERS_UPDATED -> "answered questions"
    NotificationKind.LIKED -> "liked"
    NotificationKind.LIKE_REMOVED -> "removed the like"
    NotificationKind.SKIPPED -> "is intending to skip"
    NotificationKind.SKIPPED_UNDONE -> "is no longer intending to skip"
    NotificationKind.MEETING_SCHEDULED -> "scheduled a meeting"
    NotificationKind.MEETING_CHANGED -> "changed a meeting"
    NotificationKind.MEETING_CANCELLED -> "cancelled a meeting"
    NotificationKind.MEMBER_JOINED -> "joined the club"
    NotificationKind.MEETING_REMINDER -> "has an upcoming meeting"
    NotificationKind.YOUR_TURN_TO_PICK -> "is next to pick"
    NotificationKind.COMPLETION_FOLLOW_UP -> "completed"
    NotificationKind.JOIN_REQUESTED -> "requested to join"
    NotificationKind.JOIN_REQUEST_APPROVED -> "approved a join request"
    NotificationKind.JOIN_REQUEST_REJECTED -> "rejected a join request"
    NotificationKind.PROPOSAL_SUBMITTED -> "submitted a proposal"
}

fun ClubNotification.itemDetailActionPhrase(): String = when (kind) {
    NotificationKind.ITEM_ADDED -> "added this item"
    else -> actionPhrase()
}

fun notificationKindLabel(kind: NotificationKind): String = when (kind) {
    NotificationKind.ITEM_ADDED -> "Item added"
    NotificationKind.PROGRESS_UPDATED -> "Progress updated"
    NotificationKind.PROGRESS_CLEARED -> "Progress cleared"
    NotificationKind.COMPLETED -> "Completed"
    NotificationKind.RATED -> "Rated"
    NotificationKind.RATING_CLEARED -> "Rating cleared"
    NotificationKind.ANSWERS_UPDATED -> "Questions answered"
    NotificationKind.LIKED -> "Liked"
    NotificationKind.LIKE_REMOVED -> "Like removed"
    NotificationKind.SKIPPED -> "Intending to skip"
    NotificationKind.SKIPPED_UNDONE -> "Skip undone"
    NotificationKind.MEETING_SCHEDULED -> "Meeting scheduled"
    NotificationKind.MEETING_CHANGED -> "Meeting changed"
    NotificationKind.MEETING_CANCELLED -> "Meeting cancelled"
    NotificationKind.MEMBER_JOINED -> "New member joined"
    NotificationKind.MEETING_REMINDER -> "Meeting reminder"
    NotificationKind.YOUR_TURN_TO_PICK -> "Your turn to pick"
    NotificationKind.COMPLETION_FOLLOW_UP -> "Post-completion follow-up"
    NotificationKind.JOIN_REQUESTED -> "Join request"
    NotificationKind.JOIN_REQUEST_APPROVED -> "Join request approved"
    NotificationKind.JOIN_REQUEST_REJECTED -> "Join request rejected"
    NotificationKind.PROPOSAL_SUBMITTED -> "Proposal submitted"
}

fun ClubNotification.message(): String {
    val title = bookTitle?.let { "\"$it\"" }
    return when (kind) {
        NotificationKind.ITEM_ADDED ->
            "$actorName added ${title ?: "an item"} to $clubName"
        NotificationKind.MEMBER_JOINED ->
            "$actorName joined $clubName"
        NotificationKind.MEETING_REMINDER -> if (title != null) {
            "Upcoming meeting for $title in $clubName"
        } else {
            "Upcoming meeting in $clubName"
        }
        NotificationKind.YOUR_TURN_TO_PICK -> if (title != null) {
            "Your turn to pick for $title in $clubName"
        } else {
            "Your turn to pick in $clubName"
        }
        NotificationKind.COMPLETION_FOLLOW_UP -> if (title != null) {
            "How was $title? Add a rating or answer questions in $clubName"
        } else {
            "Add a rating or answer questions in $clubName"
        }
        NotificationKind.JOIN_REQUESTED ->
            "$actorName requested to join $clubName"
        NotificationKind.JOIN_REQUEST_APPROVED ->
            "Your request to join $clubName was approved"
        NotificationKind.JOIN_REQUEST_REJECTED ->
            "Your request to join $clubName was rejected"
        NotificationKind.PROPOSAL_SUBMITTED -> if (title != null) {
            "$actorName submitted a proposal for $title in $clubName"
        } else {
            "$actorName submitted a proposal in $clubName"
        }
        NotificationKind.MEETING_SCHEDULED,
        NotificationKind.MEETING_CHANGED,
        NotificationKind.MEETING_CANCELLED,
        -> if (title != null) {
            "$actorName ${actionPhrase()} for $title in $clubName"
        } else {
            "$actorName ${actionPhrase()} in $clubName"
        }
        else -> if (title != null) {
            val connector = when (kind) {
                NotificationKind.PROGRESS_CLEARED,
                NotificationKind.RATING_CLEARED,
                NotificationKind.ANSWERS_UPDATED,
                NotificationKind.LIKE_REMOVED,
                -> " on "
                else -> " "
            }
            "$actorName ${actionPhrase()}$connector$title in $clubName"
        } else {
            "$actorName ${actionPhrase()} in $clubName"
        }
    }
}

fun formatNotificationTime(instant: Instant): String =
    DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.getDefault())
        .withZone(ZoneId.systemDefault())
        .format(instant)

fun formatNotificationMeetingTime(notification: ClubNotification): String? {
    val startsAt = notification.meetingStartsAt ?: return null
    if (notification.meetingHasTime != false) return formatMeetingDateTime(startsAt)
    val zone = notification.meetingTimeZone
        ?.let { runCatching { ZoneId.of(it) }.getOrNull() }
        ?: ZoneOffset.UTC
    return startsAt.atZone(zone).toLocalDate().format(MEETING_DAY_FORMAT)
}
