package com.flo.mediaclub.backend

import com.flo.mediaclub.domain.ActionPermission
import com.flo.mediaclub.domain.ClubPermissions
import com.flo.mediaclub.domain.ClubPrivacy
import com.flo.mediaclub.domain.Invite
import com.flo.mediaclub.domain.InviteKind
import com.flo.mediaclub.domain.ItemShare
import com.flo.mediaclub.domain.ItemSharing
import com.flo.mediaclub.domain.JoinRequest
import com.flo.mediaclub.domain.JoinRequestStatus
import com.flo.mediaclub.domain.LinkPermission
import com.flo.mediaclub.domain.Meeting
import com.flo.mediaclub.domain.MeetingSeries
import com.flo.mediaclub.domain.SeriesFrequency
import com.flo.mediaclub.domain.MeetingStatus
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.MediaTypes
import com.flo.mediaclub.domain.Membership
import com.flo.mediaclub.domain.MembershipStatus
import com.flo.mediaclub.domain.NotificationKind
import com.flo.mediaclub.domain.NotificationPreferences
import com.flo.mediaclub.domain.Outcome
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import com.flo.mediaclub.domain.Proposal
import com.flo.mediaclub.domain.ProposalKind
import com.flo.mediaclub.domain.Question
import com.flo.mediaclub.domain.QuestionScope
import com.flo.mediaclub.domain.ReadingEvent
import com.flo.mediaclub.domain.Rating
import com.flo.mediaclub.domain.Rsvp
import software.amazon.awssdk.services.dynamodb.DynamoDbClient
import software.amazon.awssdk.services.dynamodb.model.AttributeValue
import software.amazon.awssdk.services.dynamodb.model.BatchGetItemRequest
import software.amazon.awssdk.services.dynamodb.model.BatchWriteItemRequest
import software.amazon.awssdk.services.dynamodb.model.ConditionCheck
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException
import software.amazon.awssdk.services.dynamodb.model.Delete
import software.amazon.awssdk.services.dynamodb.model.DeleteItemRequest
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest
import software.amazon.awssdk.services.dynamodb.model.KeysAndAttributes
import software.amazon.awssdk.services.dynamodb.model.Put
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest
import software.amazon.awssdk.services.dynamodb.model.PutRequest
import software.amazon.awssdk.services.dynamodb.model.QueryRequest
import software.amazon.awssdk.services.dynamodb.model.ScanRequest
import software.amazon.awssdk.services.dynamodb.model.TransactWriteItem
import software.amazon.awssdk.services.dynamodb.model.TransactWriteItemsRequest
import software.amazon.awssdk.services.dynamodb.model.TransactionCanceledException
import software.amazon.awssdk.services.dynamodb.model.Update
import software.amazon.awssdk.services.dynamodb.model.UpdateItemRequest
import software.amazon.awssdk.services.dynamodb.model.WriteRequest
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * Single-table DynamoDB store for the books slice.
 *
 * Item layout:
 * - Under `PK = MEDIA#<provider>:<providerId>`:
 *   - `META` — shared catalogue metadata (provider, providerId, title, authors, pages, audioSeconds, coverUrl, releaseYear, fetchedAt)
 * - Under `PK = CLUB#<clubId>`:
 *   - `META` — club id, name, privacy
 *   - `MEMBER#<memberId>` — member id, name, membership status, lastWriteAt, access flags
 *   - `BOOK#<bookId>` — club item: `mediaId`, optional club-owned `totalChapters`, `createdAt`, optional `archivedAt`
 *   - `MEETING#<meetingId>` — club-owned meeting: `startsAt`, optional `bookId`, status, timestamps, `version`, plus `seriesId`, `occurrenceSlot`, `pickerId` for series occurrences
 *   - `RSVP#<meetingId>#<memberId>` — member-owned RSVP (`YES`/`NO`); absent row means no response
 *   - `SERIES#<seriesId>` — club-owned recurring series: `dayOfWeek`, `localTime`, `timeZone`, `rotation`, `rotationOrder`, `rotationStartSlot`, timestamps, `version`
 *   - `PROPOSAL#<proposalId>` — club-owned proposal: `kind`, optional `bookId`/`questionId`/`targetId`, `outcome`, optional `decidedBy`, `createdBy`, timestamps, `version`
 *   - `JOIN_REQUEST#<userId>` — one join request row per user and club with status, name, requested/decided timestamps, decider, `version`
 *   - `QUESTION#<questionId>` — club-owned custom question: `prompt`, `scope`, optional `bookId`, `createdBy`, timestamps, optional `archivedAt`, `default`
 * - Under `PK = USER#<userId>`:
 *   - `MEMBERSHIP#<clubId>` - my-clubs index row mirroring membership status
 *   - `ITEM#<mediaId>` - member-owned item row shared by every club containing that canonical title: progress/current completion/rating/like/answers/flags, `clubDeletedAt`/`personalDeletedAt`, and `version`
 * - Under `PK = INVITE#<code>`:
 *   - `META` — invite code, clubId, createdBy, createdAt, expiresAt
 * - Under `PK = CLUB_INDEX`:
 *   - `CLUB#<clubId>` — club registry row written with the club META row so the
 *     scheduled sweep can list every club with one query instead of a table scan
 *
 * Legacy per-club `PARTICIPATION#` rows and old `COMPLETION#` rows are
 * ignored; the app is in pre-release and they are disposable (see
 * docs/ARCHITECTURE.md).
 */
