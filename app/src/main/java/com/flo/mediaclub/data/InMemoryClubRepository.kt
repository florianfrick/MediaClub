package com.flo.mediaclub.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.flo.mediaclub.domain.ActivityWindow
import com.flo.mediaclub.domain.Completion
import com.flo.mediaclub.domain.ItemActivity
import com.flo.mediaclub.domain.ItemVisibility
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import com.flo.mediaclub.domain.Rating
import com.flo.mediaclub.domain.Ratings
import java.time.Duration
import java.time.Instant

/**
 * In-memory club store for previews and tests. It holds no backend or
 * persistence; every write goes through the shared :core:domain rules.
 */
class InMemoryClubRepository(
    initialMembers: List<Member>,
    initialBooks: List<ClubBook>,
    override val currentMemberId: String,
) : ClubRepository {
    override var members by mutableStateOf(initialMembers)
        private set

    override var books by mutableStateOf(initialBooks)
        private set

    override val isLoading: Boolean
        get() = false

    override val errorMessage: String?
        get() = null

    override val currentMember: Member
        get() = members.first { it.id == currentMemberId }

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
        val id = "book-hardcover-$canonicalId"
        if (books.any { it.id == id }) {
            onResult(Result.success(Unit))
            return
        }
        val candidate = catalog.firstOrNull { it.hardcoverId == canonicalId }
        if (candidate == null) {
            onResult(Result.failure(IllegalArgumentException("Book not found")))
            return
        }
        val book = ClubBook(
            id = id,
            title = candidate.title,
            authors = candidate.authors,
            totalPages = candidate.totalPages,
            totalChapters = totalChapters,
            audioSeconds = candidate.audioSeconds,
            coverUrl = candidate.coverUrl,
            releaseYear = candidate.releaseYear,
            activity = ItemActivity(lastActivityAt = Instant.now()),
        )
        books = books + book
        onResult(Result.success(Unit))
    }

    override fun updateProgress(bookId: String, progress: Progress) {
        val now = Instant.now()
        updateCurrentMember(bookId, now) { participation ->
            Completion.editProgress(participation, progress)
        }
    }

    override fun markComplete(bookId: String) {
        val now = Instant.now()
        updateCurrentMember(bookId, now) { participation ->
            Completion.markComplete(participation, now)
        }
    }

    override fun setRating(bookId: String, rating: Rating?) {
        val now = Instant.now()
        updateCurrentMember(bookId, now) { participation ->
            if (!participation.completed) {
                participation
            } else if (rating == null) {
                Ratings.clear(participation)
            } else {
                Ratings.set(participation, rating)
            }
        }
    }

    override fun setHidden(bookId: String, hidden: Boolean) {
        updateCurrentMember(bookId, now = null) { participation ->
            ItemVisibility.setHidden(participation, hidden)
        }
    }

    override fun setSkipped(bookId: String, skipped: Boolean) {
        updateCurrentMember(bookId, now = null) { participation ->
            ItemVisibility.setSkipped(participation, skipped)
        }
    }

    override fun createInvite(onResult: (Result<InviteInfo>) -> Unit) {
        val code = "ABCD2345"
        onResult(
            Result.success(
                InviteInfo(
                    code = code,
                    link = "com.flo.mediaclub://join?code=$code",
                    expiresAt = Instant.now().plus(Duration.ofDays(14)).toString(),
                ),
            ),
        )
    }

    override fun leaveClub(onResult: (Result<Unit>) -> Unit) {
        onResult(Result.success(Unit))
    }

    private fun updateCurrentMember(
        bookId: String,
        now: Instant?,
        transform: (Participation) -> Participation,
    ) {
        books = books.map { book ->
            if (book.id != bookId) {
                book
            } else {
                val updated = transform(book.participationOf(currentMemberId))
                book.copy(
                    participation = book.participation + (currentMemberId to updated),
                    activity = if (now != null) book.activity.refreshed(now) else book.activity,
                )
            }
        }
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
            ),
            BookCandidate(
                hardcoverId = "44767458",
                title = "Dune",
                authors = listOf("Frank Herbert"),
                totalPages = 412,
                audioSeconds = 75600,
                releaseYear = 1965,
            ),
            BookCandidate(
                hardcoverId = "30183",
                title = "The Left Hand of Darkness",
                authors = listOf("Ursula K. Le Guin"),
                totalPages = 304,
                releaseYear = 1969,
            ),
        )

        fun seeded(now: Instant = Instant.now()): InMemoryClubRepository {
            val alex = Member("alex", "Alex")
            val maya = Member("maya", "Maya")
            val sam = Member("sam", "Sam")

            val books = listOf(
                ClubBook(
                    id = "book-1",
                    title = "The Left Hand of Darkness",
                    authors = listOf("Ursula K. Le Guin"),
                    totalPages = 304,
                    totalChapters = 20,
                    releaseYear = 1969,
                    activity = ItemActivity(lastActivityAt = now.minus(Duration.ofDays(2))),
                    participation = mapOf(
                        alex.id to Participation(
                            progress = Progress.Tracked(ProgressMethod.PAGES, 152, 304),
                        ),
                        maya.id to Participation(
                            progress = Progress.Tracked(ProgressMethod.CHAPTERS, 5, 20),
                        ),
                    ),
                ),
                ClubBook(
                    id = "book-2",
                    title = "Piranesi",
                    authors = listOf("Susanna Clarke"),
                    totalPages = 272,
                    totalChapters = 44,
                    releaseYear = 2020,
                    activity = ItemActivity(
                        lastActivityAt = now.minus(Duration.ofDays(10)),
                        window = ActivityWindow.AFTER_ACTIVITY,
                    ),
                    participation = mapOf(
                        alex.id to Participation(
                            progress = Progress.Tracked(ProgressMethod.PAGES, 272, 272),
                            completed = true,
                            hasCompletedBefore = true,
                            completionDates = listOf(now.minus(Duration.ofDays(12))),
                        ),
                        maya.id to Participation(
                            progress = Progress.Tracked(ProgressMethod.PAGES, 204, 272),
                        ),
                        sam.id to Participation(
                            progress = Progress.Tracked(ProgressMethod.CHAPTERS, 40, 44),
                        ),
                    ),
                ),
                ClubBook(
                    id = "book-3",
                    title = "Project Hail Mary",
                    authors = listOf("Andy Weir"),
                    totalPages = 496,
                    totalChapters = 30,
                    audioSeconds = 58253,
                    releaseYear = 2021,
                    activity = ItemActivity(
                        lastActivityAt = now.minus(Duration.ofDays(3)),
                        window = ActivityWindow.AFTER_ACTIVITY,
                    ),
                    participation = mapOf(
                        sam.id to Participation(
                            progress = Progress.Tracked(ProgressMethod.PAGES, 100, 496),
                        ),
                    ),
                ),
            )

            return InMemoryClubRepository(
                initialMembers = listOf(alex, maya, sam),
                initialBooks = books,
                currentMemberId = alex.id,
            )
        }
    }
}
