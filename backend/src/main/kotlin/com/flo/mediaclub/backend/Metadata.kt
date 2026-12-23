package com.flo.mediaclub.backend

import com.flo.mediaclub.domain.MediaType
import kotlin.math.roundToInt

/** Provider overall rating normalized to tenths on the shared 0.0-10.0 scale. */
data class MetadataRating(
    val tenths: Int,
    val count: Int,
) {
    val value: Double get() = tenths / 10.0
}

internal object MetadataRatings {
    /**
     * Normalizes a provider rating such as TMDB's 0-10 average or Hardcover's
     * 0-5 average to tenths on the 0-10 club scale. Missing, non-finite,
     * out-of-range, or zero-vote ratings are treated as absent.
     */
    fun normalize(value: Double?, count: Int?, maxValue: Double): MetadataRating? {
        if (value == null || count == null || count <= 0) return null
        if (!value.isFinite() || value < 0.0 || value > maxValue) return null
        val scaled = value * (10.0 / maxValue)
        val tenths = (scaled * 10.0).roundToInt().coerceIn(0, 100)
        return MetadataRating(tenths = tenths, count = count)
    }
}

/** A single Hardcover-backed title. Same shape for search candidates and add-by-id lookups. */
data class BookMetadata(
    val provider: String = MediaRecord.PROVIDER_HARDCOVER,
    val providerId: String,
    val title: String,
    val authors: List<String>,
    val totalPages: Int? = null,
    val audioSeconds: Int? = null,
    val coverUrl: String? = null,
    val releaseYear: Int? = null,
    val description: String? = null,
    val genres: List<String> = emptyList(),
    /** Provider overall rating normalized to 0-10 tenths, or null when unavailable. */
    val providerRatingTenths: Int? = null,
    val providerRatingCount: Int? = null,
    /** Preferred physical-edition ISBNs, used only for server-side chapter lookup. */
    val isbn13: String? = null,
    val isbn10: String? = null,
)

/**
 * External book metadata boundary. Kept injectable so API tests never call
 * Hardcover and the token never reaches a client.
 */
interface BookMetadataProvider {
    fun search(query: String): List<BookMetadata>

    fun fetchBook(providerId: String): BookMetadata?
}

/**
 * Best-effort chapter metadata for a book (chapter count and optional 1-based
 * start page per chapter). Missing data is represented by returning null; this
 * lookup never blocks or fails adding a book.
 */
data class ChapterMetadata(
    val totalChapters: Int? = null,
    val chapterStartPages: List<Int> = emptyList(),
)

/** External chapter metadata boundary, injectable so API tests avoid network calls. */
interface ChapterMetadataProvider {
    fun fetch(isbn13: String?, isbn10: String?, totalPages: Int?): ChapterMetadata?

    /**
     * Title/authors-aware lookup used when ISBN-only lookup cannot find chapter
     * metadata. Defaults to [fetch] so existing providers and test doubles stay
     * source-compatible.
     */
    fun fetch(
        isbn13: String?,
        isbn10: String?,
        totalPages: Int?,
        title: String?,
        authors: List<String>,
    ): ChapterMetadata? = fetch(isbn13, isbn10, totalPages)
}

class UnavailableChapterMetadataProvider : ChapterMetadataProvider {
    override fun fetch(isbn13: String?, isbn10: String?, totalPages: Int?): ChapterMetadata? = null
}

/** Upstream service is unreachable, rate-limited, timed out, or not configured (HTTP 503). */
class MetadataUnavailableException(message: String, cause: Throwable? = null) :
    RuntimeException(message, cause)

/** Upstream service answered with an invalid response or rejected credentials (HTTP 502). */
class MetadataUpstreamException(message: String, cause: Throwable? = null) :
    RuntimeException(message, cause)

class UnavailableBookMetadataProvider(
    private val message: String = "Hardcover metadata is not configured",
) : BookMetadataProvider {
    override fun search(query: String): List<BookMetadata> = throw MetadataUnavailableException(message)

    override fun fetchBook(providerId: String): BookMetadata = throw MetadataUnavailableException(message)
}

/** A single TMDB-backed movie or TV show. Same shape for search candidates and add-by-id lookups. */
data class MovieTvMetadata(
    val provider: String,
    val providerId: String,
    val mediaType: MediaType,
    val title: String,
    val overview: String? = null,
    val coverUrl: String? = null,
    val releaseYear: Int? = null,
    val totalSeasons: Int? = null,
    val totalEpisodes: Int? = null,
    val seasonEpisodeCounts: List<Int>? = null,
    val genres: List<String> = emptyList(),
    /** Provider overall rating normalized to 0-10 tenths, or null when unavailable. */
    val providerRatingTenths: Int? = null,
    val providerRatingCount: Int? = null,
)

/**
 * External movie/TV metadata boundary, mirroring [BookMetadataProvider]. Kept
 * injectable so API tests never call TMDB and the token never reaches a client.
 */
interface MovieTvMetadataProvider {
    fun search(query: String, mediaType: MediaType): List<MovieTvMetadata>

    fun fetch(mediaType: MediaType, providerId: String): MovieTvMetadata?
}

class UnavailableMovieTvMetadataProvider(
    private val message: String = "TMDB metadata is not configured",
) : MovieTvMetadataProvider {
    override fun search(query: String, mediaType: MediaType): List<MovieTvMetadata> =
        throw MetadataUnavailableException(message)

    override fun fetch(mediaType: MediaType, providerId: String): MovieTvMetadata =
        throw MetadataUnavailableException(message)
}
