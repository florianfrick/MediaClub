package com.flo.mediaclub.domain

import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.YearMonth
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle
import java.time.temporal.TemporalAdjusters

/** How often a recurring series repeats: weekly or monthly on an ordinal weekday. */
enum class SeriesFrequency { WEEKLY, MONTHLY }

/** Which occurrence of its weekday a date is within its month (1..5). */
fun ordinalOfDayOfMonth(date: LocalDate): Int = ((date.dayOfMonth - 1) / 7) + 1

/**
 * A club-owned recurring meeting series: weekly, or monthly on the start
 * date's ordinal weekday, open-ended, at a local wall-clock time in an IANA
 * timezone. [startDate] is the selected start date; no occurrence is projected
 * before it. [rotation] is the ordered list of member ids whose turn it is to
 * pick the media; empty means no picker.
 *
 * Occurrences are logical: only occurrences a member changed (RSVP, linked
 * media, date, cancel) have stored [Meeting] rows. [rotationOrder] is the
 * current rotation queue, a permutation of [rotation] starting with the member
 * whose turn is next at [rotationStartSlot]. Each non-canceled occurrence
 * consumes its picker and moves them to the back of the queue; members who
 * responded NO to the occurrence stay in place so their turn is deferred to a
 * later occurrence.
 */
data class MeetingSeries(
    val id: String,
    val dayOfWeek: DayOfWeek,
    val localTime: LocalTime,
    val timeZone: ZoneId,
    val rotation: List<String>,
    val rotationOrder: List<String>,
    val rotationStartSlot: Instant,
    val createdAt: Instant,
    val updatedAt: Instant = createdAt,
    /** False for a date-only series (localTime is midnight). */
    val hasTime: Boolean = true,
    /** Local calendar date the series starts on (never projected before it). */
    val startDate: LocalDate = rotationStartSlot.atZone(timeZone).toLocalDate(),
    /** Weekly or monthly on the start date's ordinal weekday. */
    val frequency: SeriesFrequency = SeriesFrequency.WEEKLY,
) {
    /** The ordinal weekday of [startDate] (1..5) used for monthly recurrence. */
    val monthlyOrdinal: Int get() = ordinalOfDayOfMonth(startDate)
}

/**
 * One projected occurrence of a series. [stored] is null for a virtual
 * occurrence that has no database row yet; otherwise it is the materialized
 * override row (which may have a different startsAt, book, or status).
 */
data class SeriesOccurrence(
    val slot: Instant,
    val id: String,
    val startsAt: Instant,
    val pickerId: String?,
    val stored: Meeting? = null,
    val status: MeetingStatus = MeetingStatus.ACTIVE,
    /** False when this occurrence is date-only (stored row flag, else series flag). */
    val hasTime: Boolean = true,
) {
    val isVirtual: Boolean get() = stored == null
}

/** Result of editing a series: the updated series plus stored rows that changed. */
data class SeriesEdit(
    val series: MeetingSeries,
    val updatedMeetings: List<Meeting>,
)

/** Rules for weekly recurring series, logical occurrence projection, and picker rotation. */
object Recurrence {
    /** Upcoming occurrences projected by default (when no calendar range is requested). */
    const val PROJECTION_DAYS = 56L

    private val TIME_FORMAT: DateTimeFormatter =
        DateTimeFormatter.ofPattern("HH:mm").withResolverStyle(ResolverStyle.STRICT)

    fun parseDayOfWeek(raw: String?): DayOfWeek {
        val value = raw?.trim().orEmpty()
        require(value.isNotEmpty()) { "dayOfWeek is required" }
        return try {
            DayOfWeek.valueOf(value)
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException("dayOfWeek must be MONDAY..SUNDAY")
        }
    }

    fun parseStartDate(raw: String?): LocalDate {
        val value = raw?.trim().orEmpty()
        require(value.isNotEmpty()) { "startDate is required" }
        return try {
            LocalDate.parse(value, DateTimeFormatter.ISO_LOCAL_DATE)
        } catch (e: DateTimeParseException) {
            throw IllegalArgumentException("startDate must be YYYY-MM-DD")
        }
    }

    fun parseFrequency(raw: String?): SeriesFrequency {
        val value = raw?.trim().orEmpty()
        require(value.isNotEmpty()) { "frequency must be WEEKLY or MONTHLY" }
        return SeriesFrequency.entries.firstOrNull { it.name == value }
            ?: throw IllegalArgumentException("frequency must be WEEKLY or MONTHLY")
    }

