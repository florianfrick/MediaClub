package com.flo.mediaclub.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class SeriesTest {
    private val now = Instant.parse("2026-03-01T18:00:00Z")
    private val denver = "America/Denver"
    private val rotation = listOf("alex", "maya", "sam")

    private fun series(
        rotation: List<String> = this.rotation,
        day: String = "FRIDAY",
        time: String = "19:30",
    ): MeetingSeries = Recurrence.create(
        id = "series-abc",
        rawDayOfWeek = day,
        rawLocalTime = time,
        rawTimeZone = denver,
        rotation = rotation,
        now = now,
    )

    @Test
    fun `create validates inputs and anchors at the first local occurrence`() {
        val created = series()
        // Friday Mar 6 2026, 19:30 MST (UTC-7) = Saturday Mar 7 02:30Z.
        assertEquals(Instant.parse("2026-03-07T02:30:00Z"), created.rotationStartSlot)
        assertEquals(rotation, created.rotationOrder)
        assertEquals(DayOfWeek.FRIDAY, created.dayOfWeek)
        assertEquals(LocalTime.of(19, 30), created.localTime)
        assertEquals(ZoneId.of(denver), created.timeZone)

        assertThrows(IllegalArgumentException::class.java) {
            Recurrence.create("series-1", "FUNDAY", "19:30", denver, emptyList(), now)
        }
        assertThrows(IllegalArgumentException::class.java) {
            Recurrence.create("series-1", "FRIDAY", "7:30pm", denver, emptyList(), now)
        }
        assertThrows(IllegalArgumentException::class.java) {
            Recurrence.create("series-1", "FRIDAY", "24:00", denver, emptyList(), now)
        }
        assertThrows(IllegalArgumentException::class.java) {
            Recurrence.create("series-1", "FRIDAY", "19:30", "Mars/Olympus", emptyList(), now)
        }
        assertThrows(IllegalArgumentException::class.java) {
            Recurrence.create("series-1", "FRIDAY", "19:30", denver, listOf("alex", " alex "), now)
        }
        assertThrows(IllegalArgumentException::class.java) {
            Recurrence.create("series-1", "FRIDAY", "19:30", denver, listOf(" "), now)
        }
        assertThrows(IllegalArgumentException::class.java) {
            Recurrence.create(" ", "FRIDAY", "19:30", denver, emptyList(), now)
        }
    }

    @Test
    fun `weekly occurrences keep local wall clock time across DST`() {
        val created = series()
        val first = created.rotationStartSlot
        val second = Recurrence.nextSlot(created, first)
        val third = Recurrence.nextSlot(created, second)
        // Mar 6 19:30 MST = Mar 7 02:30Z; DST starts Mar 8.
        assertEquals(Instant.parse("2026-03-14T01:30:00Z"), second)
        assertEquals(Instant.parse("2026-03-21T01:30:00Z"), third)
        assertEquals(LocalTime.of(19, 30), second.atZone(ZoneId.of(denver)).toLocalTime())
        assertEquals(LocalTime.of(19, 30), third.atZone(ZoneId.of(denver)).toLocalTime())
    }

    @Test
    fun `projection is lazy deterministic and cycles the rotation`() {
        val created = series()
        val occurrences = Recurrence.project(created, emptyList(), now)

        assertEquals(8, occurrences.size)
        assertTrue(occurrences.all { it.isVirtual })
        assertEquals(
            listOf("alex", "maya", "sam", "alex", "maya", "sam", "alex", "maya"),
            occurrences.map { it.pickerId },
        )
        assertEquals("meeting-abc-20260306", occurrences.first().id)
        assertEquals(created.rotationStartSlot, occurrences.first().slot)
        assertEquals(occurrences.first().slot, occurrences.first().startsAt)
        assertEquals("meeting-abc-20260313", occurrences[1].id)
    }

    @Test
    fun `empty rotation projects occurrences without a picker`() {
        val occurrences = Recurrence.project(series(rotation = emptyList()), emptyList(), now)
        assertEquals(8, occurrences.size)
        assertTrue(occurrences.all { it.pickerId == null })
    }

    private fun storedOccurrence(
        series: MeetingSeries,
        slot: Instant,
        status: MeetingStatus = MeetingStatus.ACTIVE,
    ): Meeting = Meeting(
        id = Recurrence.occurrenceId(series.id, slot, series.timeZone),
        startsAt = slot,
        status = status,
        createdAt = now,
        updatedAt = now,
        seriesId = series.id,
        occurrenceSlot = slot,
        pickerId = null,
    )

    @Test
    fun `rsvp no advances rotation and defers members in rotation order`() {
        // Rotation A -> B -> C -> D, and it is B's pick this week.
        val created = series(rotation = listOf("alex", "maya", "sam", "jo"))
        val slot1 = created.rotationStartSlot
        val slot2 = Recurrence.nextSlot(created, slot1)
        val slot3 = Recurrence.nextSlot(created, slot2)
        val slot4 = Recurrence.nextSlot(created, slot3)
        val slot5 = Recurrence.nextSlot(created, slot4)
        // alex already picked the previous occurrence, so B (maya) is next.
        val firstRound = storedOccurrence(created, slot1)
        val bIsNext = Recurrence.normalizeAt(created, listOf(firstRound), slot1.plusSeconds(1))
        assertEquals(listOf("maya", "sam", "jo", "alex"), bIsNext.rotationOrder)

        // B and C both respond NO: D picks this week, then B, then C, then A.
        val weekWithTwoNo = storedOccurrence(created, slot2)
        val noRsvps = mapOf(weekWithTwoNo.id to setOf("maya", "sam"))
        val projected = Recurrence.project(
            created,
            listOf(firstRound, weekWithTwoNo),
            slot1.plusSeconds(1),
            noRsvps,
        )
        val bySlot = projected.associateBy { it.slot }
        assertEquals("jo", bySlot.getValue(slot2).pickerId)
        assertEquals(MeetingStatus.ACTIVE, bySlot.getValue(slot2).status)
        assertEquals("maya", bySlot.getValue(slot3).pickerId)
        assertEquals("sam", bySlot.getValue(slot4).pickerId)
        assertEquals("alex", bySlot.getValue(slot5).pickerId)

        // If B also responds NO next week: C picks next week, then B, then A.
        val nextWeekBNo = storedOccurrence(created, slot3)
        val projectedAgain = Recurrence.project(
            created,
            listOf(firstRound, weekWithTwoNo, nextWeekBNo),
            slot1.plusSeconds(1),
            mapOf(weekWithTwoNo.id to setOf("maya", "sam"), nextWeekBNo.id to setOf("maya")),
        )
        val bySlotAgain = projectedAgain.associateBy { it.slot }
        assertEquals("jo", bySlotAgain.getValue(slot2).pickerId)
        assertEquals("sam", bySlotAgain.getValue(slot3).pickerId)
        assertEquals("maya", bySlotAgain.getValue(slot4).pickerId)
        assertEquals("alex", bySlotAgain.getValue(slot5).pickerId)
    }

    @Test
    fun `cancel holds rotation and all no responses leave no picker`() {
        val created = series()
        val first = created.rotationStartSlot
        val second = Recurrence.nextSlot(created, first)
        val third = Recurrence.nextSlot(created, second)

        // A non-picker responding NO still lets the front member pick this occurrence.
        val firstRow = storedOccurrence(created, first)
        val nonPickerNo = Recurrence.project(
            created,
            listOf(firstRow),
            now,
            mapOf(firstRow.id to setOf("maya")),
        )
        assertEquals("alex", nonPickerNo.first { it.slot == first }.pickerId)
        assertEquals("maya", nonPickerNo.first { it.slot == second }.pickerId)

        // The picker responding NO defers alex: maya picks now, alex next.
        val pickerNo = Recurrence.project(
            created,
            listOf(firstRow),
            now,
            mapOf(firstRow.id to setOf("alex")),
        )
        assertEquals("maya", pickerNo.first { it.slot == first }.pickerId)
        assertEquals(MeetingStatus.ACTIVE, pickerNo.first { it.slot == first }.status)
        assertEquals("alex", pickerNo.first { it.slot == second }.pickerId)
        assertEquals("sam", pickerNo.first { it.slot == third }.pickerId)

        // Canceled: rotation does not advance.
        val canceled = Recurrence.project(
            created,
            listOf(storedOccurrence(created, first, status = MeetingStatus.CANCELED)),
            now,
        )
        assertEquals("alex", canceled.first { it.slot == first }.pickerId)
        assertEquals(MeetingStatus.CANCELED, canceled.first { it.slot == first }.status)
        assertEquals("alex", canceled.first { it.slot == second }.pickerId)
        assertEquals("maya", canceled.first { it.slot == third }.pickerId)

        // Everyone responds NO: no picker, queue does not advance, meeting stays ACTIVE.
        val allNo = Recurrence.project(
            created,
            listOf(firstRow),
            now,
            mapOf(firstRow.id to setOf("alex", "maya", "sam")),
        )
        assertNull(allNo.first { it.slot == first }.pickerId)
        assertEquals(MeetingStatus.ACTIVE, allNo.first { it.slot == first }.status)
        assertEquals("alex", allNo.first { it.slot == second }.pickerId)

        // Clearing the responses resumes the normal advance.
        val active = Recurrence.project(created, listOf(firstRow), now)
        assertEquals("alex", active.first { it.slot == first }.pickerId)
        assertEquals("maya", active.first { it.slot == second }.pickerId)
    }

    @Test
    fun `range projection computes future months logically without stored rows`() {
        val created = series()
        val from = Instant.parse("2026-11-01T00:00:00Z")
        val to = Instant.parse("2026-12-01T00:00:00Z")

        val november = Recurrence.projectRange(created, emptyList(), now, from, to)
        // Fridays Nov 6, 13, 20, 27 2026 at 19:30 MST = Saturdays 02:30Z.
        assertEquals(
            listOf(
                "2026-11-07T02:30:00Z",
                "2026-11-14T02:30:00Z",
                "2026-11-21T02:30:00Z",
                "2026-11-28T02:30:00Z",
            ),
            november.map { it.startsAt.toString() },
        )
        assertTrue(november.all { it.isVirtual })
        assertEquals("meeting-abc-20261106", november.first().id)
        // 35 weeks after the first occurrence: rotation[35 % 3] = sam, then alex, maya, sam.
        assertEquals(listOf("sam", "alex", "maya", "sam"), november.map { it.pickerId })

        // An earlier RSVP NO shifts every later picker: alex is deferred to the
        // front of the queue, so the rotation runs maya, alex, sam, maya, ...
        val firstRow = storedOccurrence(created, created.rotationStartSlot)
        val withEarlierNo = Recurrence.projectRange(
            created,
            listOf(firstRow),
            now,
            from,
            to,
            mapOf(firstRow.id to setOf("alex")),
        )
        assertEquals(listOf("sam", "maya", "alex", "sam"), withEarlierNo.map { it.pickerId })

        // Stored override rows within the range keep their stored values and are included.
        val storedInRange = storedOccurrence(created, november[1].slot).copy(
            startsAt = Instant.parse("2026-11-15T18:00:00Z"),
            bookId = "book-1",
        )
        val withStored = Recurrence.projectRange(created, listOf(storedInRange), now, from, to)
        val storedOccurrence = withStored.first { it.id == storedInRange.id }
        assertFalse(storedOccurrence.isVirtual)
        assertEquals(Instant.parse("2026-11-15T18:00:00Z"), storedOccurrence.startsAt)
        assertEquals("book-1", storedOccurrence.stored?.bookId)
        assertEquals(4, withStored.size)

        // A range before the series anchor only shows stored rows in range.
        val pastRange = Recurrence.projectRange(
            created,
            emptyList(),
            now,
            Instant.parse("2026-02-01T00:00:00Z"),
            Instant.parse("2026-03-01T00:00:00Z"),
        )
        assertTrue(pastRange.isEmpty())
        assertThrows(IllegalArgumentException::class.java) {
            Recurrence.projectRange(created, emptyList(), now, to, from)
        }
    }

    @Test
    fun `occurrenceSlotForId resolves projected occurrence ids`() {
        val created = series()
        assertEquals(
            Instant.parse("2026-03-07T02:30:00Z"),
            Recurrence.occurrenceSlotForId(created, "meeting-abc-20260306"),
        )
        assertNull(Recurrence.occurrenceSlotForId(created, "meeting-abc-20260307"))
        assertNull(Recurrence.occurrenceSlotForId(created, "meeting-other-20260306"))
        assertNull(Recurrence.occurrenceSlotForId(created, "meeting-abc-20261340"))
        assertNull(Recurrence.occurrenceSlotForId(created, "meeting-abc-2026"))
    }

    @Test
    fun `normalizeAt folds passed occurrences into the rotation queue`() {
        val created = series()
        // After two occurrences (Mar 7 and Mar 14), the next is Mar 21 with sam picking.
        val later = Instant.parse("2026-03-20T00:00:00Z")
        val normalized = Recurrence.normalizeAt(created, emptyList(), later)
        assertEquals(Instant.parse("2026-03-21T01:30:00Z"), normalized.rotationStartSlot)
        assertEquals(listOf("sam", "alex", "maya"), normalized.rotationOrder)
        assertEquals(created.updatedAt, normalized.updatedAt)

        // A canceled first occurrence does not advance: alex picks second, then maya.
        val canceledRow = storedOccurrence(created, created.rotationStartSlot, status = MeetingStatus.CANCELED)
        val withCancel = Recurrence.normalizeAt(created, listOf(canceledRow), later)
        assertEquals(listOf("maya", "sam", "alex"), withCancel.rotationOrder)

        // An RSVP NO by alex on the first occurrence defers alex: maya picks second.
        val firstRow = storedOccurrence(created, created.rotationStartSlot)
        val withNo = Recurrence.normalizeAt(
            created,
            listOf(firstRow),
            later,
            mapOf(firstRow.id to setOf("alex")),
        )
        // Occurrence 1: maya picks (alex deferred) -> [alex, sam, maya];
        // occurrence 2: alex picks -> [sam, maya, alex]; next is Mar 21 with sam.
        assertEquals(listOf("sam", "maya", "alex"), withNo.rotationOrder)
    }

    @Test
    fun `schedule edit moves future stored occurrences and preserves the rotation queue`() {
        val created = series()
        val first = created.rotationStartSlot
        val second = Recurrence.nextSlot(created, first)
        val row = Meeting(
            id = "meeting-abc-20260313",
            startsAt = second,
            bookId = "book-1",
            status = MeetingStatus.ACTIVE,
            createdAt = now,
            updatedAt = now,
            seriesId = created.id,
            occurrenceSlot = second,
            pickerId = "maya",
        )
        val editTime = now.plusSeconds(60)

        val edit = Recurrence.edit(
            series = created,
            newDayOfWeek = DayOfWeek.THURSDAY,
            newLocalTime = null,
            newRotation = null,
            stored = listOf(row),
            now = editTime,
            noRsvps = mapOf(row.id to setOf("maya")),
        )

        assertEquals(DayOfWeek.THURSDAY, edit.series.dayOfWeek)
        // Next Thursday Mar 5 19:30 MST = Mar 6 02:30Z; alex is still next picker.
        assertEquals(Instant.parse("2026-03-06T02:30:00Z"), edit.series.rotationStartSlot)
        assertEquals(listOf("alex", "maya", "sam"), edit.series.rotationOrder)
        val updatedRow = edit.updatedMeetings.single()
        assertEquals("meeting-abc-20260313", updatedRow.id)
        // One week after the new first: Thursday Mar 12 19:30 MDT = Mar 13 01:30Z.
        assertEquals(Instant.parse("2026-03-13T01:30:00Z"), updatedRow.occurrenceSlot)
        assertEquals(updatedRow.occurrenceSlot, updatedRow.startsAt)
        assertEquals("book-1", updatedRow.bookId)
        assertEquals(MeetingStatus.ACTIVE, updatedRow.status)
        // maya responded NO to the second occurrence, so sam picks it and maya is deferred.
        assertEquals("sam", updatedRow.pickerId)

        val projected = Recurrence.project(
            edit.series,
            edit.updatedMeetings,
            editTime,
            mapOf(row.id to setOf("maya")),
        )
        assertTrue(projected.all { it.slot.atZone(ZoneId.of(denver)).dayOfWeek == DayOfWeek.THURSDAY })
        assertEquals("meeting-abc-20260313", projected[1].id)
        assertEquals(Instant.parse("2026-03-13T01:30:00Z"), projected[1].startsAt)
        assertEquals("sam", projected[1].pickerId)
        assertEquals("maya", projected[2].pickerId)
    }

    @Test
    fun `rotation edit resets future pickers but leaves past stored rows alone`() {
        val created = series()
        val first = created.rotationStartSlot
        val second = Recurrence.nextSlot(created, first)
        val pastRow = Meeting(
            id = "meeting-abc-20260306",
            startsAt = first,
            status = MeetingStatus.ACTIVE,
            createdAt = now,
            updatedAt = now,
            seriesId = created.id,
            occurrenceSlot = first,
            pickerId = "alex",
        )
        val futureRow = Meeting(
            id = "meeting-abc-20260313",
            startsAt = second,
            status = MeetingStatus.ACTIVE,
            createdAt = now,
            updatedAt = now,
            seriesId = created.id,
            occurrenceSlot = second,
            pickerId = "maya",
        )
        val editTime = Instant.parse("2026-03-10T00:00:00Z")

        val edit = Recurrence.edit(
            series = created,
            newDayOfWeek = null,
            newLocalTime = null,
            newRotation = listOf("sam", "alex"),
            stored = listOf(pastRow, futureRow),
            now = editTime,
        )

        assertEquals(listOf("sam", "alex"), edit.series.rotation)
        assertEquals(listOf("sam", "alex"), edit.series.rotationOrder)
        val changed = edit.updatedMeetings.associateBy { it.id }
        assertFalse(changed.containsKey(pastRow.id))
        assertEquals("sam", changed.getValue(futureRow.id).pickerId)
        val projected = Recurrence.project(edit.series, listOf(pastRow, changed.getValue(futureRow.id)), editTime)
        assertEquals("sam", projected.first().pickerId)
    }

    @Test
    fun `date-only series projects and materializes date-only occurrences`() {
        val dateOnly = Recurrence.create(
            id = "series-date",
            rawDayOfWeek = "FRIDAY",
            rawLocalTime = null,
            rawTimeZone = denver,
            rotation = listOf("alex"),
            now = now,
            hasTime = false,
        )
        assertFalse(dateOnly.hasTime)
        assertEquals(LocalTime.MIDNIGHT, dateOnly.localTime)
        // Friday Mar 6 2026, 00:00 MST (UTC-7) = 07:00Z.
        assertEquals(Instant.parse("2026-03-06T07:00:00Z"), dateOnly.rotationStartSlot)

        val occurrences = Recurrence.project(dateOnly, emptyList(), now)
        assertTrue(occurrences.all { !it.hasTime })
        val row = Recurrence.materialize(occurrences.first(), dateOnly, now)
        assertFalse(row.hasTime)
        assertEquals("alex", row.pickerId)

        val edit = Recurrence.edit(
            series = dateOnly,
            newDayOfWeek = null,
            newLocalTime = LocalTime.of(19, 30),
            newRotation = null,
            stored = listOf(row),
            now = now.plusSeconds(60),
            newHasTime = true,
        )
        assertTrue(edit.series.hasTime)
        assertEquals(LocalTime.of(19, 30), edit.series.localTime)
        val updatedRow = edit.updatedMeetings.single()
        assertTrue(updatedRow.hasTime)
        // Friday Mar 6 19:30 MST = Saturday Mar 7 02:30Z.
        assertEquals(Instant.parse("2026-03-07T02:30:00Z"), updatedRow.startsAt)
        assertEquals(Instant.parse("2026-03-07T02:30:00Z"), updatedRow.occurrenceSlot)
    }

    @Test
    fun `switching a timed series to date-only updates future rows but not past rows`() {
        val created = series()
        val first = created.rotationStartSlot
        val second = Recurrence.nextSlot(created, first)
        val pastRow = Meeting(
            id = "meeting-abc-20260306",
            startsAt = first,
            status = MeetingStatus.ACTIVE,
            createdAt = now,
            updatedAt = now,
            seriesId = created.id,
            occurrenceSlot = first,
            pickerId = "alex",
        )
        val futureRow = Meeting(
            id = "meeting-abc-20260313",
            startsAt = second,
            status = MeetingStatus.ACTIVE,
            createdAt = now,
            updatedAt = now,
            seriesId = created.id,
            occurrenceSlot = second,
            pickerId = "maya",
        )
        val edit = Recurrence.edit(
            series = created,
            newDayOfWeek = null,
            newLocalTime = null,
            newRotation = null,
            stored = listOf(pastRow, futureRow),
            now = Instant.parse("2026-03-10T00:00:00Z"),
            newHasTime = false,
        )
        assertFalse(edit.series.hasTime)
        assertEquals(LocalTime.MIDNIGHT, edit.series.localTime)
        val changed = edit.updatedMeetings.associateBy { it.id }
        assertFalse(changed.containsKey(pastRow.id))
        val updatedFuture = changed.getValue(futureRow.id)
        assertFalse(updatedFuture.hasTime)
        // Friday Mar 13 00:00 MDT (UTC-6) = 06:00Z.
        assertEquals(Instant.parse("2026-03-13T06:00:00Z"), updatedFuture.startsAt)
        assertEquals(Instant.parse("2026-03-13T06:00:00Z"), updatedFuture.occurrenceSlot)
    }

    @Test
    fun `materialize builds an active occurrence row and future ids are listed for deletion`() {
        val created = series()
        val occurrences = Recurrence.project(created, emptyList(), now)
        val row = Recurrence.materialize(occurrences.first(), created, now)
        assertEquals(occurrences.first().id, row.id)
        assertEquals(created.id, row.seriesId)
        assertEquals(occurrences.first().slot, row.occurrenceSlot)
        assertEquals("alex", row.pickerId)
        assertEquals(MeetingStatus.ACTIVE, row.status)

        val stored = listOf(row, row.copy(id = "old", occurrenceSlot = now.minusSeconds(3600), startsAt = now.minusSeconds(3600)))
        assertEquals(listOf(row.id), Recurrence.futureStoredIds(created, stored, now))
    }

    @Test
    fun `monthly series repeats on the start dates ordinal weekday and skips missing months`() {
        val created = Recurrence.create(
            id = "series-monthly",
            rawDayOfWeek = null,
            rawLocalTime = "19:30",
            rawTimeZone = denver,
            rotation = listOf("alex", "maya"),
            now = Instant.parse("2026-12-01T00:00:00Z"),
            rawStartDate = "2026-12-18",
            rawFrequency = "MONTHLY",
        )
        assertEquals(LocalDate.of(2026, 12, 18), created.startDate)
        assertEquals(SeriesFrequency.MONTHLY, created.frequency)
        assertEquals(3, created.monthlyOrdinal)
        // Friday Dec 18 2026 19:30 MST (UTC-7) = Saturday Dec 19 02:30Z.
        assertEquals(Instant.parse("2026-12-19T02:30:00Z"), created.rotationStartSlot)

        val occurrences = Recurrence.projectRange(
            created,
            emptyList(),
            Instant.parse("2026-12-01T00:00:00Z"),
            Instant.parse("2026-12-01T00:00:00Z"),
            Instant.parse("2027-03-01T00:00:00Z"),
        )
        assertEquals(
            listOf(
                "meeting-monthly-20261218",
                "meeting-monthly-20270115",
                "meeting-monthly-20270219",
            ),
            occurrences.map { it.id },
        )
        assertEquals(listOf("alex", "maya", "alex"), occurrences.map { it.pickerId })
        assertNull(Recurrence.occurrenceSlotForId(created, "meeting-monthly-20261211"))
        assertEquals(
            created.rotationStartSlot,
            Recurrence.occurrenceSlotForId(created, "meeting-monthly-20261218"),
        )
    }

    @Test
    fun `monthly fifth weekday skips months without a fifth occurrence`() {
        // Jan 30 2026 is the fifth Friday; the next fifth Friday is May 29 2026.
        val created = Recurrence.create(
            id = "series-fifth",
            rawDayOfWeek = null,
            rawLocalTime = "19:30",
            rawTimeZone = denver,
            rotation = listOf("alex"),
            now = Instant.parse("2026-01-01T00:00:00Z"),
            rawStartDate = "2026-01-30",
            rawFrequency = "MONTHLY",
        )
        val occurrences = Recurrence.projectRange(
            created,
            emptyList(),
            Instant.parse("2026-01-01T00:00:00Z"),
            Instant.parse("2026-01-01T00:00:00Z"),
            Instant.parse("2026-06-01T00:00:00Z"),
        )
        assertEquals(
            listOf("meeting-fifth-20260130", "meeting-fifth-20260529"),
            occurrences.map { it.id },
        )
        assertEquals(5, created.monthlyOrdinal)
    }

    @Test
    fun `series start date prevents earlier occurrences and frequency can change`() {
        val created = Recurrence.create(
            id = "series-start",
            rawDayOfWeek = null,
            rawLocalTime = "19:30",
            rawTimeZone = denver,
            rotation = listOf("alex"),
            now = Instant.parse("2026-12-01T00:00:00Z"),
            rawStartDate = "2026-12-18",
            rawFrequency = "WEEKLY",
        )
        val beforeStart = Recurrence.projectRange(
            created,
            emptyList(),
            Instant.parse("2026-12-01T00:00:00Z"),
            Instant.parse("2026-11-01T00:00:00Z"),
            Instant.parse("2027-01-01T00:00:00Z"),
        )
        // Only Dec 18 (and Dec 25) are on/after the start date; November Fridays are excluded.
        assertEquals(
            listOf("meeting-start-20261218", "meeting-start-20261225"),
            beforeStart.map { it.id },
        )

        val editTime = Instant.parse("2026-12-20T00:00:00Z")
        val edited = Recurrence.edit(
            series = created,
            newDayOfWeek = null,
            newLocalTime = null,
            newRotation = null,
            stored = emptyList(),
            now = editTime,
            newFrequency = SeriesFrequency.MONTHLY,
        )
        assertEquals(SeriesFrequency.MONTHLY, edited.series.frequency)
        // Next third Friday after Dec 20 is Jan 15 2027.
        assertEquals(Instant.parse("2027-01-16T02:30:00Z"), edited.series.rotationStartSlot)
    }
}
