package com.flo.mediaclub.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset

class ClubChartsTest {
    private fun item(
        id: String,
        title: String = id,
        mediaType: MediaType = MediaType.BOOK,
        provider: Double? = 8.0,
        genres: List<String> = listOf("Drama"),
        members: List<ChartMemberData> = emptyList(),
    ) = ChartItem(
        id = id,
        title = title,
        mediaType = mediaType,
        providerRating = provider,
        genres = genres,
        memberData = members,
    )

    private fun member(
        id: String,
        rating: Double? = null,
        completed: Boolean = rating != null,
        completedAt: Instant? = null,
    ) = ChartMemberData(
        memberId = id,
        rating = rating?.let { Rating.of(it) },
        completed = completed,
        completedAt = completedAt,
    )

    @Test
    fun `taste matrix computes shared count and average gap per pair`() {
        val items = listOf(
            item("a", members = listOf(member("alex", 8.0), member("maya", 9.0))),
            item("b", members = listOf(member("alex", 6.0), member("maya", 7.0))),
            item("c", members = listOf(member("alex", 9.0), member("sam", 5.0))),
        )

        val matrix = ClubCharts.tasteMatrix(items, listOf("alex", "maya", "sam"))

        assertEquals(listOf("alex", "maya", "sam"), matrix.summaries.map { it.memberId })
        assertEquals(3, matrix.summaries.first().ratedCount)
        assertEquals(7.7, matrix.summaries.first().averageRating ?: 0.0, 1e-9)
        val alexMaya = matrix.pairs.first { it.memberA == "alex" && it.memberB == "maya" }
        assertEquals(2, alexMaya.sharedCount)
        assertEquals(1.0, alexMaya.averageGap ?: 0.0, 1e-9)
        val mayaSam = matrix.pairs.first { it.memberA == "maya" && it.memberB == "sam" }
        assertEquals(0, mayaSam.sharedCount)
        assertNull(mayaSam.averageGap)
    }

    @Test
    fun `most divisive items require at least two ratings and sort by spread`() {
        val items = listOf(
            item(
                "split",
                title = "Split",
                members = listOf(member("alex", 9.0), member("maya", 6.0), member("sam", 8.0)),
            ),
            item(
                "close",
                title = "Close",
                members = listOf(member("alex", 8.0), member("maya", 8.0)),
            ),
            item("single", title = "Single", members = listOf(member("alex", 7.0))),
        )

        val result = ClubCharts.mostDivisive(items)

        assertEquals(listOf("Split", "Close"), result.map { it.title })
        assertEquals(3.0, result.first().spread, 1e-9)
        assertEquals(7.7, result.first().averageRating, 0.0)
        assertEquals(3, result.first().ratingCount)
    }

    @Test
    fun `club versus provider divergence sorts by club minus provider`() {
        val items = listOf(
            item("liked", provider = 7.0, members = listOf(member("alex", 9.0))),
            item("disliked", provider = 8.0, members = listOf(member("alex", 6.5))),
            item("missing", provider = null, members = listOf(member("alex", 9.0))),
        )

        val result = ClubCharts.clubVsProvider(items)

        assertEquals(listOf("liked", "disliked"), result.map { it.id })
        assertEquals(2.0, result.first().delta, 1e-9)
        assertEquals(-1.5, result.last().delta, 1e-9)
    }

    @Test
    fun `member versus public compares only items with both member and provider ratings`() {
        val items = listOf(
            item("a", provider = 8.0, members = listOf(member("alex", 9.0), member("maya", 7.0))),
            item("b", provider = 6.0, members = listOf(member("alex", 7.0))),
            item("c", provider = null, members = listOf(member("alex", 10.0), member("maya", 5.0))),
            item("d", provider = 7.0, members = listOf(member("alex", 8.0))),
        )

        val result = ClubCharts.memberVsPublic(items, listOf("alex", "maya", "sam"))

        assertEquals(listOf("alex", "maya"), result.map { it.memberId })
        val alex = result.first()
        assertEquals(3, alex.comparedCount)
        assertEquals(8.0, alex.memberAverage, 1e-9)
        assertEquals(7.0, alex.providerAverage, 1e-9)
        assertEquals(1.0, alex.delta, 1e-9)
        val maya = result.last()
        assertEquals(1, maya.comparedCount)
        assertEquals(7.0, maya.memberAverage, 1e-9)
        assertEquals(8.0, maya.providerAverage, 1e-9)
        assertEquals(-1.0, maya.delta, 1e-9)
    }

    @Test
    fun `monthly completions fill six months and group by media type`() {
        val now = Instant.parse("2026-06-15T12:00:00Z")
        val items = listOf(
            item(
                "book",
                mediaType = MediaType.BOOK,
                members = listOf(
                    member("alex", 8.0, completedAt = Instant.parse("2026-06-01T00:00:00Z")),
                    member("maya", 8.0, completedAt = Instant.parse("2026-05-20T00:00:00Z")),
                ),
            ),
            item(
                "movie",
                mediaType = MediaType.MOVIE,
                members = listOf(
                    member("alex", 8.0, completedAt = Instant.parse("2026-06-03T00:00:00Z")),
                    member("maya", 8.0, completedAt = null),
                ),
            ),
            item(
                "tv",
                mediaType = MediaType.TV,
                members = listOf(
                    member("alex", 8.0, completedAt = Instant.parse("2025-12-01T00:00:00Z")),
                ),
            ),
        )

        val months = ClubCharts.monthlyCompletions(items, now, months = 6, zone = ZoneOffset.UTC)

        assertEquals(6, months.size)
        assertEquals(YearMonth.of(2026, 1), months.first().yearMonth)
        assertEquals(YearMonth.of(2026, 6), months.last().yearMonth)
        assertEquals(1, months.last().bookCount)
        assertEquals(1, months.first { it.yearMonth == YearMonth.of(2026, 5) }.bookCount)
        assertEquals(2, months.sumOf { it.bookCount })
        assertEquals(1, months.last().movieCount)
        assertEquals(0, months.sumOf { it.tvCount })
    }

    @Test
    fun `rating dumbbells average by media type and top genres`() {
        val items = listOf(
            item("b1", provider = 8.0, genres = listOf("Fantasy", "Drama"), members = listOf(member("alex", 9.0))),
            item("b2", provider = 7.0, genres = listOf("Drama"), members = listOf(member("alex", 7.0))),
            item("m1", mediaType = MediaType.MOVIE, provider = 6.0, genres = listOf("Fantasy"), members = listOf(member("alex", 8.0))),
            item("m2", mediaType = MediaType.MOVIE, provider = null, genres = listOf("Comedy"), members = listOf(member("alex", 8.0))),
        )

        val rows = ClubCharts.ratingDumbbells(items, maxGenres = 2)

        assertEquals(listOf("Books", "Movies", "Drama", "Fantasy"), rows.map { it.label })
        val books = rows.first { it.label == "Books" }
        assertEquals(2, books.itemCount)
        assertEquals(7.5, books.providerAverage, 1e-9)
        assertEquals(8.0, books.clubAverage, 1e-9)
        val movies = rows.first { it.label == "Movies" }
        assertEquals(1, movies.itemCount)
        assertEquals(6.0, movies.providerAverage, 1e-9)
        assertEquals(8.0, movies.clubAverage, 1e-9)
    }
}
