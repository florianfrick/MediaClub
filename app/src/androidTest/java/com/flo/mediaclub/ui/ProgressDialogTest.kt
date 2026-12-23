package com.flo.mediaclub.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.flo.mediaclub.data.ClubBook
import com.flo.mediaclub.data.InMemoryClubRepository
import com.flo.mediaclub.data.Member
import com.flo.mediaclub.domain.ItemActivity
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import com.flo.mediaclub.ui.theme.MediaClubTheme
import org.junit.Rule
import org.junit.Test

class ProgressDialogTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val now = java.time.Instant.now()
    private val slider = SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)

    private fun book(
        totalPages: Int? = 200,
        totalChapters: Int? = null,
        audioSeconds: Int? = null,
        progress: Progress.Tracked = Progress.Tracked(ProgressMethod.PAGES, 100, 200),
    ) = ClubBook(
        id = "book-hardcover-1",
        mediaId = "hardcover:1",
        title = "Harry Potter and the Chamber of Secrets",
        authors = listOf("J.K. Rowling"),
        totalPages = totalPages,
        totalChapters = totalChapters,
        audioSeconds = audioSeconds,
        activity = ItemActivity(lastActivityAt = now),
        participation = mapOf(
            "alex" to Participation(
                progress = progress,
                completed = progress.current >= progress.total,
                completedAt = if (progress.current >= progress.total) now else null,
            ),
        ),
        mediaType = MediaType.BOOK,
    )

    private fun tv(
        totalSeasons: Int? = null,
        totalEpisodes: Int? = null,
    ) = ClubBook(
        id = "tv-tmdb-83867",
        mediaId = "tmdb_tv:83867",
        title = "Andor",
        authors = emptyList(),
        totalPages = null,
        totalChapters = null,
        totalSeasons = totalSeasons,
        totalEpisodes = totalEpisodes,
        activity = ItemActivity(lastActivityAt = now),
        participation = mapOf("alex" to Participation()),
        mediaType = MediaType.TV,
    )

    private fun showDetail(book: ClubBook) {
        val repository = InMemoryClubRepository(
            initialMembers = listOf(Member("alex", "Alex")),
            initialBooks = listOf(book),
            currentMemberId = "alex",
        )
        composeRule.setContent {
            MediaClubTheme {
                ItemDetailScreen(repository = repository, bookId = book.id, onBack = {})
            }
        }
    }

    @Test
    fun book_progress_dialog_carries_percentage_to_audio_total_and_shows_controls() {
        showDetail(book())

        composeRule.onNodeWithText("Update progress").performClick()
        composeRule.onNodeWithText("Saving below 100%", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("100 pages").assertIsDisplayed()
        composeRule.onNodeWithText("Total 200 pages").assertIsDisplayed()
        composeRule.onNode(slider).assertIsDisplayed().assertIsEnabled()

        composeRule.onNodeWithText("Pages").performClick()
        composeRule.onNodeWithText("Audio").performClick()
        composeRule.onNodeWithText("0m").assertIsDisplayed()
        composeRule.onNodeWithText("No total").assertIsDisplayed()
        composeRule.onNode(slider).assertIsDisplayed().assertIsNotEnabled()

        composeRule.onNodeWithContentDescription("Edit total").performClick()
        composeRule.onNodeWithText("Total audio length").assertIsDisplayed()
        val fields = composeRule.onAllNodes(hasSetTextAction())
        fields[0].performTextInput("2")
        fields[1].performTextInput("0")
        composeRule.onAllNodesWithText("Save").onLast().performClick()

        composeRule.onNodeWithText("1h").assertIsDisplayed()
        composeRule.onNodeWithText("Total 2h").assertIsDisplayed()
        composeRule.onNode(slider).assertIsDisplayed().assertIsEnabled()
    }

    @Test
    fun book_progress_slider_updates_current_and_percent_labels() {
        showDetail(book())

        composeRule.onNodeWithText("Update progress").performClick()
        composeRule.onNode(slider).performSemanticsAction(SemanticsActions.SetProgress) { action ->
            action(150f)
        }
        composeRule.onNodeWithText("150 pages").assertIsDisplayed()
    }

    @Test
    fun tv_progress_dialog_shows_total_editor_and_disabled_slider_without_metadata() {
        showDetail(tv())

        composeRule.onNodeWithText("Update progress").performClick()
        composeRule.onNodeWithText("0 episodes").assertIsDisplayed()
        composeRule.onNodeWithText("No total").assertIsDisplayed()
        composeRule.onNode(slider).assertIsDisplayed().assertIsNotEnabled()

        composeRule.onNodeWithContentDescription("Edit total").performClick()
        composeRule.onNodeWithText("Total seasons & episodes").assertIsDisplayed()
        val fields = composeRule.onAllNodes(hasSetTextAction())
        fields[0].performTextInput("2")
        fields[1].performTextInput("10")
        composeRule.onAllNodesWithText("Save").onLast().performClick()

        composeRule.onNodeWithText("Total 2 seasons · 10 episodes").assertIsDisplayed()
        composeRule.onNode(slider).assertIsDisplayed().assertIsEnabled()
    }
}
