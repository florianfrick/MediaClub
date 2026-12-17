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

    private var nextBookNumber = initialBooks.size + 1

    override val currentMember: Member
        get() = members.first { it.id == currentMemberId }

    override fun refresh() = Unit

    override fun addBook(
        title: String,
        author: String,
        totalPages: Int?,
        totalChapters: Int?,
    ) {
        val book = ClubBook(
            id = "book-${nextBookNumber++}",
            title = title.trim(),
            author = author.trim(),
            totalPages = totalPages,
            totalChapters = totalChapters,
            activity = ItemActivity(lastActivityAt = Instant.now()),
        )
        books = books + book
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
        fun seeded(now: Instant = Instant.now()): InMemoryClubRepository {
            val alex = Member("alex", "Alex")
            val maya = Member("maya", "Maya")
            val sam = Member("sam", "Sam")

            val books = listOf(
                ClubBook(
                    id = "book-1",
                    title = "The Left Hand of Darkness",
                    author = "Ursula K. Le Guin",
                    totalPages = 304,
                    totalChapters = 20,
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
                    author = "Susanna Clarke",
                    totalPages = 272,
                    totalChapters = 44,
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
                    author = "Andy Weir",
                    totalPages = 496,
                    totalChapters = 30,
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
