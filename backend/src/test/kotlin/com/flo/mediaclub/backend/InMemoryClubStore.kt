package com.flo.mediaclub.backend

import com.flo.mediaclub.domain.ClubPrivacy
import com.flo.mediaclub.domain.Invite
import com.flo.mediaclub.domain.ItemShare
import com.flo.mediaclub.domain.ItemSharing
import com.flo.mediaclub.domain.Meeting
import com.flo.mediaclub.domain.MeetingSeries
import com.flo.mediaclub.domain.MediaTypes
import com.flo.mediaclub.domain.Membership
import com.flo.mediaclub.domain.MembershipRules
import com.flo.mediaclub.domain.MembershipStatus
import com.flo.mediaclub.domain.JoinRequestStatus
import com.flo.mediaclub.domain.NotificationKind
import com.flo.mediaclub.domain.NotificationPreferences
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Question
import com.flo.mediaclub.domain.Rsvp
import java.time.Duration
import java.time.Instant

/** In-memory [ClubStore] mirroring the DynamoDB version/transaction semantics for tests. */
class InMemoryClubStore : ClubStore {
    private val lock = Any()
    private val clubs = mutableMapOf<String, ClubRecord>()
    private val members = mutableMapOf<String, MutableMap<String, MemberRecord>>()
    private val media = mutableMapOf<String, MediaRecord>()
    private val bookItems = mutableMapOf<String, MutableMap<String, BookItemRecord>>()
    /** Member-owned item rows keyed by (userId, canonical mediaId), outside any club. */
    private val memberItems = mutableMapOf<Pair<String, String>, MemberItemRow>()
    private val invites = mutableMapOf<String, Invite>()
    private val membershipIndex = mutableMapOf<String, MutableMap<String, Membership>>()
    private val notifications = mutableMapOf<String, MutableMap<String, NotificationRecord>>()
    private val notificationPreferences = mutableMapOf<String, NotificationPreferences>()
    private val notificationFanout = mutableMapOf<String, NotificationFanoutRecord>()
    private val fanoutClaims = mutableMapOf<String, Pair<String, Long>>()
    private val deviceTokens = mutableMapOf<String, MutableMap<String, DeviceTokenRecord>>()
    private val deviceOwners = mutableMapOf<String, String>()
    private val pushOutbox = mutableMapOf<String, PushOutboxRecord>()
    private val pushOutboxClaims = mutableMapOf<String, Pair<String, Long>>()
    private val failedPushes = mutableMapOf<String, FailedPushRecord>()
    private val meetings = mutableMapOf<String, MutableMap<String, MeetingRecord>>()
    private val rsvps = mutableMapOf<String, MutableMap<Pair<String, String>, Rsvp>>()
    private val series = mutableMapOf<String, MutableMap<String, SeriesRecord>>()
    private val proposals = mutableMapOf<String, MutableMap<String, ProposalRecord>>()
    private val questions = mutableMapOf<String, MutableMap<String, Question>>()
    private val joinRequests = mutableMapOf<String, MutableMap<String, JoinRequestRecord>>()

    private data class MemberItemRow(
        val participation: Participation,
        val share: ItemShare,
        val version: Int,
        val createdAt: Instant? = null,
        val totalChaptersOverride: Int? = null,
    )

    override fun loadClub(clubId: String): ClubRecords? = synchronized(lock) {
        val club = clubs[clubId] ?: return null
        val clubMembers = members[clubId].orEmpty().values.sortedBy { it.id }
        val resolvedBooks = bookItems[clubId].orEmpty().values
            .filter { it.archivedAt == null }
            .mapNotNull { item ->
                val found = media[item.mediaId] ?: return@mapNotNull null
                val resolvedTotalChapters = item.totalChapters ?: found.totalChapters
                BookRecord(
                    id = item.id,
                    mediaId = item.mediaId,
                    title = found.title,
                    authors = found.authors,
                    totalPages = found.totalPages,
                    totalChapters = resolvedTotalChapters,
                    chapterStartPages = found.chapterStartPages
                        .takeIf { starts -> starts.isNotEmpty() && starts.size == resolvedTotalChapters }
                        .orEmpty(),
                    audioSeconds = found.audioSeconds,
                    coverUrl = found.coverUrl,
                    releaseYear = found.releaseYear,
                    createdAt = item.createdAt,
                    mediaType = found.mediaType,
                    overview = found.overview,
                    genres = found.genres,
                    totalSeasons = found.totalSeasons,
                    totalEpisodes = found.totalEpisodes,
                    seasonEpisodeCounts = found.seasonEpisodeCounts,
                    providerRatingTenths = found.providerRatingTenths,
                    providerRatingCount = found.providerRatingCount,
                )
            }
            .sortedWith(compareBy({ it.createdAt }, { it.id }))
        val clubParticipations = clubMembers.flatMap { member ->
            resolvedBooks.mapNotNull { book ->
                val key = member.id to book.mediaId
                val row = memberItems[key] ?: return@mapNotNull null
                ParticipationRecord(
                    bookId = book.id,
                    memberId = member.id,
                    participation = row.participation,
                    version = row.version,
                    share = row.share,
                )
            }
        }
        ClubRecords(
            club = club,
            members = clubMembers,
            books = resolvedBooks,
            participations = clubParticipations,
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
            joinRequests = joinRequests[clubId].orEmpty().values
                .sortedWith(compareBy({ it.request.requestedAt }, { it.request.userId })),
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
        }
    }

