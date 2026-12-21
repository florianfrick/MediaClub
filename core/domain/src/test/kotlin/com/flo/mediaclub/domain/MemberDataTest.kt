package com.flo.mediaclub.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class MemberDataTest {
    private val now = Instant.parse("2026-06-01T12:00:00Z")
    private val later = Instant.parse("2026-06-02T12:00:00Z")

    @Test
    fun `revoking an item from the club keeps the owner copy and keeps the first time`() {
        val revoked = ItemSharing.revokeFromClub(ItemShare(), now)

        assertEquals(now, revoked.clubHiddenAt)
        assertNull(revoked.personalDeletedAt)
        assertFalse(Access.clubCanRead(Membership(), revoked))
        assertTrue(Access.ownerCanRead(Membership(), revoked))
        assertEquals(now, ItemSharing.revokeFromClub(revoked, later).clubHiddenAt)
    }

    @Test
    fun `deleting an item personally hides it from both owner and club`() {
        val deleted = ItemSharing.deletePersonally(ItemShare(), now)

        assertEquals(now, deleted.personalDeletedAt)
        assertFalse(Access.clubCanRead(Membership(), deleted))
        assertFalse(Access.ownerCanRead(Membership(), deleted))
        assertEquals(now, ItemSharing.deletePersonally(deleted, later).personalDeletedAt)
    }

    @Test
    fun `deliberate re-share clears only the club revocation`() {
        val share = ItemShare(clubHiddenAt = now, personalDeletedAt = later)

        val shared = ItemSharing.shareAgain(share)

        assertNull(shared.clubHiddenAt)
        assertEquals(later, shared.personalDeletedAt)
        assertFalse(Access.clubCanRead(Membership(), shared))
    }

    @Test
    fun `hidden-only data does not count as sharing with the club`() {
        assertFalse(ItemSharing.hasSharedData(Participation(hidden = true)))
        assertFalse(
            ItemSharing.sharesWithClub(
                Membership(),
                ItemShare(),
                Participation(hidden = true),
            ),
        )
        assertTrue(ItemSharing.hasSharedData(Participation(skipped = true)))
        assertTrue(ItemSharing.hasSharedData(Participation(completed = true)))
        assertTrue(
            ItemSharing.hasSharedData(
                Participation(progress = Progress.Tracked(ProgressMethod.PAGES, 1, 10)),
            ),
        )
        assertTrue(
            ItemSharing.hasSharedData(
                Participation(
                    progress = Progress.SeasonEpisode(0, 0, listOf(10)),
                ),
            ),
        )
        assertTrue(
            ItemSharing.hasSharedData(Participation(answers = mapOf("q" to "a"))),
        )
        assertFalse(
            ItemSharing.sharesWithClub(
                Membership(),
                ItemShare(clubHiddenAt = now),
                Participation(completed = true),
            ),
        )
    }

    @Test
    fun `personal library shows data rows and keeps history ordered`() {
        assertFalse(PersonalLibrary.hasData(Participation()))
        assertTrue(PersonalLibrary.hasData(Participation(hidden = true)))
        assertTrue(PersonalLibrary.hasData(Participation(liked = true)))
        assertTrue(
            PersonalLibrary.hasData(
                Participation(progress = Progress.SeasonEpisode(1, 1, listOf(10))),
            ),
        )

        val history = PersonalLibrary.history(
            Participation(completionDates = listOf(later, now)),
        )

        assertEquals(listOf(now, later), history)
        val visible = PersonalLibrary.visible(
            listOf(Participation(), Participation(rating = Rating.of(8.0))),
        ) { it }
        assertEquals(1, visible.size)
    }
}
