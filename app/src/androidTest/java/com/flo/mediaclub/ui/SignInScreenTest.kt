package com.flo.mediaclub.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.flo.mediaclub.auth.AuthUiState
import com.flo.mediaclub.ui.theme.MediaClubTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SignInScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun signed_out_screen_signs_in_when_the_button_is_clicked() {
        var clicks = 0
        composeRule.setContent {
            MediaClubTheme {
                SignInScreen(state = AuthUiState.SignedOut, onSignIn = { clicks += 1 })
            }
        }

        composeRule.onNodeWithText("Media Club").assertIsDisplayed()
        composeRule.onNodeWithText("Sign in").assertIsDisplayed().performClick()
        composeRule.runOnIdle { assertEquals(1, clicks) }
    }

    @Test
    fun signing_in_screen_shows_browser_progress_instead_of_the_sign_in_button() {
        composeRule.setContent {
            MediaClubTheme {
                SignInScreen(state = AuthUiState.SigningIn, onSignIn = {})
            }
        }

        composeRule.onNodeWithText("Waiting for sign-in in the browser...").assertIsDisplayed()
        composeRule.onNodeWithText("Sign in").assertDoesNotExist()
    }

    @Test
    fun error_screen_shows_the_message_and_retries() {
        var clicks = 0
        composeRule.setContent {
            MediaClubTheme {
                SignInScreen(
                    state = AuthUiState.Error("Could not reach sign-in."),
                    onSignIn = { clicks += 1 },
                )
            }
        }

        composeRule.onNodeWithText("Could not reach sign-in.").assertIsDisplayed()
        composeRule.onNodeWithText("Try again").assertIsDisplayed().performClick()
        composeRule.runOnIdle { assertEquals(1, clicks) }
    }
}
