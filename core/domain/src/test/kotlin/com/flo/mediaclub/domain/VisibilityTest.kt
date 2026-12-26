package com.flo.mediaclub.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

class VisibilityTest {
    private val now = Instant.parse("2026-03-20T18:00:00Z")
    private val activeIds = setOf("alex", "maya")

    private data class Row(
        val id: String,
        val participation: Map<String, Participation>,
    )

    private fun participationAt(at: Instant, extra: Participation = Participation()): Participation =
        extra.copy(lastReadingActivityAt = at)

    private fun ongoing(
        rows: List<Row>,
        query: OngoingQuery = OngoingQuery(),
        activeMemberIds: Set<String> = activeIds,
        viewerId: String = "alex",
    ): List<Row> = OngoingView.filter(
        items = rows,
        query = query,
        now = now,
        activeMemberIds = activeMemberIds,
        viewerParticipationOf = { it.participation[viewerId] },
        participationOf = { row, memberId -> row.participation[memberId] },
    )

    @Test
    fun `hiding and unhiding toggles the private flag`() {
        val hidden = ItemVisibility.setHidden(Participation(), true)
        assertTrue(hidden.hidden)
        assertFalse(hidden.skipped)
        assertEquals(Participation(), ItemVisibility.setHidden(hidden, false))
    }

    @Test
    fun `skipping and undoing toggles the visible flag`() {
        val skipped = ItemVisibility.setSkipped(Participation(), true)
        assertTrue(skipped.skipped)
        assertFalse(skipped.hidden)
        assertEquals(Participation(), ItemVisibility.setSkipped(skipped, false))
    }

    @Test
    fun `a completed item cannot be marked as intending to skip`() {
        val completed = Participation(
            progress = Progress.Tracked(ProgressMethod.PAGES, 300, 300),
            completed = true,
            completedAt = now,
        )

        val attempted = ItemVisibility.setSkipped(completed, true)
        assertFalse(attempted.skipped)
        assertEquals(completed, attempted)
        assertEquals(100, attempted.displayPercent)
        assertFalse(OngoingView.showsIntendingToSkip(attempted))

        val legacy = completed.copy(skipped = true)
        assertEquals(100, legacy.displayPercent)
        assertFalse(OngoingView.showsIntendingToSkip(legacy))
    }

    @Test
    fun `skip is allowed for books and shows but not movies`() {
        assertTrue(ItemVisibility.allowsSkip(MediaType.BOOK))
        assertTrue(ItemVisibility.allowsSkip(MediaType.TV))
        assertFalse(ItemVisibility.allowsSkip(MediaType.MOVIE))
    }

    @Test
    fun `hidden is only exposed to its owner`() {
        val hidden = Participation(hidden = true)

        assertEquals(true, ItemVisibility.hiddenForViewer(hidden, ownerId = "alex", viewerId = "alex"))
        assertNull(ItemVisibility.hiddenForViewer(hidden, ownerId = "alex", viewerId = "maya"))

        val visible = Participation(hidden = false)
        assertEquals(false, ItemVisibility.hiddenForViewer(visible, ownerId = "alex", viewerId = "alex"))
        assertNull(ItemVisibility.hiddenForViewer(visible, ownerId = "alex", viewerId = "maya"))
    }

    @Test
    fun `a skipped member shows no percentage and intends to skip`() {
        val skipped = Participation(
            progress = Progress.Tracked(ProgressMethod.PAGES, 100, 300),
            skipped = true,
        )

        assertNull(skipped.displayPercent)
        assertTrue(OngoingView.showsIntendingToSkip(skipped))
        assertFalse(OngoingView.showsIntendingToSkip(Participation()))
    }

    @Test
    fun `ongoing keeps items read within seven days and excludes stale hidden and unread items`() {
        val rows = listOf(
            Row(
                "recent",
                mapOf("alex" to participationAt(now.minus(Duration.ofDays(2)))),
            ),
            Row(
                "recent-by-maya",
                mapOf("maya" to participationAt(now.minus(Duration.ofDays(1)))),
            ),
            Row(
                "stale",
                mapOf("alex" to participationAt(now.minus(Duration.ofDays(10)))),
            ),
            Row(
                "hidden",
                mapOf("alex" to participationAt(now.minus(Duration.ofHours(1)), Participation(hidden = true))),
            ),
            Row(
                "skipped",
                mapOf("maya" to participationAt(now.minus(Duration.ofHours(2)), Participation(skipped = true))),
            ),
            Row("unread", emptyMap()),
        )

        val result = ongoing(rows)

        assertEquals(listOf("skipped", "recent-by-maya", "recent"), result.map { it.id })
    }