    fun parseLocalTime(raw: String?): LocalTime {
        val value = raw?.trim().orEmpty()
        require(value.isNotEmpty()) { "localTime is required" }
        return try {
            LocalTime.parse(value, TIME_FORMAT)
        } catch (e: DateTimeParseException) {
            throw IllegalArgumentException("localTime must be HH:mm")
        }
    }

    /** Requires a named IANA region timezone such as `America/Denver`. */
    fun parseTimeZone(raw: String?): ZoneId {
        val value = raw?.trim().orEmpty()
        require(value.isNotEmpty()) { "timeZone is required" }
        require(value in ZoneId.getAvailableZoneIds()) {
            "timeZone must be a valid IANA timezone"
        }
        return ZoneId.of(value)
    }

    /** Trims, rejects blanks, and rejects duplicates; an empty list is allowed (no picker). */
    fun normalizeRotation(raw: List<String>?): List<String> {
        val result = raw.orEmpty().map { it.trim() }
        require(result.none { it.isEmpty() }) { "rotation entries must not be blank" }
        require(result.size == result.toSet().size) { "rotation entries must be unique" }
        return result
    }

    fun create(
        id: String,
        rawDayOfWeek: String?,
        rawLocalTime: String?,
        rawTimeZone: String?,
        rotation: List<String>?,
        now: Instant,
        hasTime: Boolean = true,
        rawStartDate: String? = null,
        rawFrequency: String? = null,
    ): MeetingSeries {
        require(id.isNotBlank()) { "Series id is required" }
        val frequency = if (rawFrequency == null) {
            SeriesFrequency.WEEKLY
        } else {
            parseFrequency(rawFrequency)
        }
        val startDate = if (rawStartDate != null) parseStartDate(rawStartDate) else null
        val day = when {
            startDate != null -> {
                if (rawDayOfWeek != null) {
                    val parsed = parseDayOfWeek(rawDayOfWeek)
                    require(parsed == startDate.dayOfWeek) {
                        "dayOfWeek must match startDate"
                    }
                    parsed
                } else {
                    startDate.dayOfWeek
                }
            }
            else -> parseDayOfWeek(rawDayOfWeek)
        }
        require(frequency != SeriesFrequency.MONTHLY || startDate != null) {
            "startDate is required for monthly series"
        }
        // Date-only series always use midnight; localTime is ignored/optional.
        val time = if (hasTime) parseLocalTime(rawLocalTime) else LocalTime.MIDNIGHT
        val zone = parseTimeZone(rawTimeZone)
        val normalizedRotation = normalizeRotation(rotation)
        val effectiveStartDate = startDate
            ?: firstOccurrenceAfter(day, time, zone, now).atZone(zone).toLocalDate()
        val provisional = MeetingSeries(
            id = id,
            dayOfWeek = day,
            localTime = time,
            timeZone = zone,
            rotation = normalizedRotation,
            rotationOrder = normalizedRotation,
            rotationStartSlot = ZonedDateTime.of(effectiveStartDate, time, zone).toInstant(),
            createdAt = now,
            updatedAt = now,
            hasTime = hasTime,
            startDate = effectiveStartDate,
            frequency = frequency,
        )
        val first = firstOccurrenceAfter(provisional, now)
        return provisional.copy(rotationStartSlot = first)
    }

    /** First occurrence of the schedule strictly after [after]. */
    fun firstOccurrenceAfter(
        dayOfWeek: DayOfWeek,
        localTime: LocalTime,
        timeZone: ZoneId,
        after: Instant,
    ): Instant {
        val localDate = after.atZone(timeZone).toLocalDate()
        var date = localDate.with(TemporalAdjusters.nextOrSame(dayOfWeek))
        var candidate = ZonedDateTime.of(date, localTime, timeZone).toInstant()
        if (!candidate.isAfter(after)) {
            date = date.plusWeeks(1)
            candidate = ZonedDateTime.of(date, localTime, timeZone).toInstant()
        }
        return candidate
    }

    fun firstOccurrenceAfter(series: MeetingSeries, after: Instant): Instant {
        val startSlot = ZonedDateTime.of(series.startDate, series.localTime, series.timeZone).toInstant()
        if (startSlot.isAfter(after)) return startSlot
        return when (series.frequency) {
            SeriesFrequency.WEEKLY ->
                firstOccurrenceAfter(series.dayOfWeek, series.localTime, series.timeZone, after)
            SeriesFrequency.MONTHLY -> firstMonthlyAfter(series, after)
        }
    }

