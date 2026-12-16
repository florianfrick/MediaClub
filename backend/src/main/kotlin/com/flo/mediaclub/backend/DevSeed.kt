package com.flo.mediaclub.backend

import com.flo.mediaclub.domain.ActivityWindow
import com.flo.mediaclub.domain.ItemActivity
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import java.time.Duration
import java.time.Instant

/** Dev-only seed for the `book-club` club, matching the app's former in-memory seed. */
object DevSeed {
    const val CLUB_ID = "book-club"
    const val CLUB_NAME = "Book Club"
    const val CURRENT_MEMBER_ID = "alex"

    fun seed(store: ClubStore, now: Instant) {
        val alex = MemberRecord("alex", "Alex")
        val maya = MemberRecord("maya", "Maya")
        val sam = MemberRecord("sam", "Sam")

        val books = listOf(
            BookRecord(
                id = "book-1",
                title = "The Left Hand of Darkness",
                author = "Ursula K. Le Guin",
                totalPages = 304,
                totalChapters = 20,
                activity = ItemActivity(lastActivityAt = now.minus(Duration.ofDays(2))),
                createdAt = now.minus(Duration.ofSeconds(3)),
            ),
            BookRecord(
                id = "book-2",
                title = "Piranesi",
                author = "Susanna Clarke",
                totalPages = 272,
                totalChapters = 44,
                activity = ItemActivity(
                    lastActivityAt = now.minus(Duration.ofDays(10)),
                    window = ActivityWindow.AFTER_ACTIVITY,
                ),
                createdAt = now.minus(Duration.ofSeconds(2)),
            ),
            BookRecord(
                id = "book-3",
                title = "Project Hail Mary",
                author = "Andy Weir",
                totalPages = 496,
                totalChapters = 30,
                activity = ItemActivity(
                    lastActivityAt = now.minus(Duration.ofDays(3)),
                    window = ActivityWindow.AFTER_ACTIVITY,
                ),
                createdAt = now.minus(Duration.ofSeconds(1)),
            ),
        )

        val participations = listOf(
            ParticipationRecord(
                bookId = "book-1",
                memberId = "alex",
                participation = Participation(
                    progress = Progress.Tracked(ProgressMethod.PAGES, 152, 304),
                ),
                version = 1,
            ),
            ParticipationRecord(
                bookId = "book-1",
                memberId = "maya",
                participation = Participation(
                    progress = Progress.Tracked(ProgressMethod.CHAPTERS, 5, 20),
                ),
                version = 1,
            ),
            ParticipationRecord(
                bookId = "book-2",
                memberId = "alex",
                participation = Participation(
                    progress = Progress.Tracked(ProgressMethod.PAGES, 272, 272),
                    completed = true,
                    hasCompletedBefore = true,
                    completionDates = listOf(now.minus(Duration.ofDays(12))),
                ),
                version = 1,
            ),
            ParticipationRecord(
                bookId = "book-2",
                memberId = "maya",
                participation = Participation(
                    progress = Progress.Tracked(ProgressMethod.PAGES, 204, 272),
                ),
                version = 1,
            ),
            ParticipationRecord(
                bookId = "book-2",
                memberId = "sam",
                participation = Participation(
                    progress = Progress.Tracked(ProgressMethod.CHAPTERS, 40, 44),
                ),
                version = 1,
            ),
            ParticipationRecord(
                bookId = "book-3",
                memberId = "sam",
                participation = Participation(
                    progress = Progress.Tracked(ProgressMethod.PAGES, 100, 496),
                ),
                version = 1,
            ),
        )

        store.seedClub(
            club = ClubRecord(CLUB_ID, CLUB_NAME),
            members = listOf(alex, maya, sam),
            books = books,
            participations = participations,
        )
    }
}
