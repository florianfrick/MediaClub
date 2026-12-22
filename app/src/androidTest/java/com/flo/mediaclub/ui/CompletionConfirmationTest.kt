package com.flo.mediaclub.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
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
import com.flo.mediaclub.domain.Questions
import com.flo.mediaclub.domain.Rating
import com.flo.mediaclub.ui.theme.MediaClubTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class CompletionConfirmationTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val now = java.time.Instant.now()
    private val member = Member("alex", "Alex")

    private fun completedMovie(): ClubBook = ClubBook(
        id = "movie-tmdb-550",
        mediaId = "tmdb_movie:550",
        title = "Fight Club",
        authors = emptyList(),
        totalPages = null,
        totalChapters = null,
        activity = ItemActivity(lastActivityAt = now),
        participation = mapOf(
            "alex" to Participation(
                progress = Progress.Tracked(ProgressMethod.WATCHED, 1, 1),
                completed = true,
                completedAt = now,
                rating = Rating.of(8.5),
                liked = true,
                answers = mapOf(Questions.DEFAULT_QUESTION_ID to "Twisty"),
            ),
        ),
        mediaType = MediaType.MOVIE,
    )

    private fun completedBook(): ClubBook = ClubBook(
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
                rating = Rating.of(8.5),
                liked = true,
                answers = mapOf(Questions.DEFAULT_QUESTION_ID to "Epic"),
            ),
        ),
        mediaType = MediaType.BOOK,
    )

    private fun inProgressBook(): ClubBook = ClubBook(
        id = "book-hardcover-2",
        mediaId = "hardcover:2",
        title = "The Hobbit",
        authors = listOf("J.R.R. Tolkien"),
        totalPages = 400,
        totalChapters = 20,
        activity = ItemActivity(lastActivityAt = now),
        participation = mapOf(
            "alex" to Participation(
                progress = Progress.Tracked(ProgressMethod.PAGES, 200, 400),
            ),
        ),
        mediaType = MediaType.BOOK,
    )

    private fun repository(vararg books: ClubBook) = InMemoryClubRepository(
        initialMembers = listOf(member),
        initialBooks = books.toList(),
        currentMemberId = "alex",
    )

    @Test
    fun unwatching_a_movie_requires_confirmation_before_clearing_completion_data() {
        val repo = repository(completedMovie())
        composeRule.setContent {
            MediaClubTheme {
                LibraryScreen(repository = repo, onBookClick = {})
            }
        }

        composeRule.onNodeWithText("Watched").performClick()
        composeRule.onNodeWithText("Clear completion?").assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.runOnIdle {
            val participation = repo.books.single().participationOf("alex")
            assertTrue(participation.completed)
            assertEquals(Rating.of(8.5), participation.rating)
            assertTrue(participation.liked)
        }

        composeRule.onNodeWithText("Watched").performClick()
        composeRule.onNodeWithText("Clear completion").performClick()
        composeRule.runOnIdle {
            val participation = repo.books.single().participationOf("alex")
            assertFalse(participation.completed)
            assertNull(participation.completedAt)
            assertNull(participation.rating)
            assertFalse(participation.liked)
            assertTrue(participation.answers.isEmpty())
            assertEquals(
                Progress.Tracked(ProgressMethod.WATCHED, 0, 1),
                participation.progress,
            )
        }
    }

    @Test
    fun resetting_progress_requires_confirmation_and_clears_completion_data() {
        val repo = repository(completedBook())
        composeRule.setContent {
            MediaClubTheme {
                ItemDetailScreen(repository = repo, bookId = "book-hardcover-1", onBack = {})
            }
        }

        composeRule.onNodeWithContentDescription("Item settings").performClick()
        composeRule.onNodeWithText("Reset progress").performClick()
        composeRule.onNodeWithText("Clear completion?").assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.runOnIdle {
            val participation = repo.books.single().participationOf("alex")
            assertTrue(participation.completed)
            assertEquals(Rating.of(8.5), participation.rating)
        }

        composeRule.onNodeWithContentDescription("Item settings").performClick()
        composeRule.onNodeWithText("Reset progress").performClick()
        composeRule.onNodeWithText("Clear completion").performClick()
        composeRule.runOnIdle {
            val participation = repo.books.single().participationOf("alex")
            assertFalse(participation.completed)
            assertNull(participation.completedAt)
            assertNull(participation.rating)
            assertFalse(participation.liked)
            assertTrue(participation.answers.isEmpty())
            assertEquals(Progress.Untracked, participation.progress)
        }
    }

    @Test
    fun item_detail_mark_in_progress_reverses_completion_with_confirmation() {
        val repo = repository(completedBook())
        composeRule.setContent {
            MediaClubTheme {
                ItemDetailScreen(repository = repo, bookId = "book-hardcover-1", onBack = {})
            }
        }

        composeRule.onNodeWithText("Mark in progress").performClick()
        composeRule.onNodeWithText("Clear completion?").assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.runOnIdle {
            val participation = repo.books.single().participationOf("alex")
            assertTrue(participation.completed)
            assertEquals(Rating.of(8.5), participation.rating)
            assertTrue(participation.liked)
            assertTrue(participation.answers.isNotEmpty())
        }

        composeRule.onNodeWithText("Mark in progress").performClick()
        composeRule.onNodeWithText("Clear completion").performClick()
        composeRule.runOnIdle {
            val participation = repo.books.single().participationOf("alex")
            assertFalse(participation.completed)
            assertNull(participation.completedAt)
            assertNull(participation.rating)
            assertFalse(participation.liked)
            assertTrue(participation.answers.isEmpty())
            assertEquals(
                Progress.Tracked(ProgressMethod.PAGES, 0, 400),
                participation.progress,
            )
        }
    }

    @Test
    fun item_detail_incomplete_heart_confirms_before_completing() {
        val repo = repository(inProgressBook())
        composeRule.setContent {
            MediaClubTheme {
                ItemDetailScreen(repository = repo, bookId = "book-hardcover-2", onBack = {})
            }
        }

        composeRule.onNodeWithText("Questions").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Not liked").performClick()
        composeRule.onNodeWithText("Complete to like?").assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.runOnIdle {
            val participation = repo.books.single().participationOf("alex")
            assertFalse(participation.completed)
            assertFalse(participation.liked)
        }

        composeRule.onNodeWithContentDescription("Not liked").performClick()
        composeRule.onNodeWithText("Complete & like").performClick()
        composeRule.runOnIdle {
            val participation = repo.books.single().participationOf("alex")
            assertTrue(participation.completed)
            assertTrue(participation.liked)
            assertEquals(
                Progress.Tracked(ProgressMethod.PAGES, 400, 400),
                participation.progress,
            )
        }
    }
}
