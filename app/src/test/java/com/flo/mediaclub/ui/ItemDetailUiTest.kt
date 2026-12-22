package com.flo.mediaclub.ui

import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Test

class ItemDetailUiTest {
    @Test
    fun `half star steps map ten point ratings to half stars`() {
        assertEquals(0, ratingHalfSteps(""))
        assertEquals(0, ratingHalfSteps("0.0"))
        assertEquals(0, ratingHalfSteps("not a number"))
        assertEquals(1, ratingHalfSteps("1.0"))
        assertEquals(1, ratingHalfSteps("1.4"))
        assertEquals(2, ratingHalfSteps("1.5"))
        assertEquals(9, ratingHalfSteps("8.9"))
        assertEquals(10, ratingHalfSteps("9.5"))
        assertEquals(10, ratingHalfSteps("10.0"))
    }

    @Test
    fun `item meeting time formats as a 12 hour clock`() {
        assertEquals("7:30 PM", LocalTime.of(19, 30).format(MEETING_TIME_12H))
        assertEquals("12:05 AM", LocalTime.of(0, 5).format(MEETING_TIME_12H))
        assertEquals("12:05 PM", LocalTime.of(12, 5).format(MEETING_TIME_12H))
    }
}
