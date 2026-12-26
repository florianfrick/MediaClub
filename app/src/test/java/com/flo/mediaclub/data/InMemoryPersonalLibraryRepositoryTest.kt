package com.flo.mediaclub.data

import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import com.flo.mediaclub.domain.Rating
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class InMemoryPersonalLibraryRepositoryTest {
    private val now = Instant.parse("2026-01-01T00:00:00Z")
    private val dune = PersonalItem(
        mediaId = "hardcover:44767458",
        title = "Dune",
        participation = com.flo.mediaclub.domain.Participation(
            progress = Progress.Tracked(ProgressMethod.PAGES, 100, 412),
            rating = Rating.of(8.0),
        ),
    )

    @Test
    fun `revoke from clubs keeps personal data and re-share restores sharing`() {
        val repository = InMemoryPersonalLibraryRepository(
            initialItems = listOf(dune),
            clock = { now },
        )

        var failure: Throwable? = null
        repository.revokeItem(dune.mediaId, DataScope.CLUB) { failure = it.exceptionOrNull() }
        assertNull(failure)

        val revoked = repository.items.single()
        assertEquals(now, revoked.clubRevokedAt)
        assertEquals(dune.participation, revoked.participation)

        repository.shareItem(dune.mediaId) { failure = it.exceptionOrNull() }
        assertNull(failure)
        assertNull(repository.items.single().clubRevokedAt)
    }

    @Test
    fun `personal delete and clear remove rows while club clear keeps them`() {
        val repository = InMemoryPersonalLibraryRepository(
            initialItems = listOf(dune, dune.copy(mediaId = "hardcover:1", title = "Piranesi")),
            clock = { now },
        )

        repository.clearAll(DataScope.CLUB)
        assertEquals(2, repository.items.size)
        assertTrue(repository.items.all { it.clubRevokedAt == now })

        repository.revokeItem("hardcover:1", DataScope.PERSONAL)
        assertEquals(listOf("hardcover:44767458"), repository.items.map { it.mediaId })

        repository.clearAll(DataScope.PERSONAL)
        assertTrue(repository.items.isEmpty())
    }

    @Test
    fun `unknown items cannot be revoked or shared`() {
        val repository = InMemoryPersonalLibraryRepository(clock = { now })

        var revokedFailure: Throwable? = null
        repository.revokeItem("hardcover:missing", DataScope.CLUB) {
            revokedFailure = it.exceptionOrNull()
        }
        assertNotNull(revokedFailure)

        var shareFailure: Throwable? = null
        repository.shareItem("hardcover:missing") { shareFailure = it.exceptionOrNull() }
        assertNotNull(shareFailure)
    }

    @Test
    fun `rows with no member data are not shown in the personal library`() {
        val repository = InMemoryPersonalLibraryRepository(
            initialItems = listOf(
                dune,
                dune.copy(
                    mediaId = "hardcover:empty",
                    title = "Empty",
                    participation = Participation(),
                ),
            ),
            clock = { now },
        )
        assertEquals(listOf("hardcover:44767458"), repository.items.map { it.mediaId })
    }

    @Test
    fun `personal library can add track complete and rate media`() {
        val repository = InMemoryPersonalLibraryRepository(clock = { now })

        repository.addBook("44767458", 22) { assertTrue(it.isSuccess) }
        val added = repository.items.single()
        assertEquals("hardcover:44767458", added.mediaId)
        assertEquals(22, added.totalChapters)
        assertEquals(now, added.createdAt)
        assertEquals(8.4, added.providerRating ?: 0.0, 0.0)
        assertEquals(
            Progress.Tracked(ProgressMethod.PAGES, 0, 412),
            added.participation.progress,
        )

        var failure: Throwable? = null
        repository.setItemRating(added.mediaId, Rating.of(8.5)) { failure = it.exceptionOrNull() }
        assertNull(failure)
        val rated = repository.items.single()
        assertTrue(rated.participation.completed)
        assertEquals(Rating.of(8.5), rated.participation.rating)

        repository.setItemLiked(added.mediaId, true) { assertTrue(it.isSuccess) }
        assertTrue(repository.items.single().participation.liked)

        repository.addMedia(MediaType.MOVIE, "550") { assertTrue(it.isSuccess) }
        val movie = repository.items.first { it.mediaId == "tmdb_movie:550" }
        repository.setSkipped(movie.mediaId, true) { assertTrue(it.isFailure) }
        repository.setMovieWatched(movie.mediaId, true) { assertTrue(it.isSuccess) }
        val watched = repository.items.first { it.mediaId == "tmdb_movie:550" }
        assertTrue(watched.participation.completed)
    }

    @Test
    fun `personal skip applies to books and progress updates record activity`() {
        val repository = InMemoryPersonalLibraryRepository(
            initialItems = listOf(dune),
            clock = { now },
        )
        repository.setSkipped(dune.mediaId, true) { assertTrue(it.isSuccess) }
        assertTrue(repository.items.single().participation.skipped)
        var failure: Throwable? = null
        repository.updateProgress(
            dune.mediaId,
            Progress.Tracked(ProgressMethod.PAGES, 50, 412),
        ) { failure = it.exceptionOrNull() }
        assertNull(failure)
        val updated = repository.items.single().participation
        assertEquals(50, (updated.progress as Progress.Tracked).current)
        assertEquals(now, updated.lastReadingActivityAt)
        assertTrue(!updated.skipped)
    }

    @Test
    fun `seeded club and personal previews use the same canonical media ids`() {
        val clubRepository = InMemoryClubRepository.seeded(now)
        val personalRepository = InMemoryPersonalLibraryRepository.seeded(now)

        val shared = clubRepository.books.map { it.mediaId }.toSet() intersect
            personalRepository.items.map { it.mediaId }.toSet()
        assertEquals(setOf("hardcover:30183", "hardcover:1"), shared)
    }
}
