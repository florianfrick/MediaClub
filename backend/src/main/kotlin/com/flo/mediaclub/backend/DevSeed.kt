package com.flo.mediaclub.backend

import com.flo.mediaclub.domain.ReadingActivity
import com.flo.mediaclub.domain.Membership
import com.flo.mediaclub.domain.MembershipStatus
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
    val SEED_MEMBER_KEYS = listOf("alex", "maya", "sam")

    /**
     * Parses the dev-only `DEV_SEED_MEMBER_IDS` value, a comma-separated list
     * of `<seedMemberKey>=<cognitoSubOrUserId>` pairs (for example
     * `alex=11111111-2222-3333-4444-555555555555,maya=...`). Used to map seeded
     * members onto configured Cognito test users for deployed smoke testing.
     */
    fun parseMemberIdMap(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        val result = mutableMapOf<String, String>()
        raw.split(',').forEach { entry ->
            val trimmed = entry.trim()
            if (trimmed.isEmpty()) return@forEach
            val separator = trimmed.indexOf('=')
            require(separator > 0 && separator < trimmed.length - 1) {
                "DEV_SEED_MEMBER_IDS entries must look like alex=<user-id>"
            }
            val key = trimmed.substring(0, separator).trim()
            val value = trimmed.substring(separator + 1).trim()
            require(key in SEED_MEMBER_KEYS) {
                "Unknown seeded member '$key'; expected one of $SEED_MEMBER_KEYS"
            }
            require(value.isNotEmpty()) { "Mapped user id for '$key' must not be blank" }
            require(result.put(key, value) == null) { "Duplicate mapping for '$key'" }
        }
        val mappedValues = result.values.toList()
        require(mappedValues.size == mappedValues.toSet().size) {
            "DEV_SEED_MEMBER_IDS must map members to distinct user ids"
        }
        return result
    }

    private fun chapterStarts(count: Int, pages: Int): List<Int> =
        List(count) { index -> 1 + (index * (pages - 1)) / count }

    fun seed(
        store: ClubStore,
        now: Instant,
        memberIdMap: Map<String, String> = emptyMap(),
    ) {
        val mapped = SEED_MEMBER_KEYS.associateWith { key ->
            memberIdMap[key]?.trim()?.takeIf { it.isNotEmpty() } ?: key
        }
        val distinctIds = mapped.values.toList()
        require(distinctIds.size == distinctIds.toSet().size) {
            "Seeded members must map to distinct user ids"
        }

        val alex = MemberRecord(
            mapped.getValue("alex"),
            "Alex",
            Membership(status = MembershipStatus.ACTIVE, lastWriteAt = now),
        )
        val maya = MemberRecord(
            mapped.getValue("maya"),
            "Maya",
            Membership(status = MembershipStatus.ACTIVE, lastWriteAt = now),
        )
        val sam = MemberRecord(
            mapped.getValue("sam"),
            "Sam",
            Membership(status = MembershipStatus.ACTIVE, lastWriteAt = now),
        )

        val books = listOf(
            BookRecord(
                id = "book-1",
                mediaId = "hardcover:seed-1",
                title = "The Left Hand of Darkness",
                authors = listOf("Ursula K. Le Guin"),
                totalPages = 304,
                totalChapters = 20,
                chapterStartPages = chapterStarts(20, 304),
                releaseYear = 1969,
                providerRatingTenths = 84,
                providerRatingCount = 4821,
                overview = "An envoy journeys to an icy world.",
                coverUrl = "https://covers.openlibrary.org/b/isbn/9780441478125-M.jpg",
                genres = listOf("Science Fiction", "Classic"),
                createdAt = now.minus(Duration.ofSeconds(3)),
            ),
            BookRecord(
                id = "book-2",
                mediaId = "hardcover:seed-2",
                title = "Piranesi",
                authors = listOf("Susanna Clarke"),
                totalPages = 272,
                totalChapters = 44,
                chapterStartPages = chapterStarts(44, 272),
                releaseYear = 2020,
                providerRatingTenths = 81,
                providerRatingCount = 3152,
                overview = "A man explores an infinite house of statues and tides.",
                coverUrl = "https://covers.openlibrary.org/b/isbn/9781635575637-M.jpg",
                genres = listOf("Fantasy", "Mystery"),
                createdAt = now.minus(Duration.ofSeconds(2)),
            ),
            BookRecord(
                id = "book-3",
                mediaId = "hardcover:seed-3",
                title = "Project Hail Mary",
                authors = listOf("Andy Weir"),
                totalPages = 496,
                totalChapters = 30,
                chapterStartPages = chapterStarts(30, 496),
                audioSeconds = 58253,
                releaseYear = 2021,
                providerRatingTenths = 90,
                providerRatingCount = 8940,
                overview = "A lone astronaut wakes up with amnesia.",
                coverUrl = "https://covers.openlibrary.org/b/isbn/9780593135204-M.jpg",
                genres = listOf("Science Fiction", "Adventure"),
                createdAt = now.minus(Duration.ofSeconds(1)),
            ),
        )

        val participations = listOf(
            ParticipationRecord(
                bookId = "book-1",
                memberId = mapped.getValue("alex"),
                participation = ReadingActivity.record(
                    Participation(progress = Progress.Tracked(ProgressMethod.PAGES, 152, 304)),
                    at = now.minus(Duration.ofDays(2)),
                ),
                version = 1,
            ),
            ParticipationRecord(
                bookId = "book-1",
                memberId = mapped.getValue("maya"),
                participation = ReadingActivity.record(
                    Participation(progress = Progress.Tracked(ProgressMethod.CHAPTERS, 5, 20)),
                    at = now.minus(Duration.ofDays(1)),
                ),
                version = 1,
            ),
            ParticipationRecord(
                bookId = "book-2",
                memberId = mapped.getValue("alex"),
                participation = ReadingActivity.record(
                    Participation(
                        progress = Progress.Tracked(ProgressMethod.PAGES, 272, 272),
                        completed = true,
                        completedAt = now.minus(Duration.ofDays(12)),
                    ),
                    at = now.minus(Duration.ofDays(12)),
                ),
                version = 1,
            ),
            ParticipationRecord(
                bookId = "book-2",
                memberId = mapped.getValue("maya"),
                participation = ReadingActivity.record(
                    Participation(progress = Progress.Tracked(ProgressMethod.PAGES, 204, 272)),
                    at = now.minus(Duration.ofDays(10)),
                ),
                version = 1,
            ),
            ParticipationRecord(
                bookId = "book-2",
                memberId = mapped.getValue("sam"),
                participation = ReadingActivity.record(
                    Participation(progress = Progress.Tracked(ProgressMethod.CHAPTERS, 40, 44)),
                    at = now.minus(Duration.ofDays(9)),
                ),
                version = 1,
            ),
            ParticipationRecord(
                bookId = "book-3",
                memberId = mapped.getValue("sam"),
                participation = ReadingActivity.record(
                    Participation(progress = Progress.Tracked(ProgressMethod.PAGES, 100, 496)),
                    at = now.minus(Duration.ofDays(3)),
                ),
                version = 1,
            ),
        )

        store.seedClub(
            club = ClubRecord(CLUB_ID, CLUB_NAME, ownerId = mapped.getValue("alex")),
            members = listOf(alex, maya, sam),
            books = books,
            participations = participations,
        )
    }
}
