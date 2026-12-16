package com.flo.mediaclub.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.flo.mediaclub.domain.ActivityWindow
import com.flo.mediaclub.domain.Completion
import com.flo.mediaclub.domain.ItemActivity
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import java.time.Duration
import java.time.Instant

data class Member(
    val id: String,
    val name: String,
)

/**
 * One book in the club library. The book and its activity window are
 * club-owned; [participation] is member-owned and keyed by member id. A missing
 * entry means that member has not tracked the book.
 */
data class ClubBook(
    val id: String,
    val title: String,
    val author: String,
    val totalPages: Int?,
    val totalChapters: Int?,
    val activity: ItemActivity,
    val participation: Map<String, Participation> = emptyMap(),
) {
    fun participationOf(memberId: String): Participation =
        participation[memberId] ?: Participation()

    /** The book's own total for [method], used as a default in the UI. */
    fun defaultTotal(method: ProgressMethod): Int? = when (method) {
        ProgressMethod.PAGES -> totalPages
        ProgressMethod.CHAPTERS -> totalChapters
    }
}

/**
 * In-memory club store for the books-only slice. It holds no backend or
 * persistence; every write goes through the shared :core:domain rules.
 */
class InMemoryClubRepository(
    initialMembers: List<Member>,
    initialBooks: List<ClubBook>,
    val currentMemberId: String,
) {
    var members by mutableStateOf(initialMembers)
        private set

    var books by mutableStateOf(initialBooks)
        private set

    private var nextBookNumber = initialBooks.size + 1

    val currentMember: Member
        get() = members.first { it.id == currentMemberId }

    fun addBook(
        title: String,
        author: String,
        totalPages: Int?,
        totalChapters: Int?,
        now: Instant = Instant.now(),
    ): ClubBook {
        val book = ClubBook(
            id = "book-${nextBookNumber++}",
            title = title.trim(),
            author = author.trim(),
            totalPages = totalPages,
            totalChapters = totalChapters,
            activity = ItemActivity(lastActivityAt = now),
        )
        books = books + book
        return book
    }

    fun updateProgress(
        bookId: String,
        progress: Progress,
        now: Instant = Instant.now(),
    ) {
        updateCurrentMember(bookId, now) { participation ->
            Completion.editProgress(participation, progress)
        }
    }

    fun markComplete(bookId: String, now: Instant = Instant.now()) {
        updateCurrentMember(bookId, now) { participation ->
            Completion.markComplete(participation, now)
        }
    }

    private fun updateCurrentMember(
        bookId: String,
        now: Instant,
        transform: (Participation) -> Participation,
    ) {
        books = books.map { book ->
            if (book.id != bookId) {
                book
            } else {
                val updated = transform(book.participationOf(currentMemberId))
                book.copy(
                    participation = book.participation + (currentMemberId to updated),
                    activity = book.activity.refreshed(now),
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
