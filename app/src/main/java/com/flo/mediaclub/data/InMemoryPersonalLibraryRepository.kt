package com.flo.mediaclub.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.flo.mediaclub.domain.Completion
import com.flo.mediaclub.domain.ItemShare
import com.flo.mediaclub.domain.ItemSharing
import com.flo.mediaclub.domain.ItemVisibility
import com.flo.mediaclub.domain.Likes
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.MediaTypes
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.PersonalLibrary
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import com.flo.mediaclub.domain.ProgressRules
import com.flo.mediaclub.domain.Questions
import com.flo.mediaclub.domain.Rating
import com.flo.mediaclub.domain.Ratings
import com.flo.mediaclub.domain.ReadingActivity
import java.time.Duration
import java.time.Instant

/**
 * In-memory [PersonalLibraryRepository] for previews and tests. It applies the
 * same domain rules as the backend: one row per canonical media id, revocation
 * hidden from clubs but retained personally, and deliberate re-share.
 */
class InMemoryPersonalLibraryRepository(
    initialItems: List<PersonalItem> = emptyList(),
    private val clock: () -> Instant = { Instant.now() },
) : PersonalLibraryRepository {
    override var items by mutableStateOf(
        PersonalLibrary.visible(initialItems) { it.participation },
    )
        private set

    override val isLoading: Boolean
        get() = false

    override var errorMessage by mutableStateOf<String?>(null)
        private set

    override fun refresh() = Unit

    override fun searchBooks(query: String, onResult: (Result<List<BookCandidate>>) -> Unit) {
        val needle = query.trim()
        if (needle.isEmpty()) {
            onResult(Result.failure(IllegalArgumentException("Query is required")))
            return
        }
        val matches = catalog.filter { candidate ->
            candidate.title.contains(needle, ignoreCase = true) ||
                candidate.authors.any { it.contains(needle, ignoreCase = true) }
        }
        onResult(Result.success(matches))
    }

    override fun addBook(
        hardcoverId: String,
        totalChapters: Int?,
        onResult: (Result<Unit>) -> Unit,
    ) {
        val trimmed = hardcoverId.trim()
        if (trimmed.isEmpty()) {
            onResult(Result.failure(IllegalArgumentException("hardcoverId is required")))
            return
        }
        if (totalChapters != null && totalChapters <= 0) {
            onResult(Result.failure(IllegalArgumentException("Total chapters must be positive")))
            return
        }
        val canonicalId = trimmed.toIntOrNull()?.toString() ?: trimmed
        val mediaId = MediaTypes.mediaId(MediaType.BOOK, canonicalId)
        if (items.any { it.mediaId == mediaId }) {
            onResult(Result.success(Unit))
            return
        }
        val candidate = catalog.firstOrNull { it.hardcoverId == canonicalId }
        if (candidate == null) {
            onResult(Result.failure(IllegalArgumentException("Book not found")))
            return
        }
        val now = clock()
        val resolvedChapters = totalChapters
        val startProgress = ProgressRules.initialProgress(
            mediaType = MediaType.BOOK,
            totalPages = candidate.totalPages,
            totalChapters = resolvedChapters,
            audioSeconds = candidate.audioSeconds,
        )
        val item = PersonalItem(
            mediaId = mediaId,
            title = candidate.title,
            authors = candidate.authors,
            totalPages = candidate.totalPages,
            totalChapters = resolvedChapters,
            audioSeconds = candidate.audioSeconds,
            coverUrl = candidate.coverUrl,
            releaseYear = candidate.releaseYear,
            mediaType = MediaType.BOOK,
            providerRating = candidate.providerRating,
            providerRatingCount = candidate.providerRatingCount,
            createdAt = now,
            participation = ReadingActivity.record(
                Participation(progress = startProgress ?: Progress.Untracked),
                at = now,
            ),
        )
        items = PersonalLibrary.visible(items + item) { it.participation }
        onResult(Result.success(Unit))
    }

    override fun searchMedia(
        mediaType: MediaType,
        query: String,
        onResult: (Result<List<MediaCandidate>>) -> Unit,
    ) {
        if (mediaType == MediaType.BOOK) {
            onResult(Result.failure(IllegalArgumentException("mediaType must be MOVIE or TV")))
            return
        }
        val needle = query.trim()
        if (needle.isEmpty()) {
            onResult(Result.failure(IllegalArgumentException("Query is required")))
            return
        }
        val matches = mediaCatalog.filter { candidate ->
            candidate.mediaType == mediaType &&
                candidate.title.contains(needle, ignoreCase = true)
        }
        onResult(Result.success(matches))
    }

    override fun addMedia(
        mediaType: MediaType,
        tmdbId: String,
        onResult: (Result<Unit>) -> Unit,
    ) {
        if (mediaType == MediaType.BOOK) {
            onResult(Result.failure(IllegalArgumentException("mediaType must be MOVIE or TV")))
            return
        }
        val canonicalId = try {
            MediaTypes.normalizeProviderId(mediaType, tmdbId)
        } catch (e: IllegalArgumentException) {
            onResult(Result.failure(e))
            return
        }
        val mediaId = MediaTypes.mediaId(mediaType, canonicalId)
        if (items.any { it.mediaId == mediaId }) {
            onResult(Result.success(Unit))
            return
        }
        val candidate = mediaCatalog.firstOrNull {
            it.mediaType == mediaType && it.tmdbId == canonicalId
        }
        if (candidate == null) {
            onResult(Result.failure(IllegalArgumentException("Title not found")))
            return
        }
        val now = clock()
        val startProgress = ProgressRules.initialProgress(
            mediaType = mediaType,
            seasonEpisodeCounts = candidate.seasonEpisodeCounts,
            totalSeasons = candidate.totalSeasons,
            totalEpisodes = candidate.totalEpisodes,
        )
        val item = PersonalItem(
            mediaId = mediaId,
            title = candidate.title,
            authors = emptyList(),
            coverUrl = candidate.coverUrl,
            releaseYear = candidate.releaseYear,
            mediaType = mediaType,
            overview = candidate.overview,
            genres = candidate.genres,
            totalSeasons = candidate.totalSeasons,
            totalEpisodes = candidate.totalEpisodes,
            seasonEpisodeCounts = candidate.seasonEpisodeCounts,
            providerRating = candidate.providerRating,
            providerRatingCount = candidate.providerRatingCount,
            createdAt = now,
            participation = ReadingActivity.record(
                Participation(progress = startProgress ?: Progress.Untracked),
                at = now,
            ),
        )
        items = PersonalLibrary.visible(items + item) { it.participation }
        onResult(Result.success(Unit))
    }

    override fun updateProgress(
        mediaId: String,
        progress: Progress,
        onResult: (Result<Unit>) -> Unit,
    ) {
        updateItem(mediaId, onResult) { item ->
            val now = clock()
            val updated = if (progress is Progress.Untracked) {
                Completion.clearProgress(item.participation, now)
            } else {
                Completion.editProgress(item.participation, progress, now)
            }
            item.copy(participation = updated)
        }
    }

    override fun markComplete(mediaId: String, onResult: (Result<Unit>) -> Unit) {
        updateItem(mediaId, onResult) { item ->
            require(!item.participation.completed) { "Item is already completed" }
            item.copy(
                participation = Completion.markComplete(item.participation, clock()),
            )
        }
    }

    override fun setItemRating(
        mediaId: String,
        rating: Rating?,
        onResult: (Result<Unit>) -> Unit,
    ) {
        updateItem(mediaId, onResult) { item ->
            val now = clock()
            var participation = item.participation
            if (rating != null) {
                if (!participation.completed) {
                    participation = Completion.markComplete(participation, now)
                }
                participation = Ratings.set(participation, rating)
            } else if (participation.completed) {
                participation = Ratings.clear(participation)
            }
            item.copy(participation = participation)
        }
    }

    override fun setItemLiked(
        mediaId: String,
        liked: Boolean,
        onResult: (Result<Unit>) -> Unit,
    ) {
        updateItem(mediaId, onResult) { item ->
            val now = clock()
            var participation = item.participation
            if (!participation.completed) {
                participation = Completion.markComplete(participation, now)
            }
            item.copy(participation = Likes.set(participation, liked))
        }
    }

    override fun setMovieWatched(
        mediaId: String,
        watched: Boolean,
        onResult: (Result<Unit>) -> Unit,
    ) {
        updateItem(mediaId, onResult) { item ->
            val now = clock()
            val current = item.participation
            val updated = if (watched) {
                if (current.completed) current else Completion.markComplete(current, now)
            } else {
                Completion.editProgress(
                    current,
                    Progress.Tracked(ProgressMethod.WATCHED, current = 0, total = 1),
                    now,
                )
            }
            item.copy(participation = updated)
        }
    }

    override fun setMovieLiked(
        mediaId: String,
        liked: Boolean,
        onResult: (Result<Unit>) -> Unit,
    ) {
        setItemLiked(mediaId, liked, onResult)
    }

    override fun setHidden(
        mediaId: String,
        hidden: Boolean,
        onResult: (Result<Unit>) -> Unit,
    ) {
        updateItem(mediaId, onResult) { item ->
            item.copy(participation = ItemVisibility.setHidden(item.participation, hidden))
        }
    }

    override fun setSkipped(
        mediaId: String,
        skipped: Boolean,
        onResult: (Result<Unit>) -> Unit,
    ) {
        updateItem(mediaId, onResult) { item ->
            require(ItemVisibility.allowsSkip(item.mediaType)) { "Movies cannot be skipped" }
            require(!(skipped && item.participation.completed)) {
                "Completed items cannot be marked as intending to skip"
            }
            item.copy(
                participation = ItemVisibility.setSkipped(item.participation, skipped),
            )
        }
    }

    override fun revokeItem(
        mediaId: String,
        scope: DataScope,
        onResult: (Result<Unit>) -> Unit,
    ) {
        if (items.none { it.mediaId == mediaId }) {
            onResult(Result.failure(NoSuchElementException("Item not found")))
            return
        }
        val now = clock()
        items = when (scope) {
            DataScope.CLUB -> items.map { item ->
                if (item.mediaId != mediaId) {
                    item
                } else {
                    val share = ItemShare(clubHiddenAt = item.clubRevokedAt)
                    item.copy(
                        clubRevokedAt = ItemSharing.revokeFromClub(share, now).clubHiddenAt,
                    )
                }
            }
            DataScope.PERSONAL -> items.filterNot { it.mediaId == mediaId }
        }
        onResult(Result.success(Unit))
    }

    override fun shareItem(mediaId: String, onResult: (Result<Unit>) -> Unit) {
        if (items.none { it.mediaId == mediaId }) {
            onResult(Result.failure(NoSuchElementException("Item not found")))
            return
        }
        items = items.map { item ->
            if (item.mediaId != mediaId) {
                item
            } else {
                val share = ItemShare(clubHiddenAt = item.clubRevokedAt)
                item.copy(clubRevokedAt = ItemSharing.shareAgain(share).clubHiddenAt)
            }
        }
        onResult(Result.success(Unit))
    }

    override fun clearAll(scope: DataScope, onResult: (Result<Unit>) -> Unit) {
        val now = clock()
        items = when (scope) {
            DataScope.CLUB -> items.map { item ->
                val share = ItemShare(clubHiddenAt = item.clubRevokedAt)
                item.copy(clubRevokedAt = ItemSharing.revokeFromClub(share, now).clubHiddenAt)
            }
            DataScope.PERSONAL -> emptyList()
        }
        onResult(Result.success(Unit))
    }

    private fun updateItem(
        mediaId: String,
        onResult: (Result<Unit>) -> Unit,
        transform: (PersonalItem) -> PersonalItem,
    ) {
        val item = items.firstOrNull { it.mediaId == mediaId }
        if (item == null) {
            onResult(Result.failure(IllegalArgumentException("Item not found")))
            return
        }
        val updated = try {
            transform(item)
        } catch (e: IllegalArgumentException) {
            onResult(Result.failure(e))
            return
        }
        items = PersonalLibrary.visible(
            items.map { if (it.mediaId == mediaId) updated else it },
        ) { it.participation }
        onResult(Result.success(Unit))
    }

    companion object {
        private val catalog = listOf(
            BookCandidate(
                hardcoverId = "2767052",
                title = "The Hunger Games",
                authors = listOf("Suzanne Collins"),
                totalPages = 374,
                audioSeconds = 40020,
                releaseYear = 2008,
                providerRating = 8.4,
                providerRatingCount = 69000,
            ),
            BookCandidate(
                hardcoverId = "44767458",
                title = "Dune",
                authors = listOf("Frank Herbert"),
                totalPages = 412,
                audioSeconds = 75600,
                releaseYear = 1965,
                providerRating = 8.4,
                providerRatingCount = 12345,
            ),
            BookCandidate(
                hardcoverId = "30183",
                title = "The Left Hand of Darkness",
                authors = listOf("Ursula K. Le Guin"),
                totalPages = 304,
                releaseYear = 1969,
                providerRating = 8.4,
                providerRatingCount = 4821,
            ),
        )

        private val mediaCatalog = listOf(
            MediaCandidate(
                tmdbId = "550",
                mediaType = MediaType.MOVIE,
                title = "Fight Club",
                overview = "A ticking-time-bomb insomniac and a slippery soap salesman.",
                releaseYear = 1999,
                genres = listOf("Drama"),
                providerRating = 8.4,
                providerRatingCount = 30000,
            ),
            MediaCandidate(
                tmdbId = "1396",
                mediaType = MediaType.TV,
                title = "Breaking Bad",
                overview = "A chemistry teacher turned methamphetamine manufacturer.",
                releaseYear = 2008,
                genres = listOf("Drama", "Crime"),
                totalSeasons = 5,
                totalEpisodes = 62,
                seasonEpisodeCounts = listOf(7, 13, 13, 13, 16),
                providerRating = 9.5,
                providerRatingCount = 15000,
            ),
        )

        /** Mirrors the club preview so the personal view shows the same member data. */
        fun seeded(now: Instant = Instant.now()): InMemoryPersonalLibraryRepository =
            InMemoryPersonalLibraryRepository(
                initialItems = listOf(
                    PersonalItem(
                        mediaId = "hardcover:30183",
                        title = "The Left Hand of Darkness",
                        authors = listOf("Ursula K. Le Guin"),
                        totalPages = 304,
                        releaseYear = 1969,
                        providerRating = 8.4,
                        providerRatingCount = 4821,
                        createdAt = now.minus(Duration.ofDays(5)),
                        participation = Participation(
                            progress = Progress.Tracked(ProgressMethod.PAGES, 152, 304),
                            lastReadingActivityAt = now.minus(Duration.ofDays(2)),
                        ),
                    ),
                    PersonalItem(
                        mediaId = "hardcover:1",
                        title = "Piranesi",
                        authors = listOf("Susanna Clarke"),
                        totalPages = 272,
                        releaseYear = 2020,
                        providerRating = 8.1,
                        providerRatingCount = 3152,
                        createdAt = now.minus(Duration.ofDays(20)),
                        participation = Participation(
                            progress = Progress.Tracked(ProgressMethod.PAGES, 272, 272),
                            completed = true,
                            completedAt = now.minus(Duration.ofDays(12)),
                            lastReadingActivityAt = now.minus(Duration.ofDays(12)),
                            rating = Rating.of(8.5),
                            liked = true,
                            answers = mapOf(Questions.DEFAULT_QUESTION_ID to "Beautiful and strange."),
                        ),
                    ),
                    PersonalItem(
                        mediaId = "hardcover:44767458",
                        title = "Dune",
                        authors = listOf("Frank Herbert"),
                        totalPages = 412,
                        releaseYear = 1965,
                        mediaType = MediaType.BOOK,
                        providerRating = 8.4,
                        providerRatingCount = 12345,
                        createdAt = now.minus(Duration.ofDays(70)),
                        participation = Participation(
                            completed = true,
                            completedAt = now.minus(Duration.ofDays(60)),
                            lastReadingActivityAt = now.minus(Duration.ofDays(60)),
                            rating = Rating.of(9.0),
                        ),
                        clubRevokedAt = now.minus(Duration.ofDays(1)),
                    ),
                ),
                clock = { now },
            )
    }
}
