package com.flo.mediaclub.domain

import kotlin.math.roundToInt

/** How a member measures progress. Each member picks their own method per item. */
enum class ProgressMethod { PAGES, CHAPTERS, AUDIO_POSITION, WATCHED, SEASON_EPISODE }

/**
 * A member's position through one item, in that member's own units.
 *
 * Untracked progress is [Untracked], never a zero value: a member who does not
 * track progress is not "0% through", they simply have nothing to show.
 */
sealed interface Progress {
    data object Untracked : Progress

    data class Tracked(
        val method: ProgressMethod,
        val current: Int,
        val total: Int,
    ) : Progress {
        init {
            require(method != ProgressMethod.SEASON_EPISODE) {
                "Season/episode progress must use Progress.SeasonEpisode"
            }
            require(total > 0) { "total must be positive, was $total" }
            require(current >= 0) { "current must not be negative, was $current" }
            require(current <= total) { "current must not exceed total" }
            require(method != ProgressMethod.WATCHED || total == 1) {
                "Watched progress must have a total of 1"
            }
        }

        /** Rounded to a whole percent, the value other members see. */
        val percent: Int
            get() = ((current * 100.0) / total).roundToInt()
    }

    /**
     * Combined TV progress: a position in one season and episode, plus total
     * episode counts for every season (index 0 is season 1). Season 0/episode 0
     * is the real tracked 0% state. Percent is weighted by actual episode counts.
     */
    data class SeasonEpisode(
        val currentSeason: Int,
        val currentEpisode: Int,
        val seasonEpisodeCounts: List<Int>,
    ) : Progress {
        init {
            require(seasonEpisodeCounts.isNotEmpty()) { "At least one season is required" }
            require(seasonEpisodeCounts.all { it > 0 }) {
                "Season episode counts must be positive"
            }
            require(currentSeason in 0..seasonEpisodeCounts.size) {
                "Current season must be between 0 and ${seasonEpisodeCounts.size}"
            }
            if (currentSeason == 0) {
                require(currentEpisode == 0) {
                    "Current episode must be 0 when current season is 0"
                }
            } else {
                val episodes = seasonEpisodeCounts[currentSeason - 1]
                require(currentEpisode in 1..episodes) {
                    "Current episode must be between 1 and $episodes for season $currentSeason"
                }
            }
        }

        val totalSeasons: Int
            get() = seasonEpisodeCounts.size

        val totalEpisodes: Int
            get() = seasonEpisodeCounts.sum()

        val finalSeasonEpisodes: Int
            get() = seasonEpisodeCounts.last()

        /** Episodes watched before/including the current position. */
        val completedEpisodes: Int
            get() = if (currentSeason == 0) {
                0
            } else {
                seasonEpisodeCounts.take(currentSeason - 1).sum() + currentEpisode
            }

        /** Rounded to a whole percent, the value other members see. */
        val percent: Int
            get() = ((completedEpisodes * 100.0) / totalEpisodes).roundToInt()

        companion object {
            /**
             * Builds per-season episode counts for [totalSeasons] seasons summing
             * to [totalEpisodes]. [template] (for example TMDB metadata or an
             * existing progress row) is preserved when its shape matches; any
             * total difference is absorbed by the final season.
             */
            fun countsFor(
                totalSeasons: Int,
                totalEpisodes: Int,
                template: List<Int>? = null,
            ): List<Int> {
                require(totalSeasons > 0) { "Total seasons must be positive" }
                require(totalEpisodes >= totalSeasons) {
                    "Total episodes must be at least the number of seasons"
                }
                val base = template
                    ?.takeIf { it.size == totalSeasons && it.all { count -> count > 0 } }
                    ?.toMutableList()
                    ?: run {
                        val each = totalEpisodes / totalSeasons
                        val remainder = totalEpisodes % totalSeasons
                        MutableList(totalSeasons) { index ->
                            each + if (index < remainder) 1 else 0
                        }
                    }
                var difference = totalEpisodes - base.sum()
                if (difference > 0) {
                    base[base.lastIndex] += difference
                    difference = 0
                } else if (difference < 0) {
                    for (index in base.indices.reversed()) {
                        if (difference == 0) break
                        val reducible = base[index] - 1
                        if (reducible <= 0) continue
                        val cut = minOf(reducible, -difference)
                        base[index] -= cut
                        difference += cut
                    }
                }
                return base
            }
        }
    }
}

