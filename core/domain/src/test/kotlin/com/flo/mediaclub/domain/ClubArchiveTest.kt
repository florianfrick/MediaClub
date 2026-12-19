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
        val activity: ItemActivity = ItemActivity(Instant.parse("2026-12-01T00:00:00Z")),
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
        activityOf = { it.activity },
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
        val older = book.copy(id = "book-old", title = "Zeta", activity = ItemActivity(Instant.parse("2026-12-01T00:00:00Z")))
        val newer = movie.copy(id = "movie-new", title = "Beta", activity = ItemActivity(Instant.parse("2026-12-10T00:00:00Z")))
        val sameA = show.copy(id = "tv-b", title = "alpha", activity = ItemActivity(Instant.parse("2026-12-05T00:00:00Z")))
        val sameB = show.copy(id = "tv-a", title = "Alpha", activity = ItemActivity(Instant.parse("2026-12-05T00:00:00Z")))

        val sorted = ClubArchive.sort(
            items = listOf(older, sameB, newer, sameA),
            sort = ArchiveSort.RECENT_ACTIVITY,
            idOf = { it.id },
            titleOf = { it.title },
            activityOf = { it.activity },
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
            sort = ArchiveSort.TITLE,
            idOf = { it.id },
            titleOf = { it.title },
            activityOf = { it.activity },
        )

        assertEquals(listOf("a", "c", "b"), sorted.map { it.id })
    }

    @Test
    fun `default query detection ignores blank search whitespace`() {
        assertTrue(ArchiveQuery(search = "  ").isDefault)
        assertFalse(ArchiveQuery(mediaType = MediaType.BOOK).isDefault)
        assertFalse(ArchiveQuery(memberId = "m1").isDefault)
        assertFalse(ArchiveQuery(search = "x").isDefault)
        assertFalse(ArchiveQuery(sort = ArchiveSort.TITLE).isDefault)
    }
}
