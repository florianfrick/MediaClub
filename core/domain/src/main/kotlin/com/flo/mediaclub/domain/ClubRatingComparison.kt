package com.flo.mediaclub.domain

/**
 * Per-item ratings comparison for a club's Scores tab. Member ratings and
 * provider ratings are both shown on the shared 0.0-10.0 scale; provider
 * values are normalized by the backend before they reach the client.
 */
/** One member's club-visible rating for an item. */
data class ClubMemberRating(
    val memberId: String,
    val rating: Rating,
)

data class ClubRatingItem(
    val id: String,
    val title: String,
    val mediaType: MediaType,
    /** Provider overall rating on 0.0-10.0, or null when unavailable. */
    val providerRating: Double?,
    val providerRatingCount: Int?,
    /** Club-visible member ratings; unrated members are simply absent. */
    val memberRatings: List<ClubMemberRating>,
)

data class RatingComparisonPoint(
    val id: String,
    val title: String,
    val mediaType: MediaType,
    val clubAverage: Rating,
    val clubRatingCount: Int,
    val memberRatings: List<ClubMemberRating>,
    val providerRating: Double,
    val providerRatingCount: Int?,
)

data class RatingComparison(
    val totalCount: Int,
    val points: List<RatingComparisonPoint>,
    /** Items with at least one provider rating but no club-visible ratings. */
    val withoutClubRatingCount: Int,
    /** Items with club-visible ratings (or none) but no provider rating. */
    val withoutProviderRatingCount: Int,
) {
    val comparableCount: Int get() = points.size
    val excludedCount: Int get() = totalCount - points.size
}

/**
 * Filters for the Scores tab. A media type restricts items to that type; a
 * member shows only items that member rated with a club-visible rating, while
 * the club average still uses all member ratings for the item.
 */
data class ScoresQuery(
    val mediaType: MediaType? = null,
    val memberId: String? = null,
) {
    val isActive: Boolean get() = mediaType != null || memberId != null
}

object ClubRatingComparison {
    fun compare(
        items: List<ClubRatingItem>,
        query: ScoresQuery = ScoresQuery(),
    ): RatingComparison {
        val matched = items.filter { item ->
            (query.mediaType == null || item.mediaType == query.mediaType) &&
                (query.memberId == null ||
                    item.memberRatings.any { it.memberId == query.memberId })
        }
        val points = mutableListOf<RatingComparisonPoint>()
        var withoutClubRating = 0
        var withoutProviderRating = 0
        matched.forEach { item ->
            val ratings = item.memberRatings.map { it.rating }
            val average = averageRating(ratings)
            val provider = item.providerRating?.takeIf { it.isFinite() && it in 0.0..10.0 }
            if (provider == null) withoutProviderRating++
            if (average == null && provider != null) withoutClubRating++
            if (average != null && provider != null) {
                points += RatingComparisonPoint(
                    id = item.id,
                    title = item.title,
                    mediaType = item.mediaType,
                    clubAverage = average,
                    clubRatingCount = ratings.size,
                    memberRatings = item.memberRatings,
                    providerRating = provider,
                    providerRatingCount = item.providerRatingCount?.takeIf { it > 0 },
                )
            }
        }
        return RatingComparison(
            totalCount = matched.size,
            points = points.sortedWith(compareBy({ it.title.lowercase() }, { it.id })),
            withoutClubRatingCount = withoutClubRating,
            withoutProviderRatingCount = withoutProviderRating,
        )
    }

    /** Mean of [ratings] rounded half-up to one decimal, or null when there are none. */
    fun averageRating(ratings: List<Rating>): Rating? {
        if (ratings.isEmpty()) return null
        val sumTenths = ratings.sumOf { it.tenths }
        val averageTenths = ((sumTenths * 2 + ratings.size) / (ratings.size * 2))
            .coerceIn(0, 100)
        return Rating.fromTenths(averageTenths)
    }
}
