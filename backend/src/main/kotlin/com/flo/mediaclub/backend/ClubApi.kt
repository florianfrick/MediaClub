package com.flo.mediaclub.backend

import com.flo.mediaclub.domain.ClubCreation
import com.flo.mediaclub.domain.Completion
import com.flo.mediaclub.domain.ItemActivity
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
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

        val club = ClubRecord(
            id = bootstrap.club.id,
            name = bootstrap.club.name,
            privacy = bootstrap.club.privacy,
        )
        val creator = MemberRecord(
            id = userId,
            name = userId,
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

    private fun writeParticipation(
        clubId: String,
        bookId: String,
        memberId: String,
        expectedVersion: Int,
        participation: Participation,
        activity: ItemActivity,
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
                            record.memberId to record.participation.toDto()
                        },
                )
            },
        )
        return json.encodeToString(LibraryResponse.serializer(), response)
    }

    private fun Participation.toDto(): ParticipationDto = ParticipationDto(
        progress = when (val p = progress) {
            Progress.Untracked -> null
            is Progress.Tracked -> ProgressDto(p.method.name, p.current, p.total)
        },
        completed = completed,
        hasCompletedBefore = hasCompletedBefore,
        completionDates = completionDates.sorted().map { it.toString() },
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

        companion object {
            fun match(method: String, segments: List<String>): Route? = when {
                method == "GET" && segments.size == 1 && segments[0] == "clubs" -> ListClubs
                method == "POST" && segments.size == 1 && segments[0] == "clubs" -> CreateClub
                method == "GET" && segments.size == 3 && segments[0] == "clubs" && segments[2] == "library" ->
                    GetLibrary(segments[1])
                method == "POST" && segments.size == 3 && segments[0] == "clubs" && segments[2] == "books" ->
                    AddBook(segments[1])
                method == "PUT" && segments.size == 5 && segments[0] == "clubs" && segments[2] == "books" &&
                    segments[4] == "progress" -> UpdateProgress(segments[1], segments[3])
                method == "POST" && segments.size == 5 && segments[0] == "clubs" && segments[2] == "books" &&
                    segments[4] == "complete" -> Complete(segments[1], segments[3])
                else -> null
            }
        }
    }

    companion object {
        @Deprecated("Use DevIdentity.HEADER_USER_ID", ReplaceWith("DevIdentity.HEADER_USER_ID"))
        const val HEADER_USER_ID = DevIdentity.HEADER_USER_ID
    }
}
