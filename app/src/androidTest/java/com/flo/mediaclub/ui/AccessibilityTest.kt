package com.flo.mediaclub.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.flo.mediaclub.data.ClubBook
import com.flo.mediaclub.data.ClubNotification
import com.flo.mediaclub.data.InMemoryClubRepository
import com.flo.mediaclub.data.Member
import com.flo.mediaclub.data.NotificationsRepository
import com.flo.mediaclub.domain.ItemActivity
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.NotificationKind
import com.flo.mediaclub.domain.NotificationPreferences
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import com.flo.mediaclub.domain.Rating
import com.flo.mediaclub.ui.theme.MediaClubTheme
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class AccessibilityTest {
    @get:Rule
    val composeRule = createComposeRule()

    private class ToggleNotificationsRepository : NotificationsRepository {
        override var notifications by mutableStateOf(emptyList<ClubNotification>())
        override var isLoading by mutableStateOf(false)
        override var errorMessage by mutableStateOf<String?>(null)
        override var preferences by mutableStateOf(NotificationPreferences())

        override fun refresh() = Unit
        override fun refreshPreferences() = Unit
        override fun setNotificationKindEnabled(kind: NotificationKind, enabled: Boolean) {
            preferences = preferences.copy(
                enabledKinds = if (enabled) {
                    preferences.enabledKinds + kind
                } else {
                    preferences.enabledKinds - kind
                },
            )
        }
        override fun registerDeviceToken(token: String) = Unit
        override fun unregisterDeviceToken(token: String, onDone: () -> Unit) = onDone()
        override fun markRead(notificationId: String) = Unit
        override fun markAllRead() = Unit
        override fun markItemRead(clubId: String, bookId: String) = Unit
    }

    private fun sampleRepository(): InMemoryClubRepository {
        val now = Instant.parse("2026-12-24T18:00:00Z")
        val dune = ClubBook(
            id = "book-hardcover-1",
            mediaId = "hardcover:1",
            title = "Dune",
            authors = listOf("Frank Herbert"),
            totalPages = 412,
            totalChapters = 22,
            activity = ItemActivity(lastActivityAt = now),
            participation = mapOf(
                "alex" to Participation(
                    progress = Progress.Tracked(ProgressMethod.PAGES, 180, 412),
                ),
                "maya" to Participation(
                    progress = Progress.Tracked(ProgressMethod.PAGES, 412, 412),
                    completed = true,
                    completedAt = now,
                    rating = Rating.of(8.5),
                    liked = true,
                ),
            ),
            mediaType = MediaType.BOOK,
            providerRating = 8.4,
            providerRatingCount = 1234,
        )
        return InMemoryClubRepository(
            initialMembers = listOf(Member("alex", "Alex"), Member("maya", "Maya")),
            initialBooks = listOf(dune),
            currentMemberId = "alex",
        )
    }

    @Test
    fun home_settings_dark_mode_row_is_labeled_switch_with_full_target() {
        var dark by mutableStateOf(false)
        composeRule.setContent {
            MediaClubTheme(darkTheme = dark) {
                HomeSettingsScreen(
                    onBack = {},
                    onOpenNotificationPreferences = {},
                    darkMode = dark,
                    onDarkModeChange = { dark = it },
                )
            }
        }

        composeRule.onNodeWithText("Settings").assertIsDisplayed()
        val darkModeRow = composeRule.onNode(
            hasClickAction() and hasText("Dark mode"),
        )
        darkModeRow
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.ToggleableState,
                    ToggleableState.Off,
                ),
            )
            .performClick()
        composeRule.onNode(
            hasClickAction() and hasText("Dark mode"),
        ).assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.ToggleableState,
                ToggleableState.On,
            ),
        )
        assertEquals(emptyList<String>(), composeRule.accessibilityErrors())
    }

    @Test
    fun notification_preference_rows_are_labeled_switches_and_audit_clean() {
        val repository = ToggleNotificationsRepository()
        composeRule.setContent {
            MediaClubTheme {
                NotificationPreferencesScreen(repository = repository, onBack = {})
            }
        }

        val row = composeRule.onNode(
            hasClickAction() and hasText("Item added"),
        )
        row
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.ToggleableState,
                    ToggleableState.Off,
                ),
            )
            .performClick()
        composeRule.onNode(
            hasClickAction() and hasText("Item added"),
        ).assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.ToggleableState,
                ToggleableState.On,
            ),
        )
        assertEquals(emptyList<String>(), composeRule.accessibilityErrors())
    }

    @Test
    fun library_ongoing_screen_passes_accessibility_audit() {
        composeRule.setContent {
            MediaClubTheme {
                LibraryScreen(
                    repository = sampleRepository(),
                    onBookClick = {},
                    libraryView = LibraryView.ONGOING,
                    onBackToClubs = {},
                    onMeetings = {},
                    onSettings = {},
                )
            }
        }

        composeRule.onNodeWithText("Dune").assertIsDisplayed()
        assertEquals(emptyList<String>(), composeRule.accessibilityErrors())
    }

    @Test
    fun library_archive_screen_passes_accessibility_audit() {
        composeRule.setContent {
            MediaClubTheme {
                LibraryScreen(
                    repository = sampleRepository(),
                    onBookClick = {},
                    libraryView = LibraryView.CLUB_LIBRARY,
                    onBackToClubs = {},
                    onMeetings = {},
                    onSettings = {},
                )
            }
        }

        composeRule.onNodeWithText("Search titles or authors").assertIsDisplayed()
        assertEquals(emptyList<String>(), composeRule.accessibilityErrors())
    }
}
