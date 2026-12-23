package com.flo.mediaclub.ui

import com.flo.mediaclub.data.ClubSeries
import com.flo.mediaclub.domain.ActionPermission
import com.flo.mediaclub.domain.SeriesFrequency
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

class SeriesGovernanceUiTest {
    @Test
    fun `series delete action follows owner or configured permission`() {
        assertEquals(
            SeriesDeleteAction.DIRECT,
            seriesDeleteAction(
                isOwner = true,
                permission = ActionPermission.OFF,
            ),
        )
        assertEquals(
            SeriesDeleteAction.HIDDEN,
            seriesDeleteAction(
                isOwner = false,
                permission = ActionPermission.OFF,
            ),
        )
        assertEquals(
            SeriesDeleteAction.PROPOSE,
            seriesDeleteAction(
                isOwner = false,
                permission = ActionPermission.PROPOSE,
            ),
        )
        assertEquals(
            SeriesDeleteAction.DIRECT,
            seriesDeleteAction(
                isOwner = false,
                permission = ActionPermission.DIRECT,
            ),
        )
    }

    @Test
    fun `delete series proposal title summarizes the series recurrence and time`() {
        val series = ClubSeries(
            id = "series-1",
            dayOfWeek = DayOfWeek.FRIDAY,
            localTime = LocalTime.of(19, 30),
            timeZone = "America/Denver",
            rotation = listOf("alex"),
            hasTime = true,
            startDate = LocalDate.of(2026, 3, 20),
            frequency = SeriesFrequency.WEEKLY,
        )
        assertEquals(
            "Delete regular meeting (Weekly on Friday at 19:30)",
            deleteSeriesProposalTitle(series),
        )
        assertEquals(
            "Delete regular meeting (Weekly on Friday)",
            deleteSeriesProposalTitle(series.copy(hasTime = false)),
        )
        assertEquals("Delete regular meeting", deleteSeriesProposalTitle(null))
    }
}
