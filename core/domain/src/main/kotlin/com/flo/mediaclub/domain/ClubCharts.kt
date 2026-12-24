package com.flo.mediaclub.domain

import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.abs

/** One member's chart-relevant data for an item. */
data class ChartMemberData(
    val memberId: String,
    val rating: Rating? = null,
    val completed: Boolean = false,
    val completedAt: Instant? = null,
)

/** One club item with the data needed by the Charts tab. */
data class ChartItem(
    val id: String,
    val title: String,
    val mediaType: MediaType,
    val providerRating: Double?,
    val genres: List<String>,
    val memberData: List<ChartMemberData>,
)

data class MemberRatingSummary(
    val memberId: String,
    val ratedCount: Int,
    val averageRating: Double?,
)

data class MemberTastePair(
    val memberA: String,
    val memberB: String,
    val sharedCount: Int,
    /** Mean absolute rating gap over shared items, or null when they share none. */
    val averageGap: Double?,
)

data class MemberTasteMatrix(
    val summaries: List<MemberRatingSummary>,
    val pairs: List<MemberTastePair>,
)

data class ItemRatingSpread(
    val id: String,
    val title: String,
    val mediaType: MediaType,
    val averageRating: Double,
    val minRating: Double,
    val maxRating: Double,
    val spread: Double,
    val ratingCount: Int,
)

data class ClubPublicDivergence(
    val id: String,
    val title: String,
    val mediaType: MediaType,
    val clubAverage: Double,
    val providerRating: Double,
    /** Club average minus provider rating. */
    val delta: Double,
)

data class MemberPublicComparison(
    val memberId: String,
    val comparedCount: Int,
    val memberAverage: Double,
    val providerAverage: Double,
    /** Member average minus provider average over shared items. */
    val delta: Double,
)

data class MonthlyCompletion(
    val yearMonth: YearMonth,
    val bookCount: Int,
    val movieCount: Int,
    val tvCount: Int,
) {
    val totalCount: Int get() = bookCount + movieCount + tvCount
}

data class RatingDumbbellRow(
    val label: String,
    val itemCount: Int,
    val providerAverage: Double,
    val clubAverage: Double,
)

/** Pure aggregations for the Charts tab. */
object ClubCharts {
    fun tasteMatrix(items: List<ChartItem>, memberIds: List<String>): MemberTasteMatrix {
        val ids = memberIds.distinct()
        val ratingMaps = ids.associateWith { memberId ->
            items.mapNotNull { item ->
                item.memberData
                    .firstOrNull { it.memberId == memberId }
                    ?.rating
                    ?.let { item.id to it }
            }.toMap()
        }
        val summaries = ids.map { memberId ->
            val ratings = ratingMaps.getValue(memberId).values.toList()
            MemberRatingSummary(
                memberId = memberId,
                ratedCount = ratings.size,
                averageRating = ClubRatingComparison.averageRating(ratings)?.value,
            )
        }
        val pairs = mutableListOf<MemberTastePair>()
        for (i in ids.indices) {
            for (j in i + 1 until ids.size) {
                val a = ids[i]
                val b = ids[j]
                val aRatings = ratingMaps.getValue(a)
                val bRatings = ratingMaps.getValue(b)
                val sharedIds = aRatings.keys intersect bRatings.keys
                val gaps = sharedIds.map { id ->
                    abs(aRatings.getValue(id).tenths - bRatings.getValue(id).tenths) / 10.0
                }
                pairs += MemberTastePair(
                    memberA = a,
                    memberB = b,
                    sharedCount = sharedIds.size,
                    averageGap = gaps.takeIf { it.isNotEmpty() }?.average(),
                )
            }
        }
        return MemberTasteMatrix(summaries = summaries, pairs = pairs)
    }

    fun mostDivisive(items: List<ChartItem>, limit: Int = 8): List<ItemRatingSpread> =
        items.mapNotNull { item ->
            val ratings = item.memberData.mapNotNull { it.rating }
            if (ratings.size < 2) return@mapNotNull null
            val average = ClubRatingComparison.averageRating(ratings)?.value ?: return@mapNotNull null
            val min = ratings.minOf { it.tenths } / 10.0
            val max = ratings.maxOf { it.tenths } / 10.0
            ItemRatingSpread(
                id = item.id,
                title = item.title,
                mediaType = item.mediaType,
                averageRating = average,
                minRating = min,
                maxRating = max,
                spread = max - min,
                ratingCount = ratings.size,
            )
        }.sortedWith(
            compareByDescending<ItemRatingSpread> { it.spread }
                .thenByDescending { it.ratingCount }
                .thenBy { it.title.lowercase() }
                .thenBy { it.id },
        ).take(limit)

