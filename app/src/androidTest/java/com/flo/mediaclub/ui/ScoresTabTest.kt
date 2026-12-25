package com.flo.mediaclub.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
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
        mediaType: MediaType = MediaType.BOOK,
        extraRatings: Map<String, Rating> = emptyMap(),
    ) = ClubBook(
        id = id,
        mediaId = "hardcover:$id",
        title = title,
        authors = listOf("Author"),
        totalPages = 300,
        totalChapters = null,
        activity = ItemActivity(lastActivityAt = now),
        participation = buildMap {
            if (rating != null) {
                put(
                    "alex",
                    Participation(
                        progress = Progress.Tracked(ProgressMethod.PAGES, 300, 300),
                        completed = true,
                        completedAt = now,
                        rating = rating,
                    ),
                )
            }
            extraRatings.forEach { (memberId, memberRating) ->
                put(
                    memberId,
                    Participation(
                        progress = Progress.Tracked(ProgressMethod.PAGES, 300, 300),
                        completed = true,
                        completedAt = now,
                        rating = memberRating,
                    ),
                )
            }
        },
        mediaType = mediaType,
        providerRating = providerRating,
        providerRatingCount = providerRating?.let { 1234 },
    )

    @Test
    fun scores_tab_shows_chart_and_summary_for_comparable_items() {
        composeRule.setContent {
            MediaClubTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    ClubChartsTab(
                        books = listOf(book("1", "Dune", 8.4, Rating.of(8.5))),
                        members = listOf(Member("alex", "Alex")),
                        onBookClick = {},
                    )
                }
            }
        }

        composeRule.onNodeWithText("1 comparable").assertIsDisplayed()
        composeRule.onNodeWithText("Club rating").assertIsDisplayed()
        composeRule.onNodeWithText("General rating").assertIsDisplayed()
        composeRule.onNodeWithText("Tap a point to see its ratings and member scores.")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun scores_tab_axis_dropdowns_compare_members_and_require_both_ratings() {
        composeRule.setContent {
            MediaClubTheme {
                ClubChartsTab(
                    books = listOf(
                        book(
                            "1",
                            "Both",
                            8.4,
                            Rating.of(8.5),
                            extraRatings = mapOf("maya" to Rating.of(7.0)),
                        ),
                        book(
                            "2",
                            "No provider",
                            null,
                            Rating.of(9.0),
                            extraRatings = mapOf("maya" to Rating.of(8.0)),
                        ),
                        book("3", "Alex only", 8.0, Rating.of(7.0)),
                    ),
                    members = listOf(Member("alex", "Alex"), Member("maya", "Maya")),
                    onBookClick = {},
                )
            }
        }

        composeRule.onNodeWithText("2 comparable", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("General rating").performClick()
        composeRule.onNodeWithText("Maya's rating").performClick()
        composeRule.onNodeWithText("Maya's rating").assertIsDisplayed()
        composeRule.onNodeWithText("2 comparable", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("1 without Maya's rating", substring = true).assertIsDisplayed()

        composeRule.onNodeWithText("Club rating").performClick()
        composeRule.onNodeWithText("Alex's rating").performClick()
        composeRule.onNodeWithText("Alex's rating").assertIsDisplayed()
        composeRule.onNodeWithText("Maya's rating").assertIsDisplayed()
        composeRule.onNodeWithText("2 comparable", substring = true).assertIsDisplayed()
    }

    @Test
    fun charts_tab_offers_every_chart_with_a_description() {
        composeRule.setContent {
            MediaClubTheme {
                ClubChartsTab(
                    books = listOf(
                        book(
                            "1",
                            "Dune",
                            8.4,
                            Rating.of(8.5),
                            extraRatings = mapOf("maya" to Rating.of(7.5)),
                        ),
                        book(
                            "2",
                            "Arrival",
                            7.9,
                            Rating.of(7.0),
                            mediaType = MediaType.MOVIE,
                            extraRatings = mapOf("maya" to Rating.of(9.0)),
                        ),
                    ),
                    members = listOf(Member("alex", "Alex"), Member("maya", "Maya")),
                    onBookClick = {},
                )
            }
        }

        val charts = listOf(
            "Ratings scatter" to "Compares any two rating sources",
            "Member taste matrix" to "Shows how closely each pair of members",
            "Most divisive items" to "Ranks items with the widest rating gap",
            "Club vs public" to "Shows which items the club rates higher or lower",
            "Members vs public" to "Shows whether each member tends to rate items higher or lower",
            "Club pulse timeline" to "Shows how many books, movies, and TV shows",
            "Genre comparison" to "Compares club-average and provider ratings",
        )
        var current = "Ratings scatter"
        composeRule.onNodeWithText(current).assertIsDisplayed()
        charts.forEach { (label, description) ->
            if (label != current) {
                composeRule.onNodeWithText(current).performClick()
                composeRule.onNodeWithText(label).performScrollTo().performClick()
                current = label
            }
            composeRule.onNodeWithText(label).assertIsDisplayed()
            composeRule.onNodeWithText(description, substring = true).assertIsDisplayed()
        }
    }

    @Test
    fun scores_tab_explains_missing_comparable_items() {
        composeRule.setContent {
            MediaClubTheme {
                ClubChartsTab(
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

    @Test
    fun scores_tab_media_type_filter_limits_chart_and_summary() {
        composeRule.setContent {
            MediaClubTheme {
                ClubChartsTab(
                    books = listOf(
                        book("1", "Dune", 8.4, Rating.of(8.5)),
                        book("2", "Arrival", 7.9, Rating.of(7.5), mediaType = MediaType.MOVIE),
                    ),
                    members = listOf(Member("alex", "Alex")),
                    onBookClick = {},
                )
            }
        }

        composeRule.onNodeWithText("2 comparable").assertIsDisplayed()
        composeRule.onNodeWithText("All media").assertIsDisplayed()
        composeRule.onNodeWithText("All Members").assertIsDisplayed()
        composeRule.onNodeWithText("All media").performClick()
        composeRule.onNode(hasText("Movies") and hasClickAction()).performClick()
        composeRule.onNodeWithText("1 comparable").assertIsDisplayed()
        composeRule.onNodeWithText("2 comparable").assertDoesNotExist()
    }

    @Test
    fun scores_tab_member_filter_shows_items_that_member_rated() {
        composeRule.setContent {
            MediaClubTheme {
                ClubChartsTab(
                    books = listOf(
                        book(
                            "1",
                            "Dune",
                            8.4,
                            Rating.of(8.5),
                            extraRatings = mapOf("maya" to Rating.of(9.0)),
                        ),
                        book(
                            "2",
                            "Arrival",
                            7.9,
                            null,
                            mediaType = MediaType.MOVIE,
                            extraRatings = mapOf("maya" to Rating.of(7.0)),
                        ),
                    ),
                    members = listOf(Member("alex", "Alex"), Member("maya", "Maya")),
                    onBookClick = {},
                )
            }
        }

        composeRule.onNodeWithText("2 comparable").assertIsDisplayed()
        composeRule.onNodeWithText("All Members").performClick()
        composeRule.onNodeWithText("Alex").performClick()
        composeRule.onNodeWithText("Alex").assertIsDisplayed()
        composeRule.onNodeWithText("1 comparable").assertIsDisplayed()
        composeRule.onNodeWithText("2 comparable").assertDoesNotExist()
    }

    @Test
    fun scores_tab_member_filter_menu_scrolls_through_members() {
        val members = (1..20).map { Member("m$it", "Member $it") }
        composeRule.setContent {
            MediaClubTheme {
                ClubChartsTab(
                    books = listOf(book("1", "Dune", 8.4, Rating.of(8.5))),
                    members = members,
                    onBookClick = {},
                )
            }
        }

        composeRule.onNodeWithText("All Members").performClick()
        composeRule.onNodeWithText("Member 20").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Member 20").performClick()
        composeRule.onNodeWithText("Member 20").assertIsDisplayed()
    }

    @Test
    fun scores_tab_shows_zoom_hint_and_reset_control() {
        composeRule.setContent {
            MediaClubTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    ClubChartsTab(
                        books = listOf(book("1", "Dune", 8.4, Rating.of(8.5))),
                        members = listOf(Member("alex", "Alex")),
                        onBookClick = {},
                    )
                }
            }
        }

        composeRule.onNodeWithText("Pinch to zoom · Drag to pan")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("Reset zoom").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun scores_tab_pinch_zooms_plot_and_reset_restores_it() {
        composeRule.setContent {
            MediaClubTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    ClubChartsTab(
                        books = listOf(book("1", "Dune", 8.4, Rating.of(8.5))),
                        members = listOf(Member("alex", "Alex")),
                        onBookClick = {},
                    )
                }
            }
        }

        composeRule.onNodeWithContentDescription("Scatter plot", substring = true)
            .performScrollTo()
            .performTouchInput {
                val y = height * 0.5f
                val cx = width * 0.5f
                down(0, Offset(cx - 40f, y))
                down(1, Offset(cx + 40f, y))
                moveTo(0, Offset(cx - 160f, y))
                moveTo(1, Offset(cx + 160f, y))
                up(0)
                up(1)
            }
        composeRule.waitForIdle()

        composeRule.onNodeWithContentDescription("Zoomed in.", substring = true)
            .assertIsDisplayed()
        composeRule.onNodeWithText("Reset zoom").performScrollTo().performClick()
        composeRule.onNodeWithContentDescription("Zoomed in.", substring = true)
            .assertDoesNotExist()
    }
}