/** True when a tracked member has reached the last page, chapter, or episode. */
val Progress.isFull: Boolean
    get() = when (this) {
        Progress.Untracked -> false
        is Progress.Tracked -> current == total
        is Progress.SeasonEpisode ->
            currentSeason == totalSeasons && currentEpisode == finalSeasonEpisodes
    }

/** The same method and total, back at the beginning. Untracked stays untracked. */
fun Progress.restarted(): Progress = when (this) {
    Progress.Untracked -> Progress.Untracked
    is Progress.Tracked -> copy(current = 0)
    is Progress.SeasonEpisode -> copy(currentSeason = 0, currentEpisode = 0)
}

/** Jumped to the last page, chapter, or episode, keeping the member's totals. */
fun Progress.finished(): Progress = when (this) {
    Progress.Untracked -> Progress.Untracked
    is Progress.Tracked -> copy(current = total)
    is Progress.SeasonEpisode -> copy(
        currentSeason = totalSeasons,
        currentEpisode = finalSeasonEpisodes,
    )
}

/**
 * Roughly converts tracked progress to [targetMethod] using [targetTotal],
 * preserving the same completion fraction rounded to the nearest unit.
 * Returns null when [targetTotal] is missing or not positive.
 */
fun Progress.Tracked.convertedTo(
    targetMethod: ProgressMethod,
    targetTotal: Int?,
): Progress.Tracked? {
    if (targetTotal == null || targetTotal <= 0) return null
    val converted = ((current.toDouble() / total) * targetTotal)
        .roundToInt()
        .coerceIn(0, targetTotal)
    return Progress.Tracked(targetMethod, converted, targetTotal)
}

/**
 * Which progress methods belong to each media type. Books use pages, chapters,
 * or audio position (in seconds); movies are watched/unwatched (`WATCHED` 0/1),
 * and shows use one combined `SEASON_EPISODE` method.
 */
object ProgressRules {
    fun methodsFor(mediaType: MediaType): Set<ProgressMethod> = when (mediaType) {
        MediaType.BOOK -> setOf(
            ProgressMethod.PAGES,
            ProgressMethod.CHAPTERS,
            ProgressMethod.AUDIO_POSITION,
        )
        MediaType.MOVIE -> setOf(ProgressMethod.WATCHED)
        MediaType.TV -> setOf(ProgressMethod.SEASON_EPISODE)
    }

    fun allows(mediaType: MediaType, method: ProgressMethod): Boolean =
        method in methodsFor(mediaType)

    /**
     * Initial tracked progress for a freshly added item: movies start unwatched
     * (0/1), books use pages then chapters then audio when a positive metadata
     * total exists, and TV shows use combined season/episode counts from TMDB or
     * derived from total seasons/episodes. Returns null when no positive total is
     * known.
     */
    fun initialProgress(
        mediaType: MediaType,
        totalPages: Int? = null,
        totalChapters: Int? = null,
        audioSeconds: Int? = null,
        seasonEpisodeCounts: List<Int>? = null,
        totalSeasons: Int? = null,
        totalEpisodes: Int? = null,
    ): Progress? = when (mediaType) {
        MediaType.BOOK -> totalPages?.takeIf { it > 0 }?.let {
            Progress.Tracked(ProgressMethod.PAGES, 0, it)
        } ?: totalChapters?.takeIf { it > 0 }?.let {
            Progress.Tracked(ProgressMethod.CHAPTERS, 0, it)
        } ?: audioSeconds?.takeIf { it > 0 }?.let {
            Progress.Tracked(ProgressMethod.AUDIO_POSITION, 0, it)
        }
        MediaType.MOVIE -> Progress.Tracked(ProgressMethod.WATCHED, 0, 1)
        MediaType.TV -> {
            val counts = seasonEpisodeCounts
                ?.takeIf { list -> list.isNotEmpty() && list.all { it > 0 } }
                ?: totalSeasons?.takeIf { it > 0 }?.let { seasons ->
                    totalEpisodes?.takeIf { it >= seasons }?.let { episodes ->
                        runCatching {
                            Progress.SeasonEpisode.countsFor(seasons, episodes)
                        }.getOrNull()
                    }
                }
            counts?.let { Progress.SeasonEpisode(0, 0, it) }
        }
    }
}
