package com.flo.mediaclub.backend

import com.flo.mediaclub.domain.ClubCreation
import com.flo.mediaclub.domain.Completion
import com.flo.mediaclub.domain.Invite
import com.flo.mediaclub.domain.Invites
import com.flo.mediaclub.domain.ItemActivity
import com.flo.mediaclub.domain.ItemVisibility
import com.flo.mediaclub.domain.MemberNames
import com.flo.mediaclub.domain.MembershipRules
import com.flo.mediaclub.domain.MembershipStatus
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import com.flo.mediaclub.domain.Rating
import com.flo.mediaclub.domain.Ratings
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonObject
import java.security.SecureRandom
import java.time.Clock
import java.time.Instant
import java.util.UUID

/**
 * Transport-neutral request consumed by [ClubApi].
 *
 * Identity is resolved by the transport and carried in [authenticatedUserId].
 * The local HTTP server resolves the dev-only `X-Dev-User-Id` header; the
 * Lambda adapter resolves the verified Cognito JWT `sub` claim from the API
 * Gateway authorizer context. [ClubApi] never reads identity from [headers].
 */
data class ApiRequest(
    val method: String,
    val path: String,
    val headers: Map<String, String> = emptyMap(),
    val body: String? = null,
    val authenticatedUserId: String? = null,
)

/** Dev-only identity stub, used exclusively by the local HTTP server. */
object DevIdentity {
    const val HEADER_USER_ID = "X-Dev-User-Id"

    fun fromHeaders(headers: Map<String, String>): String? =
        headers.entries
            .firstOrNull { it.key.equals(HEADER_USER_ID, ignoreCase = true) }
            ?.value
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
}

/** Transport-neutral response produced by [ClubApi]. */
data class ApiResponse(
    val status: Int,
    val body: String,
)

/**
 * Transport-agnostic books-only club API. The local HTTP server and the API
 * Gateway HTTP API v2 Lambda handler both adapt their transport to
 * [ApiRequest] and [ApiResponse].
 */