    override fun updateClubPrivacy(
        clubId: String,
        privacy: ClubPrivacy,
        memberId: String,
        now: Instant,
    ) {
        synchronized(lock) {
            val club = clubs[clubId] ?: throw ClubConflictException("Club $clubId not found")
            if (club.ownerId != memberId) {
                throw ClubConflictException("Only the club owner can update privacy")
            }
            try {
                recordMemberWrite(clubId, memberId, now)
            } catch (e: MeetingConflictException) {
                throw ClubConflictException(e.message ?: "Member is not active", e)
            }
            clubs[clubId] = club.copy(privacy = privacy)
        }
    }

    override fun updateClubPermissions(
        clubId: String,
        permissions: com.flo.mediaclub.domain.ClubPermissions,
        memberId: String,
        now: Instant,
    ) {
        synchronized(lock) {
            val club = clubs[clubId] ?: throw ClubConflictException("Club $clubId not found")
            if (club.ownerId != memberId) {
                throw ClubConflictException("Only the club owner can update permissions")
            }
            try {
                recordMemberWrite(clubId, memberId, now)
            } catch (e: MeetingConflictException) {
                throw ClubConflictException(e.message ?: "Member is not active", e)
            }
            clubs[clubId] = club.copy(permissions = permissions)
        }
    }

    override fun transferOwner(
        clubId: String,
        newOwnerId: String,
        actorId: String,
        now: Instant,
    ) {
        synchronized(lock) {
            val club = clubs[clubId] ?: throw ClubConflictException("Club $clubId not found")
            if (club.ownerId != actorId) {
                throw ClubConflictException("Only the club owner can transfer ownership")
            }
            val target = members[clubId]?.get(newOwnerId)
                ?: throw ClubConflictException("New owner not found")
            if (target.membership.status != MembershipStatus.ACTIVE) {
                throw ClubConflictException("New owner must be active")
            }
            try {
                recordMemberWrite(clubId, actorId, now)
            } catch (e: MeetingConflictException) {
                throw ClubConflictException(e.message ?: "Owner is not active", e)
            }
            clubs[clubId] = club.copy(ownerId = newOwnerId)
        }
    }

    override fun findMedia(mediaId: String): MediaRecord? = synchronized(lock) {
        media[mediaId]
    }

    override fun loadAllMedia(): List<MediaRecord> = synchronized(lock) {
        media.values.toList()
    }

