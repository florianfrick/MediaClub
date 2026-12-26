package com.flo.mediaclub.data

import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.Rating

/**
 * How far a member-data action reaches. `CLUB` keeps the data in the personal
 * library but hides it from clubs; `PERSONAL` deletes the member's item row.
 */
enum class DataScope { CLUB, PERSONAL }

/**
 * The caller's member-owned data outside any club, served by the member-scoped
 * API routes.
 * This boundary is user-scoped, unlike [ClubRepository] which is club-scoped.
 * It exposes the same media tracking actions as a club library without any
 * club-only concepts (members, meetings, permissions, questions).
 */
interface PersonalLibraryRepository {
    val items: List<PersonalItem>
    val isLoading: Boolean
    val errorMessage: String?

    /** True only for the local dev-identity stub, so UI can label it as demo. */
    val isDemoSession: Boolean
        get() = false

    fun refresh()

    /** Searches Hardcover for books that can be added to the personal library. */
    fun searchBooks(query: String, onResult: (Result<List<BookCandidate>>) -> Unit) {
        onResult(Result.failure(UnsupportedOperationException("Not supported")))
    }

    /** Adds a Hardcover search result to the personal library by provider id. */
    fun addBook(
        hardcoverId: String,
        totalChapters: Int?,
        onResult: (Result<Unit>) -> Unit,
    ) {
        onResult(Result.failure(UnsupportedOperationException("Not supported")))
    }

    /** Searches TMDB for movies or TV shows that can be added to the personal library. */
    fun searchMedia(
        mediaType: MediaType,
        query: String,
        onResult: (Result<List<MediaCandidate>>) -> Unit,
    ) {
        onResult(Result.failure(UnsupportedOperationException("Not supported")))
    }

    /** Adds a TMDB search result to the personal library by media type and TMDB id. */
    fun addMedia(mediaType: MediaType, tmdbId: String, onResult: (Result<Unit>) -> Unit) {
        onResult(Result.failure(UnsupportedOperationException("Not supported")))
    }

    fun updateProgress(
        mediaId: String,
        progress: Progress,
        onResult: (Result<Unit>) -> Unit = {},
    ) {
        onResult(Result.failure(UnsupportedOperationException("Not supported")))
    }

    fun markComplete(mediaId: String, onResult: (Result<Unit>) -> Unit = {}) {
        onResult(Result.failure(UnsupportedOperationException("Not supported")))
    }

    /**
     * Sets or clears the member's rating. Rating an incomplete item completes it
     * first; the UI asks for confirmation before calling this.
     */
    fun setItemRating(
        mediaId: String,
        rating: Rating?,
        onResult: (Result<Unit>) -> Unit = {},
    ) {
        onResult(Result.failure(UnsupportedOperationException("Not supported")))
    }

    /**
     * Sets the member's like. Liking an incomplete item completes it first; the
     * UI asks for confirmation before calling this.
     */
    fun setItemLiked(
        mediaId: String,
        liked: Boolean,
        onResult: (Result<Unit>) -> Unit = {},
    ) {
        onResult(Result.failure(UnsupportedOperationException("Not supported")))
    }

    /**
     * Sets the member's watched state for a movie. Watched completes the movie;
     * unwatched clears the completion with its rating, like, and answers.
     */
    fun setMovieWatched(
        mediaId: String,
        watched: Boolean,
        onResult: (Result<Unit>) -> Unit = {},
    ) {
        onResult(Result.failure(UnsupportedOperationException("Not supported")))
    }

    fun setMovieLiked(
        mediaId: String,
        liked: Boolean,
        onResult: (Result<Unit>) -> Unit = {},
    ) {
        onResult(Result.failure(UnsupportedOperationException("Not supported")))
    }

    fun setHidden(
        mediaId: String,
        hidden: Boolean,
        onResult: (Result<Unit>) -> Unit = {},
    ) {
        onResult(Result.failure(UnsupportedOperationException("Not supported")))
    }

    fun setSkipped(
        mediaId: String,
        skipped: Boolean,
        onResult: (Result<Unit>) -> Unit = {},
    ) {
        onResult(Result.failure(UnsupportedOperationException("Not supported")))
    }

    fun revokeItem(
        mediaId: String,
        scope: DataScope,
        onResult: (Result<Unit>) -> Unit = {},
    )

    /** Deliberately re-shares an item after a club-view revocation. */
    fun shareItem(mediaId: String, onResult: (Result<Unit>) -> Unit = {})

    fun clearAll(scope: DataScope, onResult: (Result<Unit>) -> Unit = {})
}
