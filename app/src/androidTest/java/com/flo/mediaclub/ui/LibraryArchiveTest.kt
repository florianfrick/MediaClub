package com.flo.mediaclub.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.flo.mediaclub.data.ClubBook
import com.flo.mediaclub.data.InMemoryClubRepository
import com.flo.mediaclub.data.Member
import com.flo.mediaclub.domain.ItemActivity
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import com.flo.mediaclub.domain.Rating
import com.flo.mediaclub.ui.theme.MediaClubTheme
import java.time.Instant
import org.junit.Rule
import org.junit.Test

class LibraryArchiveTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun archive_shows_compact_controls_and_average_completion_and_rating() {
        val now = Instant.parse("2026-12-24T00:00:00Z")
        val book = ClubBook(
            id = "book-hardcover-1",
            mediaId = "hardcover:1",
            title = "Dune",
            authors = listOf("Frank Herbert"),
            totalPages = 400,
            totalChapters = 20,
            activity = ItemActivity(lastActivityAt = now),
            participation = mapOf(
                "alex" to Participation(
                    progress = Progress.Tracked(ProgressMethod.PAGES, 400, 400),
                    completed = true,
                    completedAt = now,
                    rating = Rating.of(8.0),
                ),
                "maya" to Participation(
                    progress = Progress.Tracked(ProgressMethod.PAGES, 200, 400),
                    rating = Rating.of(6.0),
                ),
            ),
            mediaType = MediaType.BOOK,
        )
        val repository = InMemoryClubRepository(
            initialMembers = listOf(Member("alex", "Alex"), Member("maya", "Maya")),
            initialBooks = listOf(book),
            currentMemberId = "alex",
        )
        composeRule.setContent {
            MediaClubTheme {
                LibraryScreen(
                    repository = repository,
                    onBookClick = {},
                    libraryView = LibraryView.CLUB_LIBRARY,
                )
            }
        }

        composeRule.onNodeWithText("Search titles or authors").assertIsDisplayed()
        composeRule.onNodeWithText("All media").assertIsDisplayed()
        composeRule.onNodeWithText("All Members").assertIsDisplayed()
        composeRule.onNodeWithText("Newest first").assertIsDisplayed()
        composeRule.onNodeWithText("Avg completion: 75% · Avg rating: ★ 7.0").assertIsDisplayed()

        composeRule.onNodeWithText("Newest first").performClick()
        composeRule.onNodeWithText("A-Z").performClick()
        composeRule.onNodeWithText("A-Z").assertIsDisplayed()

        composeRule.onNodeWithText("All media").performClick()
        composeRule.onNodeWithText("Books").performClick()
        composeRule.onNodeWithText("Books").assertIsDisplayed()
    }
}
