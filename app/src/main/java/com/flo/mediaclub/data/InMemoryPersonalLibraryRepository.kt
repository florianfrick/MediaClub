package com.flo.mediaclub.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.flo.mediaclub.domain.ItemShare
import com.flo.mediaclub.domain.ItemSharing
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.PersonalLibrary
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import com.flo.mediaclub.domain.Questions
import com.flo.mediaclub.domain.Rating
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

    companion object {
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
                        participation = Participation(
                            progress = Progress.Tracked(ProgressMethod.PAGES, 152, 304),
                        ),
                    ),
                    PersonalItem(
                        mediaId = "hardcover:1",
                        title = "Piranesi",
                        authors = listOf("Susanna Clarke"),
                        totalPages = 272,
                        releaseYear = 2020,
                        participation = Participation(
                            progress = Progress.Tracked(ProgressMethod.PAGES, 272, 272),
                            completed = true,
                            hasCompletedBefore = true,
                            rating = Rating.of(8.5),
                            liked = true,
                            answers = mapOf(Questions.DEFAULT_QUESTION_ID to "Beautiful and strange."),
                            completionDates = listOf(now.minus(Duration.ofDays(12))),
                        ),
                    ),
                    PersonalItem(
                        mediaId = "hardcover:44767458",
                        title = "Dune",
                        authors = listOf("Frank Herbert"),
                        totalPages = 412,
                        releaseYear = 1965,
                        mediaType = MediaType.BOOK,
                        participation = Participation(
                            completed = true,
                            hasCompletedBefore = true,
                            rating = Rating.of(9.0),
                            completionDates = listOf(now.minus(Duration.ofDays(60))),
                        ),
                        clubRevokedAt = now.minus(Duration.ofDays(1)),
                    ),
                ),
                clock = { now },
            )
    }
}
