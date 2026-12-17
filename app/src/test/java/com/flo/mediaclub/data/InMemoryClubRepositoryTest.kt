package com.flo.mediaclub.data

import com.flo.mediaclub.domain.ActivityWindow
import com.flo.mediaclub.domain.OngoingView
import com.flo.mediaclub.domain.Rating
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class InMemoryClubRepositoryTest {
    @Test
    fun `rating a completed book updates it and refreshes activity`() {
        val repository = InMemoryClubRepository.seeded(Instant.now())
        val before = repository.books.first { it.id == "book-2" }

        repository.setRating("book-2", Rating.of(8.5))

        val after = repository.books.first { it.id == "book-2" }
        assertEquals(Rating.of(8.5), after.participationOf(repository.currentMemberId).rating)
        assertEquals(ActivityWindow.AFTER_ACTIVITY, after.activity.window)
        assertTrue(after.activity.lastActivityAt > before.activity.lastActivityAt)
    }

    @Test
    fun `hide and skip toggle without refreshing activity`() {
        val repository = InMemoryClubRepository.seeded(Instant.now())
        val before = repository.books.first { it.id == "book-1" }

        repository.setHidden("book-1", true)
        repository.setSkipped("book-1", true)

        val after = repository.books.first { it.id == "book-1" }
        val mine = after.participationOf(repository.currentMemberId)
        assertTrue(mine.hidden)
        assertTrue(mine.skipped)
        assertNull(mine.displayPercent)
        assertEquals(before.activity, after.activity)

        val ongoing = OngoingView.filter(
            items = repository.books,
            now = Instant.now(),
            activityOf = { it.activity },
            viewerParticipationOf = { it.participationOf(repository.currentMemberId) },
        )
        assertFalse(ongoing.any { it.id == "book-1" })

        repository.setHidden("book-1", false)
        repository.setSkipped("book-1", false)
        val restored = repository.books.first { it.id == "book-1" }
            .participationOf(repository.currentMemberId)
        assertFalse(restored.hidden)
        assertFalse(restored.skipped)
    }
}
