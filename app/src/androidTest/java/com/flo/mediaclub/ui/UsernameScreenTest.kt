package com.flo.mediaclub.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.flo.mediaclub.ui.theme.MediaClubTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class UsernameScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun continue_is_disabled_until_a_username_is_entered() {
        composeRule.setContent {
            MediaClubTheme {
                UsernameScreen(onSubmit = { Result.success(Unit) })
            }
        }

        composeRule.onNodeWithText("Choose a username").assertIsDisplayed()
        composeRule.onNodeWithText("Continue").assertIsNotEnabled()
    }

    @Test
    fun invalid_username_shows_validation_and_does_not_submit() {
        var submitted: String? = null
        composeRule.setContent {
            MediaClubTheme {
                UsernameScreen(
                    onSubmit = { value ->
                        submitted = value
                        Result.success(Unit)
                    },
                )
            }
        }

        composeRule.onNode(hasSetTextAction()).performTextInput("ab")
        composeRule.onNodeWithText("Continue").performClick()

        composeRule.onNodeWithText("Use at least 3 characters.").assertIsDisplayed()
        composeRule.runOnIdle { assertNull(submitted) }
    }

    @Test
    fun valid_username_is_trimmed_before_submit() {
        var submitted: String? = null
        composeRule.setContent {
            MediaClubTheme {
                UsernameScreen(
                    onSubmit = { value ->
                        submitted = value
                        Result.success(Unit)
                    },
                )
            }
        }

        composeRule.onNode(hasSetTextAction()).performTextInput("  reader_1  ")
        composeRule.onNodeWithText("Continue").performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) { submitted != null }
        composeRule.runOnIdle { assertEquals("reader_1", submitted) }
    }
}