    fun clubVsProvider(items: List<ChartItem>): List<ClubPublicDivergence> =
        items.mapNotNull { item ->
            val provider = validProvider(item.providerRating) ?: return@mapNotNull null
            val club = ClubRatingComparison.averageRating(
                item.memberData.mapNotNull { it.rating },
            )?.value ?: return@mapNotNull null
            ClubPublicDivergence(
                id = item.id,
                title = item.title,
                mediaType = item.mediaType,
                clubAverage = club,
                providerRating = provider,
                delta = club - provider,
            )
        }.sortedWith(
            compareByDescending<ClubPublicDivergence> { it.delta }
                .thenBy { it.title.lowercase() }
                .thenBy { it.id },
        )

    fun memberVsPublic(items: List<ChartItem>, memberIds: List<String>): List<MemberPublicComparison> =
        memberIds.distinct().mapNotNull { memberId ->
            val pairs = items.mapNotNull { item ->
                val provider = validProvider(item.providerRating) ?: return@mapNotNull null
                val rating = item.memberData
                    .firstOrNull { it.memberId == memberId }
                    ?.rating
                    ?.value ?: return@mapNotNull null
                rating to provider
            }
            if (pairs.isEmpty()) return@mapNotNull null
            val memberAverage = pairs.map { it.first }.average()
            val providerAverage = pairs.map { it.second }.average()
            MemberPublicComparison(
                memberId = memberId,
                comparedCount = pairs.size,
                memberAverage = memberAverage,
                providerAverage = providerAverage,
                delta = memberAverage - providerAverage,
            )
        }.sortedWith(
            compareByDescending<MemberPublicComparison> { it.delta }
                .thenBy { it.memberId },
        )

    fun monthlyCompletions(
        items: List<ChartItem>,
        now: Instant,
        months: Int = 6,
        zone: ZoneId = ZoneOffset.UTC,
    ): List<MonthlyCompletion> {
        val count = months.coerceAtLeast(1)
        val endMonth = YearMonth.from(now.atZone(zone))
        val monthList = (count - 1 downTo 0).map { endMonth.minusMonths(it.toLong()) }
        val indexByMonth = monthList.withIndex().associate { it.value to it.index }
        val counts = Array(count) { IntArray(3) }
        items.forEach { item ->
            item.memberData.forEach { member ->
                val completedAt = member.completedAt ?: return@forEach
                if (!member.completed) return@forEach
                val month = YearMonth.from(completedAt.atZone(zone))
                val index = indexByMonth[month] ?: return@forEach
                when (item.mediaType) {
                    MediaType.BOOK -> counts[index][0]++
                    MediaType.MOVIE -> counts[index][1]++
                    MediaType.TV -> counts[index][2]++
                }
            }
        }
        return monthList.mapIndexed { index, month ->
            MonthlyCompletion(
                yearMonth = month,
                bookCount = counts[index][0],
                movieCount = counts[index][1],
                tvCount = counts[index][2],
            )
        }
    }

    fun ratingDumbbells(items: List<ChartItem>, maxGenres: Int = 5): List<RatingDumbbellRow> {
        val rated = items.mapNotNull { item ->
            val provider = validProvider(item.providerRating) ?: return@mapNotNull null
            val club = ClubRatingComparison.averageRating(
                item.memberData.mapNotNull { it.rating },
            )?.value ?: return@mapNotNull null
            Triple(item, provider, club)
        }
        if (rated.isEmpty()) return emptyList()
        val rows = mutableListOf<RatingDumbbellRow>()
        listOf(
            MediaType.BOOK to "Books",
            MediaType.MOVIE to "Movies",
            MediaType.TV to "TV shows",
        ).forEach { (type, label) ->
            val matching = rated.filter { it.first.mediaType == type }
            if (matching.isNotEmpty()) {
                rows += RatingDumbbellRow(
                    label = label,
                    itemCount = matching.size,
                    providerAverage = matching.map { it.second }.average(),
                    clubAverage = matching.map { it.third }.average(),
                )
            }
        }
        val genreGroups = mutableMapOf<String, MutableList<Triple<ChartItem, Double, Double>>>()
        rated.forEach { entry ->
            entry.first.genres
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinctBy { it.lowercase() }
                .forEach { genre ->
                    genreGroups.getOrPut(genre) { mutableListOf() }.add(entry)
                }
        }
        genreGroups.entries
            .sortedWith(compareByDescending<Map.Entry<String, MutableList<Triple<ChartItem, Double, Double>>>> { it.value.size }
                .thenBy { it.key.lowercase() })
            .take(maxGenres.coerceAtLeast(0))
            .forEach { (label, entries) ->
                rows += RatingDumbbellRow(
                    label = label,
                    itemCount = entries.size,
                    providerAverage = entries.map { it.second }.average(),
                    clubAverage = entries.map { it.third }.average(),
                )
            }
        return rows
    }

    private fun validProvider(value: Double?): Double? =
        value?.takeIf { it.isFinite() && it in 0.0..10.0 }
}
