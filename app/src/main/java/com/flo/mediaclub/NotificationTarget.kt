package com.flo.mediaclub

import android.content.Intent

/** Context carried by a push notification so tapping it opens the relevant club view. */
data class NotificationTarget(
    val clubId: String,
    val bookId: String? = null,
    val meetingId: String? = null,
    val notificationId: String? = null,
    val kind: String? = null,
) {
    val opensMeetings: Boolean
        get() = meetingId != null || kind?.startsWith("MEETING_") == true

    companion object {
        const val EXTRA_CLUB_ID = "clubId"
        const val EXTRA_BOOK_ID = "bookId"
        const val EXTRA_MEETING_ID = "meetingId"
        const val EXTRA_NOTIFICATION_ID = "notificationId"
        const val EXTRA_KIND = "kind"

        private val extras = listOf(
            EXTRA_CLUB_ID,
            EXTRA_BOOK_ID,
            EXTRA_MEETING_ID,
            EXTRA_NOTIFICATION_ID,
            EXTRA_KIND,
        )

        fun fromIntent(intent: Intent?): NotificationTarget? {
            val source = intent ?: return null
            val clubId = source.getStringExtra(EXTRA_CLUB_ID)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: return null
            return NotificationTarget(
                clubId = clubId,
                bookId = source.getStringExtra(EXTRA_BOOK_ID)
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() },
                meetingId = source.getStringExtra(EXTRA_MEETING_ID)
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() },
                notificationId = source.getStringExtra(EXTRA_NOTIFICATION_ID)
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() },
                kind = source.getStringExtra(EXTRA_KIND)
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() },
            )
        }

        fun applyExtras(intent: Intent, data: Map<String, String>) {
            data[EXTRA_CLUB_ID]?.let { intent.putExtra(EXTRA_CLUB_ID, it) }
            data[EXTRA_BOOK_ID]?.let { intent.putExtra(EXTRA_BOOK_ID, it) }
            data[EXTRA_MEETING_ID]?.let { intent.putExtra(EXTRA_MEETING_ID, it) }
            data[EXTRA_NOTIFICATION_ID]?.let { intent.putExtra(EXTRA_NOTIFICATION_ID, it) }
            data[EXTRA_KIND]?.let { intent.putExtra(EXTRA_KIND, it) }
        }

        fun clearExtras(intent: Intent?) {
            val target = intent ?: return
            extras.forEach { target.removeExtra(it) }
        }
    }
}
