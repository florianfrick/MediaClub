package com.flo.mediaclub.ui

import com.flo.mediaclub.data.ClubMeeting
import com.flo.mediaclub.data.ClubSeries
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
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

    @Test
    fun `editing a timed series occurrence to date-only uses the series timezone`() {
        val denver = ZoneId.of("America/Denver")
        val series = ClubSeries(
            id = "series-1",
            dayOfWeek = DayOfWeek.THURSDAY,
            localTime = LocalTime.of(19, 30),
            timeZone = denver.id,
            rotation = emptyList(),
            hasTime = true,
            startDate = LocalDate.of(2026, 4, 2),
        )
        val timedOccurrence = ClubMeeting(
            id = "meeting-series-1-20260402",
            startsAt = Instant.parse("2026-04-03T01:30:00Z"),
            seriesId = "series-1",
            hasTime = true,
        )
        val zone = timedOccurrence.dateOnlyZone(listOf(series))
        assertEquals(denver, zone)
        assertEquals(
            Instant.parse("2026-04-02T06:00:00Z"),
            meetingStartsAt(
                date = LocalDate.of(2026, 4, 2),
                time = null,
                deviceZone = ZoneOffset.UTC,
                dateOnlyZone = zone,
            ),
        )
    }
}
