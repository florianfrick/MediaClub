package com.flo.mediaclub.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClubRatingComparisonTest {
    @Test
    fun `average rating is rounded half up to one decimal`() {
        assertEquals(Rating.of(8.5), ClubRatingComparison.averageRating(listOf(Rating.of(8.0), Rating.of(9.0))))
        // (8.0 + 8.5) / 2 = 8.25 -> 8.3
        assertEquals(Rating.of(8.3), ClubRatingComparison.averageRating(listOf(Rating.of(8.0), Rating.of(8.5))))
        // (8.0 + 8.0 + 8.1) / 3 = 8.033 -> 8.0
        assertEquals(
            Rating.of(8.0),
            ClubRatingComparison.averageRating(listOf(Rating.of(8.0), Rating.of(8.0), Rating.of(8.1))),
        )
        assertNull(ClubRatingComparison.averageRating(emptyList()))
    }

    @Test
    fun `only items with club and provider ratings become points`() {
        val items = listOf(
            ClubRatingItem(
                id = "book-2",
                title = "Piranesi",
                mediaType = MediaType.BOOK,
                providerRating = 8.1,
                providerRatingCount = 3152,
                memberRatings = listOf(
                    ClubMemberRating("alex", Rating.of(8.0)),
                    ClubMemberRating("maya", Rating.of(8.5)),
                ),
            ),
            ClubRatingItem(
                id = "movie-1",
                title = "Dune",
                mediaType = MediaType.MOVIE,
                providerRating = 8.0,
                providerRatingCount = 12000,
                memberRatings = listOf(ClubMemberRating("alex", Rating.of(9.0))),
            ),
            ClubRatingItem(
                id = "book-1",
                title = "The Left Hand of Darkness",
                mediaType = MediaType.BOOK,
                providerRating = null,
                providerRatingCount = null,
                memberRatings = listOf(ClubMemberRating("maya", Rating.of(7.0))),
            ),
            ClubRatingItem(
                id = "tv-1",
                title = "Breaking Bad",
                mediaType = MediaType.TV,
                providerRating = 9.2,
                providerRatingCount = 20000,
                memberRatings = emptyList(),
            ),
        )

        val result = ClubRatingComparison.compare(items)

        assertEquals(4, result.totalCount)
        assertEquals(2, result.comparableCount)
        assertEquals(2, result.excludedCount)
        assertEquals(1, result.withoutClubRatingCount)
        assertEquals(1, result.withoutProviderRatingCount)
        assertEquals(listOf("Dune", "Piranesi"), result.points.map { it.title })
        val piranesi = result.points.first { it.id == "book-2" }
        assertEquals(Rating.of(8.3), piranesi.clubAverage)
        assertEquals(2, piranesi.clubRatingCount)
        assertEquals(listOf("alex", "maya"), piranesi.memberRatings.map { it.memberId })
        assertEquals(8.1, piranesi.providerRating, 0.0)
        assertEquals(3152, piranesi.providerRatingCount)
    }

    @Test
    fun `media type and member filters restrict items without changing club average`() {
        val items = listOf(
            ClubRatingItem(
                id = "book-1",
                title = "Piranesi",
                mediaType = MediaType.BOOK,
                providerRating = 8.1,
                providerRatingCount = 3152,
                memberRatings = listOf(
                    ClubMemberRating("alex", Rating.of(8.0)),
                    ClubMemberRating("maya", Rating.of(8.5)),
                ),
            ),
            ClubRatingItem(
                id = "movie-1",
                title = "Dune",
                mediaType = MediaType.MOVIE,
                providerRating = 8.0,
                providerRatingCount = 12000,
                memberRatings = listOf(ClubMemberRating("maya", Rating.of(9.0))),
            ),
        )

        val movies = ClubRatingComparison.compare(items, ScoresQuery(mediaType = MediaType.MOVIE))
        assertEquals(1, movies.totalCount)
        assertEquals(listOf("Dune"), movies.points.map { it.title })

        val alexRated = ClubRatingComparison.compare(items, ScoresQuery(memberId = "alex"))
        assertEquals(1, alexRated.totalCount)
        assertEquals(listOf("Piranesi"), alexRated.points.map { it.title })
        val piranesi = alexRated.points.single()
        assertEquals(Rating.of(8.3), piranesi.clubAverage)
        assertEquals(2, piranesi.clubRatingCount)
        assertEquals(listOf("alex", "maya"), piranesi.memberRatings.map { it.memberId })

        val missingMember = ClubRatingComparison.compare(items, ScoresQuery(memberId = "sam"))
        assertEquals(0, missingMember.totalCount)
        assertTrue(missingMember.points.isEmpty())
    }

    @Test
    fun `invalid provider ratings are treated as missing`() {
        val result = ClubRatingComparison.compare(
            listOf(
                ClubRatingItem(
                    id = "book-1",
                    title = "Bad rating",
                    mediaType = MediaType.BOOK,
                    providerRating = 11.0,
                    providerRatingCount = 10,
                    memberRatings = listOf(ClubMemberRating("alex", Rating.of(8.0))),
                ),
                ClubRatingItem(
                    id = "book-2",
                    title = "Non-finite rating",
                    mediaType = MediaType.BOOK,
                    providerRating = Double.NaN,
                    providerRatingCount = 10,
                    memberRatings = listOf(ClubMemberRating("alex", Rating.of(8.0))),
                ),
            ),
        )
        assertTrue(result.points.isEmpty())
        assertEquals(2, result.withoutProviderRatingCount)
    }
}