    private fun firstMonthlyAfter(series: MeetingSeries, after: Instant): Instant {
        val ordinal = series.monthlyOrdinal
        val startDate = series.startDate
        val afterDate = after.atZone(series.timeZone).toLocalDate()
        var month = YearMonth.from(if (afterDate.isBefore(startDate)) startDate else afterDate)
        while (true) {
            val date = nthWeekdayOfMonth(month, series.dayOfWeek, ordinal)
            if (date != null && !date.isBefore(startDate)) {
                val candidate = ZonedDateTime.of(date, series.localTime, series.timeZone).toInstant()
                if (candidate.isAfter(after)) return candidate
            }
            month = month.plusMonths(1)
        }
    }

    private fun nthWeekdayOfMonth(
        month: YearMonth,
        dayOfWeek: DayOfWeek,
        ordinal: Int,
    ): LocalDate? {
        val first = month.atDay(1)
        val firstMatch = first.with(TemporalAdjusters.nextOrSame(dayOfWeek))
        val date = firstMatch.plusWeeks((ordinal - 1).toLong())
        return date.takeIf { YearMonth.from(it) == month }
    }

    /** Next occurrence after a series slot (weekly or monthly). */
    fun nextSlot(series: MeetingSeries, slot: Instant): Instant =
        firstOccurrenceAfter(series, slot)

    /** Deterministic meeting id for a projected occurrence: `meeting-<seriesUuid>-<yyyyMMdd>`. */
    fun occurrenceId(seriesId: String, slot: Instant, timeZone: ZoneId): String {
        val date = slot.atZone(timeZone).toLocalDate()
        return "meeting-${seriesId.removePrefix("series-")}-${date.format(DateTimeFormatter.BASIC_ISO_DATE)}"
    }

    /**
     * Resolves a projected occurrence id back to its series slot, or null when
     * [meetingId] does not belong to [series] or is not on its weekly grid.
     */
    fun occurrenceSlotForId(series: MeetingSeries, meetingId: String): Instant? {
        val prefix = "meeting-${series.id.removePrefix("series-")}-"
        if (!meetingId.startsWith(prefix)) return null
        val datePart = meetingId.removePrefix(prefix)
        if (datePart.length != 8 || datePart.any { !it.isDigit() }) return null
        val date = try {
            LocalDate.parse(datePart, DateTimeFormatter.BASIC_ISO_DATE)
        } catch (e: DateTimeParseException) {
            return null
        }
        if (date.isBefore(series.startDate)) return null
        if (date.dayOfWeek != series.dayOfWeek) return null
        if (
            series.frequency == SeriesFrequency.MONTHLY &&
            ordinalOfDayOfMonth(date) != series.monthlyOrdinal
        ) {
            return null
        }
        val slot = ZonedDateTime.of(date, series.localTime, series.timeZone).toInstant()
        return slot.takeIf { occurrenceId(series.id, slot, series.timeZone) == meetingId }
    }

    private data class Step(val picker: String?, val nextOrder: List<String>)

    /**
     * One occurrence step over the rotation queue. A canceled occurrence
     * consumes no one (front stays picker, queue unchanged). Otherwise the
     * first member in queue order who did not respond NO to this occurrence is
     * the picker and moves to the back of the queue; members who responded NO
     * stay in place so their turn is deferred to the next occurrence. If
     * everyone responded NO, there is no picker and the queue does not advance.
     */
    private fun step(order: List<String>, row: Meeting?, noMembers: Set<String>): Step {
        if (row != null && row.status == MeetingStatus.CANCELED) {
            return Step(order.firstOrNull(), order)
        }
        if (order.isEmpty()) return Step(null, order)
        val unavailable = if (row == null) emptySet() else noMembers
        val index = order.indexOfFirst { it !in unavailable }
        if (index < 0) return Step(null, order)
        val picker = order[index]
        val next = order.toMutableList()
        next.removeAt(index)
        next.add(picker)
        return Step(picker, next)
    }

    /** Falls back to the configured rotation if a stored queue is not a permutation of it. */
    private fun effectiveOrder(series: MeetingSeries): List<String> {
        val order = series.rotationOrder
        return if (order.size == series.rotation.size && order.toSet() == series.rotation.toSet()) {
            order
        } else {
            series.rotation
        }
    }

    private fun noMembersFor(noRsvps: Map<String, Set<String>>, row: Meeting?): Set<String> =
        if (row == null) emptySet() else noRsvps[row.id].orEmpty()

