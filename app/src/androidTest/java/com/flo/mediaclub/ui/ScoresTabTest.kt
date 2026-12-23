package com.flo.mediaclub.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.flo.mediaclub.data.ClubBook
import com.flo.mediaclub.data.Member
import com.flo.mediaclub.domain.ItemActivity
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import com.flo.mediaclub.domain.Rating
import com.flo.mediaclub.ui.theme.MediaClubTheme
import org.junit.Rule
import org.junit.Test
import java.time.Instant

class ScoresTabTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val now = Instant.parse("2026-03-01T18:00:00Z")

    private fun book(
        id: String,
        title: String,
        providerRating: Double?,
        rating: Rating?,
    ) = ClubBook(
        id = id,
        mediaId = "hardcover:$id",
        title = title,
        authors = listOf("Author"),
        totalPages = 300,
        totalChapters = null,
        activity = ItemActivity(lastActivityAt = now),
        participation = if (rating == null) {
            emptyMap()
        } else {
            mapOf(
                "alex" to Participation(
                    progress = Progress.Tracked(ProgressMethod.PAGES, 300, 300),
                    completed = true,
                    completedAt = now,
                    rating = rating,
                ),
            )
        },
        mediaType = MediaType.BOOK,
        providerRating = providerRating,
        providerRatingCount = providerRating?.let { 1234 },
    )

    @Test
    fun scores_tab_shows_chart_and_summary_for_comparable_items() {
        composeRule.setContent {
            MediaClubTheme {
                ClubScoresTab(
                    books = listOf(book("1", "Dune", 8.4, Rating.of(8.5))),
                    members = listOf(Member("alex", "Alex")),
                    onBookClick = {},
                )
            }
        }

        composeRule.onNodeWithText("1 comparable").assertIsDisplayed()
        composeRule.onNodeWithText("Club vs general ratings").assertIsDisplayed()
        composeRule.onNodeWithText("Tap a point to see its ratings and member scores.")
            .assertIsDisplayed()
    }

    @Test
    fun scores_tab_explains_missing_comparable_items() {
        composeRule.setContent {
            MediaClubTheme {
                ClubScoresTab(
                    books = listOf(book("1", "Dune", 8.4, null)),
                    members = listOf(Member("alex", "Alex")),
                    onBookClick = {},
                )
            }
        }

        composeRule.onNodeWithText("0 comparable", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText(
            "No items have both a club rating and a general rating yet. " +
                "Rate an item and make sure it has a general rating to see it here.",
        ).assertIsDisplayed()
    }
}
