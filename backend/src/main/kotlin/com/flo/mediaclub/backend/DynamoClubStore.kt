package com.flo.mediaclub.backend

import com.flo.mediaclub.domain.ClubPrivacy
import com.flo.mediaclub.domain.ItemActivity
import com.flo.mediaclub.domain.Membership
import com.flo.mediaclub.domain.MembershipStatus
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import software.amazon.awssdk.services.dynamodb.DynamoDbClient
import software.amazon.awssdk.services.dynamodb.model.AttributeValue
import software.amazon.awssdk.services.dynamodb.model.BatchGetItemRequest
import software.amazon.awssdk.services.dynamodb.model.DeleteItemRequest
import software.amazon.awssdk.services.dynamodb.model.KeysAndAttributes
import software.amazon.awssdk.services.dynamodb.model.Put
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest
import software.amazon.awssdk.services.dynamodb.model.QueryRequest
import software.amazon.awssdk.services.dynamodb.model.TransactWriteItem
import software.amazon.awssdk.services.dynamodb.model.TransactWriteItemsRequest
import software.amazon.awssdk.services.dynamodb.model.TransactionCanceledException
import software.amazon.awssdk.services.dynamodb.model.Update
import java.time.Duration
import java.time.Instant

/**
 * Single-table DynamoDB store for the books-only slice.
 *
 * Item layout:
 * - Under `PK = CLUB#<clubId>`:
 *   - `META` — club id, name, privacy
 *   - `MEMBER#<memberId>` — member id, name, membership status, lastWriteAt, access flags
 *   - `BOOK#<bookId>` — manual book metadata, `lastActivityAt`, `windowDays`, `createdAt`
 *   - `PARTICIPATION#<bookId>#<memberId>` — member-owned progress/flags plus `version`
 *   - `COMPLETION#<bookId>#<memberId>#<instant>` — one row per completion date
 * - Under `PK = USER#<userId>`:
 *   - `MEMBERSHIP#<clubId>` — my-clubs index row mirroring membership status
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

        val books = items.filter { it.sk().startsWith("BOOK#") }
            .map { item ->
                val lastActivityAt = Instant.parse(item.string("lastActivityAt"))
                BookRecord(
                    id = item.string("bookId") ?: item.sk().removePrefix("BOOK#"),
                    title = item.string("title").orEmpty(),
                    author = item.string("author").orEmpty(),
                    totalPages = item.int("totalPages"),
                    totalChapters = item.int("totalChapters"),
                    activity = ItemActivity(
                        lastActivityAt = lastActivityAt,
                        window = Duration.ofDays((item.int("windowDays") ?: 30).toLong()),
                    ),
                    createdAt = item.string("createdAt")?.let(Instant::parse) ?: lastActivityAt,
                )
            }
            .sortedWith(compareBy({ it.createdAt }, { it.id }))

        val completionDates = items.filter { it.sk().startsWith("COMPLETION#") }
            .groupBy { it.string("bookId").orEmpty() to it.string("memberId").orEmpty() }
            .mapValues { (_, rows) ->
                rows.mapNotNull { it.string("completedAt")?.let(Instant::parse) }.sorted()
            }

        val participations = items.filter { it.sk().startsWith("PARTICIPATION#") }
            .map { item ->
                val bookId = item.string("bookId").orEmpty()
                val memberId = item.string("memberId").orEmpty()
                val progress = item.string("progressMethod")?.let { method ->
                    Progress.Tracked(
                        method = ProgressMethod.valueOf(method),
                        current = item.int("current") ?: 0,
                        total = item.int("total") ?: 0,
                    )
                } ?: Progress.Untracked
                ParticipationRecord(
                    bookId = bookId,
                    memberId = memberId,
                    participation = Participation(
                        progress = progress,
                        completed = item.bool("completed") ?: false,
                        hasCompletedBefore = item.bool("hasCompletedBefore") ?: false,
                        completionDates = completionDates[bookId to memberId].orEmpty(),
                    ),
                    version = item.int("version") ?: 0,
                )
            }

        return ClubRecords(
            club = ClubRecord(
                id = clubId,
                name = meta.string("name") ?: clubId,
                privacy = parsePrivacy(meta.string("privacy")),
            ),
            members = members,
            books = books,
            participations = participations,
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
        clubIds.chunked(100).forEach { chunk ->
            val request = BatchGetItemRequest.builder()
                .requestItems(
                    mapOf(
                        tableName to KeysAndAttributes.builder()
                            .keys(chunk.map { key(pk(it), "META") })
                            .build(),
                    ),
                )
                .build()
            val response = client.batchGetItem(request)
            response.responses()[tableName].orEmpty().forEach { item ->
                val id = item.string("clubId")
                    ?: item.getValue("PK")?.s()?.removePrefix("CLUB#")
                    ?: return@forEach
                clubs += ClubRecord(
                    id = id,
                    name = item.string("name") ?: id,
                    privacy = parsePrivacy(item.string("privacy")),
                )
            }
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

        try {
            client.transactWriteItems(
                TransactWriteItemsRequest.builder()
                    .transactItems(
                        listOf(
                            TransactWriteItem.builder().put(clubPut).build(),
                            TransactWriteItem.builder().put(memberPut).build(),
                            TransactWriteItem.builder().put(indexPut).build(),
                        ),
                    )
                    .build(),
            )
        } catch (e: TransactionCanceledException) {
            throw ClubConflictException("Club creation conflicted with an existing row", e)
        }
    }

    override fun addBook(clubId: String, book: BookRecord) {
        client.putItem(
            PutItemRequest.builder()
                .tableName(tableName)
                .item(bookItem(pk(clubId), book))
                .conditionExpression("attribute_not_exists(PK)")
                .build(),
        )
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
        val pk = pk(clubId)
        val participationPut = Put.builder()
            .tableName(tableName)
            .item(participationItem(pk, bookId, memberId, expectedVersion + 1, participation))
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

        val bookUpdate = Update.builder()
            .tableName(tableName)
            .key(key(pk, "BOOK#$bookId"))
            .updateExpression("SET lastActivityAt = :lastActivityAt, windowDays = :windowDays")
            .conditionExpression("attribute_exists(PK)")
            .expressionAttributeValues(
                mapOf(
                    ":lastActivityAt" to s(activity.lastActivityAt.toString()),
                    ":windowDays" to n(activity.window.toDays().toInt().toString()),
                ),
            )
            .build()

        val writes = mutableListOf(
            TransactWriteItem.builder().put(participationPut).build(),
            TransactWriteItem.builder().update(bookUpdate).build(),
        )
        if (newCompletionDate != null) {
            val completionPut = Put.builder()
                .tableName(tableName)
                .item(
                    mapOf(
                        "PK" to s(pk),
                        "SK" to s("COMPLETION#$bookId#$memberId#$newCompletionDate"),
                        "entity" to s("COMPLETION"),
                        "bookId" to s(bookId),
                        "memberId" to s(memberId),
                        "completedAt" to s(newCompletionDate.toString()),
                    ),
                )
                .conditionExpression("attribute_not_exists(PK)")
                .build()
            writes += TransactWriteItem.builder().put(completionPut).build()
        }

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
            client.putItem(
                PutItemRequest.builder()
                    .tableName(tableName)
                    .item(bookItem(pk, book))
                    .build(),
            )
        }
        participations.forEach { record ->
            client.putItem(
                PutItemRequest.builder()
                    .tableName(tableName)
                    .item(
                        participationItem(
                            pk = pk,
                            bookId = record.bookId,
                            memberId = record.memberId,
                            version = record.version,
                            participation = record.participation,
                        ),
                    )
                    .build(),
            )
            record.participation.completionDates.forEach { completedAt ->
                client.putItem(
                    PutItemRequest.builder()
                        .tableName(tableName)
                        .item(
                            mapOf(
                                "PK" to s(pk),
                                "SK" to s("COMPLETION#${record.bookId}#${record.memberId}#$completedAt"),
                                "entity" to s("COMPLETION"),
                                "bookId" to s(record.bookId),
                                "memberId" to s(record.memberId),
                                "completedAt" to s(completedAt.toString()),
                            ),
                        )
                        .build(),
                )
            }
        }
    }

    private fun queryAll(pk: String): List<Map<String, AttributeValue>> {
        val items = mutableListOf<Map<String, AttributeValue>>()
        var startKey: Map<String, AttributeValue>? = null
        do {
            val builder = QueryRequest.builder()
                .tableName(tableName)
                .keyConditionExpression("PK = :pk")
                .expressionAttributeValues(mapOf(":pk" to s(pk)))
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
    }

    private fun parsePrivacy(raw: String?): ClubPrivacy =
        raw?.let { runCatching { ClubPrivacy.valueOf(it) }.getOrNull() } ?: ClubPrivacy.PRIVATE

    private fun bookItem(pk: String, book: BookRecord): Map<String, AttributeValue> = buildMap {
        put("PK", s(pk))
        put("SK", s("BOOK#${book.id}"))
        put("entity", s("BOOK"))
        put("bookId", s(book.id))
        put("title", s(book.title))
        put("author", s(book.author))
        book.totalPages?.let { put("totalPages", n(it.toString())) }
        book.totalChapters?.let { put("totalChapters", n(it.toString())) }
        put("lastActivityAt", s(book.activity.lastActivityAt.toString()))
        put("windowDays", n(book.activity.window.toDays().toInt().toString()))
        put("createdAt", s(book.createdAt.toString()))
    }

    private fun participationItem(
        pk: String,
        bookId: String,
        memberId: String,
        version: Int,
        participation: Participation,
    ): Map<String, AttributeValue> = buildMap {
        put("PK", s(pk))
        put("SK", s("PARTICIPATION#$bookId#$memberId"))
        put("entity", s("PARTICIPATION"))
        put("bookId", s(bookId))
        put("memberId", s(memberId))
        put("completed", AttributeValue.builder().bool(participation.completed).build())
        put("hasCompletedBefore", AttributeValue.builder().bool(participation.hasCompletedBefore).build())
        put("version", n(version.toString()))
        when (val progress = participation.progress) {
            Progress.Untracked -> Unit
            is Progress.Tracked -> {
                put("progressMethod", s(progress.method.name))
                put("current", n(progress.current.toString()))
                put("total", n(progress.total.toString()))
            }
        }
    }

    private fun pk(clubId: String): String = "CLUB#$clubId"

    private fun userPk(userId: String): String = "USER#$userId"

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
}
