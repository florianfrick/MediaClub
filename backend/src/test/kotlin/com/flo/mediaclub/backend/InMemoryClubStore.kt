package com.flo.mediaclub.backend

import com.flo.mediaclub.domain.Invite
import com.flo.mediaclub.domain.ItemActivity
import com.flo.mediaclub.domain.Meeting
import com.flo.mediaclub.domain.MeetingSeries
import com.flo.mediaclub.domain.MediaTypes
import com.flo.mediaclub.domain.Membership
import com.flo.mediaclub.domain.MembershipRules
import com.flo.mediaclub.domain.MembershipStatus
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Question
import com.flo.mediaclub.domain.Rsvp
import java.time.Instant

/** In-memory [ClubStore] mirroring the DynamoDB version/transaction semantics for tests. */
class InMemoryClubStore : ClubStore {
    private val lock = Any()
    private val clubs = mutableMapOf<String, ClubRecord>()
    private val members = mutableMapOf<String, MutableMap<String, MemberRecord>>()
    private val media = mutableMapOf<String, MediaRecord>()
    private val bookItems = mutableMapOf<String, MutableMap<String, BookItemRecord>>()
    private val participations = mutableMapOf<String, MutableMap<Pair<String, String>, ParticipationRow>>()
    private val completionDates = mutableMapOf<String, MutableMap<Pair<String, String>, MutableList<Instant>>>()
    private val invites = mutableMapOf<String, Invite>()
    private val membershipIndex = mutableMapOf<String, MutableMap<String, Membership>>()
    private val meetings = mutableMapOf<String, MutableMap<String, MeetingRecord>>()
    private val rsvps = mutableMapOf<String, MutableMap<Pair<String, String>, Rsvp>>()
    private val series = mutableMapOf<String, MutableMap<String, SeriesRecord>>()
    private val proposals = mutableMapOf<String, MutableMap<String, ProposalRecord>>()
    private val questions = mutableMapOf<String, MutableMap<String, Question>>()

    private data class ParticipationRow(
        val participation: Participation,
        val version: Int,
    )

    override fun loadClub(clubId: String): ClubRecords? = synchronized(lock) {
        val club = clubs[clubId] ?: return null
        val clubParticipations = participations[clubId].orEmpty()
        val clubCompletionDates = completionDates[clubId].orEmpty()
        val resolvedBooks = bookItems[clubId].orEmpty().values
            .filter { it.archivedAt == null }
            .mapNotNull { item ->
                val found = media[item.mediaId] ?: return@mapNotNull null
                BookRecord(
                    id = item.id,
                    mediaId = item.mediaId,
                    title = found.title,
                    authors = found.authors,
                    totalPages = found.totalPages,
                    totalChapters = item.totalChapters,
                    audioSeconds = found.audioSeconds,
                    coverUrl = found.coverUrl,
                    releaseYear = found.releaseYear,
                    activity = item.activity,
                    createdAt = item.createdAt,
                    mediaType = found.mediaType,
                    overview = found.overview,
                )
            }
        ClubRecords(
            club = club,
            members = members[clubId].orEmpty().values.sortedBy { it.id },
            books = resolvedBooks.sortedWith(compareBy({ it.createdAt }, { it.id })),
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
            meetings = meetings[clubId].orEmpty().values
                .sortedWith(compareBy({ it.meeting.startsAt }, { it.meeting.id })),
            rsvps = rsvps[clubId].orEmpty().map { (key, response) ->
                RsvpRecord(
                    meetingId = key.first,
                    memberId = key.second,
                    response = response,
                )
            }.sortedWith(compareBy({ it.meetingId }, { it.memberId })),
            series = series[clubId].orEmpty().values
                .sortedWith(compareBy({ it.series.createdAt }, { it.series.id })),
            proposals = proposals[clubId].orEmpty().values
                .sortedWith(compareBy({ it.createdAt }, { it.id })),
            questions = questions[clubId].orEmpty().values
                .sortedWith(compareBy({ it.createdAt }, { it.id })),
        )
    }

