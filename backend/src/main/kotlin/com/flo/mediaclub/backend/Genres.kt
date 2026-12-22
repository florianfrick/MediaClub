package com.flo.mediaclub.backend

/**
 * Shared normalization for metadata genres from all providers.
 * Trims whitespace, drops blanks, deduplicates case-insensitively while keeping
 * the first-seen spelling/order, and caps the result at [MAX_GENRES].
 */
object Genres {
    const val MAX_GENRES = 3

    fun normalize(values: List<String>): List<String> {
        val result = ArrayList<String>(MAX_GENRES)
        val seen = HashSet<String>()
        for (value in values) {
            val trimmed = value.trim()
            if (trimmed.isEmpty()) continue
            if (seen.add(trimmed.lowercase())) {
                result.add(trimmed)
                if (result.size == MAX_GENRES) break
            }
        }
        return result
    }
}
