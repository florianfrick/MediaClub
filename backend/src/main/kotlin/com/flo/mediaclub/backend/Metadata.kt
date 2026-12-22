package com.flo.mediaclub.backend

import com.flo.mediaclub.domain.MediaType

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
