package com.flo.mediaclub.domain

/**
 * Per-item ratings comparison for a club's Scores tab. Member ratings and
 * provider ratings are both on the shared 0.0-10.0 scale; provider values are
 * normalized by the backend before they reach the client.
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

/** One rating source that can be plotted on an axis of the Scores chart. */
sealed interface ScoreAxis {
    /** Provider overall rating ("General rating"). */
    data object ProviderRating : ScoreAxis

    /** Arithmetic mean of all club-visible member ratings. */
    data object ClubAverage : ScoreAxis

    /** A single member's club-visible rating. */
    data class MemberRating(val memberId: String) : ScoreAxis
}

data class RatingComparisonPoint(
    val id: String,
    val title: String,
    val mediaType: MediaType,
    /** Rating plotted on the X axis, on the 0.0-10.0 scale. */
    val x: Double,
    /** Rating plotted on the Y axis, on the 0.0-10.0 scale. */
    val y: Double,
    val clubAverage: Rating?,
    val clubRatingCount: Int,
    val providerRating: Double?,
    val providerRatingCount: Int?,
    val memberRatings: List<ClubMemberRating>,
)

data class RatingComparison(
    val totalCount: Int,
    val points: List<RatingComparisonPoint>,
    /** Items in the filtered set with no value for the X axis. */
    val withoutXRatingCount: Int,
    /** Items in the filtered set with no value for the Y axis. */
    val withoutYRatingCount: Int,
    val xAxis: ScoreAxis,
    val yAxis: ScoreAxis,
) {
    val comparableCount: Int get() = points.size
    val excludedCount: Int get() = totalCount - points.size
}

/**
 * Filters and axis selection for the Scores tab. A media type restricts items
 * to that type; a member shows only items that member rated with a
 * club-visible rating, while the club average still uses all member ratings for
 * the item. The X and Y axes can each be the provider rating, the club average,
 * or a specific member's rating; an item is plotted only when both chosen axes
 * have a rating for it.
 */
data class ScoresQuery(
    val mediaType: MediaType? = null,
    val memberId: String? = null,
    val xAxis: ScoreAxis = ScoreAxis.ClubAverage,
    val yAxis: ScoreAxis = ScoreAxis.ProviderRating,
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
        var withoutX = 0
        var withoutY = 0
        matched.forEach { item ->
            val ratings = item.memberRatings.map { it.rating }
            val average = averageRating(ratings)
            val provider = item.providerRating?.takeIf { it.isFinite() && it in 0.0..10.0 }
            val x = axisValue(item, query.xAxis, average, provider)
            val y = axisValue(item, query.yAxis, average, provider)
            if (x == null) withoutX++
            if (y == null) withoutY++
            if (x != null && y != null) {
                points += RatingComparisonPoint(
                    id = item.id,
                    title = item.title,
                    mediaType = item.mediaType,
                    x = x,
                    y = y,
                    clubAverage = average,
                    clubRatingCount = ratings.size,
                    providerRating = provider,
                    providerRatingCount = item.providerRatingCount?.takeIf { it > 0 },
                    memberRatings = item.memberRatings,
                )
            }
        }
        return RatingComparison(
            totalCount = matched.size,
            points = points.sortedWith(compareBy({ it.title.lowercase() }, { it.id })),
            withoutXRatingCount = withoutX,
            withoutYRatingCount = withoutY,
            xAxis = query.xAxis,
            yAxis = query.yAxis,
        )
    }

    private fun axisValue(
        item: ClubRatingItem,
        axis: ScoreAxis,
        clubAverage: Rating?,
        providerRating: Double?,
    ): Double? = when (axis) {
        ScoreAxis.ProviderRating -> providerRating
        ScoreAxis.ClubAverage -> clubAverage?.value
        is ScoreAxis.MemberRating ->
            item.memberRatings.firstOrNull { it.memberId == axis.memberId }?.rating?.value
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
