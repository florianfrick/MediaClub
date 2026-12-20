package com.flo.mediaclub.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.flo.mediaclub.data.ClubNotification
import com.flo.mediaclub.data.NotificationsRepository
import com.flo.mediaclub.domain.NotificationKind
import com.flo.mediaclub.domain.NotificationPreferences
import com.flo.mediaclub.ui.theme.MediaClubTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.time.Instant

class NotificationsScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private class FakeNotificationsRepository(
        initial: List<ClubNotification> = emptyList(),
    ) : NotificationsRepository {
        override var notifications by mutableStateOf(initial)
        override var isLoading by mutableStateOf(false)
        override var errorMessage by mutableStateOf<String?>(null)
        override var preferences by mutableStateOf(NotificationPreferences())
        var refreshCalls = 0
        val markReadCalls = mutableListOf<String>()
        var markAllReadCalls = 0

        override fun refresh() {
            refreshCalls += 1
        }

        override fun refreshPreferences() = Unit

        override fun setNotificationKindEnabled(kind: NotificationKind, enabled: Boolean) = Unit

        override fun registerDeviceToken(token: String) = Unit

        override fun unregisterDeviceToken(token: String, onDone: () -> Unit) = onDone()

        override fun markRead(notificationId: String) {
            markReadCalls += notificationId
            notifications = notifications.map { notification ->
                if (notification.id == notificationId) notification.copy(read = true) else notification
            }
        }

        override fun markAllRead() {
            markAllReadCalls += 1
            notifications = notifications.map { it.copy(read = true) }
        }

        override fun markItemRead(clubId: String, bookId: String) = Unit
    }

    private val unreadNotification = ClubNotification(
        id = "notification-1",
        clubId = "club-1",
        clubName = "Smoke Club",
        kind = NotificationKind.COMPLETED,
        actorId = "maya",
        actorName = "Maya",
        bookId = "book-hardcover-101",
        bookTitle = "Dune",
        createdAt = Instant.parse("2026-03-01T18:00:00Z"),
        read = false,
    )

    @Test
    fun empty_inbox_refreshes_and_shows_the_empty_state() {
        val repository = FakeNotificationsRepository()
        composeRule.setContent {
            MediaClubTheme {
                NotificationsScreen(repository = repository, onBack = {})
            }
        }

        composeRule.onNodeWithText("No notifications yet.").assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(1, repository.refreshCalls) }
    }

    @Test
    fun unread_notification_renders_and_mark_all_read_calls_the_repository() {
        val repository = FakeNotificationsRepository(listOf(unreadNotification))
        composeRule.setContent {
            MediaClubTheme {
                NotificationsScreen(repository = repository, onBack = {})
            }
        }

        composeRule.onNodeWithText("Maya completed \"Dune\" in Smoke Club").assertIsDisplayed()
        composeRule.onNodeWithText("Mark all read").assertIsDisplayed().performClick()
        composeRule.runOnIdle { assertEquals(1, repository.markAllReadCalls) }
        composeRule.onNodeWithText("Mark all read").assertDoesNotExist()
    }

    @Test
    fun tapping_a_notification_marks_it_read() {
        val repository = FakeNotificationsRepository(listOf(unreadNotification))
        composeRule.setContent {
            MediaClubTheme {
                NotificationsScreen(repository = repository, onBack = {})
            }
        }

        composeRule.onNodeWithText("Maya completed \"Dune\" in Smoke Club").performClick()
        composeRule.runOnIdle {
            assertEquals(listOf("notification-1"), repository.markReadCalls)
            assertEquals(0, repository.unreadCount)
        }
    }
}
