package com.flo.mediaclub.domain

import java.time.Instant
import java.time.ZoneOffset

/** Kinds of media a club can track. Books use Hardcover; movies and TV use TMDB. */
enum class MediaType { BOOK, MOVIE, TV }

/**
 * Canonical media identity rules shared by the backend and app.
 *
 * TMDB movie and TV id spaces overlap, so the media type is part of every
 * provider id, shared media id, and deterministic club item id. Book ids keep
 * the existing Hardcover forms. See `docs/decisions/0027-tmdb-movie-tv-metadata.md`.
 */
object MediaTypes {
    const val PROVIDER_HARDCOVER = "HARDCOVER"
    const val PROVIDER_TMDB_MOVIE = "TMDB_MOVIE"
    const val PROVIDER_TMDB_TV = "TMDB_TV"

    fun parse(raw: String?): MediaType? = when (raw?.trim()?.uppercase()) {
        "BOOK" -> MediaType.BOOK
        "MOVIE" -> MediaType.MOVIE
        "TV" -> MediaType.TV
        else -> null
    }

    fun provider(type: MediaType): String = when (type) {
        MediaType.BOOK -> PROVIDER_HARDCOVER
        MediaType.MOVIE -> PROVIDER_TMDB_MOVIE
        MediaType.TV -> PROVIDER_TMDB_TV
    }

    /** True for the two TMDB-backed media types. */
    fun isTmdb(type: MediaType): Boolean = type != MediaType.BOOK

    /**
     * Trims and validates a provider id. Hardcover ids keep their legacy
     * canonicalization (numeric ids lose leading zeros); TMDB ids must be
     * positive integers.
     */
    fun normalizeProviderId(type: MediaType, raw: String): String {
        val trimmed = raw.trim()
        require(trimmed.isNotEmpty()) { "Provider id is required" }
        if (type == MediaType.BOOK) {
            return trimmed.toIntOrNull()?.toString() ?: trimmed
        }
        val numeric = trimmed.toLongOrNull()
        require(numeric != null && numeric > 0 && numeric <= Int.MAX_VALUE) {
            "TMDB id must be a positive number"
        }
        return numeric.toString()
    }

    /** Shared catalogue id: `hardcover:<id>`, `tmdb_movie:<id>`, or `tmdb_tv:<id>`. */
    fun mediaId(type: MediaType, providerId: String): String =
        "${provider(type).lowercase()}:${normalizeProviderId(type, providerId)}"

    /** Deterministic club item id: `book-hardcover-<id>`, `movie-tmdb-<id>`, `tv-tmdb-<id>`. */
    fun itemId(type: MediaType, providerId: String): String = when (type) {
        MediaType.BOOK -> "book-hardcover-${normalizeProviderId(type, providerId)}"
        MediaType.MOVIE -> "movie-tmdb-${normalizeProviderId(type, providerId)}"
        MediaType.TV -> "tv-tmdb-${normalizeProviderId(type, providerId)}"
    }

    /** Recovers the media type from a deterministic club item id, or null if unknown. */
    fun typeOfItemId(itemId: String): MediaType? = when {
        itemId.startsWith("book-hardcover-") -> MediaType.BOOK
        itemId.startsWith("movie-tmdb-") -> MediaType.MOVIE
        itemId.startsWith("tv-tmdb-") -> MediaType.TV
        else -> null
    }
}

/**
 * TMDB's terms cap cached metadata at six months. Shared media rows carry
 * `fetchedAt`; a row at or past six months is stale and must be refetched.
 */
object MediaCache {
    const val MAX_AGE_MONTHS = 6

    fun expiresAt(fetchedAt: Instant): Instant =
        fetchedAt.atZone(ZoneOffset.UTC).plusMonths(MAX_AGE_MONTHS.toLong()).toInstant()

    fun isStale(fetchedAt: Instant, now: Instant): Boolean =
        !now.isBefore(expiresAt(fetchedAt))
}