    private fun occurrenceFor(
        series: MeetingSeries,
        slot: Instant,
        row: Meeting?,
        picker: String?,
    ): SeriesOccurrence {
        val status = if (row?.status == MeetingStatus.CANCELED) {
            MeetingStatus.CANCELED
        } else {
            MeetingStatus.ACTIVE
        }
        return if (row != null) {
            SeriesOccurrence(
                slot = slot,
                id = row.id,
                startsAt = row.startsAt,
                pickerId = picker,
                stored = row,
                status = status,
                hasTime = row.hasTime,
            )
        } else {
            SeriesOccurrence(
                slot = slot,
                id = occurrenceId(series.id, slot, series.timeZone),
                startsAt = slot,
                pickerId = picker,
                status = status,
                hasTime = series.hasTime,
            )
        }
    }

    /**
     * Rolls the rotation anchor and queue forward to the first occurrence
     * strictly after [now], folding in the outcomes of passed occurrences
     * (canceled occurrences and RSVP NO responses), and returns the normalized
     * series. Pure: updatedAt is preserved.
     */
    fun normalizeAt(
        series: MeetingSeries,
        stored: List<Meeting>,
        now: Instant,
        noRsvps: Map<String, Set<String>> = emptyMap(),
    ): MeetingSeries {
        val rowsBySlot = storedBySlot(series, stored)
        val target = firstOccurrenceAfter(series, now)
        var slot = series.rotationStartSlot
        var order = effectiveOrder(series)
        while (slot.isBefore(target)) {
            val row = rowsBySlot[slot]
            order = step(order, row, noMembersFor(noRsvps, row)).nextOrder
            slot = nextSlot(series, slot)
        }
        return series.copy(
            // `slot` equals target after rolling from an older anchor, or stays
            // ahead of target when the anchor was already set further in the future.
            rotationStartSlot = slot,
            rotationOrder = order,
        )
    }

    /**
     * Projects upcoming occurrences from [now] through the horizon (next 8
     * weeks, extended to cover any stored future occurrence), merging stored
     * override rows with virtual occurrences. [noRsvps] maps a stored meeting
     * id to the member ids who responded NO to it; those members are skipped
     * by the picker rotation for that occurrence. Result is sorted by startsAt
     * then id.
     */
    fun project(
        series: MeetingSeries,
        stored: List<Meeting>,
        now: Instant,
        noRsvps: Map<String, Set<String>> = emptyMap(),
        horizonDays: Long = PROJECTION_DAYS,
    ): List<SeriesOccurrence> {
        val normalized = normalizeAt(series, stored, now, noRsvps)
        val rowsBySlot = storedBySlot(series, stored)
        val horizonEnd = now.plus(Duration.ofDays(horizonDays))
        val maxStoredSlot = rowsBySlot.keys
            .filter { !it.isBefore(normalized.rotationStartSlot) }
            .maxOrNull()
        val end = if (maxStoredSlot != null && maxStoredSlot.isAfter(horizonEnd)) {
            maxStoredSlot
        } else {
            horizonEnd
        }

        var slot = normalized.rotationStartSlot
        var order = effectiveOrder(normalized)
        val result = mutableListOf<SeriesOccurrence>()
        val matched = mutableSetOf<String>()
        while (!slot.isAfter(end)) {
            val row = rowsBySlot[slot]
            val stepped = step(order, row, noMembersFor(noRsvps, row))
            if (row != null) matched += row.id
            result += occurrenceFor(series, slot, row, stepped.picker)
            order = stepped.nextOrder
            slot = nextSlot(series, slot)
        }
        // Defensive: keep any stored future occurrence whose slot was not on the grid.
        rowsBySlot.values
            .filter { it.id !in matched && it.occurrenceSlot!!.isAfter(now) }
            .forEach { row ->
                result += SeriesOccurrence(
                    slot = row.occurrenceSlot!!,
                    id = row.id,
                    startsAt = row.startsAt,
                    pickerId = row.pickerId,
                    stored = row,
                    status = if (row.status == MeetingStatus.CANCELED) {
                        MeetingStatus.CANCELED
                    } else {
                        MeetingStatus.ACTIVE
                    },
                    hasTime = row.hasTime,
                )
            }
        return result.sortedWith(compareBy({ it.startsAt }, { it.id }))
    }

