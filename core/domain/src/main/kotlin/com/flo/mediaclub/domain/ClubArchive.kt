package com.flo.mediaclub.domain

/**
 * Club Library browsing rules: media-type sections, member and search
 * filters, and sorting. See `docs/decisions/0034-club-archive-filters-sorts.md`.
 */
enum class ArchiveSort { RECENT_ACTIVITY, TITLE }

data class ArchiveQuery(
    /** Null means all media types, shown as separate sections. */
    val mediaType: MediaType? = null,
    /** Null means all members; otherwise items where this member shares data. */
    val memberId: String? = null,
    val search: String = "",
    val sort: ArchiveSort = ArchiveSort.RECENT_ACTIVITY,
) {
    val isDefault: Boolean
        get() = mediaType == null && memberId == null && search.isBlank() &&
            sort == ArchiveSort.RECENT_ACTIVITY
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
     * is set only that section is returned.
     */
    fun <T> sections(
        items: List<T>,
        query: ArchiveQuery,
        idOf: (T) -> String,
        mediaTypeOf: (T) -> MediaType,
        titleOf: (T) -> String,
        authorsOf: (T) -> List<String> = { emptyList() },
        activityOf: (T) -> ItemActivity,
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
                .let { sort(it, query.sort, idOf, titleOf, activityOf) }
            if (sectionItems.isEmpty()) null else ArchiveSection(type, sectionItems)
        }
    }

    fun matchesSearch(title: String, authors: List<String>, query: String): Boolean {
        val needle = query.trim()
        if (needle.isEmpty()) return true
        return title.contains(needle, ignoreCase = true) ||
            authors.any { it.contains(needle, ignoreCase = true) }
    }

    fun <T> sort(
        items: List<T>,
        sort: ArchiveSort,
        idOf: (T) -> String,
        titleOf: (T) -> String,
        activityOf: (T) -> ItemActivity,
    ): List<T> = when (sort) {
        ArchiveSort.RECENT_ACTIVITY -> items.sortedWith(
            compareByDescending<T> { activityOf(it).lastActivityAt }
                .thenBy { titleOf(it).lowercase() }
                .thenBy { idOf(it) },
        )
        ArchiveSort.TITLE -> items.sortedWith(
            compareBy<T> { titleOf(it).lowercase() }
                .thenBy { idOf(it) },
        )
    }
}
