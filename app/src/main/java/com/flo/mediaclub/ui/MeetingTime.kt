package com.flo.mediaclub.ui

import com.flo.mediaclub.data.ClubMeeting
import com.flo.mediaclub.data.ClubSeries
import com.flo.mediaclub.domain.SeriesFrequency
import com.flo.mediaclub.domain.ordinalOfDayOfMonth
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale

internal val MEETING_TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

internal val MEETING_DAY_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.getDefault())

internal fun weekdayName(dayOfWeek: DayOfWeek): String =
    dayOfWeek.getDisplayName(TextStyle.FULL, Locale.US)

internal fun ordinalWord(ordinal: Int): String = when (ordinal) {
    1 -> "first"
    2 -> "second"
    3 -> "third"
    4 -> "fourth"
    5 -> "fifth"
    else -> ordinal.toString()
}

/** Dropdown label for a weekly series anchored on [date]. */
internal fun weeklyRecurrenceLabel(date: LocalDate): String =
    "Weekly on ${weekdayName(date.dayOfWeek)}"

/** Dropdown label for a monthly series anchored on [date] (e.g. third Friday). */
internal fun monthlyRecurrenceLabel(date: LocalDate): String =
    "Monthly on the ${ordinalWord(ordinalOfDayOfMonth(date))} " +
        weekdayName(date.dayOfWeek).lowercase(Locale.US)

internal fun seriesFrequencyLabel(frequency: SeriesFrequency, date: LocalDate): String =
    when (frequency) {
        SeriesFrequency.WEEKLY -> weeklyRecurrenceLabel(date)
        SeriesFrequency.MONTHLY -> monthlyRecurrenceLabel(date)
    }

/** Human label for a series card, e.g. "Weekly on Friday" or "Monthly on the third friday". */
internal fun ClubSeries.recurrenceLabel(): String = when (frequency) {
    SeriesFrequency.WEEKLY -> weeklyRecurrenceLabel(startDate)
    SeriesFrequency.MONTHLY -> monthlyRecurrenceLabel(startDate)
}

/**
 * Date-only meetings carry no wall-clock time. One-off date-only meetings are
 * stored at 00:00 UTC and date-only regular occurrences at 00:00 in the series
 * timezone, so every member sees the same calendar date.
 */
internal fun ClubMeeting.displayZone(series: List<ClubSeries>, deviceZone: ZoneId): ZoneId {
    if (hasTime) return deviceZone
    return series.firstOrNull { it.id == seriesId }
        ?.let { runCatching { ZoneId.of(it.timeZone) }.getOrNull() }
        ?: ZoneOffset.UTC
}

internal fun ClubMeeting.displayDate(series: List<ClubSeries>, deviceZone: ZoneId): LocalDate =
    startsAt.atZone(displayZone(series, deviceZone)).toLocalDate()

/**
 * Builds startsAt for an editor. Timed meetings use the device timezone.
 * Date-only one-off meetings use 00:00 UTC; date-only regular occurrences use
 * 00:00 in their series timezone.
 */
internal fun meetingStartsAt(
    date: LocalDate,
    time: LocalTime?,
    deviceZone: ZoneId,
    dateOnlyZone: ZoneId = ZoneOffset.UTC,
): Instant =
    if (time == null) {
        date.atStartOfDay(dateOnlyZone).toInstant()
    } else {
        LocalDateTime.of(date, time).atZone(deviceZone).toInstant()
    }

/** Timezone used when saving a date-only meeting's calendar date. */
internal fun ClubMeeting.dateOnlyZone(series: List<ClubSeries>): ZoneId =
    if (seriesId != null) {
        series.firstOrNull { it.id == seriesId }
            ?.let { runCatching { ZoneId.of(it.timeZone) }.getOrNull() }
            ?: ZoneOffset.UTC
    } else {
        ZoneOffset.UTC
    }

internal fun formatMeetingDate(meeting: ClubMeeting, series: List<ClubSeries>, deviceZone: ZoneId): String {
    if (meeting.hasTime) return formatMeetingDateTime(meeting.startsAt)
    return meeting.displayDate(series, deviceZone).format(MEETING_DAY_FORMAT)
}

/**
 * Material3 date pickers represent a calendar date as midnight UTC millis.
 * These helpers keep the conversion explicit so device timezone offsets never
 * shift the selected day.
 */
internal fun LocalDate.toPickerMillis(): Long =
    atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

internal fun pickerMillisToLocalDate(millis: Long): LocalDate =
    Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()

/** Compact date headline used in the add/edit meeting dialog, e.g. "Dec 22, 2026". */
internal fun formatMeetingDialogDate(date: LocalDate): String =
    date.format(DateTimeFormatter.ofPattern("MMM d, uuuu", Locale.US))

/** Number of week rows needed to display [monthStart]'s calendar grid. */
internal fun calendarWeekRows(monthStart: LocalDate, firstDayOfWeek: DayOfWeek): Int {
    val leadingDays = (monthStart.dayOfWeek.value - firstDayOfWeek.value + 7) % 7
    return (leadingDays + monthStart.lengthOfMonth() + 6) / 7
}
