package com.flo.mediaclub.domain

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClubArchiveTest {
    private data class Row(
        val id: String,
        val title: String,
        val authors: List<String> = emptyList(),
        val mediaType: MediaType = MediaType.BOOK,
        val readingAt: Instant? = Instant.parse("2026-12-01T00:00:00Z"),
        val createdAt: Instant = Instant.parse("2026-01-01T00:00:00Z"),
        val participation: Map<String, Participation> = emptyMap(),
    )

    private fun browse(
        rows: List<Row>,
        query: ArchiveQuery = ArchiveQuery(),
    ) = ClubArchive.sections(
        items = rows,
        query = query,
        idOf = { it.id },
        mediaTypeOf = { it.mediaType },
        titleOf = { it.title },
        authorsOf = { it.authors },
        latestReadingActivityOf = { it.readingAt },
        createdAtOf = { it.createdAt },
        participationOf = { row, memberId -> row.participation[memberId] ?: Participation() },
    )

    private val book = Row(
        id = "book-1",
        title = "The Hobbit",
        authors = listOf("J.R.R. Tolkien"),
        mediaType = MediaType.BOOK,
    )
    private val movie = Row(
        id = "movie-1",
        title = "Arrival",
        mediaType = MediaType.MOVIE,
    )
    private val show = Row(
        id = "tv-1",
        title = "Severance",
        mediaType = MediaType.TV,
    )

    @Test
    fun `default query returns sections in media-type order and hides empty ones`() {
        val sections = browse(listOf(show, book, movie))

        assertEquals(listOf(MediaType.BOOK, MediaType.MOVIE, MediaType.TV), sections.map { it.mediaType })
        assertEquals(listOf("book-1"), sections[0].items.map { it.id })
        assertEquals(listOf("movie-1"), sections[1].items.map { it.id })
        assertEquals(listOf("tv-1"), sections[2].items.map { it.id })
    }

    @Test
    fun `empty media-type sections are omitted`() {
        val sections = browse(listOf(book))

        assertEquals(listOf(MediaType.BOOK), sections.map { it.mediaType })
    }

    @Test
    fun `media-type filter returns only that section`() {
        val sections = browse(listOf(book, movie, show), ArchiveQuery(mediaType = MediaType.MOVIE))

        assertEquals(listOf(MediaType.MOVIE), sections.map { it.mediaType })
        assertEquals(listOf("movie-1"), sections.single().items.map { it.id })
    }

    @Test
    fun `member filter keeps items where that member shares data`() {
        val withProgress = book.copy(
            participation = mapOf("m1" to Participation(progress = Progress.Tracked(ProgressMethod.PAGES, 10, 100))),
        )
        val hiddenOnly = movie.copy(
            participation = mapOf("m1" to Participation(hidden = true)),
        )
        val skipped = show.copy(
            participation = mapOf("m1" to Participation(skipped = true)),
        )

        val sections = browse(listOf(withProgress, hiddenOnly, skipped), ArchiveQuery(memberId = "m1"))

        assertEquals(listOf("book-1", "tv-1"), sections.flatMap { it.items }.map { it.id })
    }

    @Test
    fun `member filter matches completed without tracked progress`() {
        val completed = movie.copy(
            participation = mapOf("m1" to Participation(completed = true)),
        )

        val sections = browse(listOf(book, completed), ArchiveQuery(memberId = "m1"))

        assertEquals(listOf("movie-1"), sections.flatMap { it.items }.map { it.id })
    }

    @Test
    fun `search matches title and authors case-insensitively and trims`() {
        val rows = listOf(book, movie)

        assertEquals(
            listOf("book-1"),
            browse(rows, ArchiveQuery(search = "  TOLKIEN ")).flatMap { it.items }.map { it.id },
        )
        assertEquals(
            listOf("movie-1"),
            browse(rows, ArchiveQuery(search = "arr")).flatMap { it.items }.map { it.id },
        )
        assertEquals(
            listOf("book-1", "movie-1"),
            browse(rows, ArchiveQuery(search = "   ")).flatMap { it.items }.map { it.id },
        )
    }

    @Test
    fun `media type member and search filters combine with AND`() {
        val rows = listOf(
            book.copy(participation = mapOf("m1" to Participation(completed = true))),
            movie.copy(participation = mapOf("m1" to Participation(completed = true))),
            show.copy(participation = mapOf("m2" to Participation(completed = true))),
        )

        val sections = browse(
            rows,
            ArchiveQuery(mediaType = MediaType.MOVIE, memberId = "m1", search = "arr"),
        )

        assertEquals(listOf("movie-1"), sections.flatMap { it.items }.map { it.id })
        assertTrue(browse(rows, ArchiveQuery(mediaType = MediaType.TV, memberId = "m1", search = "sev")).isEmpty())
    }

    @Test
    fun `recent activity sort is newest first with title and id tie-breakers`() {
        val older = book.copy(id = "book-old", title = "Zeta", readingAt = Instant.parse("2026-12-01T00:00:00Z"))
        val newer = movie.copy(id = "movie-new", title = "Beta", readingAt = Instant.parse("2026-12-10T00:00:00Z"))
        val sameA = show.copy(id = "tv-b", title = "alpha", readingAt = Instant.parse("2026-12-05T00:00:00Z"))
        val sameB = show.copy(id = "tv-a", title = "Alpha", readingAt = Instant.parse("2026-12-05T00:00:00Z"))

        val sorted = ClubArchive.sort(
            items = listOf(older, sameB, newer, sameA),
            sort = ArchiveSort.NEWEST_FIRST,
            idOf = { it.id },
            titleOf = { it.title },
            latestReadingActivityOf = { it.readingAt },
        createdAtOf = { it.createdAt },
        )

        assertEquals(listOf("movie-new", "tv-a", "tv-b", "book-old"), sorted.map { it.id })
    }

    @Test
    fun `title sort is case-insensitive and uses id as tie-breaker`() {
        val rows = listOf(
            Row(id = "b", title = "beta"),
            Row(id = "a", title = "Alpha"),
            Row(id = "c", title = "alpha"),
        )

        val sorted = ClubArchive.sort(
            items = rows,
            sort = ArchiveSort.TITLE_AZ,
            idOf = { it.id },
            titleOf = { it.title },
            latestReadingActivityOf = { it.readingAt },
        createdAtOf = { it.createdAt },
        )

        assertEquals(listOf("a", "c", "b"), sorted.map { it.id })
    }

    @Test
    fun `reverse title sort puts Z before A per section with id tie-breaker`() {
        val rows = listOf(
            Row(id = "a", title = "alpha"),
            Row(id = "b", title = "Beta"),
            Row(id = "c", title = "beta"),
        )

        val sorted = ClubArchive.sort(
            items = rows,
            sort = ArchiveSort.TITLE_ZA,
            idOf = { it.id },
            titleOf = { it.title },
            latestReadingActivityOf = { it.readingAt },
        createdAtOf = { it.createdAt },
        )

        assertEquals(listOf("b", "c", "a"), sorted.map { it.id })
    }

    @Test
    fun `recent sort falls back to createdAt when no member reading activity exists`() {
        val noReading = book.copy(
            id = "book-no-reading",
            title = "No Reading",
            readingAt = null,
            createdAt = Instant.parse("2026-12-15T00:00:00Z"),
        )
        val readEarlier = movie.copy(
            id = "movie-read",
            title = "Read",
            readingAt = Instant.parse("2026-12-10T00:00:00Z"),
        )

        val sorted = ClubArchive.sort(
            items = listOf(readEarlier, noReading),
            sort = ArchiveSort.NEWEST_FIRST,
            idOf = { it.id },
            titleOf = { it.title },
            latestReadingActivityOf = { it.readingAt },
            createdAtOf = { it.createdAt },
        )

        assertEquals(listOf("book-no-reading", "movie-read"), sorted.map { it.id })
    }

    @Test
    fun `oldest first sort is ascending by activity with title and id tie-breakers`() {
        val older = book.copy(id = "book-old", title = "Zeta", readingAt = Instant.parse("2026-12-01T00:00:00Z"))
        val newer = movie.copy(id = "movie-new", title = "Beta", readingAt = Instant.parse("2026-12-10T00:00:00Z"))

        val sorted = ClubArchive.sort(
            items = listOf(newer, older),
            sort = ArchiveSort.OLDEST_FIRST,
            idOf = { it.id },
            titleOf = { it.title },
            latestReadingActivityOf = { it.readingAt },
        createdAtOf = { it.createdAt },
        )

        assertEquals(listOf("book-old", "movie-new"), sorted.map { it.id })
    }

    @Test
    fun `average completion ignores untracked and skipped members and rounds half up`() {
        val participations = listOf(
            Participation(completed = true),
            Participation(progress = Progress.Tracked(ProgressMethod.PAGES, 50, 100)),
            Participation(progress = Progress.Tracked(ProgressMethod.PAGES, 25, 100)),
            Participation(skipped = true),
            Participation(),
        )

        assertEquals(58, ClubArchive.averageCompletionPercent(participations))
        assertEquals(null, ClubArchive.averageCompletionPercent(listOf(Participation())))
    }

    @Test
    fun `default query detection ignores blank search whitespace`() {
        assertTrue(ArchiveQuery(search = "  ").isDefault)
        assertFalse(ArchiveQuery(mediaType = MediaType.BOOK).isDefault)
        assertFalse(ArchiveQuery(memberId = "m1").isDefault)
        assertFalse(ArchiveQuery(search = "x").isDefault)
        assertFalse(ArchiveQuery(sort = ArchiveSort.TITLE_AZ).isDefault)
    }
}
