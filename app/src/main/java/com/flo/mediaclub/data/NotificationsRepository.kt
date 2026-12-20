package com.flo.mediaclub.data

import com.flo.mediaclub.domain.NotificationKind
import com.flo.mediaclub.domain.NotificationPreferences
import java.time.Instant

/** One in-app notification/activity entry owned by the signed-in member. */
data class ClubNotification(
    val id: String,
    val clubId: String,
    val clubName: String,
    val kind: NotificationKind,
    val actorId: String,
    val actorName: String,
    val bookId: String? = null,
    val bookTitle: String? = null,
    val meetingId: String? = null,
    val meetingStartsAt: Instant? = null,
    val createdAt: Instant,
    val read: Boolean,
)

/** Global per-member notification inbox and read-state boundary. */
interface NotificationsRepository {
    val notifications: List<ClubNotification>
    val unreadCount: Int
        get() = notifications.count { !it.read }
    val isLoading: Boolean
    val errorMessage: String?
    val preferences: NotificationPreferences
    val isLoadingPreferences: Boolean
        get() = false
    val isSavingPreferences: Boolean
        get() = false
    val preferencesError: String?
        get() = null

    fun refresh()

    fun refreshPreferences()

    fun setNotificationKindEnabled(kind: NotificationKind, enabled: Boolean)

    /** Marks one notification read; [notificationId] is the notification's id. */
    fun markRead(notificationId: String)

    /** Marks every notification read for the current member. */
    fun markAllRead()

    /** Marks all of the member's notifications for one club item read. */
    fun markItemRead(clubId: String, bookId: String)
}