    @Test
    fun `ongoing range switches between one day and all time and sorts by newest matching reading activity`() {
        val rows = listOf(
            Row("today", mapOf("alex" to participationAt(now.minus(Duration.ofHours(12))))),
            Row("four-days", mapOf("alex" to participationAt(now.minus(Duration.ofDays(4))))),
            Row("old", mapOf("maya" to participationAt(now.minus(Duration.ofDays(200))))),
        )

        assertEquals(listOf("today"), ongoing(rows, OngoingQuery(ReadingRange.ONE_DAY)).map { it.id })
        assertEquals(
            listOf("today", "four-days", "old"),
            ongoing(rows, OngoingQuery(ReadingRange.ALL_TIME)).map { it.id },
        )
    }

    @Test
    fun `member filter matches only that active member's reading activity`() {
        val rows = listOf(
            Row("alex-recent", mapOf("alex" to participationAt(now.minus(Duration.ofDays(1))))),
            Row("maya-stale", mapOf("maya" to participationAt(now.minus(Duration.ofDays(20))))),
            Row("maya-old", mapOf("maya" to participationAt(now.minus(Duration.ofDays(40))))),
        )

        val alex = ongoing(rows, OngoingQuery(memberId = "alex"))
        assertEquals(listOf("alex-recent"), alex.map { it.id })

        val mayaMonth = ongoing(rows, OngoingQuery(ReadingRange.ONE_MONTH, memberId = "maya"))
        assertEquals(listOf("maya-stale"), mayaMonth.map { it.id })

        val mayaAll = ongoing(rows, OngoingQuery(ReadingRange.ALL_TIME, memberId = "maya"))
        assertEquals(listOf("maya-stale", "maya-old"), mayaAll.map { it.id })
    }

    @Test
    fun `former and unknown members are not Ongoing participants`() {
        val rows = listOf(
            Row("former-reader", mapOf("former" to participationAt(now.minus(Duration.ofDays(1))))),
            Row("active-reader", mapOf("alex" to participationAt(now.minus(Duration.ofDays(2))))),
        )

        assertEquals(listOf("active-reader"), ongoing(rows).map { it.id })
        assertEquals(
            emptyList<String>(),
            ongoing(rows, OngoingQuery(memberId = "former")).map { it.id },
        )
    }

    @Test
    fun `hiding an item only removes it from the hiding member's view`() {
        val row = Row(
            "book",
            mapOf(
                "alex" to participationAt(now.minus(Duration.ofHours(1)), Participation(hidden = true)),
                "maya" to participationAt(now.minus(Duration.ofHours(1))),
            ),
        )

        assertEquals(emptyList<String>(), ongoing(listOf(row), viewerId = "alex").map { it.id })
        assertEquals(listOf("book"), ongoing(listOf(row), viewerId = "maya").map { it.id })
    }

    @Test
    fun `isVisible requires qualifying reading activity and respects viewer hiding`() {
        val row = Row("recent", mapOf("maya" to participationAt(now.minus(Duration.ofDays(2)))))
        val stale = Row("stale", mapOf("maya" to participationAt(now.minus(Duration.ofDays(10)))))

        assertTrue(
            OngoingView.isVisible(
                item = row,
                query = OngoingQuery(),
                now = now,
                activeMemberIds = activeIds,
                viewerParticipation = null,
                participationOf = { item, memberId -> item.participation[memberId] },
            ),
        )
        assertFalse(
            OngoingView.isVisible(
                item = stale,
                query = OngoingQuery(),
                now = now,
                activeMemberIds = activeIds,
                viewerParticipation = null,
                participationOf = { item, memberId -> item.participation[memberId] },
            ),
        )
        assertFalse(
            OngoingView.isVisible(
                item = row,
                query = OngoingQuery(),
                now = now,
                activeMemberIds = activeIds,
                viewerParticipation = Participation(hidden = true),
                participationOf = { item, memberId -> item.participation[memberId] },
            ),
        )
    }

    @Test
    fun `the exact range cutoff instant is still included`() {
        val row = Row(
            "cutoff",
            mapOf("alex" to participationAt(now.minus(Duration.ofDays(7)))),
        )

        assertEquals(listOf("cutoff"), ongoing(listOf(row), OngoingQuery()).map { it.id })
    }
}
