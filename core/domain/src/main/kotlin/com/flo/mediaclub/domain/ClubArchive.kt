package com.flo.mediaclub.domain

import java.time.Instant

/**
 * Club Library browsing rules: media-type sections, member and search
 * filters, and sorting. See `docs/DESIGN.md`.
 */
enum class ArchiveSort { TITLE_AZ, TITLE_ZA, NEWEST_FIRST, OLDEST_FIRST }

data class ArchiveQuery(
    /** Null means all media types, shown as separate sections. */
    val mediaType: MediaType? = null,
    /** Null means all members; otherwise items where this member shares data. */
    val memberId: String? = null,
    val search: String = "",
    val sort: ArchiveSort = ArchiveSort.NEWEST_FIRST,
) {
    val isDefault: Boolean
        get() = mediaType == null && memberId == null && search.isBlank() &&
            sort == ArchiveSort.NEWEST_FIRST
}

/** One media-type section of the Club Archive. Empty sections are not returned. */
data class ArchiveSection<T>(
    val mediaType: MediaType,
    val items: List<T>,
)

object ClubArchive {
    val sectionOrder: List<MediaType> = listOf(MediaType.BOOK, MediaType.MOVIE, MediaType.TV)

    /**
     * Applies the media-type, member, and search filters, splits into media-type
     * sections in [sectionOrder], and sorts each section. When [ArchiveQuery.mediaType]
     * is set only that section is returned. Newest/oldest sorting uses the most
     * recent member reading activity, falling back to the item's creation time.
     */
    fun <T> sections(
        items: List<T>,
        query: ArchiveQuery,
        idOf: (T) -> String,
        mediaTypeOf: (T) -> MediaType,
        titleOf: (T) -> String,
        authorsOf: (T) -> List<String> = { emptyList() },
        latestReadingActivityOf: (T) -> Instant?,
        createdAtOf: (T) -> Instant?,
        participationOf: (T, String) -> Participation,
    ): List<ArchiveSection<T>> {
        val needle = query.search.trim()
        val filtered = items.filter { item ->
            (query.mediaType == null || mediaTypeOf(item) == query.mediaType) &&
                (query.memberId == null ||
                    ItemSharing.hasSharedData(participationOf(item, query.memberId))) &&
                (needle.isEmpty() || matchesSearch(titleOf(item), authorsOf(item), needle))
        }
        val types = query.mediaType?.let(::listOf) ?: sectionOrder
        return types.mapNotNull { type ->
            val sectionItems = filtered
                .filter { mediaTypeOf(it) == type }
                .let {
                    sort(
                        it,
                        query.sort,
                        idOf,
                        titleOf,
                        latestReadingActivityOf,
                        createdAtOf,
                    )
                }
            if (sectionItems.isEmpty()) null else ArchiveSection(type, sectionItems)
        }
    }

    fun matchesSearch(title: String, authors: List<String>, query: String): Boolean {
        val needle = query.trim()
        if (needle.isEmpty()) return true
        return title.contains(needle, ignoreCase = true) ||
            authors.any { it.contains(needle, ignoreCase = true) }
    }

    /** Mean of club-visible progress percentages (completed = 100), rounded half-up, or null when none. */
    fun averageCompletionPercent(participations: List<Participation>): Int? {
        val percents = participations.mapNotNull { it.displayPercent }
        if (percents.isEmpty()) return null
        val sum = percents.sum()
        return ((sum * 2 + percents.size) / (percents.size * 2)).coerceIn(0, 100)
    }

    fun <T> sort(
        items: List<T>,
        sort: ArchiveSort,
        idOf: (T) -> String,
        titleOf: (T) -> String,
        latestReadingActivityOf: (T) -> Instant?,
        createdAtOf: (T) -> Instant?,
    ): List<T> {
        val recency: (T) -> Instant = { item ->
            latestReadingActivityOf(item) ?: createdAtOf(item) ?: Instant.EPOCH
        }
        return when (sort) {
            ArchiveSort.TITLE_AZ -> items.sortedWith(
                compareBy<T> { titleOf(it).lowercase() }
                    .thenBy { idOf(it) },
            )
            ArchiveSort.TITLE_ZA -> items.sortedWith(
                compareByDescending<T> { titleOf(it).lowercase() }
                    .thenBy { idOf(it) },
            )
            ArchiveSort.NEWEST_FIRST -> items.sortedWith(
                compareByDescending<T> { recency(it) }
                    .thenBy { titleOf(it).lowercase() }
                    .thenBy { idOf(it) },
            )
            ArchiveSort.OLDEST_FIRST -> items.sortedWith(
                compareBy<T> { recency(it) }
                    .thenBy { titleOf(it).lowercase() }
                    .thenBy { idOf(it) },
            )
        }
    }
}