    override fun loadAllClubs(): List<ClubRecord> = synchronized(lock) {
        clubs.values.sortedWith(compareBy({ it.name }, { it.id }))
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

    override fun addBook(
        clubId: String,
        book: BookItemRecord,
        notificationWrites: NotificationWrites,
        memberId: String?,
        now: Instant?,
        initialParticipation: Participation?,
    ): Boolean = synchronized(lock) {
        val clubBooks = bookItems.getOrPut(clubId) { mutableMapOf() }
        if (book.id in clubBooks) {
            false
        } else {
            if (memberId != null) {
                recordMemberWrite(clubId, memberId, requireNotNull(now) { "now is required with memberId" })
            }
            clubBooks[book.id] = book
            if (initialParticipation != null && memberId != null) {
                val key = memberId to book.mediaId
                if (key !in memberItems) {
                    memberItems[key] = MemberItemRow(
                        participation = initialParticipation,
                        share = ItemShare(),
                        version = 1,
                        createdAt = now ?: book.createdAt,
                    )
                }
            }
            applyNotificationWrites(notificationWrites)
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

    override fun joinClub(
        clubId: String,
        member: MemberRecord,
        isNewMember: Boolean,
        notificationWrites: NotificationWrites,
        clearPendingJoinRequest: Boolean,
    ) {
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
            if (clearPendingJoinRequest) {
                val existingRequest = joinRequests[clubId]?.get(member.id)
                if (existingRequest == null ||
                    existingRequest.request.status != JoinRequestStatus.PENDING
                ) {
                    throw MembershipConflictException("Pending join request changed concurrently")
                }
                joinRequests[clubId]?.remove(member.id)
            }
            clubMembers[member.id] = member
            membershipIndex.getOrPut(member.id) { mutableMapOf() }[clubId] = member.membership
            applyNotificationWrites(notificationWrites)
        }
    }

    override fun leaveClub(
        clubId: String,
        memberId: String,
        now: Instant,
        newOwnerId: String?,
    ) {
        synchronized(lock) {
            val clubMembers = members[clubId] ?: throw MembershipConflictException("Club $clubId not found")
            val member = clubMembers[memberId]
                ?: throw MembershipConflictException("Member $memberId not found")
            if (member.membership.status != MembershipStatus.ACTIVE) {
                throw MembershipConflictException("Member $memberId is not active")
            }
            val club = clubs[clubId] ?: throw MembershipConflictException("Club $clubId not found")
            if (newOwnerId != null) {
                val target = clubMembers[newOwnerId]
                    ?: throw MembershipConflictException("New owner not found")
                if (target.membership.status != MembershipStatus.ACTIVE) {
                    throw MembershipConflictException("New owner must be active")
                }
                if (club.ownerId != memberId) {
                    throw MembershipConflictException("Only the club owner can transfer ownership")
                }
                clubs[clubId] = club.copy(ownerId = newOwnerId)
            }
            val updated = member.copy(
                membership = member.membership.copy(
                    status = MembershipStatus.LEFT,
                    lastWriteAt = now,
                ),
            )
            clubMembers[memberId] = updated
            membershipIndex.getOrPut(memberId) { mutableMapOf() }[clubId] = updated.membership
        }
    }

    override fun saveJoinRequest(
        clubId: String,
        request: JoinRequestRecord,
        expectedVersion: Int,
        notificationWrites: NotificationWrites,
    ) {
        synchronized(lock) {
            if (clubId !in clubs) throw MembershipConflictException("Club $clubId not found")
            val rows = joinRequests.getOrPut(clubId) { mutableMapOf() }
            val existing = rows[request.request.userId]
            if (expectedVersion == 0 && existing != null) {
                throw MembershipConflictException("Join request already exists")
            }
            if (expectedVersion > 0 && (existing == null || existing.version != expectedVersion)) {
                throw MembershipConflictException("Join request changed concurrently")
            }
            rows[request.request.userId] = request.copy(version = expectedVersion + 1)
            applyNotificationWrites(notificationWrites)
        }
    }

    override fun approveJoinRequest(
        clubId: String,
        request: JoinRequestRecord,
        expectedVersion: Int,
        member: MemberRecord,
        isNewMember: Boolean,
        actorId: String,
        now: Instant,
        notificationWrites: NotificationWrites,
    ) {
        synchronized(lock) {
            val club = clubs[clubId] ?: throw MembershipConflictException("Club $clubId not found")
            if (club.ownerId != actorId) {
                throw MembershipConflictException("Only the club owner can approve join requests")
            }
            val rows = joinRequests[clubId] ?: throw MembershipConflictException("Join request not found")
            val existingRequest = rows[request.request.userId]
            if (existingRequest == null || existingRequest.version != expectedVersion) {
                throw MembershipConflictException("Join request changed concurrently")
            }
            val clubMembers = members.getOrPut(clubId) { mutableMapOf() }
            val exists = member.id in clubMembers
            if (isNewMember && exists) {
                throw MembershipConflictException("Member ${member.id} already exists")
            }
            if (!isNewMember && !exists) {
                throw MembershipConflictException("Member ${member.id} does not exist")
            }
            try {
                recordMemberWrite(clubId, actorId, now)
            } catch (e: MeetingConflictException) {
                throw MembershipConflictException(e.message ?: "Actor is not active", e)
            }
            rows[request.request.userId] = request.copy(version = expectedVersion + 1)
            clubMembers[member.id] = member
            membershipIndex.getOrPut(member.id) { mutableMapOf() }[clubId] = member.membership
            applyNotificationWrites(notificationWrites)
        }
    }

    override fun rejectJoinRequest(
        clubId: String,
        request: JoinRequestRecord,
        expectedVersion: Int,
        actorId: String,
        now: Instant,
        notificationWrites: NotificationWrites,
    ) {
        synchronized(lock) {
            val club = clubs[clubId] ?: throw MembershipConflictException("Club $clubId not found")
            if (club.ownerId != actorId) {
                throw MembershipConflictException("Only the club owner can reject join requests")
            }
            val rows = joinRequests[clubId] ?: throw MembershipConflictException("Join request not found")
            val existing = rows[request.request.userId]
            if (existing == null || existing.version != expectedVersion) {
                throw MembershipConflictException("Join request changed concurrently")
            }
            try {
                recordMemberWrite(clubId, actorId, now)
            } catch (e: MeetingConflictException) {
                throw MembershipConflictException(e.message ?: "Actor is not active", e)
            }
            rows[request.request.userId] = request.copy(version = expectedVersion + 1)
            applyNotificationWrites(notificationWrites)
        }
    }

    override fun updateParticipation(
        clubId: String,
        bookId: String,
        mediaId: String,
        memberId: String,
        expectedVersion: Int,
        participation: Participation,
        share: ItemShare,
        recordWriteAt: Instant?,
        notificationWrites: NotificationWrites,
    ) {
        synchronized(lock) {
            val clubBooks = bookItems[clubId] ?: error("Club $clubId not found")
            val book = clubBooks[bookId] ?: error("Book $bookId not found")
            val key = memberId to mediaId
            val existing = memberItems[key]
            val currentVersion = existing?.version ?: 0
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
                clearMemberDeletedFlags(memberId, recordWriteAt)
            }
            memberItems[key] = MemberItemRow(
                participation = participation,
                share = share,
                version = expectedVersion + 1,
                createdAt = existing?.createdAt ?: recordWriteAt,
                totalChaptersOverride = existing?.totalChaptersOverride,
            )
            applyNotificationWrites(notificationWrites)
        }
    }

    override fun upsertMemberItem(
        userId: String,
        mediaId: String,
        expectedVersion: Int,
        participation: Participation,
        share: ItemShare,
        now: Instant,
        totalChaptersOverride: Int?,
    ) {
        synchronized(lock) {
            val key = userId to mediaId
            val existing = memberItems[key]
            val currentVersion = existing?.version ?: 0
            if (currentVersion != expectedVersion) {
                throw MemberDataConflictException(
                    "Expected version $expectedVersion but found $currentVersion",
                )
            }
            memberItems[key] = MemberItemRow(
                participation = participation,
                share = share,
                version = expectedVersion + 1,
                createdAt = existing?.createdAt ?: now,
                totalChaptersOverride = totalChaptersOverride ?: existing?.totalChaptersOverride,
            )
            clearMemberDeletedFlags(userId, now)
        }
    }

    override fun loadMemberItems(userId: String): List<MemberItemRecord> = synchronized(lock) {
        memberItems.entries
            .filter { it.key.first == userId }
            .mapNotNull { (key, row) ->
                val found = media[key.second] ?: return@mapNotNull null
                MemberItemRecord(
                    media = found,
                    participation = row.participation,
                    share = row.share,
                    version = row.version,
                    createdAt = row.createdAt,
                    totalChaptersOverride = row.totalChaptersOverride,
                )
            }
            .sortedWith(compareBy({ it.media.title.lowercase() }, { it.media.mediaId }))
    }

    override fun loadNotifications(userId: String): List<NotificationRecord> = synchronized(lock) {
        notifications[userId].orEmpty().values.sortedWith(
            compareByDescending<NotificationRecord> { it.createdAt }.thenBy { it.id },
        )
    }

    override fun loadNotificationPreferences(userId: String): NotificationPreferences =
        synchronized(lock) { notificationPreferences[userId] ?: NotificationPreferences() }

    override fun loadNotificationPreferencesFor(
        userIds: Collection<String>,
    ): Map<String, NotificationPreferences> = synchronized(lock) {
        userIds.distinct().associateWith { notificationPreferences[it] ?: NotificationPreferences() }
    }

    override fun saveNotificationPreferences(
        userId: String,
        preferences: NotificationPreferences,
    ) {
        synchronized(lock) { notificationPreferences[userId] = preferences }
    }

    override fun addNotifications(notifications: List<NotificationRecord>) {
        synchronized(lock) {
            addNotificationRows(notifications)
        }
    }

    override fun createScheduledNotification(
        notification: NotificationRecord,
        outbox: PushOutboxRecord,
    ): Boolean {
        val dedupeKey = notification.dedupeKey?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("Scheduled notification requires a dedupe key")
        synchronized(lock) {
            val existing = notifications[notification.userId].orEmpty().values
            if (existing.any { it.dedupeKey == dedupeKey }) return false
            if (outbox.id in pushOutbox) return false
            addNotificationRows(listOf(notification))
            pushOutbox[outbox.id] = outbox
            return true
        }
    }

    override fun loadDeviceTokens(userId: String): List<DeviceTokenRecord> = synchronized(lock) {
        deviceTokens[userId].orEmpty().values.sortedBy { it.token }
    }

    override fun registerDeviceToken(userId: String, token: String, platform: String, now: Instant) {
        synchronized(lock) {
            val previousOwner = deviceOwners[token]
            if (previousOwner != null && previousOwner != userId) {
                deviceTokens[previousOwner]?.remove(token)
            }
            deviceTokens.getOrPut(userId) { mutableMapOf() }[token] =
                DeviceTokenRecord(userId = userId, token = token, platform = platform, updatedAt = now)
            deviceOwners[token] = userId
        }
    }

    override fun unregisterDeviceToken(userId: String, token: String) {
        synchronized(lock) {
            deviceTokens[userId]?.remove(token)
            if (deviceOwners[token] == userId) deviceOwners.remove(token)
        }
    }

    override fun loadPushOutbox(): List<PushOutboxRecord> = synchronized(lock) {
        pushOutbox.values.sortedWith(compareBy<PushOutboxRecord> { it.createdAt }.thenBy { it.id })
    }

    override fun loadDuePushOutbox(now: Instant): List<PushOutboxRecord> = synchronized(lock) {
        pushOutbox.values
            .filter { (it.nextAttemptAt ?: it.createdAt) <= now }
            .sortedWith(
                compareBy<PushOutboxRecord> { it.nextAttemptAt ?: it.createdAt }.thenBy { it.id },
            )
    }

    override fun claimPushOutbox(
        record: PushOutboxRecord,
        workerId: String,
        now: Instant,
        lease: Duration,
    ): Boolean = synchronized(lock) {
        val nowMs = now.toEpochMilli()
        val current = pushOutboxClaims[record.id]
        if (current == null || current.second < nowMs) {
            pushOutboxClaims[record.id] = workerId to now.plus(lease).toEpochMilli()
            true
        } else {
            false
        }
    }

    override fun savePushOutbox(record: PushOutboxRecord, previous: PushOutboxRecord?) {
        synchronized(lock) {
            pushOutbox[record.id] = record
            pushOutboxClaims.remove(record.id)
        }
    }

    override fun deletePushOutbox(record: PushOutboxRecord) {
        synchronized(lock) {
            pushOutbox.remove(record.id)
            pushOutboxClaims.remove(record.id)
        }
    }

    override fun recordFailedPush(record: FailedPushRecord) {
        synchronized(lock) { failedPushes[record.id] = record }
    }

    override fun loadFailedPushes(): List<FailedPushRecord> = synchronized(lock) {
        failedPushes.values.sortedWith(compareBy<FailedPushRecord> { it.failedAt }.thenBy { it.id })
    }

    override fun loadNotificationFanout(): List<NotificationFanoutRecord> = synchronized(lock) {
        notificationFanout.values.sortedWith(
            compareBy<NotificationFanoutRecord> { it.createdAt }.thenBy { it.id },
        )
    }

    override fun claimNotificationFanout(
        event: NotificationFanoutRecord,
        workerId: String,
        now: Instant,
        lease: Duration,
    ): Boolean = synchronized(lock) {
        val nowMs = now.toEpochMilli()
        val current = fanoutClaims[event.id]
        if (current == null || current.second < nowMs) {
            fanoutClaims[event.id] = workerId to now.plus(lease).toEpochMilli()
            true
        } else {
            false
        }
    }

    override fun applyNotificationFanout(event: NotificationFanoutRecord) {
        synchronized(lock) {
            event.recipientIds.distinct().forEach { recipientId ->
                val notificationId = "notification-${event.id}-$recipientId"
                if (notifications[recipientId]?.containsKey(notificationId) != true) {
                    addNotificationRows(
                        listOf(
                            NotificationRecord(
                                userId = recipientId,
                                id = notificationId,
                                clubId = event.clubId,
                                kind = event.kind,
                                actorId = event.actorId,
                                bookId = event.bookId,
                                meetingId = event.meetingId,
                                createdAt = event.createdAt,
                            ),
                        ),
                    )
                }
                val outboxId = "push-${event.id}-$recipientId"
                if (outboxId !in pushOutbox) {
                    pushOutbox[outboxId] = PushOutboxRecord(
                        id = outboxId,
                        notificationId = notificationId,
                        userId = recipientId,
                        clubId = event.clubId,
                        kind = event.kind,
                        actorId = event.actorId,
                        bookId = event.bookId,
                        meetingId = event.meetingId,
                        createdAt = event.createdAt,
                    )
                }
            }
            notificationFanout.remove(event.id)
            fanoutClaims.remove(event.id)
        }
    }

    private fun applyNotificationWrites(writes: NotificationWrites) {
        addNotificationRows(writes.notifications)
        writes.outbox.forEach { pushOutbox[it.id] = it }
        writes.fanout.forEach { notificationFanout[it.id] = it }
    }

    private fun addNotificationRows(rows: List<NotificationRecord>) {
        rows.forEach { notification ->
            this.notifications.getOrPut(notification.userId) { mutableMapOf() }[notification.id] =
                notification
        }
    }

    override fun markNotificationsRead(
        notifications: List<NotificationRecord>,
        readAt: Instant,
    ) {
        synchronized(lock) {
            notifications.forEach { notification ->
                val rows = this.notifications[notification.userId] ?: return@forEach
                val existing = rows[notification.id] ?: return@forEach
                rows[notification.id] = existing.copy(readAt = existing.readAt ?: readAt)
            }
        }
    }

    override fun listMemberships(userId: String): List<MembershipRecord> = synchronized(lock) {
        membershipIndex[userId].orEmpty().map { (clubId, membership) ->
            MembershipRecord(clubId, membership)
        }.sortedBy { it.clubId }
    }

    override fun revokeItem(
        userId: String,
        mediaId: String,
        deletePersonally: Boolean,
        now: Instant,
        archives: List<ClubArchive>,
    ) {
        synchronized(lock) {
            val key = userId to mediaId
            if (deletePersonally) {
                memberItems.remove(key)
            } else {
                memberItems[key]?.let { row ->
                    memberItems[key] = row.copy(
                        share = ItemSharing.revokeFromClub(row.share, now),
                        version = row.version + 1,
                    )
                }
            }
            archives.forEach { applyArchive(it) }
            recordActiveMemberWrites(userId, now)
        }
    }

    override fun shareItem(userId: String, mediaId: String, now: Instant) {
        synchronized(lock) {
            val key = userId to mediaId
            memberItems[key]?.let { row ->
                memberItems[key] = row.copy(
                    share = ItemSharing.shareAgain(row.share),
                    version = row.version + 1,
                )
            }
            val index = membershipIndex[userId] ?: return
            index.keys.toList().forEach { clubId ->
                val clubMembers = members[clubId] ?: return@forEach
                val member = clubMembers[userId] ?: return@forEach
                val cleared = member.membership.copy(
                    clubDataHiddenAt = null,
                    memberDeletedAt = null,
                    lastWriteAt = if (member.membership.status == MembershipStatus.ACTIVE) {
                        now
                    } else {
                        member.membership.lastWriteAt
                    },
                )
                clubMembers[userId] = member.copy(membership = cleared)
                index[clubId] = cleared
            }
        }
    }

    override fun clearMemberDeleted(userId: String, now: Instant) {
        synchronized(lock) {
            clearMemberDeletedFlags(userId, now)
        }
    }

    private fun clearMemberDeletedFlags(userId: String, now: Instant) {
        val index = membershipIndex[userId] ?: return
        index.keys.toList().forEach { clubId ->
            val clubMembers = members[clubId] ?: return@forEach
            val member = clubMembers[userId] ?: return@forEach
            if (member.membership.memberDeletedAt == null && index[clubId]?.memberDeletedAt == null) {
                return@forEach
            }
            val cleared = member.membership.copy(
                memberDeletedAt = null,
                lastWriteAt = if (member.membership.status == MembershipStatus.ACTIVE) {
                    now
                } else {
                    member.membership.lastWriteAt
                },
            )
            clubMembers[userId] = member.copy(membership = cleared)
            index[clubId] = cleared
        }
    }

    override fun clearMemberData(
        userId: String,
        deletePersonally: Boolean,
        now: Instant,
        archives: List<ClubArchive>,
    ) {
        synchronized(lock) {
            val keys = memberItems.keys.filter { it.first == userId }
            if (deletePersonally) {
                keys.forEach { key ->
                    memberItems.remove(key)
                }
                val index = membershipIndex.getOrPut(userId) { mutableMapOf() }
                index.keys.toList().forEach { clubId ->
                    val clubMembers = members[clubId] ?: return@forEach
                    val member = clubMembers[userId] ?: return@forEach
                    val updated = member.membership.copy(
                        memberDeletedAt = member.membership.memberDeletedAt ?: now,
                        lastWriteAt = if (member.membership.status == MembershipStatus.ACTIVE) {
                            now
                        } else {
                            member.membership.lastWriteAt
                        },
                    )
                    clubMembers[userId] = member.copy(membership = updated)
                    index[clubId] = updated
                }
            } else {
                keys.forEach { key ->
                    memberItems[key]?.let { row ->
                        memberItems[key] = row.copy(
                            share = ItemSharing.revokeFromClub(row.share, now),
                            version = row.version + 1,
                        )
                    }
                }
                recordActiveMemberWrites(userId, now)
            }
            archives.forEach { applyArchive(it) }
        }
    }

    private fun recordActiveMemberWrites(userId: String, now: Instant) {
        val index = membershipIndex[userId] ?: return
        index.keys.toList().forEach { clubId ->
            val member = members[clubId]?.get(userId) ?: return@forEach
            if (member.membership.status == MembershipStatus.ACTIVE) {
                val updated = member.copy(
                    membership = member.membership.copy(lastWriteAt = now),
                )
                members.getValue(clubId)[userId] = updated
                index[clubId] = updated.membership
            }
        }
    }

    private fun applyArchive(archive: ClubArchive) {
        val effect = archive.effect
        if (effect.archiveBook) {
            val clubBooks = bookItems[archive.clubId]
            val book = clubBooks?.get(effect.bookId)
            if (clubBooks != null && book != null && book.archivedAt == null) {
                clubBooks[effect.bookId] = book.copy(archivedAt = effect.archivedAt)
            }
        }
        val clubMeetings = meetings[archive.clubId]
        effect.meetingIds.forEach { clubMeetings?.remove(it) }
        val clubRsvps = rsvps[archive.clubId]
        effect.rsvpKeys.forEach { clubRsvps?.remove(it) }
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
        joinRequests: List<JoinRequestRecord>,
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
            this.joinRequests[clubId] = joinRequests.associateBy { it.request.userId }.toMutableMap()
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
                    totalChapters = book.totalChapters,
                    chapterStartPages = book.chapterStartPages,
                    genres = book.genres,
                    totalSeasons = book.totalSeasons,
                    totalEpisodes = book.totalEpisodes,
                    seasonEpisodeCounts = book.seasonEpisodeCounts,
                    providerRatingTenths = book.providerRatingTenths,
                    providerRatingCount = book.providerRatingCount,
                )
                book.id to BookItemRecord(
                    id = book.id,
                    mediaId = book.mediaId,
                    totalChapters = book.totalChapters,
                    createdAt = book.createdAt,
                )
            }.toMutableMap()
            val bookMediaIds = books.associate { it.id to it.mediaId }
            participations.forEach { record ->
                val mediaId = bookMediaIds[record.bookId]
                    ?: throw IllegalArgumentException("Unknown book ${record.bookId} in seed")
                val key = record.memberId to mediaId
                memberItems[key] = MemberItemRow(
                    participation = record.participation,
                    share = record.share,
                    version = record.version,
                )
                // Seed rows are explicitly provided fixtures; creation time stays unknown.
            }
            membershipIndex.values.forEach { entries -> entries.remove(clubId) }
            members.forEach { member ->
                membershipIndex.getOrPut(member.id) { mutableMapOf() }[clubId] = member.membership
            }
        }
    }

    override fun createMeeting(
        clubId: String,
        meeting: Meeting,
        memberId: String,
        now: Instant,
        notificationWrites: NotificationWrites,
        rsvpResponse: Rsvp?,
    ) {
        synchronized(lock) {
            if (clubId !in clubs) throw MeetingConflictException("Club $clubId not found")
            val clubMeetings = meetings.getOrPut(clubId) { mutableMapOf() }
            if (meeting.id in clubMeetings) {
                throw MeetingConflictException("Meeting ${meeting.id} already exists")
            }
            recordMemberWrite(clubId, memberId, now)
            clubMeetings[meeting.id] = MeetingRecord(meeting = meeting, version = 1)
            if (rsvpResponse != null) {
                rsvps.getOrPut(clubId) { mutableMapOf() }[meeting.id to memberId] = rsvpResponse
            }
            applyNotificationWrites(notificationWrites)
        }
    }

    override fun updateMeeting(
        clubId: String,
        meetingId: String,
        expectedVersion: Int,
        meeting: Meeting,
        memberId: String,
        now: Instant,
        notificationWrites: NotificationWrites,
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
            applyNotificationWrites(notificationWrites)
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

    override fun deleteUntouchedItem(
        clubId: String,
        effect: DeleteItemEffect,
        memberId: String,
        now: Instant,
    ) {
        synchronized(lock) {
            if (effect.archiveBook) {
                val clubBooks = bookItems[clubId]
                    ?: throw ItemConflictException("Club $clubId not found")
                val book = clubBooks[effect.bookId]
                    ?: throw ItemConflictException("Book ${effect.bookId} not found")
                if (book.archivedAt != null) {
                    throw ItemConflictException("Book ${effect.bookId} is already archived")
                }
            }
            try {
                recordMemberWrite(clubId, memberId, now)
            } catch (e: MeetingConflictException) {
                throw ItemConflictException(e.message ?: "Member is not active", e)
            }
            applyArchive(ClubArchive(clubId, effect))
        }
    }

    override fun createSeries(
        clubId: String,
        series: MeetingSeries,
        memberId: String,
        now: Instant,
        notificationWrites: NotificationWrites,
    ) {
        synchronized(lock) {
            if (clubId !in clubs) throw MeetingConflictException("Club $clubId not found")
            val clubSeries = this.series.getOrPut(clubId) { mutableMapOf() }
            if (series.id in clubSeries) {
                throw MeetingConflictException("Series ${series.id} already exists")
            }
            recordMemberWrite(clubId, memberId, now)
            clubSeries[series.id] = SeriesRecord(series = series, version = 1)
            applyNotificationWrites(notificationWrites)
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
        notificationWrites: NotificationWrites,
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
            applyNotificationWrites(notificationWrites)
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
        notificationWrites: NotificationWrites,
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
            applyNotificationWrites(notificationWrites)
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
        effects: List<ProposalEffect>,
        notificationWrites: NotificationWrites,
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
            val deleteClub = effects.any { it is DeleteClubEffect }
            effects.forEach { effect -> applyEffect(clubId, effect) }
            if (deleteClub) {
                cleanupDeletedClub(clubId)
            } else {
                clubProposals[proposal.id] = proposal.copy(version = 1)
            }
            applyNotificationWrites(notificationWrites)
        }
    }

    private fun cleanupDeletedClub(clubId: String) {
        clubs.remove(clubId)
        bookItems.remove(clubId)
        meetings.remove(clubId)
        rsvps.remove(clubId)
        series.remove(clubId)
        proposals.remove(clubId)
        questions.remove(clubId)
        joinRequests.remove(clubId)
        invites.values.removeAll { it.clubId == clubId }
    }

    override fun updateProposals(
        clubId: String,
        updates: List<ProposalUpdate>,
        memberId: String?,
        now: Instant,
        requireOwner: Boolean,
        notificationWrites: NotificationWrites,
    ) {
        synchronized(lock) {
            try {
                val club = clubs[clubId] ?: throw ProposalConflictException("Club $clubId not found")
                if (requireOwner && club.ownerId != memberId) {
                    throw ProposalConflictException("Only the club owner can decide proposals")
                }
                if (memberId != null) recordMemberWrite(clubId, memberId, now)
                applyProposalUpdates(clubId, updates, now)
                applyNotificationWrites(notificationWrites)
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

    private fun validateProposalUpdates(clubId: String, updates: List<ProposalUpdate>) {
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
    }

    private fun applyProposalUpdates(
        clubId: String,
        updates: List<ProposalUpdate>,
        now: Instant,
    ) {
        if (updates.isEmpty()) return
        validateProposalUpdates(clubId, updates)
        val clubProposals = proposals[clubId]
            ?: throw ProposalConflictException("Club $clubId not found")
        val deleteClub = updates.any { update ->
            update.effects.any { it is DeleteClubEffect }
        }
        updates.forEach { update ->
            update.effects.forEach { effect -> applyEffect(clubId, effect) }
        }
        if (deleteClub) {
            // Club-owned rows are hard-deleted; member-owned rows and memberships stay.
            cleanupDeletedClub(clubId)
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
                val club = clubs[clubId]
                    ?: throw ProposalConflictException("Club $clubId not found")
                if (club.ownerId == effect.targetId) {
                    throw ProposalConflictException("The club owner cannot be kicked")
                }
                val clubMembers = members[clubId]
                    ?: throw ProposalConflictException("Club $clubId not found")
                val member = clubMembers[effect.targetId]
                    ?: throw ProposalConflictException("Member ${effect.targetId} not found")
                if (member.membership.status != MembershipStatus.ACTIVE) {
                    throw ProposalConflictException("Only active members can be kicked")
                }
                val updated = member.copy(
                    membership = MembershipRules.kick(member.membership, effect.kickedAt),
                )
                clubMembers[effect.targetId] = updated
                membershipIndex.getOrPut(effect.targetId) { mutableMapOf() }[clubId] =
                    updated.membership
            }
            is RevokeMemberDataEffect -> {
                val club = clubs[clubId]
                    ?: throw ProposalConflictException("Club $clubId not found")
                if (club.ownerId == effect.targetId) {
                    throw ProposalConflictException("The club owner's data cannot be revoked")
                }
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
            is DeleteSeriesEffect -> applyDeleteSeriesEffect(clubId, effect)
            is DeleteClubEffect -> Unit
        }
    }

    private fun applyDeleteSeriesEffect(clubId: String, effect: DeleteSeriesEffect) {
        val clubSeries = series[clubId]
            ?: throw ProposalConflictException("Club $clubId not found")
        val existing = clubSeries[effect.seriesId]
            ?: throw ProposalConflictException("Series ${effect.seriesId} not found")
        if (existing.version != effect.expectedVersion) {
            throw ProposalConflictException("Series ${effect.seriesId} version conflict")
        }
        clubSeries.remove(effect.seriesId)
        val clubMeetings = meetings[clubId]
        effect.meetingIds.forEach { clubMeetings?.remove(it) }
        val clubRsvps = rsvps[clubId]
        effect.rsvpKeys.forEach { clubRsvps?.remove(it) }
    }

    private fun applyDeleteQuestionEffect(clubId: String, effect: DeleteQuestionEffect) {
        val tombstone = effect.tombstoneQuestion
        if (tombstone != null) {
            val clubQuestions = questions.getOrPut(clubId) { mutableMapOf() }
            if (tombstone.id in clubQuestions) {
                throw ProposalConflictException("Question ${tombstone.id} already exists")
            }
            clubQuestions[tombstone.id] = tombstone
            return
        }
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
        applyArchive(ClubArchive(clubId, effect))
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