class DynamoClubStore(
    private val client: DynamoDbClient,
    private val tableName: String,
) : ClubStore {
    override fun loadClub(clubId: String): ClubRecords? {
        val pk = pk(clubId)
        val items = queryAll(pk)
        val meta = items.firstOrNull { it.sk() == "META" } ?: return null

        val members = items.filter { it.sk().startsWith("MEMBER#") }
            .map { item ->
                MemberRecord(
                    id = item.string("memberId") ?: item.sk().removePrefix("MEMBER#"),
                    name = item.string("name").orEmpty(),
                    membership = Membership(
                        status = item.string("membershipStatus")
                            ?.let { runCatching { MembershipStatus.valueOf(it) }.getOrNull() }
                            ?: MembershipStatus.ACTIVE,
                        lastWriteAt = item.string("lastWriteAt")?.let(Instant::parse),
                        clubDataHiddenAt = item.string("clubDataHiddenAt")?.let(Instant::parse),
                        memberDeletedAt = item.string("memberDeletedAt")?.let(Instant::parse),
                    ),
                )
            }
            .sortedBy { it.id }

        val bookItems = items.filter { it.sk().startsWith("BOOK#") }
            .mapNotNull(::parseBookItem)

        val mediaById = loadMedia(bookItems.map { it.mediaId }.distinct())
        val books = bookItems.map { item ->
            val media = mediaById[item.mediaId]
                ?: throw IllegalStateException(
                    "Malformed BOOK row ${item.id}: missing media ${item.mediaId}",
                )
            val resolvedTotalChapters = item.totalChapters ?: media.totalChapters
            BookRecord(
                id = item.id,
                mediaId = item.mediaId,
                title = media.title,
                authors = media.authors,
                totalPages = media.totalPages,
                totalChapters = resolvedTotalChapters,
                chapterStartPages = media.chapterStartPages
                    .takeIf { starts -> starts.isNotEmpty() && starts.size == resolvedTotalChapters }
                    .orEmpty(),
                audioSeconds = media.audioSeconds,
                coverUrl = media.coverUrl,
                releaseYear = media.releaseYear,
                createdAt = item.createdAt,
                mediaType = media.mediaType,
                overview = media.overview,
                genres = media.genres,
                totalSeasons = media.totalSeasons,
                totalEpisodes = media.totalEpisodes,
                seasonEpisodeCounts = media.seasonEpisodeCounts,
                providerRatingTenths = media.providerRatingTenths,
                providerRatingCount = media.providerRatingCount,
            )
        }.sortedWith(compareBy({ it.createdAt }, { it.id }))

        val participations = loadClubParticipations(members, books)

        return ClubRecords(
            club = parseClubRecord(clubId, meta),
            members = members,
            books = books,
            participations = participations,
            meetings = items.filter { it.sk().startsWith("MEETING#") }
                .map { parseMeeting(it) }
                .sortedWith(compareBy({ it.meeting.startsAt }, { it.meeting.id })),
            rsvps = items.filter { it.sk().startsWith("RSVP#") }
                .mapNotNull { item ->
                    val meetingId = item.string("meetingId")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    val memberId = item.string("memberId")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    val response = item.string("response")
                        ?.let { runCatching { Rsvp.valueOf(it) }.getOrNull() }
                        ?: throw IllegalStateException("Malformed RSVP row ${item.sk()}: invalid response")
                    RsvpRecord(meetingId = meetingId, memberId = memberId, response = response)
                }
                .sortedWith(compareBy({ it.meetingId }, { it.memberId })),
            series = items.filter { it.sk().startsWith("SERIES#") }
                .map { parseSeries(it) }
                .sortedWith(compareBy({ it.series.createdAt }, { it.series.id })),
            proposals = items.filter { it.sk().startsWith("PROPOSAL#") }
                .map { parseProposal(it) }
                .sortedWith(compareBy({ it.createdAt }, { it.id })),
            questions = items.filter { it.sk().startsWith("QUESTION#") }
                .map { parseQuestion(it) }
                .sortedWith(compareBy({ it.createdAt }, { it.id })),
            joinRequests = items.filter { it.sk().startsWith("JOIN_REQUEST#") }
                .map { parseJoinRequestRecord(it) }
                .sortedWith(compareBy({ it.request.requestedAt }, { it.request.userId })),
        )
    }

    private fun parseClubRecord(id: String, item: Map<String, AttributeValue>): ClubRecord =
        ClubRecord(
            id = id,
            name = item.string("name") ?: id,
            privacy = parsePrivacy(item.string("privacy")),
            ownerId = item.string("ownerId").orEmpty(),
            permissions = parsePermissions(item),
        )

    private fun parsePermissions(item: Map<String, AttributeValue>): ClubPermissions =
        ClubPermissions(
            deleteItem = parseActionPermission(item.string("permDeleteItem")),
            deleteQuestion = parseActionPermission(item.string("permDeleteQuestion")),
            deleteSeries = parseActionPermission(item.string("permDeleteSeries")),
            kickMember = parseActionPermission(item.string("permKickMember")),
            revokeMemberData = parseActionPermission(item.string("permRevokeMemberData")),
            deleteClub = parseActionPermission(item.string("permDeleteClub")),
            linkPermission = item.string("permLink")
                ?.let { runCatching { LinkPermission.valueOf(it) }.getOrNull() }
                ?: LinkPermission.REQUEST,
        )

    private fun parseActionPermission(raw: String?): ActionPermission =
        raw?.let { runCatching { ActionPermission.valueOf(it) }.getOrNull() }
            ?: ActionPermission.PROPOSE

    /**
     * Joins each member's global item rows to the club's books by canonical
     * media id. Legacy per-club `PARTICIPATION#` rows are ignored.
     */
    private fun loadClubParticipations(
        members: List<MemberRecord>,
        books: List<BookRecord>,
    ): List<ParticipationRecord> {
        if (members.isEmpty() || books.isEmpty()) return emptyList()
        val booksByMediaId = books.groupBy { it.mediaId }
        val records = mutableListOf<ParticipationRecord>()
        members.forEach { member ->
            val userRows = queryAll(userPk(member.id))
            val items = userRows.filter { it.sk().startsWith("ITEM#") }
            if (items.isEmpty()) return@forEach
            items.forEach { item ->
                val mediaId = mediaIdOf(item)
                val matchingBooks = booksByMediaId[mediaId] ?: return@forEach
                val parsed = parseMemberItem(item)
                matchingBooks.forEach { book ->
                    records += ParticipationRecord(
                        bookId = book.id,
                        memberId = member.id,
                        participation = parsed.participation,
                        version = parsed.version,
                        share = parsed.share,
                    )
                }
            }
        }
        return records
    }

    private fun mediaIdOf(item: Map<String, AttributeValue>): String =
        item.string("mediaId")?.takeIf { it.isNotBlank() }
            ?: item.sk().removePrefix("ITEM#")

    private fun parseReadingEvent(value: AttributeValue): ReadingEvent? {
        val raw = value.s()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val parts = raw.split(':')
        if (parts.size != 3) return null
        val millis = parts[0].toLongOrNull() ?: return null
        val percent = parts[1].toIntOrNull()?.coerceIn(0, 100) ?: return null
        val completed = when (parts[2]) {
            "1", "true" -> true
            "0", "false" -> false
            else -> return null
        }
        return ReadingEvent(
            at = Instant.ofEpochMilli(millis),
            percent = percent,
            completed = completed,
        )
    }

    private fun readingEventValue(event: ReadingEvent): AttributeValue =
        s("${event.at.toEpochMilli()}:${event.percent}:${if (event.completed) 1 else 0}")

    private data class ParsedMemberItem(
        val participation: Participation,
        val share: ItemShare,
        val version: Int,
        val createdAt: Instant? = null,
        val totalChaptersOverride: Int? = null,
    )

    private fun parseMemberItem(
        item: Map<String, AttributeValue>,
    ): ParsedMemberItem {
        val row = "MEMBER_ITEM row ${item.sk()}"
        val progress = when (val method = item.string("progressMethod")) {
            null -> Progress.Untracked
            ProgressMethod.SEASON_EPISODE.name -> {
                val counts = item["seasonEpisodeCounts"]?.l().orEmpty().mapNotNull { value ->
                    value.n()?.toIntOrNull()
                }
                if (counts.isEmpty()) {
                    Progress.Untracked
                } else {
                    runCatching {
                        Progress.SeasonEpisode(
                            currentSeason = item.int("currentSeason") ?: 0,
                            currentEpisode = item.int("currentEpisode") ?: 0,
                            seasonEpisodeCounts = counts,
                        )
                    }.getOrElse { Progress.Untracked }
                }
            }
            else -> runCatching {
                Progress.Tracked(
                    method = ProgressMethod.valueOf(method),
                    current = item.int("current") ?: 0,
                    total = item.int("total") ?: 0,
                )
            }.getOrElse { Progress.Untracked }
        }
        val answers = item["answers"]?.m()
            ?.mapValues { (_, value) -> value.s().orEmpty() }
            .orEmpty()
        val readingHistory = item["readingHistory"]?.l().orEmpty()
            .mapNotNull(::parseReadingEvent)
        val lastReadingActivityAt = item.string("lastReadingActivityAt")?.let {
            parseInstantOrThrow("$row lastReadingActivityAt", it)
        } ?: readingHistory.lastOrNull()?.at
        return ParsedMemberItem(
            participation = Participation(
                progress = progress,
                completed = item.bool("completed") ?: false,
                completedAt = item.string("completedAt")?.let {
                    parseInstantOrThrow("$row completedAt", it)
                },
                rating = item.int("ratingTenths")?.let { Rating.fromTenths(it) },
                liked = item.bool("liked") ?: false,
                answers = answers,
                hidden = item.bool("hidden") ?: false,
                skipped = item.bool("skipped") ?: false,
                lastReadingActivityAt = lastReadingActivityAt,
                readingHistory = readingHistory,
            ),
            share = ItemShare(
                clubHiddenAt = item.string("clubDeletedAt")?.let {
                    parseInstantOrThrow("$row clubDeletedAt", it)
                },
                personalDeletedAt = item.string("personalDeletedAt")?.let {
                    parseInstantOrThrow("$row personalDeletedAt", it)
                },
            ),
            version = item.int("version") ?: 0,
            createdAt = item.string("createdAt")?.let {
                parseInstantOrThrow("$row createdAt", it)
            },
            totalChaptersOverride = item.int("totalChaptersOverride"),
        )
    }

    override fun loadMemberItems(userId: String): List<MemberItemRecord> {
        val rows = queryAll(userPk(userId))
        val items = rows.filter { it.sk().startsWith("ITEM#") }
        if (items.isEmpty()) return emptyList()
        val mediaById = loadMedia(items.map { mediaIdOf(it) }.distinct())
        return items.mapNotNull { item ->
            val mediaId = mediaIdOf(item)
            val media = mediaById[mediaId] ?: return@mapNotNull null
            val parsed = parseMemberItem(item)
            MemberItemRecord(
                media = media,
                participation = parsed.participation,
                share = parsed.share,
                version = parsed.version,
                createdAt = parsed.createdAt,
                totalChaptersOverride = parsed.totalChaptersOverride,
            )
        }.sortedWith(compareBy({ it.media.title.lowercase() }, { it.media.mediaId }))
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
        val userRows = queryAll(userPk(userId))
        val existing = userRows.firstOrNull { it.sk() == "ITEM#$mediaId" }
        val existingParsed = existing?.let(::parseMemberItem)
        val itemPut = Put.builder()
            .tableName(tableName)
            .item(
                memberItem(
                    pk = userPk(userId),
                    mediaId = mediaId,
                    userId = userId,
                    version = expectedVersion + 1,
                    participation = participation,
                    share = share,
                    createdAt = existingParsed?.createdAt ?: now,
                    totalChaptersOverride = if (totalChaptersOverride != null) {
                        totalChaptersOverride
                    } else {
                        existingParsed?.totalChaptersOverride
                    },
                ),
            )
            .conditionExpression(
                if (expectedVersion == 0) {
                    "attribute_not_exists(PK)"
                } else {
                    "attribute_exists(PK) AND #version = :expectedVersion"
                },
            )
            .apply {
                if (expectedVersion != 0) {
                    expressionAttributeNames(mapOf("#version" to "version"))
                    expressionAttributeValues(
                        mapOf(":expectedVersion" to n(expectedVersion.toString())),
                    )
                }
            }
            .build()
        val writes = mutableListOf(TransactWriteItem.builder().put(itemPut).build())
        val seen = mutableSetOf<String>()
        userRows
            .filter { it.sk().startsWith("MEMBERSHIP#") && it.string("memberDeletedAt") != null }
            .mapNotNull { item ->
                item.string("clubId")?.takeIf { it.isNotBlank() }
                    ?: item.sk().removePrefix("MEMBERSHIP#").takeIf { it.isNotBlank() }
            }
            .distinct()
            .forEach { clubId ->
                val clubPk = pk(clubId)
                listOf(
                    clubPk to "MEMBER#$userId",
                    userPk(userId) to "MEMBERSHIP#$clubId",
                ).forEach { (partition, sortKey) ->
                    if (!seen.add("$partition|$sortKey")) return@forEach
                    val update = Update.builder()
                        .tableName(tableName)
                        .key(key(partition, sortKey))
                        .updateExpression("SET lastWriteAt = :now REMOVE memberDeletedAt")
                        .conditionExpression("attribute_exists(PK)")
                        .expressionAttributeValues(mapOf(":now" to s(now.toString())))
                        .build()
                    writes += TransactWriteItem.builder().update(update).build()
                }
            }
        try {
            client.transactWriteItems(
                TransactWriteItemsRequest.builder().transactItems(writes).build(),
            )
        } catch (e: TransactionCanceledException) {
            throw MemberDataConflictException("Member data changed concurrently", e)
        }
    }

    override fun loadNotifications(userId: String): List<NotificationRecord> =
        queryAll(userPk(userId), skPrefix = "NOTIFICATION#")
            .mapNotNull(::parseNotification)
            .sortedWith(compareByDescending<NotificationRecord> { it.createdAt }.thenBy { it.id })

    override fun loadNotificationPreferences(userId: String): NotificationPreferences {
        val item = client.getItem(
            GetItemRequest.builder()
                .tableName(tableName)
                .key(key(userPk(userId), "NOTIFICATION_PREFS"))
                .consistentRead(true)
                .build(),
        ).item().orEmpty()
        return parseNotificationPreferences(item)
    }

    override fun loadNotificationPreferencesFor(
        userIds: Collection<String>,
    ): Map<String, NotificationPreferences> {
        val ids = userIds.distinct()
        if (ids.isEmpty()) return emptyMap()
        val items = batchGetAll(ids.map { key(userPk(it), "NOTIFICATION_PREFS") })
        val loaded = items.mapNotNull { item ->
            val userId = item.string("userId")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            userId to parseNotificationPreferences(item)
        }.toMap()
        return ids.associateWith { loaded[it] ?: NotificationPreferences() }
    }

    private fun parseNotificationPreferences(
        item: Map<String, AttributeValue>,
    ): NotificationPreferences {
        if (item.isEmpty()) return NotificationPreferences()
        val enabled = item["enabledKinds"]?.l().orEmpty()
            .mapNotNull { entry -> entry.s()?.let { runCatching { NotificationKind.valueOf(it) }.getOrNull() } }
            .toSet()
        return NotificationPreferences(enabled)
    }

    override fun saveNotificationPreferences(userId: String, preferences: NotificationPreferences) {
        client.putItem(
            PutItemRequest.builder()
                .tableName(tableName)
                .item(
                    mapOf(
                        "PK" to s(userPk(userId)),
                        "SK" to s("NOTIFICATION_PREFS"),
                        "entity" to s("NOTIFICATION_PREFS"),
                        "userId" to s(userId),
                        "enabledKinds" to AttributeValue.builder()
                            .l(preferences.enabledKinds.map { s(it.name) })
                            .build(),
                    ),
                )
                .build(),
        )
    }

    override fun addNotifications(notifications: List<NotificationRecord>) {
        notifications.forEach { notification ->
            client.putItem(
                PutItemRequest.builder()
                    .tableName(tableName)
                    .item(notificationItem(notification))
                    .build(),
            )
        }
    }

    override fun markNotificationsRead(notifications: List<NotificationRecord>, readAt: Instant) {
        notifications.forEach { notification ->
            client.updateItem(
                UpdateItemRequest.builder()
                    .tableName(tableName)
                    .key(key(userPk(notification.userId), notificationSk(notification)))
                    .updateExpression("SET readAt = :readAt")
                    .conditionExpression("attribute_exists(PK)")
                    .expressionAttributeValues(mapOf(":readAt" to s(readAt.toString())))
                    .build(),
            )
        }
    }

    override fun listMemberships(userId: String): List<MembershipRecord> =
        queryAll(userPk(userId))
            .filter { it.sk().startsWith("MEMBERSHIP#") }
            .mapNotNull { item ->
                val clubId = item.string("clubId")?.takeIf { it.isNotBlank() }
                    ?: item.sk().removePrefix("MEMBERSHIP#").takeIf { it.isNotBlank() }
                    ?: return@mapNotNull null
                val status = item.string("status")
                    ?.let { runCatching { MembershipStatus.valueOf(it) }.getOrNull() }
                    ?: MembershipStatus.ACTIVE
                MembershipRecord(
                    clubId = clubId,
                    membership = Membership(
                        status = status,
                        lastWriteAt = item.string("lastWriteAt")?.let(Instant::parse),
                        clubDataHiddenAt = item.string("clubDataHiddenAt")?.let(Instant::parse),
                        memberDeletedAt = item.string("memberDeletedAt")?.let(Instant::parse),
                    ),
                )
            }
            .sortedBy { it.clubId }

    override fun revokeItem(
        userId: String,
        mediaId: String,
        deletePersonally: Boolean,
        now: Instant,
        archives: List<ClubArchive>,
    ) {
        val userRows = queryAll(userPk(userId))
        val item = userRows.firstOrNull { it.sk() == "ITEM#$mediaId" }
        val writes = mutableListOf<TransactWriteItem>()
        val seen = mutableSetOf<String>()
        if (item != null) {
            if (deletePersonally) {
                writes += deleteItem(userPk(userId), "ITEM#$mediaId")
            } else {
                val parsed = parseMemberItem(item)
                val updatedShare = ItemSharing.revokeFromClub(parsed.share, now)
                writes += versionedMemberItemPut(
                    userId = userId,
                    mediaId = mediaId,
                    parsed = parsed,
                    share = updatedShare,
                )
            }
        }
        archives.forEach { addArchiveWrites(writes, seen, it) }
        activeMembershipWrites(userRows, userId, now, writes, seen)
        if (writes.isEmpty()) return
        try {
            client.transactWriteItems(
                TransactWriteItemsRequest.builder().transactItems(writes).build(),
            )
        } catch (e: TransactionCanceledException) {
            throw MemberDataConflictException("Member data changed concurrently", e)
        }
    }

    override fun shareItem(userId: String, mediaId: String, now: Instant) {
        val userRows = queryAll(userPk(userId))
        val item = userRows.firstOrNull { it.sk() == "ITEM#$mediaId" } ?: return
        val parsed = parseMemberItem(item)
        val writes = mutableListOf<TransactWriteItem>()
        val seen = mutableSetOf<String>()
        writes += versionedMemberItemPut(
            userId = userId,
            mediaId = mediaId,
            parsed = parsed,
            share = ItemSharing.shareAgain(parsed.share),
        )
        membershipClubIds(userRows).forEach { clubId ->
            val clubPk = pk(clubId)
            val sk = "MEMBER#$userId"
            if (seen.add("$clubPk|$sk|share")) {
                val update = Update.builder()
                    .tableName(tableName)
                    .key(key(clubPk, sk))
                    .updateExpression("SET lastWriteAt = :now REMOVE clubDataHiddenAt, memberDeletedAt")
                    .conditionExpression("attribute_exists(PK)")
                    .expressionAttributeValues(mapOf(":now" to s(now.toString())))
                    .build()
                writes += TransactWriteItem.builder().update(update).build()
            }
            val indexKey = "$clubPk|$sk|index-share"
            if (seen.add(indexKey)) {
                val indexUpdate = Update.builder()
                    .tableName(tableName)
                    .key(key(userPk(userId), "MEMBERSHIP#$clubId"))
                    .updateExpression("SET lastWriteAt = :now REMOVE clubDataHiddenAt, memberDeletedAt")
                    .conditionExpression("attribute_exists(PK)")
                    .expressionAttributeValues(mapOf(":now" to s(now.toString())))
                    .build()
                writes += TransactWriteItem.builder().update(indexUpdate).build()
            }
        }
        try {
            client.transactWriteItems(
                TransactWriteItemsRequest.builder().transactItems(writes).build(),
            )
        } catch (e: TransactionCanceledException) {
            throw MemberDataConflictException("Member data changed concurrently", e)
        }
    }

    override fun clearMemberDeleted(userId: String, now: Instant) {
        val clubIds = queryAll(userPk(userId))
            .filter { it.sk().startsWith("MEMBERSHIP#") && it.string("memberDeletedAt") != null }
            .mapNotNull { item ->
                item.string("clubId")?.takeIf { it.isNotBlank() }
                    ?: item.sk().removePrefix("MEMBERSHIP#").takeIf { it.isNotBlank() }
            }
            .distinct()
        if (clubIds.isEmpty()) return
        val writes = mutableListOf<TransactWriteItem>()
        val seen = mutableSetOf<String>()
        clubIds.forEach { clubId ->
            val clubPk = pk(clubId)
            val memberSk = "MEMBER#$userId"
            listOf(
                clubPk to memberSk,
                userPk(userId) to "MEMBERSHIP#$clubId",
            ).forEach { (partition, sortKey) ->
                val dedupeKey = "$partition|$sortKey"
                if (!seen.add(dedupeKey)) return@forEach
                val update = Update.builder()
                    .tableName(tableName)
                    .key(key(partition, sortKey))
                    .updateExpression("SET lastWriteAt = :now REMOVE memberDeletedAt")
                    .conditionExpression("attribute_exists(PK)")
                    .expressionAttributeValues(mapOf(":now" to s(now.toString())))
                    .build()
                writes += TransactWriteItem.builder().update(update).build()
            }
        }
        try {
            client.transactWriteItems(
                TransactWriteItemsRequest.builder().transactItems(writes).build(),
            )
        } catch (e: TransactionCanceledException) {
            throw MemberDataConflictException("Member data changed concurrently", e)
        }
    }

    override fun clearMemberData(
        userId: String,
        deletePersonally: Boolean,
        now: Instant,
        archives: List<ClubArchive>,
    ) {
        val userRows = queryAll(userPk(userId))
        val items = userRows.filter { it.sk().startsWith("ITEM#") }
        val writes = mutableListOf<TransactWriteItem>()
        val seen = mutableSetOf<String>()
        if (deletePersonally) {
            items.forEach { item -> writes += deleteItem(userPk(userId), item.sk()) }
            membershipClubIds(userRows).forEach { clubId ->
                val clubPk = pk(clubId)
                val sk = "MEMBER#$userId"
                if (seen.add("$clubPk|$sk|clear")) {
                    val update = Update.builder()
                        .tableName(tableName)
                        .key(key(clubPk, sk))
                        .updateExpression("SET memberDeletedAt = :now, lastWriteAt = :now")
                        .conditionExpression("attribute_exists(PK)")
                        .expressionAttributeValues(mapOf(":now" to s(now.toString())))
                        .build()
                    writes += TransactWriteItem.builder().update(update).build()
                }
                if (seen.add("$clubPk|$sk|clear-index")) {
                    val indexUpdate = Update.builder()
                        .tableName(tableName)
                        .key(key(userPk(userId), "MEMBERSHIP#$clubId"))
                        .updateExpression("SET memberDeletedAt = :now, lastWriteAt = :now")
                        .conditionExpression("attribute_exists(PK)")
                        .expressionAttributeValues(mapOf(":now" to s(now.toString())))
                        .build()
                    writes += TransactWriteItem.builder().update(indexUpdate).build()
                }
            }
        } else {
            items.forEach { item ->
                val parsed = parseMemberItem(item)
                writes += versionedMemberItemPut(
                    userId = userId,
                    mediaId = mediaIdOf(item),
                    parsed = parsed,
                    share = ItemSharing.revokeFromClub(parsed.share, now),
                )
            }
            activeMembershipWrites(userRows, userId, now, writes, seen)
        }
        archives.forEach { addArchiveWrites(writes, seen, it) }
        if (writes.isEmpty()) return
        try {
            client.transactWriteItems(
                TransactWriteItemsRequest.builder().transactItems(writes).build(),
            )
        } catch (e: TransactionCanceledException) {
            throw MemberDataConflictException("Member data changed concurrently", e)
        }
    }

    private fun versionedMemberItemPut(
        userId: String,
        mediaId: String,
        parsed: ParsedMemberItem,
        share: ItemShare,
    ): TransactWriteItem {
        val put = Put.builder()
            .tableName(tableName)
            .item(
                memberItem(
                    pk = userPk(userId),
                    mediaId = mediaId,
                    userId = userId,
                    version = parsed.version + 1,
                    participation = parsed.participation,
                    share = share,
                    createdAt = parsed.createdAt,
                    totalChaptersOverride = parsed.totalChaptersOverride,
                ),
            )
            .conditionExpression("attribute_exists(PK) AND #version = :expectedVersion")
            .expressionAttributeNames(mapOf("#version" to "version"))
            .expressionAttributeValues(
                mapOf(":expectedVersion" to n(parsed.version.toString())),
            )
            .build()
        return TransactWriteItem.builder().put(put).build()
    }

    private fun membershipClubIds(userRows: List<Map<String, AttributeValue>>): List<String> =
        userRows.filter { it.sk().startsWith("MEMBERSHIP#") }
            .mapNotNull { item ->
                item.string("clubId")?.takeIf { it.isNotBlank() }
                    ?: item.sk().removePrefix("MEMBERSHIP#").takeIf { it.isNotBlank() }
            }
            .distinct()

    private fun activeMembershipWrites(
        userRows: List<Map<String, AttributeValue>>,
        userId: String,
        now: Instant,
        writes: MutableList<TransactWriteItem>,
        seen: MutableSet<String>,
    ) {
        userRows.filter {
            it.sk().startsWith("MEMBERSHIP#") &&
                it.string("status") == MembershipStatus.ACTIVE.name
        }.forEach { item ->
            val clubId = item.string("clubId")?.takeIf { it.isNotBlank() }
                ?: item.sk().removePrefix("MEMBERSHIP#").takeIf { it.isNotBlank() }
                ?: return@forEach
            val clubPk = pk(clubId)
            val sk = "MEMBER#$userId"
            if (!seen.add("$clubPk|$sk|lastWrite")) return@forEach
            writes += memberLastWriteItem(clubPk, userId, now)
        }
    }

    private fun addArchiveWrites(
        writes: MutableList<TransactWriteItem>,
        seen: MutableSet<String>,
        archive: ClubArchive,
    ) {
        val clubPk = pk(archive.clubId)
        val effect = archive.effect
        if (effect.archiveBook) {
            val sk = "BOOK#${effect.bookId}"
            if (seen.add("$clubPk|$sk|archive")) {
                val archiveUpdate = Update.builder()
                    .tableName(tableName)
                    .key(key(clubPk, sk))
                    .updateExpression("SET archivedAt = :archivedAt")
                    .conditionExpression("attribute_exists(PK) AND attribute_not_exists(archivedAt)")
                    .expressionAttributeValues(mapOf(":archivedAt" to s(effect.archivedAt.toString())))
                    .build()
                writes += TransactWriteItem.builder().update(archiveUpdate).build()
            }
        }
        effect.meetingIds.forEach { meetingId ->
            val sk = "MEETING#$meetingId"
            if (seen.add("$clubPk|$sk|delete")) writes += deleteItem(clubPk, sk)
        }
        effect.rsvpKeys.forEach { (meetingId, memberId) ->
            val sk = "RSVP#$meetingId#$memberId"
            if (seen.add("$clubPk|$sk|delete")) writes += deleteItem(clubPk, sk)
        }
    }

    private fun parseQuestion(item: Map<String, AttributeValue>): Question {
        val sk = item.sk()
        val row = "QUESTION row $sk"
        val id = item.string("questionId")?.trim()?.takeIf { it.isNotEmpty() }
            ?: sk.removePrefix("QUESTION#").takeIf { it.isNotEmpty() }
            ?: throw IllegalStateException("Malformed $row: missing questionId")
        val prompt = item.string("prompt")?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Malformed $row: missing prompt")
        val scope = item.string("scope")
            ?.let { runCatching { QuestionScope.valueOf(it) }.getOrNull() }
            ?: throw IllegalStateException("Malformed $row: invalid scope")
        val createdAt = parseInstantOrThrow("$row createdAt", item.string("createdAt"))
        val updatedAt = item.string("updatedAt")?.let {
            parseInstantOrThrow("$row updatedAt", it)
        } ?: createdAt
        val archivedAt = item.string("archivedAt")?.let {
            parseInstantOrThrow("$row archivedAt", it)
        }
        val mediaType = item.string("mediaType")?.takeIf { it.isNotBlank() }?.let { raw ->
            runCatching { MediaType.valueOf(raw) }.getOrNull()
                ?: throw IllegalStateException("Malformed $row: invalid mediaType")
        }
        return try {
            Question(
                id = id,
                prompt = prompt,
                scope = scope,
                bookId = item.string("bookId")?.takeIf { it.isNotBlank() },
                mediaType = mediaType,
                createdBy = item.string("createdBy").orEmpty(),
                createdAt = createdAt,
                updatedAt = updatedAt,
                archivedAt = archivedAt,
                default = item.bool("default") ?: false,
            )
        } catch (e: IllegalArgumentException) {
            throw IllegalStateException("Malformed $row: ${e.message}", e)
        }
    }

    private fun parseProposal(item: Map<String, AttributeValue>): ProposalRecord {
        val sk = item.sk()
        val row = "PROPOSAL row $sk"
        val id = item.string("proposalId")?.trim()?.takeIf { it.isNotEmpty() }
            ?: sk.removePrefix("PROPOSAL#").takeIf { it.isNotEmpty() }
            ?: throw IllegalStateException("Malformed $row: missing proposalId")
        val kind = item.string("kind")
            ?.let { runCatching { ProposalKind.valueOf(it) }.getOrNull() }
            ?: throw IllegalStateException("Malformed $row: invalid kind")
        val createdAt = parseInstantOrThrow("$row createdAt", item.string("createdAt"))
        val updatedAt = item.string("updatedAt")?.let {
            parseInstantOrThrow("$row updatedAt", it)
        } ?: createdAt
        val proposal = try {
            Proposal(
                kind = kind,
                targetId = item.string("targetId")?.takeIf { it.isNotBlank() },
                bookId = item.string("bookId")?.takeIf { it.isNotBlank() },
                questionId = item.string("questionId")?.takeIf { it.isNotBlank() },
                outcome = item.string("outcome")
                    ?.let { runCatching { Outcome.valueOf(it) }.getOrNull() }
                    ?: Outcome.PENDING,
                decidedBy = item.string("decidedBy")?.takeIf { it.isNotBlank() },
            )
        } catch (e: IllegalArgumentException) {
            throw IllegalStateException("Malformed $row: ${e.message}", e)
        }
        return ProposalRecord(
            id = id,
            proposal = proposal,
            createdBy = item.string("createdBy").orEmpty(),
            createdAt = createdAt,
            updatedAt = updatedAt,
            version = item.int("version") ?: 1,
        )
    }

    private fun parseJoinRequestRecord(item: Map<String, AttributeValue>): JoinRequestRecord {
        val sk = item.sk()
        val row = "JOIN_REQUEST row $sk"
        val userId = item.string("userId")?.trim()?.takeIf { it.isNotEmpty() }
            ?: sk.removePrefix("JOIN_REQUEST#").takeIf { it.isNotEmpty() }
            ?: throw IllegalStateException("Malformed $row: missing userId")
        val request = JoinRequest(
            userId = userId,
            name = item.string("name")?.takeIf { it.isNotBlank() } ?: userId,
            status = item.string("status")
                ?.let { runCatching { JoinRequestStatus.valueOf(it) }.getOrNull() }
                ?: JoinRequestStatus.PENDING,
            requestedAt = parseInstantOrThrow("$row requestedAt", item.string("requestedAt")),
            decidedAt = item.string("decidedAt")?.let {
                parseInstantOrThrow("$row decidedAt", it)
            },
            decidedBy = item.string("decidedBy")?.takeIf { it.isNotBlank() },
        )
        return JoinRequestRecord(request = request, version = item.int("version") ?: 1)
    }

    private fun parseMeeting(item: Map<String, AttributeValue>): MeetingRecord {
        val sk = item.sk()
        val id = item.string("meetingId")?.trim()?.takeIf { it.isNotEmpty() }
            ?: sk.removePrefix("MEETING#").takeIf { it.isNotEmpty() }
            ?: throw IllegalStateException("Malformed MEETING row $sk: missing meetingId")
        val startsAt = parseInstantOrThrow("MEETING row $sk startsAt", item.string("startsAt"))
        val createdAt = item.string("createdAt")?.let {
            parseInstantOrThrow("MEETING row $sk createdAt", it)
        } ?: startsAt
        val updatedAt = item.string("updatedAt")?.let {
            parseInstantOrThrow("MEETING row $sk updatedAt", it)
        } ?: createdAt
        val status = when (item.string("status")) {
            MeetingStatus.ACTIVE.name -> MeetingStatus.ACTIVE
            MeetingStatus.CANCELED.name -> MeetingStatus.CANCELED
            // Legacy rows from when meetings had a separate skip state: a member's
            // skip is now represented by an RSVP NO, so the meeting itself is ACTIVE.
            "SKIPPED" -> MeetingStatus.ACTIVE
            else -> throw IllegalStateException("Malformed MEETING row $sk: invalid status")
        }
        val meeting = Meeting(
            id = id,
            startsAt = startsAt,
            bookId = item.string("bookId")?.takeIf { it.isNotBlank() },
            status = status,
            createdAt = createdAt,
            updatedAt = updatedAt,
            seriesId = item.string("seriesId")?.takeIf { it.isNotBlank() },
            occurrenceSlot = item.string("occurrenceSlot")?.let {
                parseInstantOrThrow("MEETING row $sk occurrenceSlot", it)
            },
            pickerId = item.string("pickerId")?.takeIf { it.isNotBlank() },
            hasTime = item.bool("hasTime") ?: true,
        )
        return MeetingRecord(meeting = meeting, version = item.int("version") ?: 1)
    }

    private fun parseSeries(item: Map<String, AttributeValue>): SeriesRecord {
        val sk = item.sk()
        val row = "SERIES row $sk"
        val id = item.string("seriesId")?.trim()?.takeIf { it.isNotEmpty() }
            ?: sk.removePrefix("SERIES#").takeIf { it.isNotEmpty() }
            ?: throw IllegalStateException("Malformed $row: missing seriesId")
        val day = item.string("dayOfWeek")
            ?.let { runCatching { DayOfWeek.valueOf(it) }.getOrNull() }
            ?: throw IllegalStateException("Malformed $row: invalid dayOfWeek")
        val time = item.string("localTime")
            ?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
            ?: throw IllegalStateException("Malformed $row: invalid localTime")
        val zone = item.string("timeZone")
            ?.let { runCatching { ZoneId.of(it) }.getOrNull() }
            ?: throw IllegalStateException("Malformed $row: invalid timeZone")
        val rotation = item["rotation"]?.l()?.map { it.s().orEmpty() } ?: emptyList()
        val rotationOrder = item["rotationOrder"]?.l()?.map { it.s().orEmpty() }
            ?.takeIf { it.isNotEmpty() }
            ?: rotation
        val startSlot = parseInstantOrThrow("$row rotationStartSlot", item.string("rotationStartSlot"))
        val startDate = item.string("startDate")?.trim()?.takeIf { it.isNotEmpty() }?.let {
            runCatching { LocalDate.parse(it) }.getOrNull()
        } ?: startSlot.atZone(zone).toLocalDate()
        val frequency = item.string("frequency")?.trim()?.takeIf { it.isNotEmpty() }?.let {
            runCatching { SeriesFrequency.valueOf(it) }.getOrNull()
        } ?: SeriesFrequency.WEEKLY
        val createdAt = parseInstantOrThrow("$row createdAt", item.string("createdAt"))
        val updatedAt = item.string("updatedAt")?.let {
            parseInstantOrThrow("$row updatedAt", it)
        } ?: createdAt
        return SeriesRecord(
            series = MeetingSeries(
                id = id,
                dayOfWeek = day,
                localTime = time,
                timeZone = zone,
                rotation = rotation,
                rotationOrder = rotationOrder,
                rotationStartSlot = startSlot,
                createdAt = createdAt,
                updatedAt = updatedAt,
                hasTime = item.bool("hasTime") ?: true,
                startDate = startDate,
                frequency = frequency,
            ),
            version = item.int("version") ?: 1,
        )
    }

    override fun listActiveClubs(userId: String): List<ClubRecord> {
        val clubIds = queryAll(userPk(userId))
            .filter {
                it.sk().startsWith("MEMBERSHIP#") &&
                    it.string("status") == MembershipStatus.ACTIVE.name
            }
            .mapNotNull { it.string("clubId") }
            .distinct()
        if (clubIds.isEmpty()) return emptyList()

        val clubs = mutableListOf<ClubRecord>()
        batchGetAll(clubIds.map { key(pk(it), "META") }).forEach { item ->
            val id = item.string("clubId")
                ?: item.getValue("PK")?.s()?.removePrefix("CLUB#")
                ?: return@forEach
            clubs += parseClubRecord(id, item)
        }
        return clubs.distinctBy { it.id }.sortedWith(compareBy({ it.name }, { it.id }))
    }

    override fun createClub(club: ClubRecord, creator: MemberRecord) {
        val clubPk = pk(club.id)
        val clubPut = Put.builder()
            .tableName(tableName)
            .item(clubItem(clubPk, club))
            .conditionExpression("attribute_not_exists(PK)")
            .build()
        val memberPut = Put.builder()
            .tableName(tableName)
            .item(memberItem(clubPk, creator))
            .conditionExpression("attribute_not_exists(PK)")
            .build()
        val indexPut = Put.builder()
            .tableName(tableName)
            .item(membershipIndexItem(creator.id, club.id, creator.membership))
            .conditionExpression("attribute_not_exists(PK)")
            .build()
        val clubIndexPut = Put.builder()
            .tableName(tableName)
            .item(clubIndexItem(club.id))
            .conditionExpression("attribute_not_exists(PK)")
            .build()

        try {
            client.transactWriteItems(
                TransactWriteItemsRequest.builder()
                    .transactItems(
                        listOf(
                            TransactWriteItem.builder().put(clubPut).build(),
                            TransactWriteItem.builder().put(memberPut).build(),
                            TransactWriteItem.builder().put(indexPut).build(),
                            TransactWriteItem.builder().put(clubIndexPut).build(),
                        ),
                    )
                    .build(),
            )
        } catch (e: TransactionCanceledException) {
            throw ClubConflictException("Club creation conflicted with an existing row", e)
        }
    }

    override fun updateClubPrivacy(
        clubId: String,
        privacy: ClubPrivacy,
        memberId: String,
        now: Instant,
    ) {
        val clubPk = pk(clubId)
        val clubUpdate = Update.builder()
            .tableName(tableName)
            .key(key(clubPk, "META"))
            .updateExpression("SET privacy = :privacy")
            .conditionExpression("attribute_exists(PK) AND entity = :club AND ownerId = :owner")
            .expressionAttributeValues(
                mapOf(
                    ":privacy" to s(privacy.name),
                    ":club" to s("CLUB"),
                    ":owner" to s(memberId),
                ),
            )
            .build()
        try {
            client.transactWriteItems(
                TransactWriteItemsRequest.builder()
                    .transactItems(
                        listOf(
                            TransactWriteItem.builder().update(clubUpdate).build(),
                            memberLastWriteItem(clubPk, memberId, now),
                        ),
                    )
                    .build(),
            )
        } catch (e: TransactionCanceledException) {
            throw ClubConflictException("Club privacy update conflicted", e)
        }
    }

    override fun findMedia(mediaId: String): MediaRecord? {
        val item = client.getItem(
            GetItemRequest.builder()
                .tableName(tableName)
                .key(key(mediaPk(mediaId), "META"))
                .consistentRead(true)
                .build(),
        ).item().orEmpty()
        return parseMedia(item)
    }

    override fun loadAllMedia(): List<MediaRecord> {
        val items = mutableListOf<Map<String, AttributeValue>>()
        var startKey: Map<String, AttributeValue>? = null
        do {
            val builder = ScanRequest.builder()
                .tableName(tableName)
                .filterExpression("entity = :entity")
                .expressionAttributeValues(mapOf(":entity" to s("MEDIA")))
            if (startKey != null) builder.exclusiveStartKey(startKey)
            val response = client.scan(builder.build())
            items += response.items()
            startKey = response.lastEvaluatedKey()?.takeIf { it.isNotEmpty() }
        } while (startKey != null)
        return items.mapNotNull(::parseMedia)
    }

    override fun loadAllClubs(): List<ClubRecord> {
        val clubIds = queryAll(CLUB_INDEX_PK)
            .mapNotNull { item -> item.string("clubId") }
            .distinct()
        if (clubIds.isEmpty()) return emptyList()
        val clubs = mutableListOf<ClubRecord>()
        batchGetAll(clubIds.map { key(pk(it), "META") }).forEach { item ->
            val id = item.string("clubId")
                ?: item.getValue("PK")?.s()?.removePrefix("CLUB#")
                ?: return@forEach
            clubs += parseClubRecord(id, item)
        }
        return clubs.distinctBy { it.id }.sortedWith(compareBy({ it.name }, { it.id }))
    }

    override fun putMediaIfAbsent(media: MediaRecord): MediaRecord {
        val mediaKey = key(mediaPk(media.mediaId), "META")
        try {
            client.putItem(
                PutItemRequest.builder()
                    .tableName(tableName)
                    .item(mediaItem(media))
                    .conditionExpression("attribute_not_exists(PK)")
                    .build(),
            )
            return media
        } catch (e: ConditionalCheckFailedException) {
            val existing = client.getItem(
                GetItemRequest.builder()
                    .tableName(tableName)
                    .key(mediaKey)
                    .consistentRead(true)
                    .build(),
            ).item().orEmpty()
            return parseMedia(existing)
                ?: throw IllegalStateException("Media row ${media.mediaId} conflicted but could not be read")
        }
    }

    override fun replaceMedia(media: MediaRecord) {
        client.putItem(
            PutItemRequest.builder()
                .tableName(tableName)
                .item(mediaItem(media))
                .build(),
        )
    }

    override fun addBook(
        clubId: String,
        book: BookItemRecord,
        notificationWrites: NotificationWrites,
        memberId: String?,
        now: Instant?,
        initialParticipation: Participation?,
    ): Boolean {
        val clubPk = pk(clubId)
        if (initialParticipation != null && memberId == null) {
            throw IllegalArgumentException("initialParticipation requires memberId")
        }
        val extra = notificationWriteItems(notificationWrites)
        val memberWrite = if (memberId != null) {
            memberLastWriteItem(clubPk, memberId, requireNotNull(now) { "now is required with memberId" })
        } else {
            null
        }
        val memberItemPut = if (initialParticipation != null && memberId != null) {
            Put.builder()
                .tableName(tableName)
                .item(
                    memberItem(
                        pk = userPk(memberId),
                        mediaId = book.mediaId,
                        userId = memberId,
                        version = 1,
                        participation = initialParticipation,
                        share = ItemShare(),
                        createdAt = book.createdAt,
                    ),
                )
                .conditionExpression("attribute_not_exists(PK)")
                .build()
        } else {
            null
        }
        val bookPut = Put.builder()
            .tableName(tableName)
            .item(bookItem(clubPk, book))
            .conditionExpression("attribute_not_exists(PK)")
            .build()
        if (extra.isEmpty() && memberWrite == null && memberItemPut == null) {
            return try {
                client.putItem(
                    PutItemRequest.builder()
                        .tableName(tableName)
                        .item(bookItem(clubPk, book))
                        .conditionExpression("attribute_not_exists(PK)")
                        .build(),
                )
                true
            } catch (e: ConditionalCheckFailedException) {
                false
            }
        }
        val writes = mutableListOf(
            TransactWriteItem.builder().put(bookPut).build(),
        )
        if (memberItemPut != null) {
            writes += TransactWriteItem.builder().put(memberItemPut).build()
        }
        memberWrite?.let { writes += it }
        writes += extra
        return try {
            client.transactWriteItems(
                TransactWriteItemsRequest.builder().transactItems(writes).build(),
            )
            true
        } catch (e: TransactionCanceledException) {
            val reasons = e.cancellationReasons().orEmpty()
            if (reasons.getOrNull(0)?.code() == "ConditionalCheckFailed") {
                return false
            }
            if (
                memberItemPut != null &&
                reasons.getOrNull(1)?.code() == "ConditionalCheckFailed"
            ) {
                // Another writer created the member item row first; keep that row
                // and retry the club-item add without the starter participation.
                return addBook(
                    clubId = clubId,
                    book = book,
                    notificationWrites = notificationWrites,
                    memberId = memberId,
                    now = now,
                    initialParticipation = null,
                )
            }
            if (reasons.any { it.code() == "ConditionalCheckFailed" }) return false
            throw e
        }
    }

    override fun createInvite(invite: Invite, memberName: String?) {
        val invitePut = Put.builder()
            .tableName(tableName)
            .item(inviteItem(invite))
            .conditionExpression("attribute_not_exists(PK)")
            .build()

        val setParts = mutableListOf("#lastWriteAt = :createdAt")
        val names = mutableMapOf("#lastWriteAt" to "lastWriteAt")
        val values = mutableMapOf(":createdAt" to s(invite.createdAt.toString()))
        if (memberName != null) {
            setParts += "#name = :name"
            names["#name"] = "name"
            values[":name"] = s(memberName)
        }
        val memberUpdate = Update.builder()
            .tableName(tableName)
            .key(key(pk(invite.clubId), "MEMBER#${invite.createdBy}"))
            .updateExpression("SET ${setParts.joinToString(", ")}")
            .conditionExpression("attribute_exists(PK)")
            .expressionAttributeNames(names)
            .expressionAttributeValues(values)
            .build()

        try {
            client.transactWriteItems(
                TransactWriteItemsRequest.builder()
                    .transactItems(
                        listOf(
                            TransactWriteItem.builder().put(invitePut).build(),
                            TransactWriteItem.builder().update(memberUpdate).build(),
                        ),
                    )
                    .build(),
            )
        } catch (e: TransactionCanceledException) {
            throw InviteConflictException("Invite code or creator row conflicted", e)
        }
    }

    override fun findInvite(code: String): Invite? {
        val item = client.getItem(
            GetItemRequest.builder()
                .tableName(tableName)
                .key(key(invitePk(code), "META"))
                .build(),
        ).item().orEmpty()
        if (item.isEmpty()) return null
        val createdAt = item.string("createdAt")?.let(Instant::parse) ?: return null
        val expiresAt = item.string("expiresAt")?.let(Instant::parse) ?: return null
        return Invite(
            code = item.string("code") ?: code,
            clubId = item.string("clubId") ?: return null,
            createdBy = item.string("createdBy").orEmpty(),
            createdAt = createdAt,
            expiresAt = expiresAt,
            kind = item.string("kind")
                ?.let { runCatching { InviteKind.valueOf(it) }.getOrNull() }
                ?: InviteKind.REQUEST,
        )
    }

    override fun joinClub(
        clubId: String,
        member: MemberRecord,
        isNewMember: Boolean,
        notificationWrites: NotificationWrites,
        clearPendingJoinRequest: Boolean,
    ) {
        val clubPk = pk(clubId)
        val memberPut = Put.builder()
            .tableName(tableName)
            .item(memberItem(clubPk, member))
            .conditionExpression(
                if (isNewMember) "attribute_not_exists(PK)" else "attribute_exists(PK)",
            )
            .build()
        val indexPut = Put.builder()
            .tableName(tableName)
            .item(membershipIndexItem(member.id, clubId, member.membership))
            .apply {
                if (isNewMember) conditionExpression("attribute_not_exists(PK)")
            }
            .build()
        val writes = mutableListOf(
            TransactWriteItem.builder().put(memberPut).build(),
            TransactWriteItem.builder().put(indexPut).build(),
        )
        if (clearPendingJoinRequest) {
            val delete = Delete.builder()
                .tableName(tableName)
                .key(key(clubPk, "JOIN_REQUEST#${member.id}"))
                .conditionExpression("attribute_exists(PK) AND #status = :pending")
                .expressionAttributeNames(mapOf("#status" to "status"))
                .expressionAttributeValues(mapOf(":pending" to s(JoinRequestStatus.PENDING.name)))
                .build()
            writes += TransactWriteItem.builder().delete(delete).build()
        }
        try {
            client.transactWriteItems(
                TransactWriteItemsRequest.builder()
                    .transactItems(writes + notificationWriteItems(notificationWrites))
                    .build(),
            )
        } catch (e: TransactionCanceledException) {
            throw MembershipConflictException("Membership changed concurrently", e)
        }
    }

    override fun updateClubPermissions(
        clubId: String,
        permissions: ClubPermissions,
        memberId: String,
        now: Instant,
    ) {
        val clubPk = pk(clubId)
        val update = Update.builder()
            .tableName(tableName)
            .key(key(clubPk, "META"))
            .updateExpression(
                "SET permDeleteItem = :deleteItem, permDeleteQuestion = :deleteQuestion, " +
                    "permDeleteSeries = :deleteSeries, permKickMember = :kickMember, " +
                    "permRevokeMemberData = :revokeMemberData, " +
                    "permDeleteClub = :deleteClub, permLink = :link",
            )
            .conditionExpression("attribute_exists(PK) AND entity = :club AND ownerId = :owner")
            .expressionAttributeValues(
                mapOf(
                    ":deleteItem" to s(permissions.deleteItem.name),
                    ":deleteQuestion" to s(permissions.deleteQuestion.name),
                    ":deleteSeries" to s(permissions.deleteSeries.name),
                    ":kickMember" to s(permissions.kickMember.name),
                    ":revokeMemberData" to s(permissions.revokeMemberData.name),
                    ":deleteClub" to s(permissions.deleteClub.name),
                    ":link" to s(permissions.linkPermission.name),
                    ":club" to s("CLUB"),
                    ":owner" to s(memberId),
                ),
            )
            .build()
        try {
            client.transactWriteItems(
                TransactWriteItemsRequest.builder()
                    .transactItems(
                        listOf(
                            TransactWriteItem.builder().update(update).build(),
                            memberLastWriteItem(clubPk, memberId, now),
                        ),
                    )
                    .build(),
            )
        } catch (e: TransactionCanceledException) {
            throw ClubConflictException("Club permissions changed concurrently", e)
        }
    }

    override fun transferOwner(clubId: String, newOwnerId: String, actorId: String, now: Instant) {
        val clubPk = pk(clubId)
        val ownerUpdate = Update.builder()
            .tableName(tableName)
            .key(key(clubPk, "META"))
            .updateExpression("SET ownerId = :newOwner")
            .conditionExpression("attribute_exists(PK) AND entity = :club AND ownerId = :actor")
            .expressionAttributeValues(
                mapOf(
                    ":newOwner" to s(newOwnerId),
                    ":actor" to s(actorId),
                    ":club" to s("CLUB"),
                ),
            )
            .build()
        val targetCheck = ConditionCheck.builder()
            .tableName(tableName)
            .key(key(clubPk, "MEMBER#$newOwnerId"))
            .conditionExpression("attribute_exists(PK) AND membershipStatus = :active")
            .expressionAttributeValues(mapOf(":active" to s(MembershipStatus.ACTIVE.name)))
            .build()
        try {
            client.transactWriteItems(
                TransactWriteItemsRequest.builder()
                    .transactItems(
                        listOf(
                            TransactWriteItem.builder().update(ownerUpdate).build(),
                            TransactWriteItem.builder().conditionCheck(targetCheck).build(),
                            memberLastWriteItem(clubPk, actorId, now),
                        ),
                    )
                    .build(),
            )
        } catch (e: TransactionCanceledException) {
            throw ClubConflictException("Ownership transfer conflicted", e)
        }
    }

    override fun leaveClub(
        clubId: String,
        memberId: String,
        now: Instant,
        newOwnerId: String?,
    ) {
        val clubPk = pk(clubId)
        val memberUpdate = Update.builder()
            .tableName(tableName)
            .key(key(clubPk, "MEMBER#$memberId"))
            .updateExpression("SET membershipStatus = :left, lastWriteAt = :now")
            .conditionExpression("attribute_exists(PK) AND membershipStatus = :active")
            .expressionAttributeValues(
                mapOf(
                    ":left" to s(MembershipStatus.LEFT.name),
                    ":active" to s(MembershipStatus.ACTIVE.name),
                    ":now" to s(now.toString()),
                ),
            )
            .build()
        val indexUpdate = Update.builder()
            .tableName(tableName)
            .key(key(userPk(memberId), "MEMBERSHIP#$clubId"))
            .updateExpression("SET #status = :left, lastWriteAt = :now")
            .conditionExpression("attribute_exists(PK)")
            .expressionAttributeNames(mapOf("#status" to "status"))
            .expressionAttributeValues(
                mapOf(
                    ":left" to s(MembershipStatus.LEFT.name),
                    ":now" to s(now.toString()),
                ),
            )
            .build()
        val writes = mutableListOf(
            TransactWriteItem.builder().update(memberUpdate).build(),
            TransactWriteItem.builder().update(indexUpdate).build(),
        )
        if (newOwnerId != null) {
            writes += TransactWriteItem.builder().conditionCheck(
                ConditionCheck.builder()
                    .tableName(tableName)
                    .key(key(clubPk, "MEMBER#$newOwnerId"))
                    .conditionExpression("attribute_exists(PK) AND membershipStatus = :active")
                    .expressionAttributeValues(mapOf(":active" to s(MembershipStatus.ACTIVE.name)))
                    .build(),
            ).build()
            writes += TransactWriteItem.builder().update(
                Update.builder()
                    .tableName(tableName)
                    .key(key(clubPk, "META"))
                    .updateExpression("SET ownerId = :newOwner")
                    .conditionExpression(
                        "attribute_exists(PK) AND entity = :club AND ownerId = :actor",
                    )
                    .expressionAttributeValues(
                        mapOf(
                            ":newOwner" to s(newOwnerId),
                            ":club" to s("CLUB"),
                            ":actor" to s(memberId),
                        ),
                    )
                    .build(),
            ).build()
        }
        try {
            client.transactWriteItems(
                TransactWriteItemsRequest.builder().transactItems(writes).build(),
            )
        } catch (e: TransactionCanceledException) {
            throw MembershipConflictException("Membership or ownership transfer conflicted", e)
        }
    }

    override fun saveJoinRequest(
        clubId: String,
        request: JoinRequestRecord,
        expectedVersion: Int,
        notificationWrites: NotificationWrites,
    ) {
        val clubPk = pk(clubId)
        val requestPut = Put.builder()
            .tableName(tableName)
            .item(joinRequestItem(clubPk, request.request, expectedVersion + 1))
            .conditionExpression(
                if (expectedVersion == 0) {
                    "attribute_not_exists(PK)"
                } else {
                    "attribute_exists(PK) AND #version = :expected"
                },
            )
            .apply {
                if (expectedVersion > 0) {
                    expressionAttributeNames(mapOf("#version" to "version"))
                    expressionAttributeValues(mapOf(":expected" to n(expectedVersion.toString())))
                }
            }
            .build()
        val extra = notificationWriteItems(notificationWrites)
        if (extra.isEmpty()) {
            try {
                client.putItem(
                    PutItemRequest.builder()
                        .tableName(tableName)
                        .item(joinRequestItem(clubPk, request.request, expectedVersion + 1))
                        .conditionExpression(
                            if (expectedVersion == 0) {
                                "attribute_not_exists(PK)"
                            } else {
                                "attribute_exists(PK) AND #version = :expected"
                            },
                        )
                        .apply {
                            if (expectedVersion > 0) {
                                expressionAttributeNames(mapOf("#version" to "version"))
                                expressionAttributeValues(
                                    mapOf(":expected" to n(expectedVersion.toString())),
                                )
                            }
                        }
                        .build(),
                )
            } catch (e: ConditionalCheckFailedException) {
                throw MembershipConflictException("Join request changed concurrently", e)
            }
            return
        }
        try {
            client.transactWriteItems(
                TransactWriteItemsRequest.builder()
                    .transactItems(
                        listOf(TransactWriteItem.builder().put(requestPut).build()) + extra,
                    )
                    .build(),
            )
        } catch (e: TransactionCanceledException) {
            throw MembershipConflictException("Join request changed concurrently", e)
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
        val clubPk = pk(clubId)
        val requestPut = Put.builder()
            .tableName(tableName)
            .item(joinRequestItem(clubPk, request.request, expectedVersion + 1))
            .conditionExpression("attribute_exists(PK) AND #version = :expected")
            .expressionAttributeNames(mapOf("#version" to "version"))
            .expressionAttributeValues(mapOf(":expected" to n(expectedVersion.toString())))
            .build()
        val memberPut = Put.builder()
            .tableName(tableName)
            .item(memberItem(clubPk, member))
            .conditionExpression(
                if (isNewMember) "attribute_not_exists(PK)" else "attribute_exists(PK)",
            )
            .build()
        val indexPut = Put.builder()
            .tableName(tableName)
            .item(membershipIndexItem(member.id, clubId, member.membership))
            .apply { if (isNewMember) conditionExpression("attribute_not_exists(PK)") }
            .build()
        val ownerCheck = ConditionCheck.builder()
            .tableName(tableName)
            .key(key(clubPk, "META"))
            .conditionExpression("attribute_exists(PK) AND entity = :club AND ownerId = :actor")
            .expressionAttributeValues(
                mapOf(
                    ":club" to s("CLUB"),
                    ":actor" to s(actorId),
                ),
            )
            .build()
        try {
            client.transactWriteItems(
                TransactWriteItemsRequest.builder()
                    .transactItems(
                        listOf(
                            TransactWriteItem.builder().put(requestPut).build(),
                            TransactWriteItem.builder().put(memberPut).build(),
                            TransactWriteItem.builder().put(indexPut).build(),
                            TransactWriteItem.builder().conditionCheck(ownerCheck).build(),
                            memberLastWriteItem(clubPk, actorId, now),
                        ) + notificationWriteItems(notificationWrites),
                    )
                    .build(),
            )
        } catch (e: TransactionCanceledException) {
            throw MembershipConflictException("Join request or membership changed concurrently", e)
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
        val clubPk = pk(clubId)
        val requestPut = Put.builder()
            .tableName(tableName)
            .item(joinRequestItem(clubPk, request.request, expectedVersion + 1))
            .conditionExpression("attribute_exists(PK) AND #version = :expected")
            .expressionAttributeNames(mapOf("#version" to "version"))
            .expressionAttributeValues(mapOf(":expected" to n(expectedVersion.toString())))
            .build()
        val ownerCheck = ConditionCheck.builder()
            .tableName(tableName)
            .key(key(clubPk, "META"))
            .conditionExpression("attribute_exists(PK) AND entity = :club AND ownerId = :actor")
            .expressionAttributeValues(
                mapOf(
                    ":club" to s("CLUB"),
                    ":actor" to s(actorId),
                ),
            )
            .build()
        try {
            client.transactWriteItems(
                TransactWriteItemsRequest.builder()
                    .transactItems(
                        listOf(
                            TransactWriteItem.builder().put(requestPut).build(),
                            TransactWriteItem.builder().conditionCheck(ownerCheck).build(),
                            memberLastWriteItem(clubPk, actorId, now),
                        ) + notificationWriteItems(notificationWrites),
                    )
                    .build(),
            )
        } catch (e: TransactionCanceledException) {
            throw MembershipConflictException("Join request changed concurrently", e)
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
        val clubPk = pk(clubId)
        val userPartition = userPk(memberId)
        val existingItem = client.getItem(
            GetItemRequest.builder()
                .tableName(tableName)
                .key(key(userPartition, "ITEM#$mediaId"))
                .consistentRead(true)
                .build(),
        ).item().orEmpty()
        val existingParsed = if (existingItem.isEmpty()) null else parseMemberItem(existingItem)
        val itemPut = Put.builder()
            .tableName(tableName)
            .item(
                memberItem(
                    pk = userPartition,
                    mediaId = mediaId,
                    userId = memberId,
                    version = expectedVersion + 1,
                    participation = participation,
                    share = share,
                    createdAt = existingParsed?.createdAt ?: recordWriteAt,
                    totalChaptersOverride = existingParsed?.totalChaptersOverride,
                ),
            )
            .conditionExpression(
                if (expectedVersion == 0) "attribute_not_exists(PK)" else "#version = :expectedVersion",
            )
            .apply {
                if (expectedVersion != 0) {
                    expressionAttributeNames(mapOf("#version" to "version"))
                    expressionAttributeValues(
                        mapOf(":expectedVersion" to n(expectedVersion.toString())),
                    )
                }
            }
            .build()

        val writes = mutableListOf(
            TransactWriteItem.builder().put(itemPut).build(),
        )
        if (recordWriteAt != null) {
            val flaggedClubIds = queryAll(userPk(memberId))
                .filter { it.sk().startsWith("MEMBERSHIP#") && it.string("memberDeletedAt") != null }
                .mapNotNull { item ->
                    item.string("clubId")?.takeIf { it.isNotBlank() }
                        ?: item.sk().removePrefix("MEMBERSHIP#").takeIf { it.isNotBlank() }
                }
                .distinct()
            val currentFlagged = clubId in flaggedClubIds
            if (currentFlagged) {
                val clearCurrentMember = Update.builder()
                    .tableName(tableName)
                    .key(key(clubPk, "MEMBER#$memberId"))
                    .updateExpression("SET lastWriteAt = :now REMOVE memberDeletedAt")
                    .conditionExpression("attribute_exists(PK) AND membershipStatus = :active")
                    .expressionAttributeValues(
                        mapOf(
                            ":now" to s(recordWriteAt.toString()),
                            ":active" to s(MembershipStatus.ACTIVE.name),
                        ),
                    )
                    .build()
                writes += TransactWriteItem.builder().update(clearCurrentMember).build()
            } else {
                writes += memberLastWriteItem(clubPk, memberId, recordWriteAt)
            }
            flaggedClubIds.forEach { flaggedClubId ->
                if (flaggedClubId == clubId) {
                    val clearIndex = Update.builder()
                        .tableName(tableName)
                        .key(key(userPk(memberId), "MEMBERSHIP#$clubId"))
                        .updateExpression("SET lastWriteAt = :now REMOVE memberDeletedAt")
                        .conditionExpression("attribute_exists(PK)")
                        .expressionAttributeValues(mapOf(":now" to s(recordWriteAt.toString())))
                        .build()
                    writes += TransactWriteItem.builder().update(clearIndex).build()
                } else {
                    val otherClubPk = pk(flaggedClubId)
                    listOf(
                        otherClubPk to "MEMBER#$memberId",
                        userPk(memberId) to "MEMBERSHIP#$flaggedClubId",
                    ).forEach { (partition, sortKey) ->
                        val update = Update.builder()
                            .tableName(tableName)
                            .key(key(partition, sortKey))
                            .updateExpression("SET lastWriteAt = :now REMOVE memberDeletedAt")
                            .conditionExpression("attribute_exists(PK)")
                            .expressionAttributeValues(mapOf(":now" to s(recordWriteAt.toString())))
                            .build()
                        writes += TransactWriteItem.builder().update(update).build()
                    }
                }
            }
        }
        writes += notificationWriteItems(notificationWrites)

        try {
            client.transactWriteItems(
                TransactWriteItemsRequest.builder().transactItems(writes).build(),
            )
        } catch (e: TransactionCanceledException) {
            throw VersionConflictException("Participation version conflict", e)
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
        joinRequests: List<JoinRequestRecord>,
    ) {
        val pk = pk(club.id)
        val existing = queryAll(pk)
        val existingMemberIds = existing
            .filter { it.sk().startsWith("MEMBER#") }
            .map { it.string("memberId") ?: it.sk().removePrefix("MEMBER#") }
        existing.forEach { item ->
            client.deleteItem(
                DeleteItemRequest.builder()
                    .tableName(tableName)
                    .key(mapOf("PK" to item.getValue("PK"), "SK" to item.getValue("SK")))
                    .build(),
            )
        }
        (existingMemberIds + members.map { it.id }).distinct().forEach { memberId ->
            client.deleteItem(
                DeleteItemRequest.builder()
                    .tableName(tableName)
                    .key(key(userPk(memberId), "MEMBERSHIP#${club.id}"))
                    .build(),
            )
        }

        client.putItem(
            PutItemRequest.builder()
                .tableName(tableName)
                .item(clubItem(pk, club))
                .build(),
        )
        members.forEach { member ->
            client.putItem(
                PutItemRequest.builder()
                    .tableName(tableName)
                    .item(memberItem(pk, member))
                    .build(),
            )
            client.putItem(
                PutItemRequest.builder()
                    .tableName(tableName)
                    .item(membershipIndexItem(member.id, club.id, member.membership))
                    .build(),
            )
        }
        books.forEach { book ->
            val media = MediaRecord(
                provider = MediaTypes.provider(book.mediaType),
                providerId = book.mediaId.substringAfter(':'),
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
            client.putItem(
                PutItemRequest.builder()
                    .tableName(tableName)
                    .item(mediaItem(media))
                    .build(),
            )
            client.putItem(
                PutItemRequest.builder()
                    .tableName(tableName)
                    .item(
                        bookItem(
                            pk = pk,
                            book = BookItemRecord(
                                id = book.id,
                                mediaId = book.mediaId,
                                totalChapters = book.totalChapters,
                                createdAt = book.createdAt,
                            ),
                        ),
                    )
                    .build(),
            )
        }
        val bookMediaIds = books.associate { it.id to it.mediaId }
        participations.forEach { record ->
            val mediaId = bookMediaIds[record.bookId]
                ?: throw IllegalArgumentException("Unknown book ${record.bookId} in seed")
            val userPartition = userPk(record.memberId)
            client.putItem(
                PutItemRequest.builder()
                    .tableName(tableName)
                    .item(
                        memberItem(
                            pk = userPartition,
                            mediaId = mediaId,
                            userId = record.memberId,
                            version = record.version,
                            participation = record.participation,
                            share = record.share,
                        ),
                    )
                    .build(),
            )
        }
        meetings.forEach { record ->
            client.putItem(
                PutItemRequest.builder()
                    .tableName(tableName)
                    .item(meetingItem(pk, record.meeting, record.version))
                    .build(),
            )
        }
        rsvps.forEach { record ->
            client.putItem(
                PutItemRequest.builder()
                    .tableName(tableName)
                    .item(rsvpItem(pk, record.meetingId, record.memberId, record.response, null))
                    .build(),
            )
        }
        series.forEach { record ->
            client.putItem(
                PutItemRequest.builder()
                    .tableName(tableName)
                    .item(seriesItem(pk, record.series, record.version))
                    .build(),
            )
        }
        proposals.forEach { record ->
            client.putItem(
                PutItemRequest.builder()
                    .tableName(tableName)
                    .item(proposalItem(pk, record, record.version))
                    .build(),
            )
        }
        questions.forEach { question ->
            client.putItem(
                PutItemRequest.builder()
                    .tableName(tableName)
                    .item(questionItem(pk, question))
                    .build(),
            )
        }
        joinRequests.forEach { record ->
            client.putItem(
                PutItemRequest.builder()
                    .tableName(tableName)
                    .item(joinRequestItem(pk, record.request, record.version))
                    .build(),
            )
        }
    }

    override fun createQuestion(
        clubId: String,
        question: Question,
        memberId: String,
        now: Instant,
    ) {
        val clubPk = pk(clubId)
        val questionPut = Put.builder()
            .tableName(tableName)
            .item(questionItem(clubPk, question))
            .conditionExpression("attribute_not_exists(PK)")
            .build()
        try {
            client.transactWriteItems(
                TransactWriteItemsRequest.builder()
                    .transactItems(
                        listOf(
                            TransactWriteItem.builder().put(questionPut).build(),
                            memberLastWriteItem(clubPk, memberId, now),
                        ),
                    )
                    .build(),
            )
        } catch (e: TransactionCanceledException) {
            throw QuestionConflictException("Question creation conflicted", e)
        }
    }

    override fun updateQuestion(
        clubId: String,
        question: Question,
        memberId: String,
        now: Instant,
    ) {
        val clubPk = pk(clubId)
        val questionPut = Put.builder()
            .tableName(tableName)
            .item(questionItem(clubPk, question))
            .conditionExpression("attribute_exists(PK) AND attribute_not_exists(archivedAt)")
            .build()
        try {
            client.transactWriteItems(
                TransactWriteItemsRequest.builder()
                    .transactItems(
                        listOf(
                            TransactWriteItem.builder().put(questionPut).build(),
                            memberLastWriteItem(clubPk, memberId, now),
                        ),
                    )
                    .build(),
            )
        } catch (e: TransactionCanceledException) {
            throw QuestionConflictException("Question changed concurrently", e)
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
        val builder = ProposalTxBuilder(clubId, now)
        builder.addCallerLastWrite(memberId, now)
        builder.addNewProposal(proposal)
        builder.addEffects(effects)
        val writes = builder.build() + notificationWriteItems(notificationWrites)
        try {
            client.transactWriteItems(
                TransactWriteItemsRequest.builder().transactItems(writes).build(),
            )
        } catch (e: TransactionCanceledException) {
            throw ProposalConflictException("Proposal creation conflicted", e)
        }
        if (builder.deletesClub) cleanupDeletedClub(clubId)
    }

    override fun updateProposals(
        clubId: String,
        updates: List<ProposalUpdate>,
        memberId: String?,
        now: Instant,
        requireOwner: Boolean,
        notificationWrites: NotificationWrites,
    ) {
        if (requireOwner && memberId == null) {
            throw ProposalConflictException("An owner must approve or reject the proposal")
        }
        val builder = ProposalTxBuilder(clubId, now, if (requireOwner) memberId else null)
        if (memberId != null) builder.addCallerLastWrite(memberId, now)
        updates.forEach { builder.addProposalUpdate(it) }
        val writes = builder.build() + notificationWriteItems(notificationWrites)
        if (writes.isEmpty()) return
        try {
            client.transactWriteItems(
                TransactWriteItemsRequest.builder().transactItems(writes).build(),
            )
        } catch (e: TransactionCanceledException) {
            throw ProposalConflictException("Proposal changed concurrently", e)
        }
        if (builder.deletesClub) cleanupDeletedClub(clubId)
    }

    /**
     * Best-effort cleanup after a DELETE_CLUB transaction. Deleting the club
     * `META` row in the transaction is the atomic gate (every club route then
     * returns 404); removing the remaining club-owned rows and invites here
     * keeps large clubs under DynamoDB's 100-item transaction limit. A failure
     * leaves unreachable rows behind, never a live club; member-owned rows and
     * memberships are retained.
     */
    private fun cleanupDeletedClub(clubId: String) {
        runCatching {
            val clubPk = pk(clubId)
            val clubRows = queryAll(clubPk)
                .map { it.sk() }
                .filter { sk -> RETAINED_CLUB_ROW_PREFIXES.none { sk.startsWith(it) } }
                .map { key(clubPk, it) }
            val inviteRows = findInviteKeys(clubId).map { (invitePk, sk) -> key(invitePk, sk) }
            (clubRows + inviteRows).forEach { keyMap ->
                client.deleteItem(
                    DeleteItemRequest.builder().tableName(tableName).key(keyMap).build(),
                )
            }
        }
    }

    /**
     * Collects the atomic writes for proposal updates plus membership changes.
     * Merges operations that touch the same member row (e.g. a member's own
     * last-write and a revoke effect) and dedupes repeated deletes/archives.
     * A DELETE_CLUB effect only deletes the club `META` row in the transaction;
     * [cleanupDeletedClub] removes the remaining club-owned rows afterwards.
     */
    private inner class ProposalTxBuilder(
        private val clubId: String,
        private val now: Instant,
        private val requiredOwnerId: String? = null,
    ) {
        private val clubPk = pk(clubId)
        private val memberSpecs = linkedMapOf<String, MemberSpec>()
        private val indexSpecs = linkedMapOf<String, IndexSpec>()
        private val proposalPuts = linkedMapOf<String, TransactWriteItem>()
        private val deletes = linkedMapOf<String, Map<String, AttributeValue>>()
        private val conditionalDeletes = mutableListOf<TransactWriteItem>()
        private val archiveBooks = linkedSetOf<String>()
        private val archiveQuestions = linkedSetOf<String>()
        private val questionTombstones = linkedMapOf<String, Question>()
        private val forbiddenOwnerIds = linkedSetOf<String>()
        private var deleteClub = false

        val deletesClub: Boolean
            get() = deleteClub

        fun addLeave(memberId: String, leftAt: Instant) {
            val spec = memberSpec(memberId)
            spec.requireActive()
            spec.setStatus(MembershipStatus.LEFT)
            spec.setLastWriteAt(leftAt)
            updateIndex(
                memberId,
                "status" to s(MembershipStatus.LEFT.name),
                "lastWriteAt" to s(leftAt.toString()),
            )
        }

        fun addCallerLastWrite(memberId: String, at: Instant) {
            val spec = memberSpec(memberId)
            spec.requireActive()
            spec.setLastWriteAt(at)
        }

        fun addNewProposal(record: ProposalRecord) {
            val proposalPut = Put.builder()
                .tableName(tableName)
                .item(proposalItem(clubPk, record, version = 1))
                .conditionExpression("attribute_not_exists(PK)")
                .build()
            proposalPuts[txKey(clubPk, "PROPOSAL#${record.id}")] =
                TransactWriteItem.builder().put(proposalPut).build()
        }

        fun addProposalUpdate(update: ProposalUpdate) {
            val proposalId = update.proposal.id
            val proposalPut = Put.builder()
                .tableName(tableName)
                .item(proposalItem(clubPk, update.proposal, update.expectedVersion + 1))
                .conditionExpression("attribute_exists(PK) AND #version = :expectedVersion")
                .expressionAttributeNames(mapOf("#version" to "version"))
                .expressionAttributeValues(
                    mapOf(":expectedVersion" to n(update.expectedVersion.toString())),
                )
                .build()
            proposalPuts[txKey(clubPk, "PROPOSAL#$proposalId")] =
                TransactWriteItem.builder().put(proposalPut).build()
            addEffects(update.effects)
        }

        fun addEffects(effects: List<ProposalEffect>) {
            effects.forEach { effect ->
                when (effect) {
                    is DeleteItemEffect -> addDeleteItem(effect)
                    is KickMemberEffect -> {
                        val spec = memberSpec(effect.targetId)
                        spec.requireActive()
                        spec.setStatus(MembershipStatus.KICKED)
                        spec.setLastWriteAt(effect.kickedAt)
                        forbiddenOwnerIds += effect.targetId
                        updateIndex(
                            effect.targetId,
                            "status" to s(MembershipStatus.KICKED.name),
                            "lastWriteAt" to s(effect.kickedAt.toString()),
                        )
                    }
                    is RevokeMemberDataEffect -> {
                        val spec = memberSpec(effect.targetId)
                        spec.requireNotRevoked()
                        spec.setClubDataHiddenAt(effect.revokedAt)
                        forbiddenOwnerIds += effect.targetId
                        effect.archivedItems.forEach { addDeleteItem(it) }
                        updateIndex(
                            effect.targetId,
                            "clubDataHiddenAt" to s(effect.revokedAt.toString()),
                        )
                    }
                    is DeleteQuestionEffect -> {
                        val tombstone = effect.tombstoneQuestion
                        if (tombstone != null) {
                            questionTombstones[tombstone.id] = tombstone
                        } else if (effect.archiveQuestion) {
                            archiveQuestions += effect.questionId
                        }
                    }
                    is DeleteSeriesEffect -> {
                        val delete = Delete.builder()
                            .tableName(tableName)
                            .key(key(clubPk, "SERIES#${effect.seriesId}"))
                            .conditionExpression("attribute_exists(PK) AND #version = :expectedVersion")
                            .expressionAttributeNames(mapOf("#version" to "version"))
                            .expressionAttributeValues(
                                mapOf(":expectedVersion" to n(effect.expectedVersion.toString())),
                            )
                            .build()
                        conditionalDeletes += TransactWriteItem.builder().delete(delete).build()
                        effect.meetingIds.forEach { addDelete("MEETING#$it") }
                        effect.rsvpKeys.forEach { (meetingId, memberId) ->
                            addDelete("RSVP#$meetingId#$memberId")
                        }
                    }
                    is DeleteClubEffect -> deleteClub = true
                }
            }
        }

        fun build(): List<TransactWriteItem> {
            val writes = mutableListOf<TransactWriteItem>()
            memberSpecs.forEach { (memberId, spec) ->
                spec.toWrite(clubPk, memberId)?.let { writes += it }
            }
            writes += indexSpecs.values.map { it.toWrite() }
            writes += proposalPuts.values
            if (deleteClub) {
                // The club META row is the atomic gate; cleanupDeletedClub
                // removes the remaining club-owned rows and invites after commit.
                addDelete("META")
                addClubIndexDelete()
            } else {
                if (requiredOwnerId != null || forbiddenOwnerIds.isNotEmpty()) {
                    val parts = mutableListOf("attribute_exists(PK)", "entity = :clubMeta")
                    val values = linkedMapOf(":clubMeta" to s("CLUB"))
                    requiredOwnerId?.let { ownerId ->
                        parts += "ownerId = :requiredOwner"
                        values[":requiredOwner"] = s(ownerId)
                    }
                    forbiddenOwnerIds.forEachIndexed { index, ownerId ->
                        parts += "ownerId <> :forbiddenOwner$index"
                        values[":forbiddenOwner$index"] = s(ownerId)
                    }
                    val check = ConditionCheck.builder()
                        .tableName(tableName)
                        .key(key(clubPk, "META"))
                        .conditionExpression(parts.joinToString(" AND "))
                        .expressionAttributeValues(values)
                        .build()
                    writes += TransactWriteItem.builder().conditionCheck(check).build()
                }
                archiveBooks.forEach { bookId ->
                    val archiveUpdate = Update.builder()
                        .tableName(tableName)
                        .key(key(clubPk, "BOOK#$bookId"))
                        .updateExpression("SET archivedAt = :archivedAt")
                        .conditionExpression("attribute_exists(PK) AND attribute_not_exists(archivedAt)")
                        .expressionAttributeValues(mapOf(":archivedAt" to s(now.toString())))
                        .build()
                    writes += TransactWriteItem.builder().update(archiveUpdate).build()
                }
                archiveQuestions.forEach { questionId ->
                    val archiveUpdate = Update.builder()
                        .tableName(tableName)
                        .key(key(clubPk, "QUESTION#$questionId"))
                        .updateExpression("SET archivedAt = :archivedAt")
                        .conditionExpression("attribute_exists(PK) AND attribute_not_exists(archivedAt)")
                        .expressionAttributeValues(mapOf(":archivedAt" to s(now.toString())))
                        .build()
                    writes += TransactWriteItem.builder().update(archiveUpdate).build()
                }
                questionTombstones.values.forEach { tombstone ->
                    val put = Put.builder()
                        .tableName(tableName)
                        .item(questionItem(clubPk, tombstone))
                        .conditionExpression("attribute_not_exists(PK)")
                        .build()
                    writes += TransactWriteItem.builder().put(put).build()
                }
            }
            deletes.values.forEach { keyMap ->
                val deleteBuilder = Delete.builder().tableName(tableName).key(keyMap)
                val ownerId = requiredOwnerId
                if (deleteClub && ownerId != null &&
                    keyMap["PK"]?.s() == clubPk && keyMap["SK"]?.s() == "META"
                ) {
                    deleteBuilder
                        .conditionExpression(
                            "attribute_exists(PK) AND entity = :clubMeta AND ownerId = :requiredOwner",
                        )
                        .expressionAttributeValues(
                            mapOf(
                                ":clubMeta" to s("CLUB"),
                                ":requiredOwner" to s(ownerId),
                            ),
                        )
                }
                writes += TransactWriteItem.builder().delete(deleteBuilder.build()).build()
            }
            writes += conditionalDeletes
            return writes
        }

        private fun memberSpec(memberId: String): MemberSpec =
            memberSpecs.getOrPut(memberId) { MemberSpec() }

        private fun updateIndex(memberId: String, vararg fields: Pair<String, AttributeValue>) {
            val key = txKey(userPk(memberId), "MEMBERSHIP#$clubId")
            val spec = indexSpecs.getOrPut(key) { IndexSpec(memberId) }
            fields.forEach { (name, value) -> spec.set(name, value) }
        }

        private inner class IndexSpec(private val memberId: String) {
            private val fields = linkedMapOf<String, AttributeValue>()

            fun set(name: String, value: AttributeValue) {
                fields[name] = value
            }

            fun toWrite(): TransactWriteItem {
                val names = linkedMapOf<String, String>()
                val values = linkedMapOf<String, AttributeValue>()
                val setParts = mutableListOf<String>()
                fields.entries.forEachIndexed { index, (attribute, value) ->
                    val namePlaceholder = "#idx$index"
                    val valuePlaceholder = ":idx$index"
                    names[namePlaceholder] = attribute
                    values[valuePlaceholder] = value
                    setParts += "$namePlaceholder = $valuePlaceholder"
                }
                val update = Update.builder()
                    .tableName(tableName)
                    .key(key(userPk(memberId), "MEMBERSHIP#$clubId"))
                    .updateExpression("SET " + setParts.joinToString(", "))
                    .conditionExpression("attribute_exists(PK)")
                    .expressionAttributeNames(names)
                    .expressionAttributeValues(values)
                    .build()
                return TransactWriteItem.builder().update(update).build()
            }
        }

        private fun addDeleteItem(effect: DeleteItemEffect) {
            if (effect.archiveBook) archiveBooks += effect.bookId
            effect.meetingIds.forEach { addDelete("MEETING#$it") }
            effect.rsvpKeys.forEach { (meetingId, memberId) ->
                addDelete("RSVP#$meetingId#$memberId")
            }
        }

        private fun addDelete(sk: String) {
            deletes[txKey(clubPk, sk)] = key(clubPk, sk)
        }

        /** Removes the club's registry row so deleted clubs stop being swept. */
        private fun addClubIndexDelete() {
            val indexSk = clubIndexSk(clubId)
            deletes[txKey(CLUB_INDEX_PK, indexSk)] = key(CLUB_INDEX_PK, indexSk)
        }

        private fun txKey(pk: String, sk: String): String = "$pk|$sk"
    }

    private inner class MemberSpec {
        private val setParts = linkedMapOf<String, String>()
        private val conditions = mutableListOf<String>()
        private val values = mutableMapOf<String, AttributeValue>()

        fun requireActive() {
            if ("membershipStatus = :activeStatus" !in conditions) {
                conditions += "membershipStatus = :activeStatus"
                values[":activeStatus"] = s(MembershipStatus.ACTIVE.name)
            }
        }

        fun requireNotRevoked() {
            if ("attribute_not_exists(clubDataHiddenAt)" !in conditions) {
                conditions += "attribute_not_exists(clubDataHiddenAt)"
            }
        }

        fun setStatus(status: MembershipStatus) {
            setParts["membershipStatus"] = ":membershipStatus"
            values[":membershipStatus"] = s(status.name)
        }

        fun setLastWriteAt(at: Instant) {
            setParts["lastWriteAt"] = ":lastWriteAt"
            values[":lastWriteAt"] = s(at.toString())
        }

        fun setClubDataHiddenAt(at: Instant) {
            setParts["clubDataHiddenAt"] = ":clubDataHiddenAt"
            values[":clubDataHiddenAt"] = s(at.toString())
        }

        fun toWrite(clubPk: String, memberId: String): TransactWriteItem? {
            if (setParts.isEmpty()) return null
            val condition = (listOf("attribute_exists(PK)") + conditions).joinToString(" AND ")
            val update = Update.builder()
                .tableName(tableName)
                .key(key(clubPk, "MEMBER#$memberId"))
                .updateExpression(
                    "SET " + setParts.entries.joinToString(", ") { "${it.key} = ${it.value}" },
                )
                .conditionExpression(condition)
                .expressionAttributeValues(values)
                .build()
            return TransactWriteItem.builder().update(update).build()
        }
    }

    private fun findInviteKeys(clubId: String): List<Pair<String, String>> {
        val results = mutableListOf<Pair<String, String>>()
        var startKey: Map<String, AttributeValue>? = null
        do {
            val builder = ScanRequest.builder()
                .tableName(tableName)
                .filterExpression("SK = :meta AND begins_with(PK, :invitePrefix) AND clubId = :clubId")
                .expressionAttributeValues(
                    mapOf(
                        ":meta" to s("META"),
                        ":invitePrefix" to s("INVITE#"),
                        ":clubId" to s(clubId),
                    ),
                )
                .projectionExpression("PK, SK")
            if (startKey != null) builder.exclusiveStartKey(startKey)
            val response = client.scan(builder.build())
            response.items().forEach { item ->
                val invitePk = item.string("PK") ?: return@forEach
                val sk = item.string("SK") ?: return@forEach
                results += invitePk to sk
            }
            startKey = response.lastEvaluatedKey()?.takeIf { it.isNotEmpty() }
        } while (startKey != null)
        return results
    }

    override fun createMeeting(
        clubId: String,
        meeting: Meeting,
        memberId: String,
        now: Instant,
        notificationWrites: NotificationWrites,
        rsvpResponse: Rsvp?,
    ) {
        val clubPk = pk(clubId)
        val writes = mutableListOf(
            TransactWriteItem.builder()
                .put(
                    Put.builder()
                        .tableName(tableName)
                        .item(meetingItem(clubPk, meeting, version = 1))
                        .conditionExpression("attribute_not_exists(PK)")
                        .build(),
                )
                .build(),
            memberLastWriteItem(clubPk, memberId, now),
        )
        if (rsvpResponse != null) {
            writes += TransactWriteItem.builder()
                .put(
                    Put.builder()
                        .tableName(tableName)
                        .item(rsvpItem(clubPk, meeting.id, memberId, rsvpResponse, now))
                        .build(),
                )
                .build()
        }
        writes += notificationWriteItems(notificationWrites)
        try {
            client.transactWriteItems(
                TransactWriteItemsRequest.builder().transactItems(writes).build(),
            )
        } catch (e: TransactionCanceledException) {
            throw MeetingConflictException("Meeting creation conflicted", e)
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
        val clubPk = pk(clubId)
        val meetingPut = Put.builder()
            .tableName(tableName)
            .item(meetingItem(clubPk, meeting, expectedVersion + 1))
            .conditionExpression("attribute_exists(PK) AND #version = :expectedVersion")
            .expressionAttributeNames(mapOf("#version" to "version"))
            .expressionAttributeValues(
                mapOf(":expectedVersion" to n(expectedVersion.toString())),
            )
            .build()
        try {
            client.transactWriteItems(
                TransactWriteItemsRequest.builder()
                    .transactItems(
                        listOf(
                            TransactWriteItem.builder().put(meetingPut).build(),
                            memberLastWriteItem(clubPk, memberId, now),
                        ) + notificationWriteItems(notificationWrites),
                    )
                    .build(),
            )
        } catch (e: TransactionCanceledException) {
            throw MeetingConflictException("Meeting version conflict", e)
        }
    }

    override fun setRsvp(
        clubId: String,
        meetingId: String,
        memberId: String,
        response: Rsvp?,
        now: Instant,
    ) {
        val clubPk = pk(clubId)
        val meetingCheck = ConditionCheck.builder()
            .tableName(tableName)
            .key(key(clubPk, "MEETING#$meetingId"))
            .conditionExpression("attribute_exists(PK)")
            .build()
        val rsvpWrite = if (response == null) {
            TransactWriteItem.builder()
                .delete(
                    Delete.builder()
                        .tableName(tableName)
                        .key(key(clubPk, "RSVP#$meetingId#$memberId"))
                        .build(),
                )
                .build()
        } else {
            TransactWriteItem.builder()
                .put(
                    Put.builder()
                        .tableName(tableName)
                        .item(rsvpItem(clubPk, meetingId, memberId, response, now))
                        .build(),
                )
                .build()
        }
        try {
            client.transactWriteItems(
                TransactWriteItemsRequest.builder()
                    .transactItems(
                        listOf(
                            TransactWriteItem.builder().conditionCheck(meetingCheck).build(),
                            rsvpWrite,
                            memberLastWriteItem(clubPk, memberId, now),
                        ),
                    )
                    .build(),
            )
        } catch (e: TransactionCanceledException) {
            throw MeetingConflictException("Meeting or membership changed concurrently", e)
        }
    }

    override fun createSeries(
        clubId: String,
        series: MeetingSeries,
        memberId: String,
        now: Instant,
        notificationWrites: NotificationWrites,
    ) {
        val clubPk = pk(clubId)
        val seriesPut = Put.builder()
            .tableName(tableName)
            .item(seriesItem(clubPk, series, version = 1))
            .conditionExpression("attribute_not_exists(PK)")
            .build()
        try {
            client.transactWriteItems(
                TransactWriteItemsRequest.builder()
                    .transactItems(
                        listOf(
                            TransactWriteItem.builder().put(seriesPut).build(),
                            memberLastWriteItem(clubPk, memberId, now),
                        ) + notificationWriteItems(notificationWrites),
                    )
                    .build(),
            )
        } catch (e: TransactionCanceledException) {
            throw MeetingConflictException("Series creation conflicted", e)
        }
    }

    override fun deleteUntouchedItem(
        clubId: String,
        effect: DeleteItemEffect,
        memberId: String,
        now: Instant,
    ) {
        val clubPk = pk(clubId)
        val writes = mutableListOf<TransactWriteItem>()
        if (effect.archiveBook) {
            val archiveUpdate = Update.builder()
                .tableName(tableName)
                .key(key(clubPk, "BOOK#${effect.bookId}"))
                .updateExpression("SET archivedAt = :archivedAt")
                .conditionExpression("attribute_exists(PK) AND attribute_not_exists(archivedAt)")
                .expressionAttributeValues(mapOf(":archivedAt" to s(effect.archivedAt.toString())))
                .build()
            writes += TransactWriteItem.builder().update(archiveUpdate).build()
        }
        effect.meetingIds.forEach { meetingId ->
            writes += deleteItem(clubPk, "MEETING#$meetingId")
        }
        effect.rsvpKeys.forEach { (meetingId, rsvpMemberId) ->
            writes += deleteItem(clubPk, "RSVP#$meetingId#$rsvpMemberId")
        }
        writes += memberLastWriteItem(clubPk, memberId, now)
        try {
            client.transactWriteItems(
                TransactWriteItemsRequest.builder().transactItems(writes).build(),
            )
        } catch (e: TransactionCanceledException) {
            throw ItemConflictException("Item or membership changed concurrently", e)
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
        val clubPk = pk(clubId)
        val writes = mutableListOf(
            TransactWriteItem.builder()
                .put(versionedSeriesPut(clubPk, series, expectedVersion))
                .build(),
        )
        meetingWrites.forEach { writes += meetingWriteItem(clubPk, it) }
        writes += memberLastWriteItem(clubPk, memberId, now)
        writes += notificationWriteItems(notificationWrites)
        try {
            client.transactWriteItems(
                TransactWriteItemsRequest.builder().transactItems(writes).build(),
            )
        } catch (e: TransactionCanceledException) {
            throw MeetingConflictException("Series or occurrence changed concurrently", e)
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
        val clubPk = pk(clubId)
        val seriesDelete = Delete.builder()
            .tableName(tableName)
            .key(key(clubPk, "SERIES#$seriesId"))
            .conditionExpression("attribute_exists(PK) AND #version = :expectedVersion")
            .expressionAttributeNames(mapOf("#version" to "version"))
            .expressionAttributeValues(mapOf(":expectedVersion" to n(expectedVersion.toString())))
            .build()
        val writes = mutableListOf(TransactWriteItem.builder().delete(seriesDelete).build())
        meetingIds.forEach { writes += deleteItem(clubPk, "MEETING#$it") }
        rsvpKeys.forEach { (meetingId, memberIdKey) ->
            writes += deleteItem(clubPk, "RSVP#$meetingId#$memberIdKey")
        }
        writes += memberLastWriteItem(clubPk, memberId, now)
        writes += notificationWriteItems(notificationWrites)
        try {
            client.transactWriteItems(
                TransactWriteItemsRequest.builder().transactItems(writes).build(),
            )
        } catch (e: TransactionCanceledException) {
            throw MeetingConflictException("Series changed concurrently", e)
        }
    }

    override fun pruneMeetings(
        clubId: String,
        meetingIds: List<String>,
        rsvpKeys: List<Pair<String, String>>,
        seriesUpdates: List<SeriesUpdate>,
    ) {
        if (meetingIds.isEmpty() && rsvpKeys.isEmpty() && seriesUpdates.isEmpty()) return
        val clubPk = pk(clubId)
        val writes = mutableListOf<TransactWriteItem>()
        meetingIds.forEach { writes += deleteItem(clubPk, "MEETING#$it") }
        rsvpKeys.forEach { (meetingId, memberIdKey) ->
            writes += deleteItem(clubPk, "RSVP#$meetingId#$memberIdKey")
        }
        seriesUpdates.forEach { update ->
            writes += TransactWriteItem.builder()
                .put(versionedSeriesPut(clubPk, update.series, update.expectedVersion))
                .build()
        }
        try {
            client.transactWriteItems(
                TransactWriteItemsRequest.builder().transactItems(writes).build(),
            )
        } catch (e: TransactionCanceledException) {
            throw MeetingConflictException("Series changed concurrently during cleanup", e)
        }
    }

    private fun versionedSeriesPut(
        clubPk: String,
        series: MeetingSeries,
        expectedVersion: Int,
    ): Put = Put.builder()
        .tableName(tableName)
        .item(seriesItem(clubPk, series, expectedVersion + 1))
        .conditionExpression("attribute_exists(PK) AND #version = :expectedVersion")
        .expressionAttributeNames(mapOf("#version" to "version"))
        .expressionAttributeValues(mapOf(":expectedVersion" to n(expectedVersion.toString())))
        .build()

    private fun meetingWriteItem(clubPk: String, write: MeetingWrite): TransactWriteItem {
        val put = Put.builder()
            .tableName(tableName)
            .item(meetingItem(clubPk, write.meeting, write.expectedVersion + 1))
            .apply {
                if (write.expectedVersion == 0) {
                    conditionExpression("attribute_not_exists(PK)")
                } else {
                    conditionExpression("attribute_exists(PK) AND #version = :expectedVersion")
                    expressionAttributeNames(mapOf("#version" to "version"))
                    expressionAttributeValues(
                        mapOf(":expectedVersion" to n(write.expectedVersion.toString())),
                    )
                }
            }
            .build()
        return TransactWriteItem.builder().put(put).build()
    }

    private fun deleteItem(
        clubPk: String,
        sk: String,
        condition: String? = null,
        names: Map<String, String>? = null,
        values: Map<String, AttributeValue>? = null,
    ): TransactWriteItem {
        val builder = Delete.builder()
            .tableName(tableName)
            .key(key(clubPk, sk))
        condition?.let { builder.conditionExpression(it) }
        names?.let { builder.expressionAttributeNames(it) }
        values?.let { builder.expressionAttributeValues(it) }
        return TransactWriteItem.builder().delete(builder.build()).build()
    }

    private fun memberLastWriteItem(
        clubPk: String,
        memberId: String,
        now: Instant,
    ): TransactWriteItem = TransactWriteItem.builder()
        .update(
            Update.builder()
                .tableName(tableName)
                .key(key(clubPk, "MEMBER#$memberId"))
                .updateExpression("SET lastWriteAt = :now")
                .conditionExpression("attribute_exists(PK) AND membershipStatus = :active")
                .expressionAttributeValues(
                    mapOf(
                        ":now" to s(now.toString()),
                        ":active" to s(MembershipStatus.ACTIVE.name),
                    ),
                )
                .build(),
        )
        .build()

    private fun parseBookItem(item: Map<String, AttributeValue>): BookItemRecord? {
        val mediaId = item.string("mediaId")?.trim()?.takeIf { it.isNotEmpty() }
            // Legacy manual rows have no mediaId and are disposable; ignore them explicitly.
            ?: return null
        val sk = item.sk()
        val archivedAt = item.string("archivedAt")?.trim()?.takeIf { it.isNotEmpty() }
        if (archivedAt != null) {
            parseInstantOrThrow("BOOK row $sk archivedAt", archivedAt)
            // Archived club items stay in the table for retention but are not
            // part of the club library.
            return null
        }
        val id = item.string("bookId")?.trim()?.takeIf { it.isNotEmpty() }
            ?: sk.removePrefix("BOOK#").takeIf { it.isNotEmpty() }
            ?: throw IllegalStateException("Malformed BOOK row $sk: missing bookId")
        val createdAt = item.string("createdAt")?.let {
            parseInstantOrThrow("BOOK row $sk createdAt", it)
        } ?: parseInstantOrThrow(
            "BOOK row $sk createdAt",
            // Pre-release legacy rows stored lastActivityAt instead of createdAt.
            item.string("lastActivityAt"),
        )
        return BookItemRecord(
            id = id,
            mediaId = mediaId,
            totalChapters = item.optionalInt("BOOK row $sk", "totalChapters"),
            createdAt = createdAt,
        )
    }

    private fun loadMedia(mediaIds: List<String>): Map<String, MediaRecord> {
        if (mediaIds.isEmpty()) return emptyMap()
        val result = mutableMapOf<String, MediaRecord>()
        batchGetAll(mediaIds.map { key(mediaPk(it), "META") }).forEach { item ->
            parseMedia(item)?.let { media -> result[media.mediaId] = media }
        }
        return result
    }

    /**
     * Reads every requested key, following DynamoDB `UnprocessedKeys` retries
     * instead of silently dropping the missing keys. Consistent reads ensure a
     * post-write library snapshot sees the rows the write just created.
     */
    private fun batchGetAll(keys: List<Map<String, AttributeValue>>): List<Map<String, AttributeValue>> {
        if (keys.isEmpty()) return emptyList()
        val items = mutableListOf<Map<String, AttributeValue>>()
        var pending = keys
        var attempts = 0
        while (pending.isNotEmpty()) {
            if (attempts >= MAX_BATCH_GET_ATTEMPTS) {
                throw IllegalStateException(
                    "DynamoDB left ${pending.size} keys unprocessed after $MAX_BATCH_GET_ATTEMPTS attempts",
                )
            }
            attempts += 1
            val next = mutableListOf<Map<String, AttributeValue>>()
            pending.chunked(MAX_BATCH_GET_KEYS).forEach { chunk ->
                val request = BatchGetItemRequest.builder()
                    .requestItems(
                        mapOf(
                            tableName to KeysAndAttributes.builder()
                                .keys(chunk)
                                .consistentRead(true)
                                .build(),
                        ),
                    )
                    .build()
                val response = client.batchGetItem(request)
                items += response.responses().orEmpty()[tableName].orEmpty()
                next += response.unprocessedKeys().orEmpty()[tableName]?.keys().orEmpty()
            }
            pending = next
        }
        return items
    }

    /**
     * Writes every request in DynamoDB batches of 25, retrying `UnprocessedItems`
     * instead of dropping fan-out rows under throttling.
     */
    private fun batchPutAll(requests: List<WriteRequest>) {
        if (requests.isEmpty()) return
        var pending = requests
        var attempts = 0
        while (pending.isNotEmpty()) {
            if (attempts >= MAX_BATCH_WRITE_ATTEMPTS) {
                throw IllegalStateException(
                    "DynamoDB left ${pending.size} writes unprocessed after $MAX_BATCH_WRITE_ATTEMPTS attempts",
                )
            }
            attempts += 1
            val next = mutableListOf<WriteRequest>()
            pending.chunked(MAX_BATCH_WRITE_KEYS).forEach { chunk ->
                val request = BatchWriteItemRequest.builder()
                    .requestItems(mapOf(tableName to chunk))
                    .build()
                val response = client.batchWriteItem(request)
                next += response.unprocessedItems().orEmpty()[tableName].orEmpty()
            }
            pending = next
        }
    }

    private fun parseMedia(item: Map<String, AttributeValue>): MediaRecord? {
        if (item.isEmpty()) return null
        val sk = item.sk()
        val pk = item.string("PK") ?: "?"
        val row = "MEDIA row $pk/$sk"
        val provider = item.string("provider")?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw IllegalStateException("Malformed $row: missing provider")
        val providerId = item.string("providerId")?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw IllegalStateException("Malformed $row: missing providerId")
        val title = item.string("title")?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw IllegalStateException("Malformed $row: missing title")
        val fetchedAt = parseInstantOrThrow("$row fetchedAt", item.string("fetchedAt"))
        val authorsAttr = item["authors"]
        val authors = if (authorsAttr == null) {
            emptyList()
        } else {
            (authorsAttr.l() ?: throw IllegalStateException("Malformed $row: invalid authors"))
                .map { value ->
                    value.s()?.takeIf { it.isNotEmpty() }
                        ?: throw IllegalStateException("Malformed $row: invalid author entry")
                }
        }
        val mediaType = item.string("mediaType")?.trim()?.takeIf { it.isNotEmpty() }?.let { raw ->
            try {
                MediaType.valueOf(raw)
            } catch (e: IllegalArgumentException) {
                throw IllegalStateException("Malformed $row: invalid mediaType", e)
            }
        } ?: MediaType.BOOK
        return MediaRecord(
            provider = provider,
            providerId = providerId,
            title = title,
            authors = authors,
            totalPages = item.optionalInt(row, "totalPages"),
            audioSeconds = item.optionalInt(row, "audioSeconds"),
            coverUrl = item.string("coverUrl")?.takeIf { it.isNotEmpty() },
            releaseYear = item.optionalInt(row, "releaseYear"),
            fetchedAt = fetchedAt,
            mediaType = mediaType,
            overview = item.string("overview")?.takeIf { it.isNotEmpty() },
            totalChapters = item.optionalInt(row, "totalChapters"),
            chapterStartPages = item.optionalIntList(row, "chapterStartPages").orEmpty(),
            genres = item.optionalStringList(row, "genres"),
            totalSeasons = item.optionalInt(row, "totalSeasons"),
            totalEpisodes = item.optionalInt(row, "totalEpisodes"),
            seasonEpisodeCounts = item.optionalIntList(row, "seasonEpisodeCounts"),
            providerRatingTenths = item.optionalInt(row, "providerRatingTenths"),
            providerRatingCount = item.optionalInt(row, "providerRatingCount"),
        )
    }

    private fun Map<String, AttributeValue>.optionalStringList(
        row: String,
        name: String,
    ): List<String> {
        val value = this[name] ?: return emptyList()
        val values = value.l() ?: throw IllegalStateException("Malformed $row: invalid $name")
        return values.map { entry ->
            entry.s()?.takeIf { it.isNotEmpty() }
                ?: throw IllegalStateException("Malformed $row: invalid $name")
        }
    }

    private fun Map<String, AttributeValue>.optionalIntList(
        row: String,
        name: String,
    ): List<Int>? {
        val value = this[name] ?: return null
        val values = value.l() ?: throw IllegalStateException("Malformed $row: invalid $name")
        return values.map { entry ->
            entry.n()?.toIntOrNull()
                ?: throw IllegalStateException("Malformed $row: invalid $name")
        }
    }

    private fun parseInstantOrThrow(label: String, raw: String?): Instant {
        val value = raw?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw IllegalStateException("Malformed $label: missing timestamp")
        return try {
            Instant.parse(value)
        } catch (e: Exception) {
            throw IllegalStateException("Malformed $label: invalid timestamp", e)
        }
    }

    private fun Map<String, AttributeValue>.optionalInt(row: String, name: String): Int? {
        val value = this[name] ?: return null
        return value.n()?.toIntOrNull()
            ?: throw IllegalStateException("Malformed $row: invalid $name")
    }

    private fun queryAll(pk: String, skPrefix: String? = null): List<Map<String, AttributeValue>> {
        val items = mutableListOf<Map<String, AttributeValue>>()
        var startKey: Map<String, AttributeValue>? = null
        do {
            val values = mutableMapOf(":pk" to s(pk))
            val keyCondition = if (skPrefix == null) {
                "PK = :pk"
            } else {
                values[":prefix"] = s(skPrefix)
                "PK = :pk AND begins_with(SK, :prefix)"
            }
            val builder = QueryRequest.builder()
                .tableName(tableName)
                .keyConditionExpression(keyCondition)
                .consistentRead(true)
                .expressionAttributeValues(values)
            if (startKey != null) builder.exclusiveStartKey(startKey)
            val response = client.query(builder.build())
            items += response.items()
            startKey = response.lastEvaluatedKey()?.takeIf { it.isNotEmpty() }
        } while (startKey != null)
        return items
    }

    private fun clubItem(pk: String, club: ClubRecord): Map<String, AttributeValue> = mapOf(
        "PK" to s(pk),
        "SK" to s("META"),
        "entity" to s("CLUB"),
        "clubId" to s(club.id),
        "name" to s(club.name),
        "privacy" to s(club.privacy.name),
        "ownerId" to s(club.ownerId),
        "permDeleteItem" to s(club.permissions.deleteItem.name),
        "permDeleteQuestion" to s(club.permissions.deleteQuestion.name),
        "permDeleteSeries" to s(club.permissions.deleteSeries.name),
        "permKickMember" to s(club.permissions.kickMember.name),
        "permRevokeMemberData" to s(club.permissions.revokeMemberData.name),
        "permDeleteClub" to s(club.permissions.deleteClub.name),
        "permLink" to s(club.permissions.linkPermission.name),
    )

    private fun memberItem(pk: String, member: MemberRecord): Map<String, AttributeValue> = buildMap {
        put("PK", s(pk))
        put("SK", s("MEMBER#${member.id}"))
        put("entity", s("MEMBER"))
        put("memberId", s(member.id))
        put("name", s(member.name))
        put("membershipStatus", s(member.membership.status.name))
        member.membership.lastWriteAt?.let { put("lastWriteAt", s(it.toString())) }
        member.membership.clubDataHiddenAt?.let { put("clubDataHiddenAt", s(it.toString())) }
        member.membership.memberDeletedAt?.let { put("memberDeletedAt", s(it.toString())) }
    }

    private fun membershipIndexItem(
        userId: String,
        clubId: String,
        membership: Membership,
    ): Map<String, AttributeValue> = buildMap {
        put("PK", s(userPk(userId)))
        put("SK", s("MEMBERSHIP#$clubId"))
        put("entity", s("MEMBERSHIP_INDEX"))
        put("clubId", s(clubId))
        put("userId", s(userId))
        put("status", s(membership.status.name))
        membership.lastWriteAt?.let { put("lastWriteAt", s(it.toString())) }
        membership.clubDataHiddenAt?.let { put("clubDataHiddenAt", s(it.toString())) }
        membership.memberDeletedAt?.let { put("memberDeletedAt", s(it.toString())) }
    }

    private fun clubIndexItem(clubId: String): Map<String, AttributeValue> = mapOf(
        "PK" to s(CLUB_INDEX_PK),
        "SK" to s(clubIndexSk(clubId)),
        "entity" to s("CLUB_INDEX"),
        "clubId" to s(clubId),
    )

    private fun parsePrivacy(raw: String?): ClubPrivacy =
        raw?.let { runCatching { ClubPrivacy.valueOf(it) }.getOrNull() } ?: ClubPrivacy.PRIVATE

    private fun notificationWriteItems(writes: NotificationWrites): List<TransactWriteItem> =
        writes.notifications.map { notification ->
            TransactWriteItem.builder()
                .put(
                    Put.builder()
                        .tableName(tableName)
                        .item(notificationItem(notification))
                        .build(),
                )
                .build()
        } + writes.outbox.map { record ->
            TransactWriteItem.builder()
                .put(
                    Put.builder()
                        .tableName(tableName)
                        .item(pushOutboxItem(record))
                        .build(),
                )
                .build()
        } + writes.fanout.map { event ->
            TransactWriteItem.builder()
                .put(
                    Put.builder()
                        .tableName(tableName)
                        .item(notificationFanoutItem(event))
                        .build(),
                )
                .build()
        }

    override fun loadDeviceTokens(userId: String): List<DeviceTokenRecord> =
        queryAll(userPk(userId), skPrefix = "DEVICE#")
            .mapNotNull(::parseDeviceToken)

    override fun registerDeviceToken(userId: String, token: String, platform: String, now: Instant) {
        var lastCancel: TransactionCanceledException? = null
        for (attempt in 1..MAX_DEVICE_TOKEN_TRANSACTION_ATTEMPTS) {
            val existingOwner = client.getItem(
                GetItemRequest.builder()
                    .tableName(tableName)
                    .key(key(devicePk(token), "META"))
                    .consistentRead(true)
                    .build(),
            ).item().orEmpty().string("userId")
            val metaCondition = if (existingOwner == null) {
                "attribute_not_exists(PK)"
            } else {
                "attribute_exists(PK) AND #owner = :owner"
            }
            val writes = mutableListOf(
                TransactWriteItem.builder().put(
                    Put.builder()
                        .tableName(tableName)
                        .item(deviceTokenItem(userId, token, platform, now))
                        .build(),
                ).build(),
                TransactWriteItem.builder().put(
                    Put.builder()
                        .tableName(tableName)
                        .item(deviceMetaItem(token, userId, platform, now))
                        .conditionExpression(metaCondition)
                        .apply {
                            if (existingOwner != null) {
                                expressionAttributeNames(mapOf("#owner" to "userId"))
                                expressionAttributeValues(mapOf(":owner" to s(existingOwner)))
                            }
                        }
                        .build(),
                ).build(),
            )
            if (existingOwner != null && existingOwner != userId) {
                writes += deleteItem(userPk(existingOwner), "DEVICE#$token")
            }
            try {
                client.transactWriteItems(
                    TransactWriteItemsRequest.builder().transactItems(writes).build(),
                )
                return
            } catch (e: TransactionCanceledException) {
                lastCancel = e
                if (attempt == MAX_DEVICE_TOKEN_TRANSACTION_ATTEMPTS) {
                    throw IllegalStateException("Device token registration conflicted", e)
                }
            }
        }
        throw IllegalStateException("Device token registration conflicted", lastCancel)
    }

    override fun unregisterDeviceToken(userId: String, token: String) {
        for (attempt in 1..MAX_DEVICE_TOKEN_TRANSACTION_ATTEMPTS) {
            val owner = client.getItem(
                GetItemRequest.builder()
                    .tableName(tableName)
                    .key(key(devicePk(token), "META"))
                    .consistentRead(true)
                    .build(),
            ).item().orEmpty().string("userId")
            val writes = mutableListOf(deleteItem(userPk(userId), "DEVICE#$token"))
            when (owner) {
                null -> writes += deleteItem(
                    devicePk(token),
                    "META",
                    condition = "attribute_not_exists(PK)",
                )
                userId -> writes += deleteItem(
                    devicePk(token),
                    "META",
                    condition = "attribute_exists(PK) AND #owner = :owner",
                    names = mapOf("#owner" to "userId"),
                    values = mapOf(":owner" to s(userId)),
                )
                else -> Unit
            }
            try {
                client.transactWriteItems(
                    TransactWriteItemsRequest.builder().transactItems(writes).build(),
                )
                return
            } catch (e: TransactionCanceledException) {
                // Retry: the owner row may have moved concurrently.
            }
        }
        // Preserve idempotent removal of the caller's own row if retries race out.
        runCatching {
            client.deleteItem(
                DeleteItemRequest.builder()
                    .tableName(tableName)
                    .key(key(userPk(userId), "DEVICE#$token"))
                    .build(),
            )
        }
    }

    override fun loadPushOutbox(): List<PushOutboxRecord> =
        queryAll("OUTBOX", skPrefix = "PUSH#")
            .mapNotNull(::parsePushOutbox)
            .sortedWith(compareBy<PushOutboxRecord> { it.createdAt }.thenBy { it.id })

    override fun loadDuePushOutbox(now: Instant): List<PushOutboxRecord> {
        val items = mutableListOf<Map<String, AttributeValue>>()
        var startKey: Map<String, AttributeValue>? = null
        do {
            val builder = QueryRequest.builder()
                .tableName(tableName)
                .keyConditionExpression("PK = :pk AND SK BETWEEN :lower AND :upper")
                .consistentRead(true)
                .expressionAttributeValues(
                    mapOf(
                        ":pk" to s("OUTBOX"),
                        ":lower" to s("PUSH#"),
                        ":upper" to s(pushOutboxUpperBound(now)),
                    ),
                )
            if (startKey != null) builder.exclusiveStartKey(startKey)
            val response = client.query(builder.build())
            items += response.items()
            startKey = response.lastEvaluatedKey()?.takeIf { it.isNotEmpty() }
        } while (startKey != null)
        return items.mapNotNull(::parsePushOutbox)
    }

    override fun claimPushOutbox(
        record: PushOutboxRecord,
        workerId: String,
        now: Instant,
        lease: Duration,
    ): Boolean {
        val rowKey = key("OUTBOX", pushOutboxSk(record))
        val baseValues = mapOf(
            ":owner" to s(workerId),
            ":until" to n(now.plus(lease).toEpochMilli().toString()),
        )
        fun tryClaim(
            condition: String,
            extraValues: Map<String, AttributeValue> = emptyMap(),
        ): Boolean = try {
            client.updateItem(
                UpdateItemRequest.builder()
                    .tableName(tableName)
                    .key(rowKey)
                    .updateExpression("SET claimedBy = :owner, claimedUntilMs = :until")
                    .conditionExpression(condition)
                    .expressionAttributeValues(baseValues + extraValues)
                    .build(),
            )
            true
        } catch (e: ConditionalCheckFailedException) {
            false
        }
        if (tryClaim("attribute_exists(PK) AND attribute_not_exists(claimedUntilMs)")) {
            return true
        }
        return tryClaim(
            "attribute_exists(PK) AND claimedUntilMs < :nowMs",
            mapOf(":nowMs" to n(now.toEpochMilli().toString())),
        )
    }

    override fun savePushOutbox(record: PushOutboxRecord, previous: PushOutboxRecord?) {
        val previousSk = previous?.let(::pushOutboxSk)
        val nextSk = pushOutboxSk(record)
        if (previousSk == null || previousSk == nextSk) {
            client.putItem(
                PutItemRequest.builder()
                    .tableName(tableName)
                    .item(pushOutboxItem(record))
                    .build(),
            )
            return
        }
        client.transactWriteItems(
            TransactWriteItemsRequest.builder()
                .transactItems(
                    listOf(
                        deleteItem("OUTBOX", previousSk),
                        TransactWriteItem.builder().put(
                            Put.builder()
                                .tableName(tableName)
                                .item(pushOutboxItem(record))
                                .build(),
                        ).build(),
                    ),
                )
                .build(),
        )
    }

    override fun deletePushOutbox(record: PushOutboxRecord) {
        client.deleteItem(
            DeleteItemRequest.builder()
                .tableName(tableName)
                .key(key("OUTBOX", pushOutboxSk(record)))
                .build(),
        )
    }

    override fun recordFailedPush(record: FailedPushRecord) {
        client.putItem(
            PutItemRequest.builder()
                .tableName(tableName)
                .item(failedPushItem(record))
                .build(),
        )
    }

    override fun loadFailedPushes(): List<FailedPushRecord> =
        queryAll("PUSH_FAILURE", skPrefix = "FAILED#")
            .mapNotNull(::parseFailedPush)
            .sortedWith(compareBy<FailedPushRecord> { it.failedAt }.thenBy { it.id })

    override fun loadNotificationFanout(): List<NotificationFanoutRecord> =
        queryAll("NOTIFICATION_FANOUT", skPrefix = "FANOUT#")
            .mapNotNull(::parseNotificationFanout)
            .sortedWith(
                compareBy<NotificationFanoutRecord> { it.createdAt }.thenBy { it.id },
            )

    override fun claimNotificationFanout(
        event: NotificationFanoutRecord,
        workerId: String,
        now: Instant,
        lease: Duration,
    ): Boolean {
        val eventKey = key("NOTIFICATION_FANOUT", notificationFanoutSk(event))
        val values = mapOf(
            ":owner" to s(workerId),
            ":until" to n(now.plus(lease).toEpochMilli().toString()),
        )
        fun tryClaim(condition: String, extraValues: Map<String, AttributeValue>): Boolean =
            try {
                client.updateItem(
                    UpdateItemRequest.builder()
                        .tableName(tableName)
                        .key(eventKey)
                        .updateExpression("SET claimedBy = :owner, claimedUntilMs = :until")
                        .conditionExpression(condition)
                        .expressionAttributeValues(values + extraValues)
                        .build(),
                )
                true
            } catch (e: ConditionalCheckFailedException) {
                false
            }
        if (
            tryClaim(
                "attribute_exists(PK) AND attribute_not_exists(claimedUntilMs)",
                emptyMap(),
            )
        ) {
            return true
        }
        return tryClaim(
            "attribute_exists(PK) AND claimedUntilMs < :nowMs",
            mapOf(":nowMs" to n(now.toEpochMilli().toString())),
        )
    }

    override fun applyNotificationFanout(event: NotificationFanoutRecord) {
        val rows = event.recipientIds.distinct().map { recipientId ->
            val notificationId = "notification-${event.id}-$recipientId"
            val notification = NotificationRecord(
                userId = recipientId,
                id = notificationId,
                clubId = event.clubId,
                kind = event.kind,
                actorId = event.actorId,
                bookId = event.bookId,
                meetingId = event.meetingId,
                createdAt = event.createdAt,
            )
            val outbox = PushOutboxRecord(
                id = "push-${event.id}-$recipientId",
                notificationId = notificationId,
                userId = recipientId,
                clubId = event.clubId,
                kind = event.kind,
                actorId = event.actorId,
                bookId = event.bookId,
                meetingId = event.meetingId,
                createdAt = event.createdAt,
            )
            notification to outbox
        }
        val existingKeys = batchGetAll(
            rows.flatMap { (notification, outbox) ->
                listOf(
                    key(userPk(notification.userId), notificationSk(notification)),
                    key("OUTBOX", pushOutboxSk(outbox)),
                )
            },
        ).mapNotNull { item ->
            val pk = item.string("PK")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val sk = item.sk().takeIf { it.isNotBlank() } ?: return@mapNotNull null
            pk to sk
        }.toSet()
        val writes = mutableListOf<WriteRequest>()
        rows.forEach { (notification, outbox) ->
            if ((userPk(notification.userId) to notificationSk(notification)) !in existingKeys) {
                writes += WriteRequest.builder()
                    .putRequest(
                        PutRequest.builder()
                            .item(notificationItem(notification))
                            .build(),
                    )
                    .build()
            }
            if (("OUTBOX" to pushOutboxSk(outbox)) !in existingKeys) {
                writes += WriteRequest.builder()
                    .putRequest(
                        PutRequest.builder()
                            .item(pushOutboxItem(outbox))
                            .build(),
                    )
                    .build()
            }
        }
        batchPutAll(writes)
        client.deleteItem(
            DeleteItemRequest.builder()
                .tableName(tableName)
                .key(key("NOTIFICATION_FANOUT", notificationFanoutSk(event)))
                .build(),
        )
    }

    private fun parseDeviceToken(item: Map<String, AttributeValue>): DeviceTokenRecord? {
        val token = item.string("token")?.takeIf { it.isNotBlank() }
            ?: item.sk().removePrefix("DEVICE#").takeIf { it.isNotBlank() }
            ?: return null
        val userId = item.string("userId")?.takeIf { it.isNotBlank() } ?: return null
        val platform = item.string("platform")?.takeIf { it.isNotBlank() } ?: "ANDROID"
        val updatedAt = item.string("updatedAt")?.let { runCatching { Instant.parse(it) }.getOrNull() }
            ?: Instant.EPOCH
        return DeviceTokenRecord(userId = userId, token = token, platform = platform, updatedAt = updatedAt)
    }

    private fun deviceTokenItem(
        userId: String,
        token: String,
        platform: String,
        now: Instant,
    ): Map<String, AttributeValue> = mapOf(
        "PK" to s(userPk(userId)),
        "SK" to s("DEVICE#$token"),
        "entity" to s("DEVICE_TOKEN"),
        "userId" to s(userId),
        "token" to s(token),
        "platform" to s(platform),
        "updatedAt" to s(now.toString()),
    )

    private fun deviceMetaItem(
        token: String,
        userId: String,
        platform: String,
        now: Instant,
    ): Map<String, AttributeValue> = mapOf(
        "PK" to s(devicePk(token)),
        "SK" to s("META"),
        "entity" to s("DEVICE"),
        "token" to s(token),
        "userId" to s(userId),
        "platform" to s(platform),
        "updatedAt" to s(now.toString()),
    )

    private fun devicePk(token: String): String = "DEVICE#$token"

    private fun pushOutboxEligibleKey(instant: Instant): String =
        instant.toEpochMilli().toString().padStart(20, '0')

    private fun pushOutboxSk(record: PushOutboxRecord): String =
        "PUSH#${pushOutboxEligibleKey(record.nextAttemptAt ?: record.createdAt)}#${record.id}"

    private fun pushOutboxUpperBound(now: Instant): String =
        "PUSH#${pushOutboxEligibleKey(now)}#\uFFFF"

    private fun pushOutboxItem(record: PushOutboxRecord): Map<String, AttributeValue> = buildMap {
        put("PK", s("OUTBOX"))
        put("SK", s(pushOutboxSk(record)))
        put("entity", s("PUSH_OUTBOX"))
        put("outboxId", s(record.id))
        put("notificationId", s(record.notificationId))
        put("userId", s(record.userId))
        put("clubId", s(record.clubId))
        put("kind", s(record.kind.name))
        put("actorId", s(record.actorId))
        record.bookId?.let { put("bookId", s(it)) }
        record.meetingId?.let { put("meetingId", s(it)) }
        put("createdAt", s(record.createdAt.toString()))
        put("attempts", n(record.attempts.toString()))
        record.nextAttemptAt?.let { put("nextAttemptAt", s(it.toString())) }
        record.lastError?.let { put("lastError", s(it)) }
        if (record.deliveredTokens.isNotEmpty()) {
            put(
                "deliveredTokens",
                AttributeValue.builder().l(record.deliveredTokens.sorted().map { s(it) }).build(),
            )
        }
    }

    private fun parsePushOutbox(item: Map<String, AttributeValue>): PushOutboxRecord? {
        val id = item.string("outboxId")?.takeIf { it.isNotBlank() }
            ?: item.sk().substringAfterLast('#').takeIf { it.isNotBlank() }
            ?: return null
        val notificationId = item.string("notificationId")?.takeIf { it.isNotBlank() } ?: return null
        val userId = item.string("userId")?.takeIf { it.isNotBlank() } ?: return null
        val clubId = item.string("clubId")?.takeIf { it.isNotBlank() } ?: return null
        val kind = item.string("kind")
            ?.let { runCatching { NotificationKind.valueOf(it) }.getOrNull() }
            ?: return null
        val actorId = item.string("actorId")?.takeIf { it.isNotBlank() } ?: return null
        val createdAt = item.string("createdAt")?.let { runCatching { Instant.parse(it) }.getOrNull() }
            ?: return null
        return PushOutboxRecord(
            id = id,
            notificationId = notificationId,
            userId = userId,
            clubId = clubId,
            kind = kind,
            actorId = actorId,
            bookId = item.string("bookId")?.takeIf { it.isNotBlank() },
            meetingId = item.string("meetingId")?.takeIf { it.isNotBlank() },
            createdAt = createdAt,
            attempts = item.int("attempts") ?: 0,
            nextAttemptAt = item.string("nextAttemptAt")?.let { runCatching { Instant.parse(it) }.getOrNull() },
            lastError = item.string("lastError")?.takeIf { it.isNotBlank() },
            deliveredTokens = item["deliveredTokens"]?.l().orEmpty()
                .mapNotNull { it.s()?.takeIf(String::isNotBlank) }
                .toSet(),
        )
    }

    private fun failedPushItem(record: FailedPushRecord): Map<String, AttributeValue> = buildMap {
        put("PK", s("PUSH_FAILURE"))
        put("SK", s("FAILED#${record.id}"))
        put("entity", s("PUSH_FAILURE"))
        put("outboxId", s(record.id))
        put("notificationId", s(record.notificationId))
        put("userId", s(record.userId))
        put("clubId", s(record.clubId))
        put("kind", s(record.kind.name))
        put("actorId", s(record.actorId))
        record.bookId?.let { put("bookId", s(it)) }
        record.meetingId?.let { put("meetingId", s(it)) }
        put("createdAt", s(record.createdAt.toString()))
        put("attempts", n(record.attempts.toString()))
        record.lastError?.let { put("lastError", s(it)) }
        put("failedAt", s(record.failedAt.toString()))
    }

    private fun parseFailedPush(item: Map<String, AttributeValue>): FailedPushRecord? {
        val id = item.string("outboxId")?.takeIf { it.isNotBlank() }
            ?: item.sk().removePrefix("FAILED#").takeIf { it.isNotBlank() }
            ?: return null
        val notificationId = item.string("notificationId")?.takeIf { it.isNotBlank() } ?: return null
        val userId = item.string("userId")?.takeIf { it.isNotBlank() } ?: return null
        val clubId = item.string("clubId")?.takeIf { it.isNotBlank() } ?: return null
        val kind = item.string("kind")
            ?.let { runCatching { NotificationKind.valueOf(it) }.getOrNull() }
            ?: return null
        val actorId = item.string("actorId")?.takeIf { it.isNotBlank() } ?: return null
        val createdAt = item.string("createdAt")?.let { runCatching { Instant.parse(it) }.getOrNull() }
            ?: return null
        val failedAt = item.string("failedAt")?.let { runCatching { Instant.parse(it) }.getOrNull() }
            ?: return null
        return FailedPushRecord(
            id = id,
            notificationId = notificationId,
            userId = userId,
            clubId = clubId,
            kind = kind,
            actorId = actorId,
            bookId = item.string("bookId")?.takeIf { it.isNotBlank() },
            meetingId = item.string("meetingId")?.takeIf { it.isNotBlank() },
            createdAt = createdAt,
            attempts = item.int("attempts") ?: 0,
            lastError = item.string("lastError")?.takeIf { it.isNotBlank() },
            failedAt = failedAt,
        )
    }

    private fun notificationFanoutSk(event: NotificationFanoutRecord): String =
        "FANOUT#${event.createdAt}#${event.id}"

    private fun notificationFanoutItem(event: NotificationFanoutRecord): Map<String, AttributeValue> =
        buildMap {
            put("PK", s("NOTIFICATION_FANOUT"))
            put("SK", s(notificationFanoutSk(event)))
            put("entity", s("NOTIFICATION_FANOUT"))
            put("fanoutId", s(event.id))
            put("clubId", s(event.clubId))
            put("kind", s(event.kind.name))
            put("actorId", s(event.actorId))
            put(
                "recipientIds",
                AttributeValue.builder().l(event.recipientIds.map { s(it) }).build(),
            )
            event.bookId?.let { put("bookId", s(it)) }
            event.meetingId?.let { put("meetingId", s(it)) }
            put("createdAt", s(event.createdAt.toString()))
        }

    private fun parseNotificationFanout(
        item: Map<String, AttributeValue>,
    ): NotificationFanoutRecord? {
        val id = item.string("fanoutId")?.takeIf { it.isNotBlank() }
            ?: item.sk().substringAfterLast('#').takeIf { it.isNotBlank() }
            ?: return null
        val clubId = item.string("clubId")?.takeIf { it.isNotBlank() } ?: return null
        val kind = item.string("kind")
            ?.let { runCatching { NotificationKind.valueOf(it) }.getOrNull() }
            ?: return null
        val actorId = item.string("actorId")?.takeIf { it.isNotBlank() } ?: return null
        val recipients = item["recipientIds"]?.l().orEmpty()
            .mapNotNull { it.s()?.takeIf(String::isNotBlank) }
        val createdAt = item.string("createdAt")?.let { runCatching { Instant.parse(it) }.getOrNull() }
            ?: return null
        return NotificationFanoutRecord(
            id = id,
            clubId = clubId,
            kind = kind,
            actorId = actorId,
            recipientIds = recipients,
            bookId = item.string("bookId")?.takeIf { it.isNotBlank() },
            meetingId = item.string("meetingId")?.takeIf { it.isNotBlank() },
            createdAt = createdAt,
        )
    }

    override fun createScheduledNotification(
        notification: NotificationRecord,
        outbox: PushOutboxRecord,
    ): Boolean {
        notification.dedupeKey?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("Scheduled notification requires a dedupe key")
        val notificationPut = Put.builder()
            .tableName(tableName)
            .item(notificationItem(notification))
            .conditionExpression("attribute_not_exists(PK)")
            .build()
        val outboxPut = Put.builder()
            .tableName(tableName)
            .item(pushOutboxItem(outbox))
            .conditionExpression("attribute_not_exists(PK)")
            .build()
        return try {
            client.transactWriteItems(
                TransactWriteItemsRequest.builder()
                    .transactItems(
                        listOf(
                            TransactWriteItem.builder().put(notificationPut).build(),
                            TransactWriteItem.builder().put(outboxPut).build(),
                        ),
                    )
                    .build(),
            )
            true
        } catch (e: TransactionCanceledException) {
            // The same scheduled notification (or its outbox row) already exists.
            false
        }
    }

    private fun notificationSk(notification: NotificationRecord): String =
        notification.dedupeKey
            ?.takeIf { it.isNotBlank() }
            ?.let { "NOTIFICATION#SCHEDULED#$it" }
            ?: "NOTIFICATION#${notification.createdAt}#${notification.id}"

    private fun notificationItem(notification: NotificationRecord): Map<String, AttributeValue> = buildMap {
        put("PK", s(userPk(notification.userId)))
        put("SK", s(notificationSk(notification)))
        put("entity", s("NOTIFICATION"))
        put("userId", s(notification.userId))
        put("notificationId", s(notification.id))
        put("clubId", s(notification.clubId))
        put("kind", s(notification.kind.name))
        put("actorId", s(notification.actorId))
        notification.bookId?.let { put("bookId", s(it)) }
        notification.meetingId?.let { put("meetingId", s(it)) }
        put("createdAt", s(notification.createdAt.toString()))
        notification.dedupeKey?.takeIf { it.isNotBlank() }?.let { put("dedupeKey", s(it)) }
        notification.readAt?.let { put("readAt", s(it.toString())) }
    }

    private fun parseNotification(item: Map<String, AttributeValue>): NotificationRecord? {
        val sk = item.sk()
        val id = item.string("notificationId")?.takeIf { it.isNotBlank() }
            ?: sk.substringAfterLast('#').takeIf { it.isNotBlank() }
            ?: return null
        val clubId = item.string("clubId")?.takeIf { it.isNotBlank() } ?: return null
        val kind = item.string("kind")
            ?.let { runCatching { NotificationKind.valueOf(it) }.getOrNull() }
            ?: return null
        val actorId = item.string("actorId")?.takeIf { it.isNotBlank() } ?: return null
        val createdAt = item.string("createdAt")?.let { runCatching { Instant.parse(it) }.getOrNull() }
            ?: return null
        return NotificationRecord(
            userId = item.string("userId") ?: item.string("PK").orEmpty().removePrefix("USER#"),
            id = id,
            clubId = clubId,
            kind = kind,
            actorId = actorId,
            bookId = item.string("bookId")?.takeIf { it.isNotBlank() },
            meetingId = item.string("meetingId")?.takeIf { it.isNotBlank() },
            createdAt = createdAt,
            readAt = item.string("readAt")?.let { runCatching { Instant.parse(it) }.getOrNull() },
            dedupeKey = item.string("dedupeKey")?.takeIf { it.isNotBlank() },
        )
    }

    private fun mediaItem(media: MediaRecord): Map<String, AttributeValue> = buildMap {
        put("PK", s(mediaPk(media.mediaId)))
        put("SK", s("META"))
        put("entity", s("MEDIA"))
        put("mediaId", s(media.mediaId))
        put("provider", s(media.provider))
        put("providerId", s(media.providerId))
        put("title", s(media.title))
        put(
            "authors",
            AttributeValue.builder().l(media.authors.map { s(it) }).build(),
        )
        media.totalPages?.let { put("totalPages", n(it.toString())) }
        media.audioSeconds?.let { put("audioSeconds", n(it.toString())) }
        media.coverUrl?.let { put("coverUrl", s(it)) }
        media.releaseYear?.let { put("releaseYear", n(it.toString())) }
        if (media.mediaType != MediaType.BOOK) {
            put("mediaType", s(media.mediaType.name))
        }
        media.overview?.let { put("overview", s(it)) }
        media.totalChapters?.let { put("totalChapters", n(it.toString())) }
        if (media.chapterStartPages.isNotEmpty()) {
            put(
                "chapterStartPages",
                AttributeValue.builder().l(media.chapterStartPages.map { n(it.toString()) }).build(),
            )
        }
        if (media.genres.isNotEmpty()) {
            put("genres", AttributeValue.builder().l(media.genres.map { s(it) }).build())
        }
        media.totalSeasons?.let { put("totalSeasons", n(it.toString())) }
        media.totalEpisodes?.let { put("totalEpisodes", n(it.toString())) }
        media.providerRatingTenths?.let { put("providerRatingTenths", n(it.toString())) }
        media.providerRatingCount?.let { put("providerRatingCount", n(it.toString())) }
        media.seasonEpisodeCounts?.let { counts ->
            put(
                "seasonEpisodeCounts",
                AttributeValue.builder().l(counts.map { n(it.toString()) }).build(),
            )
        }
        put("fetchedAt", s(media.fetchedAt.toString()))
    }

    private fun bookItem(pk: String, book: BookItemRecord): Map<String, AttributeValue> = buildMap {
        put("PK", s(pk))
        put("SK", s("BOOK#${book.id}"))
        put("entity", s("BOOK"))
        put("bookId", s(book.id))
        put("mediaId", s(book.mediaId))
        book.totalChapters?.let { put("totalChapters", n(it.toString())) }
        put("createdAt", s(book.createdAt.toString()))
    }

    private fun memberItem(
        pk: String,
        mediaId: String,
        userId: String,
        version: Int,
        participation: Participation,
        share: ItemShare,
        createdAt: Instant? = null,
        totalChaptersOverride: Int? = null,
    ): Map<String, AttributeValue> = buildMap {
        put("PK", s(pk))
        put("SK", s("ITEM#$mediaId"))
        put("entity", s("MEMBER_ITEM"))
        put("userId", s(userId))
        put("mediaId", s(mediaId))
        createdAt?.let { put("createdAt", s(it.toString())) }
        totalChaptersOverride?.let { put("totalChaptersOverride", n(it.toString())) }
        put("completed", AttributeValue.builder().bool(participation.completed).build())
        participation.completedAt?.let { put("completedAt", s(it.toString())) }
        participation.rating?.let { put("ratingTenths", n(it.tenths.toString())) }
        if (participation.liked) {
            put("liked", AttributeValue.builder().bool(true).build())
        }
        if (participation.hidden) {
            put("hidden", AttributeValue.builder().bool(true).build())
        }
        if (participation.skipped) {
            put("skipped", AttributeValue.builder().bool(true).build())
        }
        participation.lastReadingActivityAt?.let {
            put("lastReadingActivityAt", s(it.toString()))
        }
        if (participation.readingHistory.isNotEmpty()) {
            put(
                "readingHistory",
                AttributeValue.builder()
                    .l(participation.readingHistory.map(::readingEventValue))
                    .build(),
            )
        }
        if (participation.answers.isNotEmpty()) {
            put(
                "answers",
                AttributeValue.builder()
                    .m(participation.answers.mapValues { (_, answer) -> s(answer) })
                    .build(),
            )
        }
        share.clubHiddenAt?.let { put("clubDeletedAt", s(it.toString())) }
        share.personalDeletedAt?.let { put("personalDeletedAt", s(it.toString())) }
        put("version", n(version.toString()))
        when (val progress = participation.progress) {
            Progress.Untracked -> Unit
            is Progress.Tracked -> {
                put("progressMethod", s(progress.method.name))
                put("current", n(progress.current.toString()))
                put("total", n(progress.total.toString()))
            }
            is Progress.SeasonEpisode -> {
                put("progressMethod", s(ProgressMethod.SEASON_EPISODE.name))
                put("currentSeason", n(progress.currentSeason.toString()))
                put("currentEpisode", n(progress.currentEpisode.toString()))
                put(
                    "seasonEpisodeCounts",
                    AttributeValue.builder()
                        .l(progress.seasonEpisodeCounts.map { n(it.toString()) })
                        .build(),
                )
            }
        }
    }

    private fun inviteItem(invite: Invite): Map<String, AttributeValue> = mapOf(
        "PK" to s(invitePk(invite.code)),
        "SK" to s("META"),
        "entity" to s("INVITE"),
        "code" to s(invite.code),
        "clubId" to s(invite.clubId),
        "createdBy" to s(invite.createdBy),
        "createdAt" to s(invite.createdAt.toString()),
        "expiresAt" to s(invite.expiresAt.toString()),
        "kind" to s(invite.kind.name),
    )

    private fun joinRequestItem(
        pk: String,
        request: JoinRequest,
        version: Int,
    ): Map<String, AttributeValue> = buildMap {
        put("PK", s(pk))
        put("SK", s("JOIN_REQUEST#${request.userId}"))
        put("entity", s("JOIN_REQUEST"))
        put("userId", s(request.userId))
        put("name", s(request.name))
        put("status", s(request.status.name))
        put("requestedAt", s(request.requestedAt.toString()))
        request.decidedAt?.let { put("decidedAt", s(it.toString())) }
        request.decidedBy?.let { put("decidedBy", s(it)) }
        put("version", n(version.toString()))
    }

    private fun meetingItem(
        pk: String,
        meeting: Meeting,
        version: Int,
    ): Map<String, AttributeValue> = buildMap {
        put("PK", s(pk))
        put("SK", s("MEETING#${meeting.id}"))
        put("entity", s("MEETING"))
        put("meetingId", s(meeting.id))
        put("startsAt", s(meeting.startsAt.toString()))
        meeting.bookId?.let { put("bookId", s(it)) }
        put("status", s(meeting.status.name))
        meeting.seriesId?.let { put("seriesId", s(it)) }
        meeting.occurrenceSlot?.let { put("occurrenceSlot", s(it.toString())) }
        meeting.pickerId?.let { put("pickerId", s(it)) }
        put("hasTime", AttributeValue.builder().bool(meeting.hasTime).build())
        put("createdAt", s(meeting.createdAt.toString()))
        put("updatedAt", s(meeting.updatedAt.toString()))
        put("version", n(version.toString()))
    }

    private fun seriesItem(
        pk: String,
        series: MeetingSeries,
        version: Int,
    ): Map<String, AttributeValue> = mapOf(
        "PK" to s(pk),
        "SK" to s("SERIES#${series.id}"),
        "entity" to s("SERIES"),
        "seriesId" to s(series.id),
        "dayOfWeek" to s(series.dayOfWeek.name),
        "localTime" to s(series.localTime.toString()),
        "timeZone" to s(series.timeZone.id),
        "rotation" to AttributeValue.builder().l(series.rotation.map { s(it) }).build(),
        "rotationOrder" to AttributeValue.builder().l(series.rotationOrder.map { s(it) }).build(),
        "rotationStartSlot" to s(series.rotationStartSlot.toString()),
        "createdAt" to s(series.createdAt.toString()),
        "updatedAt" to s(series.updatedAt.toString()),
        "hasTime" to AttributeValue.builder().bool(series.hasTime).build(),
        "startDate" to s(series.startDate.toString()),
        "frequency" to s(series.frequency.name),
        "version" to n(version.toString()),
    )

    private fun rsvpItem(
        pk: String,
        meetingId: String,
        memberId: String,
        response: Rsvp,
        updatedAt: Instant?,
    ): Map<String, AttributeValue> = buildMap {
        put("PK", s(pk))
        put("SK", s("RSVP#$meetingId#$memberId"))
        put("entity", s("RSVP"))
        put("meetingId", s(meetingId))
        put("memberId", s(memberId))
        put("response", s(response.name))
        updatedAt?.let { put("updatedAt", s(it.toString())) }
    }

    private fun proposalItem(
        pk: String,
        record: ProposalRecord,
        version: Int,
    ): Map<String, AttributeValue> = buildMap {
        val proposal = record.proposal
        put("PK", s(pk))
        put("SK", s("PROPOSAL#${record.id}"))
        put("entity", s("PROPOSAL"))
        put("proposalId", s(record.id))
        put("kind", s(proposal.kind.name))
        proposal.targetId?.let { put("targetId", s(it)) }
        proposal.bookId?.let { put("bookId", s(it)) }
        proposal.questionId?.let { put("questionId", s(it)) }
        put("outcome", s(proposal.outcome.name))
        proposal.decidedBy?.let { put("decidedBy", s(it)) }
        put("createdBy", s(record.createdBy))
        put("createdAt", s(record.createdAt.toString()))
        put("updatedAt", s(record.updatedAt.toString()))
        put("version", n(version.toString()))
    }

    private fun questionItem(
        pk: String,
        question: Question,
    ): Map<String, AttributeValue> = buildMap {
        put("PK", s(pk))
        put("SK", s("QUESTION#${question.id}"))
        put("entity", s("QUESTION"))
        put("questionId", s(question.id))
        put("prompt", s(question.prompt))
        put("scope", s(question.scope.name))
        question.bookId?.let { put("bookId", s(it)) }
        question.mediaType?.let { put("mediaType", s(it.name)) }
        put("createdBy", s(question.createdBy))
        put("createdAt", s(question.createdAt.toString()))
        put("updatedAt", s(question.updatedAt.toString()))
        question.archivedAt?.let { put("archivedAt", s(it.toString())) }
        put("default", AttributeValue.builder().bool(question.default).build())
    }

    private fun pk(clubId: String): String = "CLUB#$clubId"

    private fun clubIndexSk(clubId: String): String = "CLUB#$clubId"

    private fun mediaPk(mediaId: String): String = "MEDIA#$mediaId"

    private fun userPk(userId: String): String = "USER#$userId"

    private fun invitePk(code: String): String = "INVITE#$code"

    private fun key(pk: String, sk: String): Map<String, AttributeValue> = mapOf(
        "PK" to s(pk),
        "SK" to s(sk),
    )

    private fun s(value: String): AttributeValue = AttributeValue.builder().s(value).build()

    private fun n(value: String): AttributeValue = AttributeValue.builder().n(value).build()

    private fun Map<String, AttributeValue>.sk(): String = this["SK"]?.s().orEmpty()

    private fun Map<String, AttributeValue>.string(name: String): String? = this[name]?.s()

    private fun Map<String, AttributeValue>.int(name: String): Int? = this[name]?.n()?.toIntOrNull()

    private fun Map<String, AttributeValue>.bool(name: String): Boolean? = this[name]?.bool()

    private companion object {
        const val CLUB_INDEX_PK = "CLUB_INDEX"
        const val MAX_BATCH_GET_ATTEMPTS = 5
        const val MAX_BATCH_GET_KEYS = 100
        const val MAX_BATCH_WRITE_ATTEMPTS = 5
        const val MAX_BATCH_WRITE_KEYS = 25
        const val MAX_DEVICE_TOKEN_TRANSACTION_ATTEMPTS = 3

        /** Member-owned rows and memberships kept when a club is deleted. */
        val RETAINED_CLUB_ROW_PREFIXES = listOf(
            "MEMBER#",
            "RSVP#",
        )
    }
}