class ClubApi(
    private val store: ClubStore,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val json = Json {
        encodeDefaults = true
        explicitNulls = true
        ignoreUnknownKeys = false
    }
    private val random = SecureRandom()

    fun handle(request: ApiRequest): ApiResponse {
        val segments = request.path.trim('/').split('/').filter { it.isNotEmpty() }
        val route = Route.match(request.method, segments) ?: return error(404, "Not found")

        val userId = request.authenticatedUserId?.trim()?.takeIf { it.isNotEmpty() }
            ?: return error(401, "Authentication required")

        return when (route) {
            is Route.ListClubs -> listClubs(userId)
            is Route.CreateClub -> createClub(request, userId)
            is Route.GetLibrary -> withClub(route.clubId, userId) { records ->
                ok(encodeSnapshot(records, userId))
            }
            is Route.AddBook -> withClub(route.clubId, userId) { records ->
                addBook(request, records, userId)
            }
            is Route.UpdateProgress -> withClub(route.clubId, userId) { records ->
                updateProgress(request, records, route.bookId, userId)
            }
            is Route.Complete -> withClub(route.clubId, userId) { records ->
                complete(records, route.bookId, userId)
            }
            is Route.UpdateRating -> withClub(route.clubId, userId) { records ->
                updateRating(request, records, route.bookId, userId)
            }
            is Route.SetHidden -> withClub(route.clubId, userId) { records ->
                setHidden(request, records, route.bookId, userId)
            }
            is Route.SetSkipped -> withClub(route.clubId, userId) { records ->
                setSkipped(request, records, route.bookId, userId)
            }
            is Route.CreateInvite -> createInvite(request, route.clubId, userId)
            is Route.JoinClub -> joinClub(request, userId)
            is Route.LeaveClub -> leaveClub(route.clubId, userId)
        }
    }

    private fun withClub(
        clubId: String,
        userId: String,
        block: (ClubRecords) -> ApiResponse,
    ): ApiResponse {
        val records = store.loadClub(clubId) ?: return error(404, "Club not found")
        if (records.members.none { it.id == userId }) {
            return error(403, "Unknown member: $userId")
        }
        return block(records)
    }

    private fun listClubs(userId: String): ApiResponse {
        val clubs = store.listActiveClubs(userId).map { it.toDto() }
        return ok(json.encodeToString(ClubsResponse.serializer(), ClubsResponse(clubs)))
    }

    private fun createClub(request: ApiRequest, userId: String): ApiResponse {
        val body = request.body?.takeIf { it.isNotBlank() } ?: return error(400, "Request body is required")
        val payload = try {
            json.decodeFromString(CreateClubRequest.serializer(), body)
        } catch (e: SerializationException) {
            return error(400, "Invalid club payload")
        }

        val now = Instant.now(clock)
        val bootstrap = try {
            ClubCreation.create(
                clubId = "club-${UUID.randomUUID()}",
                rawName = payload.name.orEmpty(),
                creatorId = userId,
                now = now,
            )
        } catch (e: IllegalArgumentException) {
            return error(400, e.message ?: "Invalid club name")
        }
        val memberName = when (val name = resolveMemberName(payload.memberName, userId)) {
            is NameResult.Invalid -> return error(400, name.message)
            is NameResult.Valid -> name.value
        }

        val club = ClubRecord(
            id = bootstrap.club.id,
            name = bootstrap.club.name,
            privacy = bootstrap.club.privacy,
        )
        val creator = MemberRecord(
            id = userId,
            name = memberName,
            membership = bootstrap.creatorMembership,
        )
        try {
            store.createClub(club, creator)
        } catch (e: ClubConflictException) {
            return error(409, "Club could not be created; retry")
        }
        return ok(json.encodeToString(ClubDto.serializer(), club.toDto()), status = 201)
    }

    private fun ClubRecord.toDto(): ClubDto = ClubDto(id, name, privacy.name)

    private sealed interface NameResult {
        data class Valid(val value: String) : NameResult
        data class Invalid(val message: String) : NameResult
    }

    /**
     * Resolves an optional client-supplied display name. Missing means the
     * legacy fallback (the user id, or the existing stored name when
     * reactivating); an explicit blank or over-long value is rejected.
     */
    private fun resolveMemberName(raw: String?, fallback: String): NameResult {
        if (raw == null) return NameResult.Valid(fallback)
        return try {
            val normalized = MemberNames.normalize(raw)
                ?: return NameResult.Invalid("Display name is required")
            NameResult.Valid(normalized)
        } catch (e: IllegalArgumentException) {
            NameResult.Invalid(e.message ?: "Invalid display name")
        }
    }

    private fun createInvite(request: ApiRequest, clubId: String, userId: String): ApiResponse {
        val records = store.loadClub(clubId) ?: return error(404, "Club not found")
        val member = records.members.firstOrNull { it.id == userId }
            ?: return error(403, "Unknown member: $userId")
        if (!MembershipRules.isActive(member.membership)) {
            return error(403, "Only active members can create invites")
        }

        val payload = if (request.body.isNullOrBlank()) {
            InviteRequest()
        } else {
            try {
                json.decodeFromString(InviteRequest.serializer(), request.body)
            } catch (e: SerializationException) {
                return error(400, "Invalid invite payload")
            }
        }
        val memberName = if (payload.memberName == null) {
            null
        } else {
            when (val name = resolveMemberName(payload.memberName, member.name)) {
                is NameResult.Invalid -> return error(400, name.message)
                is NameResult.Valid -> name.value
            }
        }

        val now = Instant.now(clock)
        var invite: Invite? = null
        var attempts = 0
        while (invite == null && attempts < MAX_INVITE_ATTEMPTS) {
            attempts += 1
            val candidate = Invites.create(
                code = generateInviteCode(),
                clubId = clubId,
                createdBy = userId,
                now = now,
            )
            try {
                store.createInvite(candidate, memberName)
                invite = candidate
            } catch (e: InviteConflictException) {
                // A code collision (or a vanished creator row) retries a few times.
            }
        }
        val created = invite ?: return error(409, "Could not create an invite; retry")
        val response = InviteResponse(
            code = created.code,
            link = Invites.link(created.code),
            expiresAt = created.expiresAt.toString(),
        )
        return ok(json.encodeToString(InviteResponse.serializer(), response), status = 201)
    }

    private fun generateInviteCode(): String =
        (1..Invites.CODE_LENGTH)
            .map { Invites.ALPHABET[random.nextInt(Invites.ALPHABET.length)] }
            .joinToString("")

    private fun joinClub(request: ApiRequest, userId: String): ApiResponse {
        val body = request.body?.takeIf { it.isNotBlank() } ?: return error(400, "Request body is required")
        val payload = try {
            json.decodeFromString(JoinRequest.serializer(), body)
        } catch (e: SerializationException) {
            return error(400, "Invalid join payload")
        }
        val rawCode = payload.code ?: return error(400, "Invite code is required")
        val code = try {
            Invites.normalizeCode(rawCode)
        } catch (e: IllegalArgumentException) {
            return error(400, e.message ?: "Invalid invite code")
        }
        val suppliedName = if (payload.memberName == null) {
            null
        } else {
            when (val name = resolveMemberName(payload.memberName, userId)) {
                is NameResult.Invalid -> return error(400, name.message)
                is NameResult.Valid -> name.value
            }
        }

        val now = Instant.now(clock)
        val invite = store.findInvite(code) ?: return error(404, "Invite not found")
        if (Invites.isExpired(invite, now)) return error(410, "Invite has expired")
        val records = store.loadClub(invite.clubId) ?: return error(404, "Club not found")

        val existing = records.members.firstOrNull { it.id == userId }
        if (existing != null && MembershipRules.isActive(existing.membership)) {
            return ok(json.encodeToString(ClubDto.serializer(), records.club.toDto()))
        }

        val memberName = suppliedName
            ?: existing?.name?.takeIf { it.isNotBlank() }
            ?: userId
        val member = MemberRecord(
            id = userId,
            name = memberName,
            membership = MembershipRules.join(existing?.membership, now),
        )
        try {
            store.joinClub(invite.clubId, member, isNewMember = existing == null)
        } catch (e: MembershipConflictException) {
            return error(409, "Membership changed concurrently; retry")
        }
        val status = if (existing == null) 201 else 200
        return ok(json.encodeToString(ClubDto.serializer(), records.club.toDto()), status = status)
    }

    private fun leaveClub(clubId: String, userId: String): ApiResponse {
        val records = store.loadClub(clubId) ?: return error(404, "Club not found")
        val existing = records.members.firstOrNull { it.id == userId }
            ?: return error(403, "Unknown member: $userId")
        return when (existing.membership.status) {
            MembershipStatus.ACTIVE -> {
                val now = Instant.now(clock)
                try {
                    store.leaveClub(clubId, userId, now)
                } catch (e: MembershipConflictException) {
                    return error(409, "Membership changed concurrently; retry")
                }
                val response = LeaveResponse(clubId = clubId, status = MembershipStatus.LEFT.name)
                ok(json.encodeToString(LeaveResponse.serializer(), response))
            }
            MembershipStatus.LEFT -> {
                val response = LeaveResponse(clubId = clubId, status = MembershipStatus.LEFT.name)
                ok(json.encodeToString(LeaveResponse.serializer(), response))
            }
            MembershipStatus.KICKED ->
                error(409, "Removed members cannot leave the club")
        }
    }

    private fun addBook(request: ApiRequest, records: ClubRecords, userId: String): ApiResponse {
        val body = request.body?.takeIf { it.isNotBlank() } ?: return error(400, "Request body is required")
        val payload = try {
            json.decodeFromString(AddBookRequest.serializer(), body)
        } catch (e: SerializationException) {
            return error(400, "Invalid book payload")
        }

        val title = payload.title?.trim().orEmpty()
        val author = payload.author?.trim().orEmpty()
        when {
            title.isEmpty() -> return error(400, "Title is required")
            author.isEmpty() -> return error(400, "Author is required")
            payload.totalPages != null && payload.totalPages <= 0 ->
                return error(400, "Total pages must be positive")
            payload.totalChapters != null && payload.totalChapters <= 0 ->
                return error(400, "Total chapters must be positive")
        }

        val now = Instant.now(clock)
        val book = BookRecord(
            id = "book-${UUID.randomUUID()}",
            title = title,
            author = author,
            totalPages = payload.totalPages,
            totalChapters = payload.totalChapters,
            activity = ItemActivity(lastActivityAt = now),
            createdAt = now,
        )
        store.addBook(records.club.id, book)
        return ok(encodeSnapshot(loadClubOrThrow(records.club.id), userId), status = 201)
    }

    private fun updateProgress(
        request: ApiRequest,
        records: ClubRecords,
        bookId: String,
        userId: String,
    ): ApiResponse {
        val body = request.body?.takeIf { it.isNotBlank() } ?: return error(400, "Request body is required")
        val payload = try {
            json.decodeFromString(ProgressRequest.serializer(), body)
        } catch (e: SerializationException) {
            return error(400, "Invalid progress payload")
        }

        val method = when (payload.method) {
            ProgressMethod.PAGES.name -> ProgressMethod.PAGES
            ProgressMethod.CHAPTERS.name -> ProgressMethod.CHAPTERS
            else -> return error(400, "Method must be PAGES or CHAPTERS")
        }
        val current = payload.current ?: return error(400, "Current is required")
        val total = payload.total ?: return error(400, "Total is required")
        val progress = try {
            Progress.Tracked(method, current, total)
        } catch (e: IllegalArgumentException) {
            return error(400, e.message ?: "Invalid progress")
        }

        val book = records.books.firstOrNull { it.id == bookId } ?: return error(404, "Book not found")
        val existing = records.participationRecord(bookId, userId)
        val now = Instant.now(clock)
        val updated = Completion.editProgress(existing?.participation ?: Participation(), progress)

        return writeParticipation(
            clubId = records.club.id,
            bookId = bookId,
            memberId = userId,
            expectedVersion = existing?.version ?: 0,
            participation = updated,
            activity = book.activity.refreshed(now),
            newCompletionDate = null,
            userId = userId,
        )
    }

    private fun complete(records: ClubRecords, bookId: String, userId: String): ApiResponse {
        val book = records.books.firstOrNull { it.id == bookId } ?: return error(404, "Book not found")
        val existing = records.participationRecord(bookId, userId)
        val current = existing?.participation ?: Participation()
        if (current.completed) return error(409, "Book is already completed")

        val now = Instant.now(clock)
        val updated = Completion.markComplete(current, now)

        return writeParticipation(
            clubId = records.club.id,
            bookId = bookId,
            memberId = userId,
            expectedVersion = existing?.version ?: 0,
            participation = updated,
            activity = book.activity.refreshed(now),
            newCompletionDate = now,
            userId = userId,
        )
    }

    private fun updateRating(
        request: ApiRequest,
        records: ClubRecords,
        bookId: String,
        userId: String,
    ): ApiResponse {
        val body = request.body?.takeIf { it.isNotBlank() } ?: return error(400, "Request body is required")
        val element = try {
            val obj = json.parseToJsonElement(body).jsonObject
            if (obj.keys != setOf("rating")) return error(400, "Invalid rating payload")
            obj.getValue("rating")
        } catch (e: Exception) {
            return error(400, "Invalid rating payload")
        }
        val rating: Rating? = when {
            element is JsonNull -> null
            element is JsonPrimitive && !element.isString -> try {
                Rating.of(element.double)
            } catch (e: IllegalArgumentException) {
                return error(400, e.message ?: "Invalid rating")
            }
            else -> return error(400, "Rating must be a number between 0.0 and 10.0")
        }

        val book = records.books.firstOrNull { it.id == bookId } ?: return error(404, "Book not found")
        val existing = records.participationRecord(bookId, userId)
        val current = existing?.participation ?: Participation()
        if (!current.completed) return error(409, "Only completed books can be rated")

        val updated = if (rating == null) Ratings.clear(current) else Ratings.set(current, rating)
        val now = Instant.now(clock)
        return writeParticipation(
            clubId = records.club.id,
            bookId = bookId,
            memberId = userId,
            expectedVersion = existing?.version ?: 0,
            participation = updated,
            activity = book.activity.refreshed(now),
            newCompletionDate = null,
            userId = userId,
        )
    }

    private fun setHidden(
        request: ApiRequest,
        records: ClubRecords,
        bookId: String,
        userId: String,
    ): ApiResponse {
        val body = request.body?.takeIf { it.isNotBlank() } ?: return error(400, "Request body is required")
        val payload = try {
            json.decodeFromString(HiddenRequest.serializer(), body)
        } catch (e: SerializationException) {
            return error(400, "Invalid hidden payload")
        }
        val hidden = payload.hidden ?: return error(400, "Hidden flag is required")

        val book = records.books.firstOrNull { it.id == bookId } ?: return error(404, "Book not found")
        val existing = records.participationRecord(bookId, userId)
        val updated = ItemVisibility.setHidden(
            existing?.participation ?: Participation(),
            hidden,
        )
        return writeParticipation(
            clubId = records.club.id,
            bookId = bookId,
            memberId = userId,
            expectedVersion = existing?.version ?: 0,
            participation = updated,
            activity = null,
            newCompletionDate = null,
            userId = userId,
        )
    }

    private fun setSkipped(
        request: ApiRequest,
        records: ClubRecords,
        bookId: String,
        userId: String,
    ): ApiResponse {
        val body = request.body?.takeIf { it.isNotBlank() } ?: return error(400, "Request body is required")
        val payload = try {
            json.decodeFromString(SkippedRequest.serializer(), body)
        } catch (e: SerializationException) {
            return error(400, "Invalid skipped payload")
        }
        val skipped = payload.skipped ?: return error(400, "Skipped flag is required")

        val book = records.books.firstOrNull { it.id == bookId } ?: return error(404, "Book not found")
        val existing = records.participationRecord(bookId, userId)
        val updated = ItemVisibility.setSkipped(
            existing?.participation ?: Participation(),
            skipped,
        )
        return writeParticipation(
            clubId = records.club.id,
            bookId = bookId,
            memberId = userId,
            expectedVersion = existing?.version ?: 0,
            participation = updated,
            activity = null,
            newCompletionDate = null,
            userId = userId,
        )
    }

    private fun writeParticipation(
        clubId: String,
        bookId: String,
        memberId: String,
        expectedVersion: Int,
        participation: Participation,
        activity: ItemActivity?,
        newCompletionDate: Instant?,
        userId: String,
    ): ApiResponse = try {
        store.updateParticipation(
            clubId = clubId,
            bookId = bookId,
            memberId = memberId,
            expectedVersion = expectedVersion,
            participation = participation,
            activity = activity,
            newCompletionDate = newCompletionDate,
        )
        ok(encodeSnapshot(loadClubOrThrow(clubId), userId))
    } catch (e: VersionConflictException) {
        error(409, "Participation changed concurrently; reload and retry")
    }

    private fun loadClubOrThrow(clubId: String): ClubRecords =
        store.loadClub(clubId) ?: error("Club $clubId disappeared during request")

    private fun encodeSnapshot(records: ClubRecords, userId: String): String {
        val response = LibraryResponse(
            club = records.club.toDto(),
            members = records.members.map { MemberDto(it.id, it.name) },
            currentMemberId = userId,
            books = records.books.map { book ->
                BookDto(
                    id = book.id,
                    title = book.title,
                    author = book.author,
                    totalPages = book.totalPages,
                    totalChapters = book.totalChapters,
                    activity = ActivityDto(
                        lastActivityAt = book.activity.lastActivityAt.toString(),
                        windowDays = book.activity.window.toDays().toInt(),
                    ),
                    participation = records.participations
                        .filter { it.bookId == book.id }
                        .associate { record ->
                            record.memberId to record.participation.toDto(
                                hidden = ItemVisibility.hiddenForViewer(
                                    participation = record.participation,
                                    ownerId = record.memberId,
                                    viewerId = userId,
                                ),
                            )
                        },
                )
            },
        )
        return json.encodeToString(LibraryResponse.serializer(), response)
    }

    private fun Participation.toDto(hidden: Boolean?): ParticipationDto = ParticipationDto(
        progress = when (val p = progress) {
            Progress.Untracked -> null
            is Progress.Tracked -> ProgressDto(p.method.name, p.current, p.total)
        },
        completed = completed,
        hasCompletedBefore = hasCompletedBefore,
        rating = rating?.value,
        completionDates = completionDates.sorted().map { it.toString() },
        hidden = hidden,
        skipped = skipped,
    )

    private fun ok(body: String, status: Int = 200): ApiResponse = ApiResponse(status, body)

    private fun error(status: Int, message: String): ApiResponse = ApiResponse(
        status = status,
        body = json.encodeToString(ErrorResponse.serializer(), ErrorResponse(message)),
    )

    private fun ClubRecords.participationRecord(bookId: String, memberId: String): ParticipationRecord? =
        participations.firstOrNull { it.bookId == bookId && it.memberId == memberId }

    private sealed interface Route {
        data object ListClubs : Route
        data object CreateClub : Route
        data class GetLibrary(val clubId: String) : Route
        data class AddBook(val clubId: String) : Route
        data class UpdateProgress(val clubId: String, val bookId: String) : Route
        data class Complete(val clubId: String, val bookId: String) : Route
        data class UpdateRating(val clubId: String, val bookId: String) : Route
        data class SetHidden(val clubId: String, val bookId: String) : Route
        data class SetSkipped(val clubId: String, val bookId: String) : Route
        data class CreateInvite(val clubId: String) : Route
        data object JoinClub : Route
        data class LeaveClub(val clubId: String) : Route

        companion object {
            fun match(method: String, segments: List<String>): Route? = when {
                method == "GET" && segments.size == 1 && segments[0] == "clubs" -> ListClubs
                method == "POST" && segments.size == 1 && segments[0] == "clubs" -> CreateClub
                method == "POST" && segments.size == 2 && segments[0] == "clubs" && segments[1] == "join" ->
                    JoinClub
                method == "GET" && segments.size == 3 && segments[0] == "clubs" && segments[2] == "library" ->
                    GetLibrary(segments[1])
                method == "POST" && segments.size == 3 && segments[0] == "clubs" && segments[2] == "books" ->
                    AddBook(segments[1])
                method == "POST" && segments.size == 3 && segments[0] == "clubs" && segments[2] == "invites" ->
                    CreateInvite(segments[1])
                method == "POST" && segments.size == 3 && segments[0] == "clubs" && segments[2] == "leave" ->
                    LeaveClub(segments[1])
                method == "PUT" && segments.size == 5 && segments[0] == "clubs" && segments[2] == "books" &&
                    segments[4] == "progress" -> UpdateProgress(segments[1], segments[3])
                method == "POST" && segments.size == 5 && segments[0] == "clubs" && segments[2] == "books" &&
                    segments[4] == "complete" -> Complete(segments[1], segments[3])
                method == "PUT" && segments.size == 5 && segments[0] == "clubs" && segments[2] == "books" &&
                    segments[4] == "rating" -> UpdateRating(segments[1], segments[3])
                method == "PUT" && segments.size == 5 && segments[0] == "clubs" && segments[2] == "books" &&
                    segments[4] == "hidden" -> SetHidden(segments[1], segments[3])
                method == "PUT" && segments.size == 5 && segments[0] == "clubs" && segments[2] == "books" &&
                    segments[4] == "skipped" -> SetSkipped(segments[1], segments[3])
                else -> null
            }
        }
    }

    companion object {
        private const val MAX_INVITE_ATTEMPTS = 5

        @Deprecated("Use DevIdentity.HEADER_USER_ID", ReplaceWith("DevIdentity.HEADER_USER_ID"))
        const val HEADER_USER_ID = DevIdentity.HEADER_USER_ID
    }
}
