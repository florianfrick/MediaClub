package com.flo.mediaclub.backend

import com.flo.mediaclub.domain.ItemActivity
import com.flo.mediaclub.domain.MembershipStatus
import com.flo.mediaclub.domain.Participation
import java.time.Instant

/** In-memory [ClubStore] mirroring the DynamoDB version/transaction semantics for tests. */
class InMemoryClubStore : ClubStore {
    private val lock = Any()
    private val clubs = mutableMapOf<String, ClubRecord>()
    private val members = mutableMapOf<String, MutableMap<String, MemberRecord>>()
    private val books = mutableMapOf<String, MutableMap<String, BookRecord>>()
    private val participations = mutableMapOf<String, MutableMap<Pair<String, String>, ParticipationRow>>()
    private val completionDates = mutableMapOf<String, MutableMap<Pair<String, String>, MutableList<Instant>>>()

    private data class ParticipationRow(
        val participation: Participation,
        val version: Int,
    )

    override fun loadClub(clubId: String): ClubRecords? = synchronized(lock) {
        val club = clubs[clubId] ?: return null
        val clubParticipations = participations[clubId].orEmpty()
        val clubCompletionDates = completionDates[clubId].orEmpty()
        ClubRecords(
            club = club,
            members = members[clubId].orEmpty().values.sortedBy { it.id },
            books = books[clubId].orEmpty().values
                .sortedWith(compareBy({ it.createdAt }, { it.id })),
            participations = clubParticipations.map { (key, row) ->
                ParticipationRecord(
                    bookId = key.first,
                    memberId = key.second,
                    participation = row.participation.copy(
                        completionDates = clubCompletionDates[key].orEmpty().sorted(),
                    ),
                    version = row.version,
                )
            },
        )
    }

    override fun listActiveClubs(userId: String): List<ClubRecord> = synchronized(lock) {
        clubs.values
            .filter { club ->
                members[club.id]?.get(userId)?.membership?.status == MembershipStatus.ACTIVE
            }
            .sortedWith(compareBy({ it.name }, { it.id }))
    }

    override fun createClub(club: ClubRecord, creator: MemberRecord) {
        synchronized(lock) {
            if (club.id in clubs) throw ClubConflictException("Club ${club.id} already exists")
            val clubMembers = members.getOrPut(club.id) { mutableMapOf() }
            if (creator.id in clubMembers) {
                throw ClubConflictException("Member ${creator.id} already exists in ${club.id}")
            }
            clubs[club.id] = club
            clubMembers[creator.id] = creator
            books.putIfAbsent(club.id, mutableMapOf())
            participations.putIfAbsent(club.id, mutableMapOf())
            completionDates.putIfAbsent(club.id, mutableMapOf())
        }
    }

    override fun addBook(clubId: String, book: BookRecord) {
        synchronized(lock) {
            val clubBooks = books.getOrPut(clubId) { mutableMapOf() }
            check(book.id !in clubBooks) { "Book ${book.id} already exists" }
            clubBooks[book.id] = book
        }
    }

    override fun updateParticipation(
        clubId: String,
        bookId: String,
        memberId: String,
        expectedVersion: Int,
        participation: Participation,
        activity: ItemActivity,
        newCompletionDate: Instant?,
    ) {
        synchronized(lock) {
            val clubBooks = books[clubId] ?: error("Club $clubId not found")
            val book = clubBooks[bookId] ?: error("Book $bookId not found")
            val key = bookId to memberId
            val clubParticipations = participations.getOrPut(clubId) { mutableMapOf() }
            val currentVersion = clubParticipations[key]?.version ?: 0
            if (currentVersion != expectedVersion) {
                throw VersionConflictException(
                    "Expected version $expectedVersion but found $currentVersion",
                )
            }
            clubParticipations[key] = ParticipationRow(
                participation = participation.copy(completionDates = emptyList()),
                version = expectedVersion + 1,
            )
            if (newCompletionDate != null) {
                completionDates
                    .getOrPut(clubId) { mutableMapOf() }
                    .getOrPut(key) { mutableListOf() }
                    .add(newCompletionDate)
            }
            clubBooks[bookId] = book.copy(activity = activity)
        }
    }

    override fun seedClub(
        club: ClubRecord,
        members: List<MemberRecord>,
        books: List<BookRecord>,
        participations: List<ParticipationRecord>,
    ) {
        synchronized(lock) {
            val clubId = club.id
            clubs[clubId] = club
            this.members[clubId] = members.associateBy { it.id }.toMutableMap()
            this.books[clubId] = books.associateBy { it.id }.toMutableMap()
            this.participations[clubId] = participations
                .associate { record ->
                    (record.bookId to record.memberId) to ParticipationRow(
                        participation = record.participation.copy(completionDates = emptyList()),
                        version = record.version,
                    )
                }
                .toMutableMap()
            completionDates[clubId] = participations
                .filter { it.participation.completionDates.isNotEmpty() }
                .associate { record ->
                    (record.bookId to record.memberId) to
                        record.participation.completionDates.toMutableList()
                }
                .toMutableMap()
        }
    }
}