    override fun listActiveClubs(userId: String): List<ClubRecord> = synchronized(lock) {
        val clubIds = membershipIndex[userId].orEmpty()
            .filterValues { it.status == MembershipStatus.ACTIVE }
            .keys
        clubs.values
            .filter { it.id in clubIds }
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
            membershipIndex.getOrPut(creator.id) { mutableMapOf() }[club.id] = creator.membership
            bookItems.putIfAbsent(club.id, mutableMapOf())
            participations.putIfAbsent(club.id, mutableMapOf())
            completionDates.putIfAbsent(club.id, mutableMapOf())
        }
    }

    override fun putMediaIfAbsent(media: MediaRecord): MediaRecord = synchronized(lock) {
        val existing = this.media[media.mediaId]
        if (existing != null) {
            existing
        } else {
            this.media[media.mediaId] = media
            media
        }
    }

    override fun replaceMedia(media: MediaRecord) {
        synchronized(lock) {
            this.media[media.mediaId] = media
        }
    }

    override fun addBook(clubId: String, book: BookItemRecord): Boolean = synchronized(lock) {
        val clubBooks = bookItems.getOrPut(clubId) { mutableMapOf() }
        if (book.id in clubBooks) {
            false
        } else {
            clubBooks[book.id] = book
            true
        }
    }

    override fun createInvite(invite: Invite, memberName: String?) {
        synchronized(lock) {
            if (invite.code in invites) {
                throw InviteConflictException("Invite code ${invite.code} already exists")
            }
            val clubMembers = members[invite.clubId]
            val creator = clubMembers?.get(invite.createdBy)
                ?: throw InviteConflictException("Creator ${invite.createdBy} not found")
            clubMembers[invite.createdBy] = creator.copy(
                name = memberName ?: creator.name,
                membership = creator.membership.copy(lastWriteAt = invite.createdAt),
            )
            invites[invite.code] = invite
        }
    }

    override fun findInvite(code: String): Invite? = synchronized(lock) { invites[code] }

    override fun joinClub(clubId: String, member: MemberRecord, isNewMember: Boolean) {
        synchronized(lock) {
            if (clubId !in clubs) throw MembershipConflictException("Club $clubId not found")
            val clubMembers = members.getOrPut(clubId) { mutableMapOf() }
            val exists = member.id in clubMembers
            if (isNewMember && exists) {
                throw MembershipConflictException("Member ${member.id} already exists")
            }
            if (!isNewMember && !exists) {
                throw MembershipConflictException("Member ${member.id} does not exist")
            }
            clubMembers[member.id] = member
            membershipIndex.getOrPut(member.id) { mutableMapOf() }[clubId] = member.membership
        }
    }

    override fun leaveClub(
        clubId: String,
        memberId: String,
        now: Instant,
        proposalUpdates: List<ProposalUpdate>,
    ) {
        synchronized(lock) {
            val clubMembers = members[clubId] ?: throw MembershipConflictException("Club $clubId not found")
            val member = clubMembers[memberId]
                ?: throw MembershipConflictException("Member $memberId not found")
            if (member.membership.status != MembershipStatus.ACTIVE) {
                throw MembershipConflictException("Member $memberId is not active")
            }
            val updated = member.copy(
                membership = member.membership.copy(
                    status = MembershipStatus.LEFT,
                    lastWriteAt = now,
                ),
            )
            clubMembers[memberId] = updated
            membershipIndex.getOrPut(memberId) { mutableMapOf() }[clubId] = updated.membership
            try {
                applyProposalUpdates(clubId, proposalUpdates, now)
            } catch (e: ProposalConflictException) {
                throw MembershipConflictException("Proposal changed concurrently", e)
            }
        }
    }

    override fun updateParticipation(
        clubId: String,
        bookId: String,
        memberId: String,
        expectedVersion: Int,
        participation: Participation,
        activity: ItemActivity?,
        newCompletionDate: Instant?,
        recordWriteAt: Instant?,
    ) {
        synchronized(lock) {
            val clubBooks = bookItems[clubId] ?: error("Club $clubId not found")
            val book = clubBooks[bookId] ?: error("Book $bookId not found")
            val key = bookId to memberId
            val clubParticipations = participations.getOrPut(clubId) { mutableMapOf() }
            val currentVersion = clubParticipations[key]?.version ?: 0
            if (currentVersion != expectedVersion) {
                throw VersionConflictException(
                    "Expected version $expectedVersion but found $currentVersion",
                )
            }
            if (recordWriteAt != null) {
                try {
                    recordMemberWrite(clubId, memberId, recordWriteAt)
                } catch (e: MeetingConflictException) {
                    throw VersionConflictException("Member write conflict", e)
                }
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
            if (activity != null) {
                clubBooks[bookId] = book.copy(activity = activity)
            }
        }
    }

    override fun seedClub(
        club: ClubRecord,
        members: List<MemberRecord>,
        books: List<BookRecord>,
        participations: List<ParticipationRecord>,
        meetings: List<MeetingRecord>,
        rsvps: List<RsvpRecord>,
        series: List<SeriesRecord>,
        proposals: List<ProposalRecord>,
        questions: List<Question>,
    ) {
        synchronized(lock) {
            val clubId = club.id
            clubs[clubId] = club
            this.members[clubId] = members.associateBy { it.id }.toMutableMap()
            this.meetings[clubId] = meetings.associateBy { it.meeting.id }.toMutableMap()
            this.rsvps[clubId] = rsvps.associate { record ->
                (record.meetingId to record.memberId) to record.response
            }.toMutableMap()
            this.series[clubId] = series.associateBy { it.series.id }.toMutableMap()
            this.proposals[clubId] = proposals.associateBy { it.id }.toMutableMap()
            this.questions[clubId] = questions.associateBy { it.id }.toMutableMap()
            this.bookItems[clubId] = books.associate { book ->
                val providerId = book.mediaId.substringAfter(':')
                media[book.mediaId] = MediaRecord(
                    provider = MediaTypes.provider(book.mediaType),
                    providerId = providerId,
                    title = book.title,
                    authors = book.authors,
                    totalPages = book.totalPages,
                    audioSeconds = book.audioSeconds,
                    coverUrl = book.coverUrl,
                    releaseYear = book.releaseYear,
                    fetchedAt = book.createdAt,
                    mediaType = book.mediaType,
                    overview = book.overview,
                )
                book.id to BookItemRecord(
                    id = book.id,
                    mediaId = book.mediaId,
                    totalChapters = book.totalChapters,
                    activity = book.activity,
                    createdAt = book.createdAt,
                )
            }.toMutableMap()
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
            membershipIndex.values.forEach { entries -> entries.remove(clubId) }
            members.forEach { member ->
                membershipIndex.getOrPut(member.id) { mutableMapOf() }[clubId] = member.membership
            }
        }
    }

    override fun createMeeting(
        clubId: String,
        meeting: Meeting,
        linkedBookActivity: ItemActivity?,
        memberId: String,
        now: Instant,
    ) {
        synchronized(lock) {
            if (clubId !in clubs) throw MeetingConflictException("Club $clubId not found")
            val clubMeetings = meetings.getOrPut(clubId) { mutableMapOf() }
            if (meeting.id in clubMeetings) {
                throw MeetingConflictException("Meeting ${meeting.id} already exists")
            }
            if (linkedBookActivity != null) {
                val bookId = meeting.bookId
                    ?: throw MeetingConflictException("Linked activity requires a book id")
                val clubBooks = bookItems[clubId]
                    ?: throw MeetingConflictException("Club $clubId not found")
                val book = clubBooks[bookId]
                    ?: throw MeetingConflictException("Book $bookId not found")
                clubBooks[bookId] = book.copy(activity = linkedBookActivity)
            }
            recordMemberWrite(clubId, memberId, now)
            clubMeetings[meeting.id] = MeetingRecord(meeting = meeting, version = 1)
        }
    }

    override fun updateMeeting(
        clubId: String,
        meetingId: String,
        expectedVersion: Int,
        meeting: Meeting,
        memberId: String,
        now: Instant,
    ) {
        synchronized(lock) {
            val clubMeetings = meetings[clubId]
                ?: throw MeetingConflictException("Club $clubId not found")
            val existing = clubMeetings[meetingId]
                ?: throw MeetingConflictException("Meeting $meetingId not found")
            if (existing.version != expectedVersion) {
                throw MeetingConflictException(
                    "Expected meeting version $expectedVersion but found ${existing.version}",
                )
            }
            recordMemberWrite(clubId, memberId, now)
            clubMeetings[meetingId] = MeetingRecord(meeting = meeting, version = expectedVersion + 1)
        }
    }

    override fun setRsvp(
        clubId: String,
        meetingId: String,
        memberId: String,
        response: Rsvp?,
        now: Instant,
    ) {
        synchronized(lock) {
            val clubMeetings = meetings[clubId]
                ?: throw MeetingConflictException("Club $clubId not found")
            if (meetingId !in clubMeetings) {
                throw MeetingConflictException("Meeting $meetingId not found")
            }
            recordMemberWrite(clubId, memberId, now)
            val clubRsvps = rsvps.getOrPut(clubId) { mutableMapOf() }
            val key = meetingId to memberId
            if (response == null) {
                clubRsvps.remove(key)
            } else {
                clubRsvps[key] = response
            }
        }
    }

    override fun createSeries(
        clubId: String,
        series: MeetingSeries,
        memberId: String,
        now: Instant,
    ) {
        synchronized(lock) {
            if (clubId !in clubs) throw MeetingConflictException("Club $clubId not found")
            val clubSeries = this.series.getOrPut(clubId) { mutableMapOf() }
            if (series.id in clubSeries) {
                throw MeetingConflictException("Series ${series.id} already exists")
            }
            recordMemberWrite(clubId, memberId, now)
            clubSeries[series.id] = SeriesRecord(series = series, version = 1)
        }
    }

    override fun updateSeries(
        clubId: String,
        seriesId: String,
        expectedVersion: Int,
        series: MeetingSeries,
        meetingWrites: List<MeetingWrite>,
        memberId: String,
        now: Instant,
    ) {
        synchronized(lock) {
            val clubSeries = this.series[clubId]
                ?: throw MeetingConflictException("Club $clubId not found")
            val existing = clubSeries[seriesId]
                ?: throw MeetingConflictException("Series $seriesId not found")
            if (existing.version != expectedVersion) {
                throw MeetingConflictException(
                    "Expected series version $expectedVersion but found ${existing.version}",
                )
            }
            val clubMeetings = meetings.getOrPut(clubId) { mutableMapOf() }
            meetingWrites.forEach { write ->
                val current = clubMeetings[write.meeting.id]
                if (write.expectedVersion == 0) {
                    if (current != null) {
                        throw MeetingConflictException("Meeting ${write.meeting.id} already exists")
                    }
                } else {
                    if (current == null || current.version != write.expectedVersion) {
                        throw MeetingConflictException("Meeting ${write.meeting.id} version conflict")
                    }
                }
            }
            recordMemberWrite(clubId, memberId, now)
            clubSeries[seriesId] = SeriesRecord(series = series, version = expectedVersion + 1)
            meetingWrites.forEach { write ->
                clubMeetings[write.meeting.id] = MeetingRecord(
                    meeting = write.meeting,
                    version = write.expectedVersion + 1,
                )
            }
        }
    }

    override fun deleteSeries(
        clubId: String,
        seriesId: String,
        expectedVersion: Int,
        meetingIds: List<String>,
        rsvpKeys: List<Pair<String, String>>,
        memberId: String,
        now: Instant,
    ) {
        synchronized(lock) {
            val clubSeries = series[clubId]
                ?: throw MeetingConflictException("Club $clubId not found")
            val existing = clubSeries[seriesId]
                ?: throw MeetingConflictException("Series $seriesId not found")
            if (existing.version != expectedVersion) {
                throw MeetingConflictException(
                    "Expected series version $expectedVersion but found ${existing.version}",
                )
            }
            recordMemberWrite(clubId, memberId, now)
            clubSeries.remove(seriesId)
            val clubMeetings = meetings[clubId]
            meetingIds.forEach { clubMeetings?.remove(it) }
            val clubRsvps = rsvps[clubId]
            rsvpKeys.forEach { clubRsvps?.remove(it) }
        }
    }

    override fun pruneMeetings(
        clubId: String,
        meetingIds: List<String>,
        rsvpKeys: List<Pair<String, String>>,
        seriesUpdates: List<SeriesUpdate>,
    ) {
        synchronized(lock) {
            val clubSeries = series[clubId]
            seriesUpdates.forEach { update ->
                val existing = clubSeries?.get(update.series.id)
                    ?: throw MeetingConflictException("Series ${update.series.id} not found")
                if (existing.version != update.expectedVersion) {
                    throw MeetingConflictException("Series ${update.series.id} version conflict")
                }
            }
            val clubMeetings = meetings[clubId]
            meetingIds.forEach { clubMeetings?.remove(it) }
            val clubRsvps = rsvps[clubId]
            rsvpKeys.forEach { clubRsvps?.remove(it) }
            seriesUpdates.forEach { update ->
                clubSeries?.set(
                    update.series.id,
                    SeriesRecord(series = update.series, version = update.expectedVersion + 1),
                )
            }
        }
    }

    override fun createProposal(
        clubId: String,
        proposal: ProposalRecord,
        memberId: String,
        now: Instant,
    ) {
        synchronized(lock) {
            if (clubId !in clubs) throw ProposalConflictException("Club $clubId not found")
            val clubProposals = proposals.getOrPut(clubId) { mutableMapOf() }
            if (proposal.id in clubProposals) {
                throw ProposalConflictException("Proposal ${proposal.id} already exists")
            }
            try {
                recordMemberWrite(clubId, memberId, now)
            } catch (e: MeetingConflictException) {
                throw ProposalConflictException(e.message ?: "Member is not active", e)
            }
            clubProposals[proposal.id] = proposal.copy(version = 1)
        }
    }

    override fun updateProposals(
        clubId: String,
        updates: List<ProposalUpdate>,
        memberId: String?,
        now: Instant,
    ) {
        synchronized(lock) {
            try {
                if (memberId != null) recordMemberWrite(clubId, memberId, now)
                applyProposalUpdates(clubId, updates, now)
            } catch (e: MeetingConflictException) {
                throw ProposalConflictException(e.message ?: "Member is not active", e)
            }
        }
    }

    override fun createQuestion(
        clubId: String,
        question: Question,
        memberId: String,
        now: Instant,
    ) {
        synchronized(lock) {
            if (clubId !in clubs) throw QuestionConflictException("Club $clubId not found")
            val clubQuestions = questions.getOrPut(clubId) { mutableMapOf() }
            if (question.id in clubQuestions) {
                throw QuestionConflictException("Question ${question.id} already exists")
            }
            try {
                recordMemberWrite(clubId, memberId, now)
            } catch (e: MeetingConflictException) {
                throw QuestionConflictException(e.message ?: "Member is not active", e)
            }
            clubQuestions[question.id] = question
        }
    }

    override fun updateQuestion(
        clubId: String,
        question: Question,
        memberId: String,
        now: Instant,
    ) {
        synchronized(lock) {
            val clubQuestions = questions[clubId]
                ?: throw QuestionConflictException("Club $clubId not found")
            val existing = clubQuestions[question.id]
                ?: throw QuestionConflictException("Question ${question.id} not found")
            if (existing.archivedAt != null) {
                throw QuestionConflictException("Question ${question.id} is archived")
            }
            try {
                recordMemberWrite(clubId, memberId, now)
            } catch (e: MeetingConflictException) {
                throw QuestionConflictException(e.message ?: "Member is not active", e)
            }
            clubQuestions[question.id] = question
        }
    }

    private fun applyProposalUpdates(
        clubId: String,
        updates: List<ProposalUpdate>,
        now: Instant,
    ) {
        if (updates.isEmpty()) return
        val clubProposals = proposals[clubId]
            ?: throw ProposalConflictException("Club $clubId not found")
        updates.forEach { update ->
            val existing = clubProposals[update.proposal.id]
                ?: throw ProposalConflictException("Proposal ${update.proposal.id} not found")
            if (existing.version != update.expectedVersion) {
                throw ProposalConflictException(
                    "Expected proposal version ${update.expectedVersion} but found ${existing.version}",
                )
            }
        }
        val deleteClub = updates.any { update ->
            update.effects.any { it is DeleteClubEffect }
        }
        updates.forEach { update ->
            update.effects.forEach { effect -> applyEffect(clubId, effect) }
        }
        if (deleteClub) {
            // Club-owned rows are hard-deleted; member-owned rows and memberships stay.
            clubs.remove(clubId)
            bookItems.remove(clubId)
            meetings.remove(clubId)
            series.remove(clubId)
            proposals.remove(clubId)
            questions.remove(clubId)
            invites.values.removeAll { it.clubId == clubId }
            return
        }
        updates.forEach { update ->
            clubProposals[update.proposal.id] =
                update.proposal.copy(version = update.expectedVersion + 1)
        }
    }

    private fun applyEffect(clubId: String, effect: ProposalEffect) {
        when (effect) {
            is DeleteItemEffect -> applyDeleteItemEffect(clubId, effect)
            is KickMemberEffect -> {
                val clubMembers = members[clubId]
                    ?: throw ProposalConflictException("Club $clubId not found")
                val member = clubMembers[effect.targetId]
                    ?: throw ProposalConflictException("Member ${effect.targetId} not found")
                val updated = member.copy(
                    membership = MembershipRules.kick(member.membership, effect.kickedAt),
                )
                clubMembers[effect.targetId] = updated
                membershipIndex.getOrPut(effect.targetId) { mutableMapOf() }[clubId] =
                    updated.membership
            }
            is RevokeMemberDataEffect -> {
                val clubMembers = members[clubId]
                    ?: throw ProposalConflictException("Club $clubId not found")
                val member = clubMembers[effect.targetId]
                    ?: throw ProposalConflictException("Member ${effect.targetId} not found")
                if (member.membership.clubDataHiddenAt != null) {
                    throw ProposalConflictException("Access to ${effect.targetId} is already revoked")
                }
                val updated = member.copy(
                    membership = MembershipRules.revokeData(member.membership, effect.revokedAt),
                )
                clubMembers[effect.targetId] = updated
                membershipIndex.getOrPut(effect.targetId) { mutableMapOf() }[clubId] =
                    updated.membership
                effect.archivedItems.forEach { applyDeleteItemEffect(clubId, it) }
            }
            is DeleteQuestionEffect -> applyDeleteQuestionEffect(clubId, effect)
            is DeleteClubEffect -> Unit
        }
    }

    private fun applyDeleteQuestionEffect(clubId: String, effect: DeleteQuestionEffect) {
        if (!effect.archiveQuestion) return
        val clubQuestions = questions[clubId]
            ?: throw ProposalConflictException("Club $clubId not found")
        val question = clubQuestions[effect.questionId]
            ?: throw ProposalConflictException("Question ${effect.questionId} not found")
        if (question.archivedAt == null) {
            clubQuestions[effect.questionId] = question.copy(archivedAt = effect.archivedAt)
        }
    }

    private fun applyDeleteItemEffect(clubId: String, effect: DeleteItemEffect) {
        if (effect.archiveBook) {
            val clubBooks = bookItems[clubId]
                ?: throw ProposalConflictException("Club $clubId not found")
            val book = clubBooks[effect.bookId]
                ?: throw ProposalConflictException("Book ${effect.bookId} not found")
            if (book.archivedAt == null) {
                clubBooks[effect.bookId] = book.copy(archivedAt = effect.archivedAt)
            }
        }
        val clubMeetings = meetings[clubId]
        effect.meetingIds.forEach { clubMeetings?.remove(it) }
        val clubRsvps = rsvps[clubId]
        effect.rsvpKeys.forEach { clubRsvps?.remove(it) }
    }

    private fun recordMemberWrite(clubId: String, memberId: String, now: Instant) {
        val clubMembers = members[clubId]
            ?: throw MeetingConflictException("Club $clubId not found")
        val member = clubMembers[memberId]
            ?: throw MeetingConflictException("Member $memberId not found")
        if (member.membership.status != MembershipStatus.ACTIVE) {
            throw MeetingConflictException("Member $memberId is not active")
        }
        val updated = member.copy(membership = member.membership.copy(lastWriteAt = now))
        clubMembers[memberId] = updated
    }
}
