package com.flo.mediaclub.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.domain.Rating
import com.flo.mediaclub.ui.theme.MediaClubTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class RatingStarsTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun stars_select_full_stars_by_click_and_half_stars_by_left_half_touch() {
        val selected = mutableStateOf<Rating?>(null)
        composeRule.setContent {
            MediaClubTheme {
                Box(modifier = Modifier.size(300.dp)) {
                    RatingStars(
                        ratingText = selected.value?.let(::formatRating).orEmpty(),
                        onRatingSelected = { selected.value = it },
                    )
                }
            }
        }

        composeRule.onNodeWithContentDescription("Rate 2.0 out of 10").performClick()
        composeRule.runOnIdle { assertEquals(Rating.of(2.0), selected.value) }

        composeRule.onNodeWithContentDescription("Rate 4.0 out of 10")
            .performTouchInput { click(Offset(width / 4f, height / 2f)) }
        composeRule.runOnIdle { assertEquals(Rating.of(3.0), selected.value) }

        composeRule.onNodeWithContentDescription("Rate 10.0 out of 10").performClick()
        composeRule.runOnIdle { assertEquals(Rating.of(10.0), selected.value) }
    }
}
