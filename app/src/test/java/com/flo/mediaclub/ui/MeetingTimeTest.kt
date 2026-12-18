package com.flo.mediaclub.ui

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class MeetingTimeTest {
    @Test
    fun `date picker millis round trip keeps the calendar date`() {
        val dates = listOf(
            LocalDate.of(2026, 12, 17),
            LocalDate.of(2027, 2, 14),
            LocalDate.of(2026, 1, 1),
            LocalDate.of(2028, 2, 29),
        )
        dates.forEach { date ->
            assertEquals(date, pickerMillisToLocalDate(date.toPickerMillis()))
        }
    }

    @Test
    fun `date picker millis are midnight UTC`() {
        assertEquals(
            LocalDate.of(2026, 12, 17).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli(),
            LocalDate.of(2026, 12, 17).toPickerMillis(),
        )
    }

    @Test
    fun `recurrence dropdown labels derive from the selected date`() {
        val thirdFriday = LocalDate.of(2026, 12, 18)
        assertEquals("Does not repeat", recurrenceOptionLabel(MeetingRecurrence.NONE, thirdFriday))
        assertEquals("Weekly on Friday", recurrenceOptionLabel(MeetingRecurrence.WEEKLY, thirdFriday))
        assertEquals(
            "Monthly on the third friday",
            recurrenceOptionLabel(MeetingRecurrence.MONTHLY, thirdFriday),
        )
        val monday = LocalDate.of(2026, 12, 7)
        assertEquals("Weekly on Monday", recurrenceOptionLabel(MeetingRecurrence.WEEKLY, monday))
        assertEquals(
            "Monthly on the first monday",
            recurrenceOptionLabel(MeetingRecurrence.MONTHLY, monday),
        )
    }
}