    /**
     * Projects occurrences whose effective [SeriesOccurrence.startsAt] falls
     * within [from]..[to] (inclusive). The rotation queue is folded from the
     * next upcoming occurrence forward so occurrences arbitrarily far in the
     * future keep the correct picker without storing any rows. Stored override
     * rows (including recent past ones) in the range are included.
     */
    fun projectRange(
        series: MeetingSeries,
        stored: List<Meeting>,
        now: Instant,
        from: Instant,
        to: Instant,
        noRsvps: Map<String, Set<String>> = emptyMap(),
    ): List<SeriesOccurrence> {
        require(!to.isBefore(from)) { "to must not be before from" }
        val normalized = normalizeAt(series, stored, now, noRsvps)
        val rowsBySlot = storedBySlot(series, stored)
        val result = mutableListOf<SeriesOccurrence>()
        val matched = mutableSetOf<String>()
        var slot = normalized.rotationStartSlot
        var order = effectiveOrder(normalized)
        while (!slot.isAfter(to)) {
            val row = rowsBySlot[slot]
            val stepped = step(order, row, noMembersFor(noRsvps, row))
            if (row != null) matched += row.id
            val occurrence = occurrenceFor(series, slot, row, stepped.picker)
            if (!occurrence.startsAt.isBefore(from) && !occurrence.startsAt.isAfter(to)) {
                result += occurrence
            }
            order = stepped.nextOrder
            slot = nextSlot(series, slot)
        }
        rowsBySlot.values
            .filter { it.id !in matched && !it.startsAt.isBefore(from) && !it.startsAt.isAfter(to) }
            .forEach { row ->
                result += SeriesOccurrence(
                    slot = row.occurrenceSlot!!,
                    id = row.id,
                    startsAt = row.startsAt,
                    pickerId = row.pickerId,
                    stored = row,
                    status = if (row.status == MeetingStatus.CANCELED) {
                        MeetingStatus.CANCELED
                    } else {
                        MeetingStatus.ACTIVE
                    },
                    hasTime = row.hasTime,
                )
            }
        return result.sortedWith(compareBy({ it.startsAt }, { it.id }))
    }

    /**
     * Applies optional schedule and rotation changes.
     *
     * - A changed day/time reschedules stored future occurrences by preserving
     *   each one's week offset from the next occurrence; the next picker (and
     *   rotation queue) is kept.
     * - A changed rotation resets the order to start with the first member at
     *   the next upcoming occurrence.
     * - Picker ids of stored future occurrences are recomputed and returned as
     *   updates when they differ.
     */
    fun edit(
        series: MeetingSeries,
        newDayOfWeek: DayOfWeek?,
        newLocalTime: LocalTime?,
        newRotation: List<String>?,
        stored: List<Meeting>,
        now: Instant,
        noRsvps: Map<String, Set<String>> = emptyMap(),
        newHasTime: Boolean? = null,
        newStartDate: LocalDate? = null,
        newFrequency: SeriesFrequency? = null,
    ): SeriesEdit {
        val targetHasTime = newHasTime ?: series.hasTime
        val targetFrequency = newFrequency ?: series.frequency
        val targetStartDate = when {
            newStartDate != null -> newStartDate
            newDayOfWeek != null && newDayOfWeek != series.dayOfWeek ->
                shiftStartDateToWeekday(
                    startDate = series.startDate,
                    frequency = targetFrequency,
                    dayOfWeek = newDayOfWeek,
                    ordinal = series.monthlyOrdinal,
                )
            else -> series.startDate
        }
        val targetDay = targetStartDate.dayOfWeek
        val targetTime = if (targetHasTime) {
            newLocalTime ?: series.localTime
        } else {
            LocalTime.MIDNIGHT
        }
        var updated = series
        val changed = mutableMapOf<String, Meeting>()
        val storedForSeries = stored.filter {
            it.seriesId == series.id && it.occurrenceSlot != null
        }
        val scheduleChanged = targetDay != series.dayOfWeek ||
            targetTime != series.localTime ||
            targetStartDate != series.startDate ||
            targetFrequency != series.frequency
        val hasTimeChanged = targetHasTime != series.hasTime

        if (scheduleChanged) {
            val oldFirst = firstOccurrenceAfter(series, now)
            val nextOrder = effectiveOrder(normalizeAt(series, storedForSeries, now, noRsvps))
            var rescheduled = series.copy(
                dayOfWeek = targetDay,
                localTime = targetTime,
                updatedAt = now,
                hasTime = targetHasTime,
                startDate = targetStartDate,
                frequency = targetFrequency,
            )
            val newFirst = firstOccurrenceAfter(rescheduled, now)
            rescheduled = rescheduled.copy(
                rotationStartSlot = newFirst,
                rotationOrder = nextOrder,
            )
            storedForSeries
                .filter { !it.occurrenceSlot!!.isBefore(oldFirst) }
                .forEach { row ->
                    val offset = occurrenceOffset(series, oldFirst, row.occurrenceSlot!!)
                    val newSlot = advanceSlots(rescheduled, newFirst, offset)
                    changed[row.id] = row.copy(
                        occurrenceSlot = newSlot,
                        startsAt = newSlot,
                        updatedAt = now,
                        hasTime = targetHasTime,
                    )
                }
            updated = rescheduled
        } else if (hasTimeChanged) {
            updated = series.copy(hasTime = targetHasTime, updatedAt = now)
            val first = firstOccurrenceAfter(series, now)
            storedForSeries
                .filter { !it.occurrenceSlot!!.isBefore(first) && it.hasTime != targetHasTime }
                .forEach { row ->
                    changed[row.id] = row.copy(hasTime = targetHasTime, updatedAt = now)
                }
        }

        val normalizedRotation = newRotation?.let(::normalizeRotation)
        if (normalizedRotation != null && normalizedRotation != updated.rotation) {
            updated = updated.copy(
                rotation = normalizedRotation,
                rotationOrder = normalizedRotation,
                rotationStartSlot = firstOccurrenceAfter(updated, now),
                updatedAt = now,
            )
        }

        val merged = stored.map { changed[it.id] ?: it }
        project(updated, merged, now, noRsvps).forEach { occurrence ->
            val row = occurrence.stored ?: return@forEach
            if (row.pickerId != occurrence.pickerId || row.status != occurrence.status) {
                changed[row.id] = row.copy(
                    pickerId = occurrence.pickerId,
                    status = occurrence.status,
                    updatedAt = now,
                )
            }
        }
        return SeriesEdit(series = updated, updatedMeetings = changed.values.toList())
    }

    /** Ids of stored future occurrences that a series deletion removes. */
    fun futureStoredIds(series: MeetingSeries, stored: List<Meeting>, now: Instant): List<String> {
        val first = firstOccurrenceAfter(series, now)
        return stored
            .filter {
                it.seriesId == series.id &&
                    it.occurrenceSlot != null &&
                    !it.occurrenceSlot.isBefore(first)
            }
            .map { it.id }
    }

    /** Builds the materialized row for a projected occurrence. */
    fun materialize(occurrence: SeriesOccurrence, series: MeetingSeries, now: Instant): Meeting =
        Meeting(
            id = occurrence.id,
            startsAt = occurrence.startsAt,
            bookId = null,
            status = MeetingStatus.ACTIVE,
            createdAt = now,
            updatedAt = now,
            seriesId = series.id,
            occurrenceSlot = occurrence.slot,
            pickerId = occurrence.pickerId,
            hasTime = occurrence.hasTime,
        )

    private fun storedBySlot(series: MeetingSeries, stored: List<Meeting>): Map<Instant, Meeting> =
        stored
            .filter { it.seriesId == series.id && it.occurrenceSlot != null }
            .associateBy { it.occurrenceSlot!! }

    private fun shiftStartDateToWeekday(
        startDate: LocalDate,
        frequency: SeriesFrequency,
        dayOfWeek: DayOfWeek,
        ordinal: Int,
    ): LocalDate {
        if (frequency == SeriesFrequency.WEEKLY) {
            val weekStart = startDate.minusDays((startDate.dayOfWeek.value - 1).toLong())
            return weekStart.plusDays((dayOfWeek.value - 1).toLong())
        }
        var month = YearMonth.from(startDate)
        while (true) {
            val date = nthWeekdayOfMonth(month, dayOfWeek, ordinal)
            if (date != null && !date.isBefore(startDate)) return date
            month = month.plusMonths(1)
        }
    }

    private fun occurrenceOffset(
        series: MeetingSeries,
        fromSlot: Instant,
        targetSlot: Instant,
    ): Int {
        var slot = fromSlot
        var count = 0
        while (slot.isBefore(targetSlot) && count < 10_000) {
            slot = nextSlot(series, slot)
            count += 1
        }
        return count
    }

    private fun advanceSlots(
        series: MeetingSeries,
        fromSlot: Instant,
        count: Int,
    ): Instant {
        var slot = fromSlot
        repeat(count) { slot = nextSlot(series, slot) }
        return slot
    }
}
