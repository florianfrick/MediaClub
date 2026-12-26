package com.flo.mediaclub.backend

import com.flo.mediaclub.domain.ActionPermission
import com.flo.mediaclub.domain.Access
import com.flo.mediaclub.domain.ClubCreation
import com.flo.mediaclub.domain.ClubPermissions
import com.flo.mediaclub.domain.ClubPrivacy
import com.flo.mediaclub.domain.Completion
import com.flo.mediaclub.domain.Invite
import com.flo.mediaclub.domain.InviteKind
import com.flo.mediaclub.domain.Invites
import com.flo.mediaclub.domain.JoinRequest
import com.flo.mediaclub.domain.JoinRequestStatus
import com.flo.mediaclub.domain.JoinRequests
import com.flo.mediaclub.domain.LinkPermission
import com.flo.mediaclub.domain.ItemShare
import com.flo.mediaclub.domain.ItemSharing
import com.flo.mediaclub.domain.ItemVisibility
import com.flo.mediaclub.domain.Likes
import com.flo.mediaclub.domain.MediaCache
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.MediaTypes
import com.flo.mediaclub.domain.Meeting
import com.flo.mediaclub.domain.MeetingSeries
import com.flo.mediaclub.domain.MeetingStatus
import com.flo.mediaclub.domain.Meetings
import com.flo.mediaclub.domain.MemberNames
import com.flo.mediaclub.domain.Membership
import com.flo.mediaclub.domain.MembershipRules
import com.flo.mediaclub.domain.MembershipStatus
import com.flo.mediaclub.domain.NotificationKind
import com.flo.mediaclub.domain.NotificationPreferences
import com.flo.mediaclub.domain.Outcome
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.PersonalLibrary
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import com.flo.mediaclub.domain.ProgressRules
import com.flo.mediaclub.domain.Proposal
import com.flo.mediaclub.domain.ProposalKind
import com.flo.mediaclub.domain.Question
import com.flo.mediaclub.domain.QuestionScope
import com.flo.mediaclub.domain.Questions
import com.flo.mediaclub.domain.ReadingActivity
import com.flo.mediaclub.domain.Rating
import com.flo.mediaclub.domain.Ratings
import com.flo.mediaclub.domain.Recurrence
import com.flo.mediaclub.domain.Rsvp
import com.flo.mediaclub.domain.Rsvps
import com.flo.mediaclub.domain.SeriesOccurrence
import com.flo.mediaclub.domain.itemsToArchiveOnRevocation
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonObject
import java.net.URLDecoder
import java.security.SecureRandom
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.format.DateTimeParseException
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
    val rawQuery: String? = null,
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
    private val metadataProvider: BookMetadataProvider = UnavailableBookMetadataProvider(),
    private val tmdbMetadataProvider: MovieTvMetadataProvider = UnavailableMovieTvMetadataProvider(),
    private val chapterMetadataProvider: ChapterMetadataProvider = UnavailableChapterMetadataProvider(),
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
        if (route is Route.GetPublicInvite) {
            return publicInvite(route.code)
        }

        val userId = request.authenticatedUserId?.trim()?.takeIf { it.isNotEmpty() }
            ?: return error(401, "Authentication required")

        return when (route) {
            is Route.GetPublicInvite -> error(500, "Unreachable")
            is Route.ListClubs -> listClubs(userId)
            is Route.CreateClub -> createClub(request, userId)
            is Route.UpdateClubPrivacy -> updateClubPrivacy(request, route.clubId, userId)
            is Route.UpdateClubPermissions -> updateClubPermissions(request, route.clubId, userId)
            is Route.TransferOwner -> transferOwner(request, route.clubId, userId)
            is Route.ListJoinRequests -> listJoinRequests(route.clubId, userId)
            is Route.ApproveJoinRequest ->
                approveJoinRequest(route.clubId, decodePathSegment(route.userId), userId)
            is Route.RejectJoinRequest ->
                rejectJoinRequest(route.clubId, decodePathSegment(route.userId), userId)
            is Route.ListNotifications -> listNotifications(userId)
            is Route.GetNotificationPreferences -> getNotificationPreferences(userId)
            is Route.UpdateNotificationPreferences -> updateNotificationPreferences(request, userId)
            is Route.MarkNotificationRead -> markNotificationRead(route.notificationId, userId)
            is Route.MarkAllNotificationsRead -> markAllNotificationsRead(userId)
            is Route.MarkItemNotificationsRead -> markItemNotificationsRead(request, userId)
            is Route.RegisterDeviceToken -> registerDeviceToken(request, userId)
            is Route.UnregisterDeviceToken -> unregisterDeviceToken(request, userId)
            is Route.GetPersonalLibrary -> personalLibrary(userId)
            is Route.RevokePersonalItem -> revokePersonalItem(request, route.mediaId, userId)
            is Route.SharePersonalItem -> sharePersonalItem(route.mediaId, userId)
            is Route.ClearPersonalData -> clearPersonalData(request, userId)
            is Route.AddPersonalBook -> addPersonalBook(request, userId)
            is Route.AddPersonalMedia -> addPersonalMedia(request, userId)
            is Route.UpdatePersonalProgress ->
                updatePersonalProgress(request, route.mediaId, userId)
            is Route.CompletePersonalItem -> completePersonalItem(route.mediaId, userId)
            is Route.UpdatePersonalRating -> updatePersonalRating(request, route.mediaId, userId)
            is Route.SetPersonalLiked -> setPersonalLiked(request, route.mediaId, userId)
            is Route.SetPersonalHidden -> setPersonalHidden(request, route.mediaId, userId)
            is Route.SetPersonalSkipped -> setPersonalSkipped(request, route.mediaId, userId)
            is Route.GetLibrary -> withClub(route.clubId, userId) { records ->
                ok(encodeSnapshot(records, userId))
            }
            is Route.SearchBooks -> searchBooks(request)
            is Route.SearchMedia -> searchMedia(request)
            is Route.AddBook -> withActiveMember(route.clubId, userId) { records ->
                addBook(request, records, userId)
            }
            is Route.AddMedia -> withActiveMember(route.clubId, userId) { records ->
                addMedia(request, records, userId)
            }
            is Route.UpdateProgress -> withActiveMember(route.clubId, userId) { records ->
                updateProgress(request, records, route.bookId, userId)
            }
            is Route.Complete -> withActiveMember(route.clubId, userId) { records ->
                complete(records, route.bookId, userId)
            }
            is Route.CompleteBeforeJoining -> withActiveMember(route.clubId, userId) { records ->
                completeBeforeJoining(records, route.bookId, userId)
            }
            is Route.DeleteUntouchedItem -> withActiveMember(route.clubId, userId) { records ->
                deleteUntouchedItem(records, route.bookId, userId)
            }
            is Route.UpdateRating -> withActiveMember(route.clubId, userId) { records ->
                updateRating(request, records, route.bookId, userId)
            }
            is Route.SetLiked -> withActiveMember(route.clubId, userId) { records ->
                setLiked(request, records, route.bookId, userId)
            }
            is Route.SetAnswer -> withActiveMember(route.clubId, userId) { records ->
                setAnswer(request, records, route.bookId, route.questionId, userId)
            }
            is Route.SetAnswers -> withActiveMember(route.clubId, userId) { records ->
                setAnswers(request, records, route.bookId, userId)
            }
            is Route.CreateQuestion -> withActiveMember(route.clubId, userId) { records ->
                createQuestion(request, records, userId)
            }
            is Route.UpdateQuestion -> withActiveMember(route.clubId, userId) { records ->
                updateQuestion(request, records, route.questionId, userId)
            }
            is Route.SetHidden -> withActiveMember(route.clubId, userId) { records ->
                setHidden(request, records, route.bookId, userId)
            }
            is Route.SetSkipped -> withActiveMember(route.clubId, userId) { records ->
                setSkipped(request, records, route.bookId, userId)
            }
            is Route.CreateInvite -> createInvite(request, route.clubId, userId)
            is Route.JoinClub -> joinClub(request, userId)
            is Route.LeaveClub -> leaveClub(request, route.clubId, userId)
            is Route.ListMeetings -> withClub(route.clubId, userId) { records ->
                val now = Instant.now(clock)
                val range = parseMeetingRange(parseQuery(request.rawQuery), now)
                if (range is MeetingRangeResult.Invalid) {
                    return@withClub error(400, range.message)
                }
                val pruned = prunePastMeetings(records, now)
                ok(
                    encodeMeetings(
                        pruned,
                        userId,
                        (range as? MeetingRangeResult.Valid)?.range,
                    ),
                )
            }
            is Route.CreateMeeting -> withActiveMember(route.clubId, userId) { records ->
                createMeeting(request, records, userId)
            }
            is Route.UpdateMeeting -> withActiveMember(route.clubId, userId) { records ->
                updateMeeting(request, records, route.meetingId, userId)
            }
            is Route.CancelMeeting -> withActiveMember(route.clubId, userId) { records ->
                cancelMeeting(records, route.meetingId, userId)
            }
            is Route.SetRsvp -> withActiveMember(route.clubId, userId) { records ->
                setRsvp(request, records, route.meetingId, userId)
            }
            is Route.CreateSeries -> withActiveMember(route.clubId, userId) { records ->
                createSeries(request, records, userId)
            }
            is Route.UpdateSeries -> withActiveMember(route.clubId, userId) { records ->
                updateSeries(request, records, route.seriesId, userId)
            }
            is Route.DeleteSeries -> withActiveMember(route.clubId, userId) { records ->
                deleteSeries(records, route.seriesId, userId)
            }
            is Route.ListProposals -> withClub(route.clubId, userId) { records ->
                listProposals(records, userId)
            }
            is Route.CreateProposal -> withActiveMember(route.clubId, userId) { records ->
                createProposal(request, records, userId)
            }
            is Route.ApproveProposal -> withActiveMember(route.clubId, userId) { records ->
                approveProposal(records, route.proposalId, userId)
            }
            is Route.RejectProposal -> withActiveMember(route.clubId, userId) { records ->
                rejectProposal(records, route.proposalId, userId)
            }
            is Route.CancelProposal -> withActiveMember(route.clubId, userId) { records ->
                cancelProposal(records, route.proposalId, userId)
            }
        }
    }

    private enum class DataScope { CLUB, PERSONAL }

    private fun parseScope(raw: String?): DataScope? = when (raw?.trim()) {
        "CLUB" -> DataScope.CLUB
        "PERSONAL" -> DataScope.PERSONAL
        else -> null
    }

    private fun decodePathSegment(raw: String): String =
        try {
            URLDecoder.decode(raw, Charsets.UTF_8)
        } catch (e: IllegalArgumentException) {
            raw
        }

    private fun personalLibrary(userId: String): ApiResponse =
        ok(encodePersonalLibrary(store.loadMemberItems(userId), userId))

    private fun encodePersonalLibrary(
        records: List<MemberItemRecord>,
        userId: String,
    ): String {
        val visible = PersonalLibrary.visible(records) { it.participation }
        val response = PersonalLibraryResponse(
            currentMemberId = userId,
            items = visible.map { record ->
                val totalChapters = record.totalChaptersOverride ?: record.media.totalChapters
                PersonalItemDto(
                    mediaId = record.media.mediaId,
                    title = record.media.title,
                    authors = record.media.authors,
                    totalPages = record.media.totalPages,
                    totalChapters = totalChapters,
                    chapterStartPages = record.media.chapterStartPages
                        .takeIf { starts -> starts.isNotEmpty() && starts.size == totalChapters }
                        .orEmpty(),
                    audioSeconds = record.media.audioSeconds,
                    coverUrl = record.media.coverUrl,
                    releaseYear = record.media.releaseYear,
                    mediaType = record.media.mediaType.name,
                    overview = record.media.overview,
                    genres = Genres.normalize(record.media.genres),
                    totalSeasons = record.media.totalSeasons,
                    totalEpisodes = record.media.totalEpisodes,
                    seasonEpisodeCounts = record.media.seasonEpisodeCounts,
                    providerRating = record.media.providerRating,
                    providerRatingCount = record.media.providerRatingCount,
                    createdAt = record.createdAt?.toString(),
                    participation = record.participation.toDto(
                        hidden = record.participation.hidden,
                    ),
                    clubRevokedAt = record.share.clubHiddenAt?.toString(),
                )
            },
        )
        return json.encodeToString(PersonalLibraryResponse.serializer(), response)
    }

    private fun revokePersonalItem(
        request: ApiRequest,
        rawMediaId: String,
        userId: String,
    ): ApiResponse {
        val body = request.body?.takeIf { it.isNotBlank() } ?: return error(400, "Request body is required")
        val payload = try {
            json.decodeFromString(RevokeItemRequest.serializer(), body)
        } catch (e: SerializationException) {
            return error(400, "Invalid revoke payload")
        }
        val scope = parseScope(payload.scope)
            ?: return error(400, "Scope must be CLUB or PERSONAL")
        val mediaId = decodePathSegment(rawMediaId)
        val item = store.loadMemberItems(userId).firstOrNull { it.media.mediaId == mediaId }
            ?: return error(404, "Item not found")
        val now = Instant.now(clock)
        val archives = archivesForMediaIds(userId, setOf(item.media.mediaId), now)
        return try {
            store.revokeItem(
                userId = userId,
                mediaId = item.media.mediaId,
                deletePersonally = scope == DataScope.PERSONAL,
                now = now,
                archives = archives,
            )
            ok(encodePersonalLibrary(store.loadMemberItems(userId), userId))
        } catch (e: MemberDataConflictException) {
            error(409, "Member data changed concurrently; reload and retry")
        }
    }

    private fun sharePersonalItem(rawMediaId: String, userId: String): ApiResponse {
        val mediaId = decodePathSegment(rawMediaId)
        val item = store.loadMemberItems(userId).firstOrNull { it.media.mediaId == mediaId }
            ?: return error(404, "Item not found")
        val now = Instant.now(clock)
        return try {
            store.shareItem(userId, item.media.mediaId, now)
            ok(encodePersonalLibrary(store.loadMemberItems(userId), userId))
        } catch (e: MemberDataConflictException) {
            error(409, "Member data changed concurrently; reload and retry")
        }
    }

    private fun clearPersonalData(request: ApiRequest, userId: String): ApiResponse {
        val body = request.body?.takeIf { it.isNotBlank() } ?: return error(400, "Request body is required")
        val payload = try {
            json.decodeFromString(ClearDataRequest.serializer(), body)
        } catch (e: SerializationException) {
            return error(400, "Invalid clear payload")
        }
        val scope = parseScope(payload.scope)
            ?: return error(400, "Scope must be CLUB or PERSONAL")
        val now = Instant.now(clock)
        val mediaIds = store.loadMemberItems(userId).map { it.media.mediaId }.toSet()
        val archives = archivesForMediaIds(userId, mediaIds, now)
        return try {
            store.clearMemberData(
                userId = userId,
                deletePersonally = scope == DataScope.PERSONAL,
                now = now,
                archives = archives,
            )
            ok(encodePersonalLibrary(store.loadMemberItems(userId), userId))
        } catch (e: MemberDataConflictException) {
            error(409, "Member data changed concurrently; reload and retry")
        }
    }

    private sealed interface ResolvedMedia {
        data class Ok(val media: MediaRecord) : ResolvedMedia
        data class Failure(val response: ApiResponse) : ResolvedMedia
    }

    /** Reuses the shared book catalogue row or fetches Hardcover + best-effort chapter metadata. */
    private fun resolveBookMedia(hardcoverId: String, now: Instant): ResolvedMedia {
        val mediaId = "hardcover:$hardcoverId"
        store.findMedia(mediaId)?.let { return ResolvedMedia.Ok(it) }
        val metadata = try {
            metadataProvider.fetchBook(hardcoverId)
        } catch (e: MetadataUnavailableException) {
            return ResolvedMedia.Failure(error(503, e.message ?: "Book metadata is unavailable"))
        } catch (e: MetadataUpstreamException) {
            return ResolvedMedia.Failure(
                error(502, e.message ?: "Book metadata provider returned an error"),
            )
        } ?: return ResolvedMedia.Failure(error(404, "Book not found"))
        val chapterMetadata = try {
            chapterMetadataProvider.fetch(
                isbn13 = metadata.isbn13,
                isbn10 = metadata.isbn10,
                totalPages = metadata.totalPages,
                title = metadata.title,
                authors = metadata.authors,
            )
        } catch (e: Exception) {
            // Chapter lookup is best-effort and must never fail adding a book.
            null
        }
        return ResolvedMedia.Ok(
            store.putMediaIfAbsent(
                MediaRecord(
                    provider = metadata.provider,
                    providerId = metadata.providerId,
                    title = metadata.title,
                    authors = metadata.authors,
                    totalPages = metadata.totalPages,
                    audioSeconds = metadata.audioSeconds,
                    coverUrl = metadata.coverUrl,
                    releaseYear = metadata.releaseYear,
                    fetchedAt = now,
                    overview = metadata.description,
                    totalChapters = chapterMetadata?.totalChapters,
                    chapterStartPages = chapterMetadata?.chapterStartPages.orEmpty(),
                    genres = metadata.genres,
                    providerRatingTenths = metadata.providerRatingTenths,
                    providerRatingCount = metadata.providerRatingCount,
                ),
            ),
        )
    }

    /** Reuses fresh TMDB metadata or refreshes stale/missing rows within the six-month cache limit. */
    private fun resolveTmdbMedia(
        mediaType: MediaType,
        tmdbId: String,
        now: Instant,
    ): ResolvedMedia {
        val mediaId = MediaTypes.mediaId(mediaType, tmdbId)
        val existingMedia = store.findMedia(mediaId)
        if (existingMedia != null && !MediaCache.isStale(existingMedia.fetchedAt, now)) {
            return ResolvedMedia.Ok(existingMedia)
        }
        val metadata = try {
            tmdbMetadataProvider.fetch(mediaType, tmdbId)
        } catch (e: MetadataUnavailableException) {
            return ResolvedMedia.Failure(error(503, e.message ?: "TMDB metadata is unavailable"))
        } catch (e: MetadataUpstreamException) {
            return ResolvedMedia.Failure(
                error(502, e.message ?: "TMDB metadata provider returned an error"),
            )
        } ?: return ResolvedMedia.Failure(error(404, "Title not found"))
        val fetched = MediaRecord(
            provider = metadata.provider,
            providerId = metadata.providerId,
            title = metadata.title,
            authors = emptyList(),
            totalPages = null,
            audioSeconds = null,
            coverUrl = metadata.coverUrl,
            releaseYear = metadata.releaseYear,
            fetchedAt = now,
            mediaType = metadata.mediaType,
            overview = metadata.overview,
            genres = metadata.genres,
            totalSeasons = metadata.totalSeasons,
            totalEpisodes = metadata.totalEpisodes,
            seasonEpisodeCounts = metadata.seasonEpisodeCounts,
            providerRatingTenths = metadata.providerRatingTenths,
            providerRatingCount = metadata.providerRatingCount,
        )
        val stored = store.putMediaIfAbsent(fetched)
        return if (MediaCache.isStale(stored.fetchedAt, now)) {
            // TMDB metadata may be cached for at most six months; refresh stale rows.
            store.replaceMedia(fetched)
            ResolvedMedia.Ok(fetched)
        } else {
            ResolvedMedia.Ok(stored)
        }
    }

    private fun addPersonalBook(request: ApiRequest, userId: String): ApiResponse {
        val body = request.body?.takeIf { it.isNotBlank() }
            ?: return error(400, "Request body is required")
        val payload = try {
            json.decodeFromString(AddBookRequest.serializer(), body)
        } catch (e: SerializationException) {
            return error(400, "Invalid book payload")
        }
        val trimmedId = payload.hardcoverId?.trim().orEmpty()
        when {
            trimmedId.isEmpty() -> return error(400, "hardcoverId is required")
            payload.totalChapters != null && payload.totalChapters <= 0 ->
                return error(400, "Total chapters must be positive")
        }
        val hardcoverId = trimmedId.toIntOrNull()?.toString() ?: trimmedId
        val mediaId = "hardcover:$hardcoverId"
        if (store.loadMemberItems(userId).any { it.media.mediaId == mediaId }) {
            return ok(encodePersonalLibrary(store.loadMemberItems(userId), userId))
        }
        val now = Instant.now(clock)
        val media = when (val resolved = resolveBookMedia(hardcoverId, now)) {
            is ResolvedMedia.Failure -> return resolved.response
            is ResolvedMedia.Ok -> resolved.media
        }
        val startProgress = ProgressRules.initialProgress(
            mediaType = MediaType.BOOK,
            totalPages = media.totalPages,
            totalChapters = payload.totalChapters ?: media.totalChapters,
            audioSeconds = media.audioSeconds,
        )
        val starter = autoStartParticipation(
            userId = userId,
            mediaId = media.mediaId,
            progress = startProgress,
            now = now,
        ) ?: return ok(encodePersonalLibrary(store.loadMemberItems(userId), userId))
        return try {
            store.upsertMemberItem(
                userId = userId,
                mediaId = media.mediaId,
                expectedVersion = 0,
                participation = starter,
                share = ItemShare(),
                now = now,
                totalChaptersOverride = payload.totalChapters,
            )
            ok(encodePersonalLibrary(store.loadMemberItems(userId), userId), status = 201)
        } catch (e: MemberDataConflictException) {
            ok(encodePersonalLibrary(store.loadMemberItems(userId), userId))
        }
    }

    private fun addPersonalMedia(request: ApiRequest, userId: String): ApiResponse {
        val body = request.body?.takeIf { it.isNotBlank() }
            ?: return error(400, "Request body is required")
        val payload = try {
            json.decodeFromString(AddMediaRequest.serializer(), body)
        } catch (e: SerializationException) {
            return error(400, "Invalid media payload")
        }
        val mediaType = when (MediaTypes.parse(payload.mediaType)) {
            MediaType.MOVIE -> MediaType.MOVIE
            MediaType.TV -> MediaType.TV
            else -> return error(400, "mediaType must be MOVIE or TV")
        }
        val tmdbId = try {
            MediaTypes.normalizeProviderId(mediaType, payload.tmdbId.orEmpty())
        } catch (e: IllegalArgumentException) {
            return error(400, e.message ?: "Invalid TMDB id")
        }
        val mediaId = MediaTypes.mediaId(mediaType, tmdbId)
        if (store.loadMemberItems(userId).any { it.media.mediaId == mediaId }) {
            return ok(encodePersonalLibrary(store.loadMemberItems(userId), userId))
        }
        val now = Instant.now(clock)
        val media = when (val resolved = resolveTmdbMedia(mediaType, tmdbId, now)) {
            is ResolvedMedia.Failure -> return resolved.response
            is ResolvedMedia.Ok -> resolved.media
        }
        val startProgress = ProgressRules.initialProgress(
            mediaType = mediaType,
            seasonEpisodeCounts = media.seasonEpisodeCounts,
            totalSeasons = media.totalSeasons,
            totalEpisodes = media.totalEpisodes,
        )
        val starter = autoStartParticipation(
            userId = userId,
            mediaId = media.mediaId,
            progress = startProgress,
            now = now,
        ) ?: return ok(encodePersonalLibrary(store.loadMemberItems(userId), userId))
        return try {
            store.upsertMemberItem(
                userId = userId,
                mediaId = media.mediaId,
                expectedVersion = 0,
                participation = starter,
                share = ItemShare(),
                now = now,
            )
            ok(encodePersonalLibrary(store.loadMemberItems(userId), userId), status = 201)
        } catch (e: MemberDataConflictException) {
            ok(encodePersonalLibrary(store.loadMemberItems(userId), userId))
        }
    }

    private fun findPersonalItem(userId: String, rawMediaId: String): MemberItemRecord? {
        val mediaId = decodePathSegment(rawMediaId)
        return store.loadMemberItems(userId).firstOrNull { it.media.mediaId == mediaId }
    }

    private fun writePersonalItem(
        userId: String,
        item: MemberItemRecord,
        participation: Participation,
        now: Instant,
    ): ApiResponse = try {
        store.upsertMemberItem(
            userId = userId,
            mediaId = item.media.mediaId,
            expectedVersion = item.version,
            participation = participation,
            share = item.share,
            now = now,
        )
        ok(encodePersonalLibrary(store.loadMemberItems(userId), userId))
    } catch (e: MemberDataConflictException) {
        error(409, "Member data changed concurrently; reload and retry")
    } catch (e: VersionConflictException) {
        error(409, "Participation changed concurrently; reload and retry")
    }

    private fun updatePersonalProgress(
        request: ApiRequest,
        rawMediaId: String,
        userId: String,
    ): ApiResponse {
        val item = findPersonalItem(userId, rawMediaId) ?: return error(404, "Item not found")
        val body = request.body?.takeIf { it.isNotBlank() }
            ?: return error(400, "Request body is required")
        val element = try {
            json.parseToJsonElement(body)
        } catch (e: SerializationException) {
            return error(400, "Invalid progress payload")
        }
        val obj = element as? JsonObject ?: return error(400, "Invalid progress payload")
        val progressKeys = setOf(
            "method",
            "current",
            "total",
            "currentSeason",
            "currentEpisode",
            "totalSeasons",
            "totalEpisodes",
            "seasonEpisodeCounts",
        )
        val clear = (obj.keys == setOf("progress") && obj["progress"] is JsonNull) ||
            (obj.keys.isNotEmpty() && obj.keys.all { it in progressKeys } &&
                obj.values.all { it is JsonNull })
        val now = Instant.now(clock)
        if (clear) {
            val updated = Completion.clearProgress(item.participation, now)
            return writePersonalItem(userId, item, updated, now)
        }
        val payload = try {
            json.decodeFromString(ProgressRequest.serializer(), body)
        } catch (e: SerializationException) {
            return error(400, "Invalid progress payload")
        }
        val method = when (payload.method) {
            ProgressMethod.PAGES.name -> ProgressMethod.PAGES
            ProgressMethod.CHAPTERS.name -> ProgressMethod.CHAPTERS
            ProgressMethod.AUDIO_POSITION.name -> ProgressMethod.AUDIO_POSITION
            ProgressMethod.WATCHED.name -> ProgressMethod.WATCHED
            ProgressMethod.SEASON_EPISODE.name -> ProgressMethod.SEASON_EPISODE
            else -> return error(
                400,
                "Method must be PAGES, CHAPTERS, AUDIO_POSITION, WATCHED, or SEASON_EPISODE",
            )
        }
        if (!ProgressRules.allows(item.media.mediaType, method)) {
            return error(400, "Method $method is not valid for ${item.media.mediaType} items")
        }
        val progress = if (method == ProgressMethod.SEASON_EPISODE) {
            val counts = try {
                when {
                    payload.seasonEpisodeCounts != null -> payload.seasonEpisodeCounts
                    payload.totalSeasons != null || payload.totalEpisodes != null -> {
                        val totalSeasons = payload.totalSeasons
                            ?: return error(400, "Total seasons is required with total episodes")
                        val totalEpisodes = payload.totalEpisodes
                            ?: return error(400, "Total episodes is required with total seasons")
                        Progress.SeasonEpisode.countsFor(totalSeasons, totalEpisodes)
                    }
                    item.media.seasonEpisodeCounts != null -> item.media.seasonEpisodeCounts
                    else -> return error(400, "Season episode counts are required")
                }
            } catch (e: IllegalArgumentException) {
                return error(400, e.message ?: "Invalid season episode counts")
            }
            val currentSeason = payload.currentSeason
                ?: return error(400, "Current season is required")
            val currentEpisode = payload.currentEpisode
                ?: return error(400, "Current episode is required")
            try {
                Progress.SeasonEpisode(currentSeason, currentEpisode, counts)
            } catch (e: IllegalArgumentException) {
                return error(400, e.message ?: "Invalid progress")
            }
        } else {
            val current = payload.current ?: return error(400, "Current is required")
            val total = payload.total ?: return error(400, "Total is required")
            try {
                Progress.Tracked(method, current, total)
            } catch (e: IllegalArgumentException) {
                return error(400, e.message ?: "Invalid progress")
            }
        }
        val updated = Completion.editProgress(item.participation, progress, now)
        return writePersonalItem(userId, item, updated, now)
    }

    private fun completePersonalItem(rawMediaId: String, userId: String): ApiResponse {
        val item = findPersonalItem(userId, rawMediaId) ?: return error(404, "Item not found")
        if (item.participation.completed) return error(409, "Item is already completed")
        val now = Instant.now(clock)
        val updated = Completion.markComplete(item.participation, now)
        return writePersonalItem(userId, item, updated, now)
    }

    private fun updatePersonalRating(
        request: ApiRequest,
        rawMediaId: String,
        userId: String,
    ): ApiResponse {
        val body = request.body?.takeIf { it.isNotBlank() }
            ?: return error(400, "Request body is required")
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
        val item = findPersonalItem(userId, rawMediaId) ?: return error(404, "Item not found")
        val current = item.participation
        if (!current.completed) return error(409, "Only completed items can be rated")
        val updated = if (rating == null) Ratings.clear(current) else Ratings.set(current, rating)
        val now = Instant.now(clock)
        return writePersonalItem(userId, item, updated, now)
    }

    private fun setPersonalLiked(
        request: ApiRequest,
        rawMediaId: String,
        userId: String,
    ): ApiResponse {
        val body = request.body?.takeIf { it.isNotBlank() }
            ?: return error(400, "Request body is required")
        val element = try {
            val obj = json.parseToJsonElement(body).jsonObject
            if (obj.keys != setOf("liked")) return error(400, "Invalid liked payload")
            obj.getValue("liked")
        } catch (e: Exception) {
            return error(400, "Invalid liked payload")
        }
        val liked = when {
            element is JsonPrimitive && !element.isString &&
                (element.content == "true" || element.content == "false") ->
                element.content == "true"
            else -> return error(400, "Liked must be true or false")
        }
        val item = findPersonalItem(userId, rawMediaId) ?: return error(404, "Item not found")
        val current = item.participation
        if (!current.completed) return error(409, "Only completed items can be liked")
        val updated = Likes.set(current, liked)
        val now = Instant.now(clock)
        return writePersonalItem(userId, item, updated, now)
    }

    private fun setPersonalHidden(
        request: ApiRequest,
        rawMediaId: String,
        userId: String,
    ): ApiResponse {
        val body = request.body?.takeIf { it.isNotBlank() }
            ?: return error(400, "Request body is required")
        val payload = try {
            json.decodeFromString(HiddenRequest.serializer(), body)
        } catch (e: SerializationException) {
            return error(400, "Invalid hidden payload")
        }
        val hidden = payload.hidden ?: return error(400, "Hidden flag is required")
        val item = findPersonalItem(userId, rawMediaId) ?: return error(404, "Item not found")
        val updated = ItemVisibility.setHidden(item.participation, hidden)
        val now = Instant.now(clock)
        return writePersonalItem(userId, item, updated, now)
    }

    private fun setPersonalSkipped(
        request: ApiRequest,
        rawMediaId: String,
        userId: String,
    ): ApiResponse {
        val body = request.body?.takeIf { it.isNotBlank() }
            ?: return error(400, "Request body is required")
        val payload = try {
            json.decodeFromString(SkippedRequest.serializer(), body)
        } catch (e: SerializationException) {
            return error(400, "Invalid skipped payload")
        }
        val skipped = payload.skipped ?: return error(400, "Skipped flag is required")
        val item = findPersonalItem(userId, rawMediaId) ?: return error(404, "Item not found")
        if (!ItemVisibility.allowsSkip(item.media.mediaType)) {
            return error(400, "Movies cannot be skipped")
        }
        val current = item.participation
        if (skipped && current.completed) {
            return error(409, "Completed items cannot be marked as intending to skip")
        }
        val updated = ItemVisibility.setSkipped(current, skipped)
        val now = Instant.now(clock)
        return writePersonalItem(userId, item, updated, now)
    }

    /**
     * Club items that should be archived when [userId]'s sharing of [mediaIds]
     * ends: the caller shared data the club could read and no other member
     * still shares data on that item. Linked meetings/RSVPs are removed too.
     */
    private fun archivesForMediaIds(
        userId: String,
        mediaIds: Set<String>,
        now: Instant,
    ): List<ClubArchive> {
        if (mediaIds.isEmpty()) return emptyList()
        val archives = mutableListOf<ClubArchive>()
        store.listMemberships(userId).forEach { membership ->
            val clubId = membership.clubId
            val club = store.loadClub(clubId) ?: return@forEach
            val membershipById = club.members.associate { it.id to it.membership }
            val callerMembership = membershipById[userId] ?: return@forEach
            club.books.forEach { book ->
                if (book.mediaId !in mediaIds) return@forEach
                val callerRecord = club.participations.firstOrNull {
                    it.bookId == book.id && it.memberId == userId
                } ?: return@forEach
                if (!ItemSharing.sharesWithClub(
                        callerMembership,
                        callerRecord.share,
                        callerRecord.participation,
                    )
                ) {
                    return@forEach
                }
                val otherShares = club.participations.any { record ->
                    record.bookId == book.id &&
                        record.memberId != userId &&
                        ItemSharing.sharesWithClub(
                            membershipById[record.memberId] ?: Membership(),
                            record.share,
                            record.participation,
                        )
                }
                if (!otherShares) {
                    archives += ClubArchive(
                        clubId = clubId,
                        effect = deleteItemEffect(club, book.id, now),
                    )
                }
            }
        }
        return archives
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

    /** Club member routes that write require an ACTIVE membership. */
    private fun withActiveMember(
        clubId: String,
        userId: String,
        block: (ClubRecords) -> ApiResponse,
    ): ApiResponse {
        val records = store.loadClub(clubId) ?: return error(404, "Club not found")
        val member = records.members.firstOrNull { it.id == userId }
            ?: return error(403, "Unknown member: $userId")
        if (!MembershipRules.isActive(member.membership)) {
            return error(403, "Only active members can modify this club")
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

        val privacy = when (val raw = payload.privacy) {
            null -> ClubCreation.DEFAULT_PRIVACY
            "PRIVATE" -> ClubPrivacy.PRIVATE
            "PUBLIC" -> ClubPrivacy.PUBLIC
            else -> return error(400, "Privacy must be PRIVATE or PUBLIC")
        }
        val now = Instant.now(clock)
        val bootstrap = try {
            ClubCreation.create(
                clubId = "club-${UUID.randomUUID()}",
                rawName = payload.name.orEmpty(),
                creatorId = userId,
                now = now,
                privacy = privacy,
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
            ownerId = bootstrap.club.ownerId,
            permissions = bootstrap.club.permissions,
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

    private fun ClubRecord.toDto(): ClubDto = ClubDto(
        id = id,
        name = name,
        privacy = privacy.name,
        ownerId = ownerId,
        permissions = ClubPermissionsDto(
            deleteItem = permissions.deleteItem.name,
            deleteQuestion = permissions.deleteQuestion.name,
            deleteSeries = permissions.deleteSeries.name,
            kickMember = permissions.kickMember.name,
            revokeMemberData = permissions.revokeMemberData.name,
            deleteClub = permissions.deleteClub.name,
            linkPermission = permissions.linkPermission.name,
        ),
    )

    private fun isOwner(records: ClubRecords, userId: String): Boolean =
        records.club.ownerId == userId

    private fun updateClubPrivacy(request: ApiRequest, clubId: String, userId: String): ApiResponse {
        val body = request.body?.takeIf { it.isNotBlank() } ?: return error(400, "Request body is required")
        val payload = try {
            json.decodeFromString(UpdateClubPrivacyRequest.serializer(), body)
        } catch (e: SerializationException) {
            return error(400, "Invalid privacy payload")
        }
        val privacy = when (payload.privacy) {
            "PRIVATE" -> ClubPrivacy.PRIVATE
            "PUBLIC" -> ClubPrivacy.PUBLIC
            else -> return error(400, "Privacy must be PRIVATE or PUBLIC")
        }
        return withActiveMember(clubId, userId) { records ->
            if (!isOwner(records, userId)) {
                return@withActiveMember error(403, "Only the club owner can change privacy")
            }
            val now = Instant.now(clock)
            try {
                store.updateClubPrivacy(clubId, privacy, userId, now)
            } catch (e: ClubConflictException) {
                return@withActiveMember error(409, "Club privacy changed concurrently; retry")
            }
            ok(json.encodeToString(ClubDto.serializer(), records.club.copy(privacy = privacy).toDto()))
        }
    }

    private fun updateClubPermissions(
        request: ApiRequest,
        clubId: String,
        userId: String,
    ): ApiResponse {
        val body = request.body?.takeIf { it.isNotBlank() } ?: return error(400, "Request body is required")
        val payload = try {
            json.decodeFromString(UpdateClubPermissionsRequest.serializer(), body)
        } catch (e: SerializationException) {
            return error(400, "Invalid permissions payload")
        }
        fun parseAction(raw: String?): ActionPermission? = when (raw) {
            "OFF" -> ActionPermission.OFF
            "PROPOSE" -> ActionPermission.PROPOSE
            "DIRECT" -> ActionPermission.DIRECT
            else -> null
        }
        val deleteItem = parseAction(payload.deleteItem)
        val deleteQuestion = parseAction(payload.deleteQuestion)
        val deleteSeries = parseAction(payload.deleteSeries)
        val kickMember = parseAction(payload.kickMember)
        val revokeMemberData = parseAction(payload.revokeMemberData)
        val deleteClub = parseAction(payload.deleteClub)
        val linkPermission = when (payload.linkPermission) {
            "NONE" -> LinkPermission.NONE
            "REQUEST" -> LinkPermission.REQUEST
            "INVITE" -> LinkPermission.INVITE
            else -> null
        }
        if (deleteItem == null || deleteQuestion == null || deleteSeries == null ||
            kickMember == null || revokeMemberData == null || deleteClub == null ||
            linkPermission == null
        ) {
            return error(
                400,
                "Permissions require deleteItem, deleteQuestion, deleteSeries, kickMember, " +
                    "revokeMemberData, deleteClub, and linkPermission",
            )
        }
        val permissions = ClubPermissions(
            deleteItem = deleteItem,
            deleteQuestion = deleteQuestion,
            deleteSeries = deleteSeries,
            kickMember = kickMember,
            revokeMemberData = revokeMemberData,
            deleteClub = deleteClub,
            linkPermission = linkPermission,
        )
        return withActiveMember(clubId, userId) { records ->
            if (!isOwner(records, userId)) {
                return@withActiveMember error(403, "Only the club owner can change permissions")
            }
            val now = Instant.now(clock)
            try {
                store.updateClubPermissions(clubId, permissions, userId, now)
            } catch (e: ClubConflictException) {
                return@withActiveMember error(409, "Club permissions changed concurrently; retry")
            }
            ok(
                json.encodeToString(
                    ClubDto.serializer(),
                    records.club.copy(permissions = permissions).toDto(),
                ),
            )
        }
    }

    private fun transferOwner(request: ApiRequest, clubId: String, userId: String): ApiResponse {
        val body = request.body?.takeIf { it.isNotBlank() } ?: return error(400, "Request body is required")
        val payload = try {
            json.decodeFromString(TransferOwnerRequest.serializer(), body)
        } catch (e: SerializationException) {
            return error(400, "Invalid owner transfer payload")
        }
        val newOwnerId = payload.ownerId?.trim()?.takeIf { it.isNotEmpty() }
            ?: return error(400, "ownerId is required")
        return withActiveMember(clubId, userId) { records ->
            if (!isOwner(records, userId)) {
                return@withActiveMember error(403, "Only the club owner can transfer ownership")
            }
            if (newOwnerId == userId) {
                return@withActiveMember error(400, "You already own this club")
            }
            val target = records.members.firstOrNull { it.id == newOwnerId }
                ?: return@withActiveMember error(404, "Member not found")
            if (target.membership.status != MembershipStatus.ACTIVE) {
                return@withActiveMember error(409, "The new owner must be an active member")
            }
            val now = Instant.now(clock)
            try {
                store.transferOwner(clubId, newOwnerId, userId, now)
            } catch (e: ClubConflictException) {
                return@withActiveMember error(409, "Ownership transfer conflicted; retry")
            }
            ok(
                json.encodeToString(
                    ClubDto.serializer(),
                    records.club.copy(ownerId = newOwnerId).toDto(),
                ),
            )
        }
    }

    private fun publicInvite(rawCode: String): ApiResponse {
        val code = try {
            Invites.normalizeCode(decodePathSegment(rawCode))
        } catch (e: IllegalArgumentException) {
            return error(400, e.message ?: "Invalid invite code")
        }
        val invite = store.findInvite(code) ?: return error(404, "Invite not found")
        if (Invites.isExpired(invite, Instant.now(clock))) return error(410, "Invite has expired")
        val records = store.loadClub(invite.clubId) ?: return error(404, "Club not found")
        if (records.club.privacy != ClubPrivacy.PUBLIC) {
            return error(403, "Club is private")
        }
        return ok(json.encodeToString(PublicClubResponse.serializer(), publicClubResponse(records)))
    }

    private fun listNotifications(userId: String): ApiResponse = ok(encodeNotifications(userId))

    private fun getNotificationPreferences(userId: String): ApiResponse =
        ok(encodeNotificationPreferences(store.loadNotificationPreferences(userId)))

    private fun updateNotificationPreferences(request: ApiRequest, userId: String): ApiResponse {
        val body = request.body?.takeIf { it.isNotBlank() } ?: return error(400, "Request body is required")
        val payload = try {
            json.decodeFromString(UpdateNotificationPreferencesRequest.serializer(), body)
        } catch (e: SerializationException) {
            return error(400, "Invalid notification preferences payload")
        }
        val raw = payload.enabledKinds ?: return error(400, "enabledKinds is required")
        val kinds = mutableSetOf<NotificationKind>()
        raw.forEach { name ->
            val kind = runCatching { NotificationKind.valueOf(name) }.getOrNull()
                ?: return error(400, "Unknown notification kind: $name")
            kinds += kind
        }
        val preferences = NotificationPreferences(kinds)
        store.saveNotificationPreferences(userId, preferences)
        return ok(encodeNotificationPreferences(preferences))
    }

    private fun encodeNotificationPreferences(preferences: NotificationPreferences): String {
        val ordered = NotificationKind.entries
            .filter { it in preferences.enabledKinds }
            .map { it.name }
        return json.encodeToString(
            NotificationPreferencesDto.serializer(),
            NotificationPreferencesDto(enabledKinds = ordered),
        )
    }

    private fun markNotificationRead(rawId: String, userId: String): ApiResponse {
        val id = decodePathSegment(rawId)
        val row = store.loadNotifications(userId).firstOrNull { it.id == id }
            ?: return error(404, "Notification not found")
        if (row.readAt == null) {
            store.markNotificationsRead(listOf(row), Instant.now(clock))
        }
        return ok(encodeNotifications(userId))
    }

    private fun markAllNotificationsRead(userId: String): ApiResponse {
        val unread = store.loadNotifications(userId).filter { it.readAt == null }
        if (unread.isNotEmpty()) {
            store.markNotificationsRead(unread, Instant.now(clock))
        }
        return ok(encodeNotifications(userId))
    }

    private fun markItemNotificationsRead(request: ApiRequest, userId: String): ApiResponse {
        val body = request.body?.takeIf { it.isNotBlank() } ?: return error(400, "Request body is required")
        val payload = try {
            json.decodeFromString(ReadItemNotificationsRequest.serializer(), body)
        } catch (e: SerializationException) {
            return error(400, "Invalid notification read payload")
        }
        val clubId = payload.clubId?.trim()?.takeIf { it.isNotEmpty() }
            ?: return error(400, "clubId is required")
        val bookId = payload.bookId?.trim()?.takeIf { it.isNotEmpty() }
            ?: return error(400, "bookId is required")
        val unread = store.loadNotifications(userId).filter {
            it.readAt == null && it.clubId == clubId && it.bookId == bookId
        }
        if (unread.isNotEmpty()) {
            store.markNotificationsRead(unread, Instant.now(clock))
        }
        return ok(encodeNotifications(userId))
    }

    private fun registerDeviceToken(request: ApiRequest, userId: String): ApiResponse {
        val payload = decodeDeviceTokenRequest(request) ?: return error(400, "Invalid device token payload")
        val fid = payload.fid?.trim()?.takeIf { it.isNotEmpty() }
            ?: return error(400, "fid is required")
        if (fid.length > 2048) return error(400, "fid is too long")
        val platform = payload.platform?.trim()?.uppercase()?.takeIf { it.isNotEmpty() } ?: "ANDROID"
        if (platform != "ANDROID") return error(400, "platform must be ANDROID")
        store.registerDeviceToken(userId, fid, platform, Instant.now(clock))
        return ok(json.encodeToString(DeviceTokenResponse.serializer(), DeviceTokenResponse(registered = true)))
    }

    private fun unregisterDeviceToken(request: ApiRequest, userId: String): ApiResponse {
        val payload = decodeDeviceTokenRequest(request) ?: return error(400, "Invalid device token payload")
        val fid = payload.fid?.trim()?.takeIf { it.isNotEmpty() }
            ?: return error(400, "fid is required")
        store.unregisterDeviceToken(userId, fid)
        return ok(json.encodeToString(DeviceTokenResponse.serializer(), DeviceTokenResponse(registered = false)))
    }

    private fun decodeDeviceTokenRequest(request: ApiRequest): DeviceTokenRequest? {
        val body = request.body?.takeIf { it.isNotBlank() } ?: return null
        return try {
            json.decodeFromString(DeviceTokenRequest.serializer(), body)
        } catch (e: SerializationException) {
            null
        }
    }

    private fun encodeNotifications(userId: String): String =
        json.encodeToString(NotificationsResponse.serializer(), notificationsResponse(userId))

    private fun notificationsResponse(userId: String): NotificationsResponse {
        val rows = store.loadNotifications(userId)
            .sortedWith(compareByDescending<NotificationRecord> { it.createdAt }.thenBy { it.id })
        val clubsById = rows.map { it.clubId }.distinct()
            .mapNotNull { clubId -> store.loadClub(clubId)?.let { clubId to it } }
            .toMap()
        val notifications = rows.mapNotNull { row ->
            val records = clubsById[row.clubId] ?: return@mapNotNull null
            val book = row.bookId?.let { bookId -> records.books.firstOrNull { it.id == bookId } }
            if (row.bookId != null && book == null) return@mapNotNull null
            val meetingInfo = row.meetingId?.let { meetingId ->
                resolveNotificationMeeting(records, meetingId)
            }
            val meeting = meetingInfo?.first
            val meetingSeries = meetingInfo?.second
            NotificationDto(
                id = row.id,
                clubId = row.clubId,
                clubName = records.club.name,
                kind = row.kind.name,
                actorId = row.actorId,
                actorName = records.members.firstOrNull { it.id == row.actorId }?.name
                    ?: records.joinRequests.firstOrNull { it.request.userId == row.actorId }
                        ?.request?.name
                    ?: row.actorId,
                bookId = row.bookId,
                bookTitle = book?.title,
                meetingId = row.meetingId,
                meetingStartsAt = meeting?.startsAt?.toString(),
                meetingHasTime = meeting?.hasTime,
                meetingTimeZone = meetingSeries?.timeZone?.id,
                createdAt = row.createdAt.toString(),
                read = row.readAt != null,
            )
        }
        return NotificationsResponse(
            notifications = notifications,
            unreadCount = notifications.count { !it.read },
        )
    }

    /**
     * Resolves a stored meeting or a projected (unmaterialized) series occurrence
     * for notification rendering. Virtual occurrence times come from their
     * deterministic id slot; rescheduled/stored overrides are found as rows first.
     */
    private fun resolveNotificationMeeting(
        records: ClubRecords,
        meetingId: String,
    ): Pair<Meeting, MeetingSeries?>? {
        records.meetings.firstOrNull { it.meeting.id == meetingId }?.let { record ->
            val series = record.meeting.seriesId?.let { seriesId ->
                records.series.firstOrNull { it.series.id == seriesId }?.series
            }
            return record.meeting to series
        }
        records.series.forEach { seriesRecord ->
            val series = seriesRecord.series
            val slot = Recurrence.occurrenceSlotForId(series, meetingId) ?: return@forEach
            val virtual = Meeting(
                id = meetingId,
                startsAt = slot,
                createdAt = series.createdAt,
                seriesId = series.id,
                occurrenceSlot = slot,
                hasTime = series.hasTime,
            )
            return virtual to series
        }
        return null
    }

    private fun notificationWrites(
        records: ClubRecords,
        actorId: String,
        kind: NotificationKind,
        bookId: String? = null,
        meetingId: String? = null,
        baseTransactionItems: Int = 0,
    ): NotificationWrites {
        val now = Instant.now(clock)
        val cleanBookId = bookId?.takeIf { it.isNotBlank() }
        val cleanMeetingId = meetingId?.takeIf { it.isNotBlank() }
        val notifications = mutableListOf<NotificationRecord>()
        val outbox = mutableListOf<PushOutboxRecord>()
        val recipients = records.members
            .filter { it.membership.status == MembershipStatus.ACTIVE && it.id != actorId }
        val preferences = store.loadNotificationPreferencesFor(recipients.map { it.id })
        val allowed = recipients.filter { member ->
            (preferences[member.id] ?: NotificationPreferences()).allows(kind)
        }
        val baseItems = baseTransactionItems.coerceAtLeast(0)
        var inlineLimit = MAX_ATOMIC_NOTIFICATION_RECIPIENTS
        while (inlineLimit > 0) {
            val overflowCount = (allowed.size - inlineLimit).coerceAtLeast(0)
            val fanoutRows = if (overflowCount == 0) {
                0
            } else {
                (overflowCount + MAX_FANOUT_RECIPIENTS_PER_EVENT - 1) /
                    MAX_FANOUT_RECIPIENTS_PER_EVENT
            }
            if (baseItems + 2 * inlineLimit + fanoutRows <= MAX_TRANSACTION_ITEMS) break
            inlineLimit -= 1
        }
        allowed.take(inlineLimit).forEach { member ->
            val notificationId = "notification-${UUID.randomUUID()}"
            notifications += NotificationRecord(
                userId = member.id,
                id = notificationId,
                clubId = records.club.id,
                kind = kind,
                actorId = actorId,
                bookId = cleanBookId,
                meetingId = cleanMeetingId,
                createdAt = now,
            )
            outbox += PushOutboxRecord(
                id = "push-${UUID.randomUUID()}",
                notificationId = notificationId,
                userId = member.id,
                clubId = records.club.id,
                kind = kind,
                actorId = actorId,
                bookId = cleanBookId,
                meetingId = cleanMeetingId,
                createdAt = now,
            )
        }
        val fanout = allowed.drop(inlineLimit)
            .chunked(MAX_FANOUT_RECIPIENTS_PER_EVENT)
            .map { chunk ->
                NotificationFanoutRecord(
                    id = "fanout-${UUID.randomUUID()}",
                    clubId = records.club.id,
                    kind = kind,
                    actorId = actorId,
                    recipientIds = chunk.map { it.id },
                    bookId = cleanBookId,
                    meetingId = cleanMeetingId,
                    createdAt = now,
                )
            }
        return NotificationWrites(notifications = notifications, outbox = outbox, fanout = fanout)
    }

    private fun notificationWritesForRecipients(
        records: ClubRecords,
        kind: NotificationKind,
        actorId: String,
        recipientIds: List<String>,
        now: Instant,
        bookId: String? = null,
    ): NotificationWrites {
        val recipients = recipientIds.distinct().filter { it.isNotBlank() }
        if (recipients.isEmpty()) return NotificationWrites()
        val preferences = store.loadNotificationPreferencesFor(recipients)
        val notifications = mutableListOf<NotificationRecord>()
        val outbox = mutableListOf<PushOutboxRecord>()
        recipients.forEach { recipientId ->
            if (!(preferences[recipientId] ?: NotificationPreferences()).allows(kind)) return@forEach
            val notificationId = "notification-${UUID.randomUUID()}"
            notifications += NotificationRecord(
                userId = recipientId,
                id = notificationId,
                clubId = records.club.id,
                kind = kind,
                actorId = actorId,
                bookId = bookId?.takeIf { it.isNotBlank() },
                createdAt = now,
            )
            outbox += PushOutboxRecord(
                id = "push-${UUID.randomUUID()}",
                notificationId = notificationId,
                userId = recipientId,
                clubId = records.club.id,
                kind = kind,
                actorId = actorId,
                bookId = bookId?.takeIf { it.isNotBlank() },
                createdAt = now,
            )
        }
        return NotificationWrites(notifications = notifications, outbox = outbox)
    }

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
        val kind = when (payload.kind?.trim()?.uppercase()) {
            null, "" -> InviteKind.REQUEST
            "REQUEST" -> InviteKind.REQUEST
            "INVITE" -> InviteKind.INVITE
            else -> return error(400, "Invite kind must be REQUEST or INVITE")
        }
        if (!isOwner(records, userId) && !records.club.permissions.allowsCreatingLink(kind)) {
            return error(403, "You do not have permission to create this link")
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
                kind = kind,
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
            kind = created.kind.name,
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
            json.decodeFromString(JoinClubRequest.serializer(), body)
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
            val response = JoinClubResponse("JOINED", records.club.toDto())
            return ok(json.encodeToString(JoinClubResponse.serializer(), response))
        }

        if (invite.kind == InviteKind.REQUEST) {
            val memberName = suppliedName
                ?: existing?.name?.takeIf { it.isNotBlank() }
                ?: userId
            val existingRequest = records.joinRequests.firstOrNull { it.request.userId == userId }
            if (existingRequest != null) {
                when (existingRequest.request.status) {
                    JoinRequestStatus.PENDING -> {
                        val response = JoinClubResponse("PENDING")
                        return ok(json.encodeToString(JoinClubResponse.serializer(), response))
                    }
                    JoinRequestStatus.REJECTED -> if (!JoinRequests.canRetry(existingRequest.request, now)) {
                        return error(409, "You cannot request to join again yet")
                    }
                    // A former member with an old approved request submits a fresh
                    // pending request; approval is per join, not a permanent pass.
                    JoinRequestStatus.APPROVED -> Unit
                }
            }
            val request = JoinRequest(
                userId = userId,
                name = memberName,
                status = JoinRequestStatus.PENDING,
                requestedAt = now,
            )
            val writes = notificationWritesForRecipients(
                records = records,
                kind = NotificationKind.JOIN_REQUESTED,
                actorId = userId,
                recipientIds = listOf(records.club.ownerId),
                now = now,
            )
            try {
                store.saveJoinRequest(
                    clubId = invite.clubId,
                    request = JoinRequestRecord(request, existingRequest?.version ?: 0),
                    expectedVersion = existingRequest?.version ?: 0,
                    notificationWrites = writes,
                )
            } catch (e: MembershipConflictException) {
                return error(409, "Join request changed concurrently; retry")
            }
            val response = JoinClubResponse("REQUESTED")
            return ok(json.encodeToString(JoinClubResponse.serializer(), response), status = 201)
        }

        val memberName = suppliedName
            ?: existing?.name?.takeIf { it.isNotBlank() }
            ?: userId
        val member = MemberRecord(
            id = userId,
            name = memberName,
            membership = MembershipRules.join(existing?.membership, now),
        )
        val writes = notificationWrites(records, userId, NotificationKind.MEMBER_JOINED)
        val pendingRequest = records.joinRequests.any {
            it.request.userId == userId && it.request.status == JoinRequestStatus.PENDING
        }
        try {
            store.joinClub(
                invite.clubId,
                member,
                isNewMember = existing == null,
                notificationWrites = writes,
                clearPendingJoinRequest = pendingRequest,
            )
        } catch (e: MembershipConflictException) {
            return error(409, "Membership changed concurrently; retry")
        }
        val status = if (existing == null) 201 else 200
        val response = JoinClubResponse("JOINED", records.club.toDto())
        return ok(json.encodeToString(JoinClubResponse.serializer(), response), status = status)
    }

    private fun leaveClub(request: ApiRequest, clubId: String, userId: String): ApiResponse {
        val records = store.loadClub(clubId) ?: return error(404, "Club not found")
        val existing = records.members.firstOrNull { it.id == userId }
            ?: return error(403, "Unknown member: $userId")
        val payload = if (request.body.isNullOrBlank()) {
            LeaveRequest()
        } else {
            try {
                json.decodeFromString(LeaveRequest.serializer(), request.body)
            } catch (e: SerializationException) {
                return error(400, "Invalid leave payload")
            }
        }
        val newOwnerId = payload.newOwnerId?.trim()?.takeIf { it.isNotEmpty() }
        return when (existing.membership.status) {
            MembershipStatus.ACTIVE -> {
                val owner = records.club.ownerId == userId
                if (owner) {
                    if (newOwnerId == null) {
                        return error(400, "Choose a new owner before leaving the club")
                    }
                    if (newOwnerId == userId) {
                        return error(400, "Choose another member as the new owner")
                    }
                    val target = records.members.firstOrNull { it.id == newOwnerId }
                        ?: return error(404, "New owner not found")
                    if (target.membership.status != MembershipStatus.ACTIVE) {
                        return error(409, "The new owner must be an active member")
                    }
                } else if (newOwnerId != null) {
                    return error(400, "Only the club owner can transfer ownership")
                }
                val now = Instant.now(clock)
                try {
                    store.leaveClub(clubId, userId, now, newOwnerId.takeIf { owner })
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

    private fun listJoinRequests(clubId: String, userId: String): ApiResponse =
        withActiveMember(clubId, userId) { records ->
            if (!isOwner(records, userId)) {
                return@withActiveMember error(403, "Only the club owner can view join requests")
            }
            ok(encodeJoinRequests(records))
        }

    private fun approveJoinRequest(clubId: String, targetUserId: String, actorId: String): ApiResponse =
        withActiveMember(clubId, actorId) { records ->
            if (!isOwner(records, actorId)) {
                return@withActiveMember error(403, "Only the club owner can approve join requests")
            }
            val requestRecord = records.joinRequests.firstOrNull { it.request.userId == targetUserId }
                ?: return@withActiveMember error(404, "Join request not found")
            if (requestRecord.request.status != JoinRequestStatus.PENDING) {
                return@withActiveMember error(409, "Join request is already decided")
            }
            val existing = records.members.firstOrNull { it.id == targetUserId }
            if (existing != null && MembershipRules.isActive(existing.membership)) {
                return@withActiveMember error(409, "This user is already a member")
            }
            val now = Instant.now(clock)
            val request = requestRecord.request
            val memberName = request.name.ifBlank {
                existing?.name?.takeIf { it.isNotBlank() } ?: targetUserId
            }
            val member = MemberRecord(
                id = targetUserId,
                name = memberName,
                membership = MembershipRules.join(existing?.membership, now),
            )
            val writes = notificationWritesForRecipients(
                records = records,
                kind = NotificationKind.JOIN_REQUEST_APPROVED,
                actorId = actorId,
                recipientIds = listOf(targetUserId),
                now = now,
            )
            try {
                store.approveJoinRequest(
                    clubId = clubId,
                    request = JoinRequestRecord(
                        request = JoinRequests.approve(request, actorId, now),
                        version = requestRecord.version,
                    ),
                    expectedVersion = requestRecord.version,
                    member = member,
                    isNewMember = existing == null,
                    actorId = actorId,
                    now = now,
                    notificationWrites = writes,
                )
            } catch (e: MembershipConflictException) {
                return@withActiveMember error(409, "Join request changed concurrently; retry")
            }
            ok(encodeJoinRequests(loadClubOrThrow(clubId)))
        }

    private fun rejectJoinRequest(clubId: String, targetUserId: String, actorId: String): ApiResponse =
        withActiveMember(clubId, actorId) { records ->
            if (!isOwner(records, actorId)) {
                return@withActiveMember error(403, "Only the club owner can reject join requests")
            }
            val requestRecord = records.joinRequests.firstOrNull { it.request.userId == targetUserId }
                ?: return@withActiveMember error(404, "Join request not found")
            if (requestRecord.request.status != JoinRequestStatus.PENDING) {
                return@withActiveMember error(409, "Join request is already decided")
            }
            val now = Instant.now(clock)
            val writes = notificationWritesForRecipients(
                records = records,
                kind = NotificationKind.JOIN_REQUEST_REJECTED,
                actorId = actorId,
                recipientIds = listOf(targetUserId),
                now = now,
            )
            try {
                store.rejectJoinRequest(
                    clubId = clubId,
                    request = JoinRequestRecord(
                        request = JoinRequests.reject(requestRecord.request, actorId, now),
                        version = requestRecord.version,
                    ),
                    expectedVersion = requestRecord.version,
                    actorId = actorId,
                    now = now,
                    notificationWrites = writes,
                )
            } catch (e: MembershipConflictException) {
                return@withActiveMember error(409, "Join request changed concurrently; retry")
            }
            ok(encodeJoinRequests(loadClubOrThrow(clubId)))
        }

    private fun encodeJoinRequests(records: ClubRecords): String =
        json.encodeToString(
            JoinRequestsResponse.serializer(),
            JoinRequestsResponse(
                requests = records.joinRequests
                    .filter { it.request.status == JoinRequestStatus.PENDING }
                    .sortedWith(compareBy({ it.request.requestedAt }, { it.request.userId }))
                    .map { record ->
                        JoinRequestDto(
                            userId = record.request.userId,
                            name = record.request.name,
                            requestedAt = record.request.requestedAt.toString(),
                        )
                    },
            ),
        )

    private fun searchBooks(request: ApiRequest): ApiResponse {
        val query = parseQuery(request.rawQuery)["q"]?.trim().orEmpty()
        if (query.isEmpty()) return error(400, "Query is required")
        val results = try {
            metadataProvider.search(query)
        } catch (e: MetadataUnavailableException) {
            return error(503, e.message ?: "Book metadata is unavailable")
        } catch (e: MetadataUpstreamException) {
            return error(502, e.message ?: "Book metadata provider returned an error")
        }
        val response = BookSearchResponse(
            results = results.map { book ->
                BookSearchResultDto(
                    hardcoverId = book.providerId,
                    title = book.title,
                    authors = book.authors,
                    totalPages = book.totalPages,
                    audioSeconds = book.audioSeconds,
                    coverUrl = book.coverUrl,
                    releaseYear = book.releaseYear,
                    providerRating = book.providerRatingTenths?.let { it / 10.0 },
                    providerRatingCount = book.providerRatingCount,
                )
            },
        )
        return ok(json.encodeToString(BookSearchResponse.serializer(), response))
    }

    private fun searchMedia(request: ApiRequest): ApiResponse {
        val query = parseQuery(request.rawQuery)
        val mediaType = when (MediaTypes.parse(query["mediaType"])) {
            MediaType.MOVIE -> MediaType.MOVIE
            MediaType.TV -> MediaType.TV
            else -> return error(400, "mediaType must be MOVIE or TV")
        }
        val q = query["q"]?.trim().orEmpty()
        if (q.isEmpty()) return error(400, "Query is required")
        val results = try {
            tmdbMetadataProvider.search(q, mediaType)
        } catch (e: MetadataUnavailableException) {
            return error(503, e.message ?: "TMDB metadata is unavailable")
        } catch (e: MetadataUpstreamException) {
            return error(502, e.message ?: "TMDB metadata provider returned an error")
        }
        val response = MediaSearchResponse(
            results = results.map { item ->
                MediaSearchResultDto(
                    tmdbId = item.providerId,
                    mediaType = item.mediaType.name,
                    title = item.title,
                    overview = item.overview,
                    coverUrl = item.coverUrl,
                    releaseYear = item.releaseYear,
                    providerRating = item.providerRatingTenths?.let { it / 10.0 },
                    providerRatingCount = item.providerRatingCount,
                )
            },
        )
        return ok(json.encodeToString(MediaSearchResponse.serializer(), response))
    }

    private fun parseQuery(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        return rawQuery.split('&')
            .mapNotNull { pair ->
                if (pair.isEmpty()) return@mapNotNull null
                val separator = pair.indexOf('=')
                val rawKey = if (separator >= 0) pair.substring(0, separator) else pair
                val rawValue = if (separator >= 0) pair.substring(separator + 1) else ""
                val key = decodeQueryPart(rawKey)
                val value = decodeQueryPart(rawValue)
                key to value
            }
            .toMap()
    }

    private fun decodeQueryPart(raw: String): String =
        try {
            URLDecoder.decode(raw, Charsets.UTF_8)
        } catch (e: IllegalArgumentException) {
            raw
        }

    private sealed interface MeetingRangeResult {
        data object None : MeetingRangeResult
        data class Valid(val range: MeetingRange) : MeetingRangeResult
        data class Invalid(val message: String) : MeetingRangeResult
    }

    private fun seriesOccurrenceDateOnlyError(meeting: Meeting, records: ClubRecords): String? {
        if (meeting.hasTime || meeting.seriesId == null) return null
        val series = records.series.firstOrNull { it.series.id == meeting.seriesId }?.series
            ?: return "Series not found"
        return if (meeting.startsAt.atZone(series.timeZone).toLocalTime() == LocalTime.MIDNIGHT) {
            null
        } else {
            "startsAt for a date-only series occurrence must be midnight in the series timezone"
        }
    }

    private data class MeetingRange(val from: Instant, val to: Instant)

    /** Parses optional `from`/`to` calendar-window query parameters for meeting listings. */
    private fun parseMeetingRange(query: Map<String, String>, now: Instant): MeetingRangeResult {
        val rawFrom = query["from"]
        val rawTo = query["to"]
        if (rawFrom == null && rawTo == null) return MeetingRangeResult.None
        if (rawFrom.isNullOrBlank() || rawTo.isNullOrBlank()) {
            return MeetingRangeResult.Invalid("from and to are both required")
        }
        val from = try {
            Instant.parse(rawFrom.trim())
        } catch (e: DateTimeParseException) {
            return MeetingRangeResult.Invalid("from must be an ISO-8601 UTC timestamp")
        }
        val to = try {
            Instant.parse(rawTo.trim())
        } catch (e: DateTimeParseException) {
            return MeetingRangeResult.Invalid("to must be an ISO-8601 UTC timestamp")
        }
        if (!to.isAfter(from)) {
            return MeetingRangeResult.Invalid("to must be after from")
        }
        if (Duration.between(from, to) > MAX_MEETING_RANGE) {
            return MeetingRangeResult.Invalid("Meeting range must not exceed 366 days")
        }
        if (to.isAfter(now.plus(MAX_MEETING_LOOKAHEAD))) {
            return MeetingRangeResult.Invalid("Meeting range must end within 10 years")
        }
        return MeetingRangeResult.Valid(MeetingRange(from, to))
    }

    private fun addBook(request: ApiRequest, records: ClubRecords, userId: String): ApiResponse {
        val body = request.body?.takeIf { it.isNotBlank() } ?: return error(400, "Request body is required")
        val payload = try {
            json.decodeFromString(AddBookRequest.serializer(), body)
        } catch (e: SerializationException) {
            return error(400, "Invalid book payload")
        }

        val trimmedId = payload.hardcoverId?.trim().orEmpty()
        when {
            trimmedId.isEmpty() -> return error(400, "hardcoverId is required")
            payload.totalChapters != null && payload.totalChapters <= 0 ->
                return error(400, "Total chapters must be positive")
        }
        val hardcoverId = trimmedId.toIntOrNull()?.toString() ?: trimmedId
        val existingBookId = "book-hardcover-$hardcoverId"
        if (records.books.any { it.id == existingBookId }) {
            // Already in the club: do not call Hardcover just to rediscover it.
            return ok(encodeSnapshot(records, userId))
        }

        val now = Instant.now(clock)
        // The shared MEDIA row is the catalogue cache: re-adding an already
        // catalogued book skips both Hardcover and Open Library.
        val existingMedia = store.findMedia("hardcover:$hardcoverId")
        val storedMedia = if (existingMedia != null) {
            existingMedia
        } else {
            val metadata = try {
                metadataProvider.fetchBook(hardcoverId)
            } catch (e: MetadataUnavailableException) {
                return error(503, e.message ?: "Book metadata is unavailable")
            } catch (e: MetadataUpstreamException) {
                return error(502, e.message ?: "Book metadata provider returned an error")
            } ?: return error(404, "Book not found")

            val chapterMetadata = try {
                chapterMetadataProvider.fetch(
                    isbn13 = metadata.isbn13,
                    isbn10 = metadata.isbn10,
                    totalPages = metadata.totalPages,
                    title = metadata.title,
                    authors = metadata.authors,
                )
            } catch (e: Exception) {
                // Chapter lookup is best-effort and must never fail adding a book.
                null
            }
            store.putMediaIfAbsent(
                MediaRecord(
                    provider = metadata.provider,
                    providerId = metadata.providerId,
                    title = metadata.title,
                    authors = metadata.authors,
                    totalPages = metadata.totalPages,
                    audioSeconds = metadata.audioSeconds,
                    coverUrl = metadata.coverUrl,
                    releaseYear = metadata.releaseYear,
                    fetchedAt = now,
                    overview = metadata.description,
                    totalChapters = chapterMetadata?.totalChapters,
                    chapterStartPages = chapterMetadata?.chapterStartPages.orEmpty(),
                    genres = metadata.genres,
                    providerRatingTenths = metadata.providerRatingTenths,
                    providerRatingCount = metadata.providerRatingCount,
                ),
            )
        }
        val newBookId = "book-hardcover-${storedMedia.providerId}"
        val startProgress = ProgressRules.initialProgress(
            mediaType = MediaType.BOOK,
            totalPages = storedMedia.totalPages,
            totalChapters = payload.totalChapters ?: storedMedia.totalChapters,
            audioSeconds = storedMedia.audioSeconds,
        )
        val initialParticipation = autoStartParticipation(
            userId = userId,
            mediaId = storedMedia.mediaId,
            progress = startProgress,
            now = now,
        )
        val writes = notificationWrites(records, userId, NotificationKind.ITEM_ADDED, bookId = newBookId)
        val created = store.addBook(
            records.club.id,
            BookItemRecord(
                id = newBookId,
                mediaId = storedMedia.mediaId,
                totalChapters = payload.totalChapters,
                createdAt = now,
            ),
            notificationWrites = writes,
            memberId = userId,
            now = now,
            initialParticipation = initialParticipation,
        )
        return ok(
            encodeSnapshot(loadClubOrThrow(records.club.id), userId),
            status = if (created) 201 else 200,
        )
    }

    private fun addMedia(request: ApiRequest, records: ClubRecords, userId: String): ApiResponse {
        val body = request.body?.takeIf { it.isNotBlank() } ?: return error(400, "Request body is required")
        val payload = try {
            json.decodeFromString(AddMediaRequest.serializer(), body)
        } catch (e: SerializationException) {
            return error(400, "Invalid media payload")
        }
        val mediaType = when (MediaTypes.parse(payload.mediaType)) {
            MediaType.MOVIE -> MediaType.MOVIE
            MediaType.TV -> MediaType.TV
            else -> return error(400, "mediaType must be MOVIE or TV")
        }
        val tmdbId = try {
            MediaTypes.normalizeProviderId(mediaType, payload.tmdbId.orEmpty())
        } catch (e: IllegalArgumentException) {
            return error(400, e.message ?: "Invalid TMDB id")
        }
        val itemId = MediaTypes.itemId(mediaType, tmdbId)
        if (records.books.any { it.id == itemId }) {
            // Already in the club: do not call TMDB just to rediscover it.
            return ok(encodeSnapshot(records, userId))
        }

        val now = Instant.now(clock)
        val existingMedia = store.findMedia(MediaTypes.mediaId(mediaType, tmdbId))
        val media = if (existingMedia != null && !MediaCache.isStale(existingMedia.fetchedAt, now)) {
            existingMedia
        } else {
            val metadata = try {
                tmdbMetadataProvider.fetch(mediaType, tmdbId)
            } catch (e: MetadataUnavailableException) {
                return error(503, e.message ?: "TMDB metadata is unavailable")
            } catch (e: MetadataUpstreamException) {
                return error(502, e.message ?: "TMDB metadata provider returned an error")
            } ?: return error(404, "Title not found")

            val fetched = MediaRecord(
                provider = metadata.provider,
                providerId = metadata.providerId,
                title = metadata.title,
                authors = emptyList(),
                totalPages = null,
                audioSeconds = null,
                coverUrl = metadata.coverUrl,
                releaseYear = metadata.releaseYear,
                fetchedAt = now,
                mediaType = metadata.mediaType,
                overview = metadata.overview,
                genres = metadata.genres,
                totalSeasons = metadata.totalSeasons,
                totalEpisodes = metadata.totalEpisodes,
                seasonEpisodeCounts = metadata.seasonEpisodeCounts,
                providerRatingTenths = metadata.providerRatingTenths,
                providerRatingCount = metadata.providerRatingCount,
            )
            val stored = store.putMediaIfAbsent(fetched)
            if (MediaCache.isStale(stored.fetchedAt, now)) {
                // TMDB metadata may be cached for at most six months; refresh stale rows.
                store.replaceMedia(fetched)
                fetched
            } else {
                stored
            }
        }
        val startProgress = ProgressRules.initialProgress(
            mediaType = mediaType,
            seasonEpisodeCounts = media.seasonEpisodeCounts,
            totalSeasons = media.totalSeasons,
            totalEpisodes = media.totalEpisodes,
        )
        val initialParticipation = autoStartParticipation(
            userId = userId,
            mediaId = media.mediaId,
            progress = startProgress,
            now = now,
        )
        val writes = notificationWrites(records, userId, NotificationKind.ITEM_ADDED, bookId = itemId)
        val created = store.addBook(
            records.club.id,
            BookItemRecord(
                id = itemId,
                mediaId = media.mediaId,
                totalChapters = null,
                createdAt = now,
            ),
            notificationWrites = writes,
            memberId = userId,
            now = now,
            initialParticipation = initialParticipation,
        )
        return ok(
            encodeSnapshot(loadClubOrThrow(records.club.id), userId),
            status = if (created) 201 else 200,
        )
    }

    private fun updateProgress(
        request: ApiRequest,
        records: ClubRecords,
        bookId: String,
        userId: String,
    ): ApiResponse {
        val body = request.body?.takeIf { it.isNotBlank() } ?: return error(400, "Request body is required")
        val element = try {
            json.parseToJsonElement(body)
        } catch (e: SerializationException) {
            return error(400, "Invalid progress payload")
        }
        val obj = element as? JsonObject ?: return error(400, "Invalid progress payload")

        val progressKeys = setOf(
            "method",
            "current",
            "total",
            "currentSeason",
            "currentEpisode",
            "totalSeasons",
            "totalEpisodes",
            "seasonEpisodeCounts",
        )
        val clear = (obj.keys == setOf("progress") && obj["progress"] is JsonNull) ||
            (obj.keys.isNotEmpty() && obj.keys.all { it in progressKeys } && obj.values.all { it is JsonNull })
        if (clear) {
            val book = records.books.firstOrNull { it.id == bookId }
                ?: return error(404, "Book not found")
            val existing = records.participationRecord(bookId, userId)
            val now = Instant.now(clock)
            val updated = Completion.clearProgress(existing?.participation ?: Participation(), now)
            return writeParticipation(
                records = records,
                clubId = records.club.id,
                bookId = bookId,
                mediaId = book.mediaId,
                memberId = userId,
                expectedVersion = existing?.version ?: 0,
                share = existing?.share ?: ItemShare(),
                participation = updated,
                userId = userId,
                recordWriteAt = now,
                notificationKind = NotificationKind.PROGRESS_CLEARED,
            )
        }

        val payload = try {
            json.decodeFromString(ProgressRequest.serializer(), body)
        } catch (e: SerializationException) {
            return error(400, "Invalid progress payload")
        }

        val method = when (payload.method) {
            ProgressMethod.PAGES.name -> ProgressMethod.PAGES
            ProgressMethod.CHAPTERS.name -> ProgressMethod.CHAPTERS
            ProgressMethod.AUDIO_POSITION.name -> ProgressMethod.AUDIO_POSITION
            ProgressMethod.WATCHED.name -> ProgressMethod.WATCHED
            ProgressMethod.SEASON_EPISODE.name -> ProgressMethod.SEASON_EPISODE
            else -> return error(
                400,
                "Method must be PAGES, CHAPTERS, AUDIO_POSITION, WATCHED, or SEASON_EPISODE",
            )
        }
        val book = records.books.firstOrNull { it.id == bookId } ?: return error(404, "Book not found")
        if (!ProgressRules.allows(book.mediaType, method)) {
            return error(400, "Method $method is not valid for ${book.mediaType} items")
        }
        val progress = if (method == ProgressMethod.SEASON_EPISODE) {
            val counts = try {
                when {
                    payload.seasonEpisodeCounts != null -> payload.seasonEpisodeCounts
                    payload.totalSeasons != null || payload.totalEpisodes != null -> {
                        val totalSeasons = payload.totalSeasons
                            ?: return error(400, "Total seasons is required with total episodes")
                        val totalEpisodes = payload.totalEpisodes
                            ?: return error(400, "Total episodes is required with total seasons")
                        Progress.SeasonEpisode.countsFor(totalSeasons, totalEpisodes)
                    }
                    book.seasonEpisodeCounts != null -> book.seasonEpisodeCounts
                    else -> return error(400, "Season episode counts are required")
                }
            } catch (e: IllegalArgumentException) {
                return error(400, e.message ?: "Invalid season episode counts")
            }
            val currentSeason = payload.currentSeason
                ?: return error(400, "Current season is required")
            val currentEpisode = payload.currentEpisode
                ?: return error(400, "Current episode is required")
            try {
                Progress.SeasonEpisode(currentSeason, currentEpisode, counts)
            } catch (e: IllegalArgumentException) {
                return error(400, e.message ?: "Invalid progress")
            }
        } else {
            val current = payload.current ?: return error(400, "Current is required")
            val total = payload.total ?: return error(400, "Total is required")
            try {
                Progress.Tracked(method, current, total)
            } catch (e: IllegalArgumentException) {
                return error(400, e.message ?: "Invalid progress")
            }
        }
        val existing = records.participationRecord(bookId, userId)
        val now = Instant.now(clock)
        val updated = Completion.editProgress(existing?.participation ?: Participation(), progress, now)

        return writeParticipation(
            records = records,
            clubId = records.club.id,
            bookId = bookId,
            mediaId = book.mediaId,
            memberId = userId,
            expectedVersion = existing?.version ?: 0,
            share = existing?.share ?: ItemShare(),
            participation = updated,
            userId = userId,
            recordWriteAt = now,
            notificationKind = NotificationKind.PROGRESS_UPDATED,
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
            records = records,
            clubId = records.club.id,
            bookId = bookId,
            mediaId = book.mediaId,
            memberId = userId,
            expectedVersion = existing?.version ?: 0,
            share = existing?.share ?: ItemShare(),
            participation = updated,
            userId = userId,
            recordWriteAt = now,
            notificationKind = NotificationKind.COMPLETED,
        )
    }

    private fun completeBeforeJoining(
        records: ClubRecords,
        bookId: String,
        userId: String,
    ): ApiResponse {
        val book = records.books.firstOrNull { it.id == bookId } ?: return error(404, "Book not found")
        val existing = records.participationRecord(bookId, userId)
        val current = existing?.participation ?: Participation()
        if (current.completed) return error(409, "Item is already completed")
        val now = Instant.now(clock)
        val updated = Completion.markCompletedBeforeJoining(current)
        return writeParticipation(
            records = records,
            clubId = records.club.id,
            bookId = bookId,
            mediaId = book.mediaId,
            memberId = userId,
            expectedVersion = existing?.version ?: 0,
            share = existing?.share ?: ItemShare(),
            participation = updated,
            userId = userId,
            recordWriteAt = now,
            notificationKind = NotificationKind.COMPLETED,
        )
    }

    private fun deleteUntouchedItem(
        records: ClubRecords,
        bookId: String,
        userId: String,
    ): ApiResponse {
        val direct = isOwner(records, userId) ||
            records.club.permissions.deleteItem == ActionPermission.DIRECT
        if (!direct) {
            return error(403, "You do not have permission to delete items directly")
        }
        records.books.firstOrNull { it.id == bookId } ?: return error(404, "Book not found")
        val memberships = records.members.associate { it.id to it.membership }
        val hasSharedData = records.participations.any { record ->
            record.bookId == bookId &&
                ItemSharing.sharesWithClub(
                    memberships[record.memberId] ?: Membership(),
                    record.share,
                    record.participation,
                )
        }
        if (hasSharedData) {
            return error(409, "Item has member data; use a deletion proposal")
        }
        val now = Instant.now(clock)
        val effect = deleteItemEffect(records, bookId, now)
        return try {
            store.deleteUntouchedItem(records.club.id, effect, userId, now)
            ok(encodeSnapshot(loadClubOrThrow(records.club.id), userId))
        } catch (e: ItemConflictException) {
            error(409, "Item changed concurrently; reload and retry")
        }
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
            records = records,
            clubId = records.club.id,
            bookId = bookId,
            mediaId = book.mediaId,
            memberId = userId,
            expectedVersion = existing?.version ?: 0,
            share = existing?.share ?: ItemShare(),
            participation = updated,
            userId = userId,
            recordWriteAt = now,
            notificationKind = if (rating == null) {
                NotificationKind.RATING_CLEARED
            } else {
                NotificationKind.RATED
            },
        )
    }

    private fun setLiked(
        request: ApiRequest,
        records: ClubRecords,
        bookId: String,
        userId: String,
    ): ApiResponse {
        val body = request.body?.takeIf { it.isNotBlank() } ?: return error(400, "Request body is required")
        val element = try {
            val obj = json.parseToJsonElement(body).jsonObject
            if (obj.keys != setOf("liked")) return error(400, "Invalid liked payload")
            obj.getValue("liked")
        } catch (e: Exception) {
            return error(400, "Invalid liked payload")
        }
        val liked = when {
            element is JsonPrimitive && !element.isString &&
                (element.content == "true" || element.content == "false") ->
                element.content == "true"
            else -> return error(400, "Liked must be true or false")
        }

        val book = records.books.firstOrNull { it.id == bookId } ?: return error(404, "Book not found")
        val existing = records.participationRecord(bookId, userId)
        val current = existing?.participation ?: Participation()
        if (!current.completed) return error(409, "Only completed items can be liked")

        val updated = Likes.set(current, liked)
        val now = Instant.now(clock)
        return writeParticipation(
            records = records,
            clubId = records.club.id,
            bookId = bookId,
            mediaId = book.mediaId,
            memberId = userId,
            expectedVersion = existing?.version ?: 0,
            share = existing?.share ?: ItemShare(),
            participation = updated,
            userId = userId,
            recordWriteAt = now,
            notificationKind = if (liked) {
                NotificationKind.LIKED
            } else {
                NotificationKind.LIKE_REMOVED
            },
        )
    }

    private fun createQuestion(
        request: ApiRequest,
        records: ClubRecords,
        userId: String,
    ): ApiResponse {
        val body = request.body?.takeIf { it.isNotBlank() } ?: return error(400, "Request body is required")
        val payload = try {
            json.decodeFromString(CreateQuestionRequest.serializer(), body)
        } catch (e: SerializationException) {
            return error(400, "Invalid question payload")
        }
        val scope = when (payload.scope?.trim()) {
            QuestionScope.ITEM.name -> QuestionScope.ITEM
            QuestionScope.CLUB.name -> QuestionScope.CLUB
            QuestionScope.MEDIA_TYPE.name -> QuestionScope.MEDIA_TYPE
            else -> return error(400, "Scope must be ITEM, CLUB, or MEDIA_TYPE")
        }
        val prompt = try {
            Questions.normalizePrompt(payload.prompt.orEmpty())
        } catch (e: IllegalArgumentException) {
            return error(400, e.message ?: "Invalid question prompt")
        }
        val bookId = when (scope) {
            QuestionScope.CLUB -> {
                if (payload.bookId != null) {
                    return error(400, "CLUB questions do not take a bookId")
                }
                if (payload.mediaType != null) {
                    return error(400, "CLUB questions do not take a mediaType")
                }
                null
            }
            QuestionScope.MEDIA_TYPE -> {
                if (payload.bookId != null) {
                    return error(400, "MEDIA_TYPE questions do not take a bookId")
                }
                null
            }
            QuestionScope.ITEM -> {
                if (payload.mediaType != null) {
                    return error(400, "ITEM questions do not take a mediaType")
                }
                val raw = payload.bookId
                if (raw.isNullOrBlank()) {
                    return error(400, "bookId is required for ITEM questions")
                }
                val id = raw.trim()
                if (records.books.none { it.id == id }) return error(404, "Book not found")
                id
            }
        }
        val mediaType = when (scope) {
            QuestionScope.MEDIA_TYPE -> {
                val raw = payload.mediaType
                if (raw.isNullOrBlank()) {
                    return error(400, "mediaType is required for MEDIA_TYPE questions")
                }
                MediaTypes.parse(raw)
                    ?: return error(400, "mediaType must be BOOK, MOVIE, or TV")
            }
            else -> null
        }
        val now = Instant.now(clock)
        val question = Question(
            id = "question-${UUID.randomUUID()}",
            prompt = prompt,
            scope = scope,
            bookId = bookId,
            mediaType = mediaType,
            createdBy = userId,
            createdAt = now,
            updatedAt = now,
            archivedAt = null,
            default = false,
        )
        try {
            store.createQuestion(records.club.id, question, userId, now)
        } catch (e: QuestionConflictException) {
            return error(409, "Question could not be created; retry")
        }
        return ok(
            encodeSnapshot(loadClubOrThrow(records.club.id), userId),
            status = 201,
        )
    }

    private fun updateQuestion(
        request: ApiRequest,
        records: ClubRecords,
        questionId: String,
        userId: String,
    ): ApiResponse {
        val body = request.body?.takeIf { it.isNotBlank() } ?: return error(400, "Request body is required")
        val element = try {
            val obj = json.parseToJsonElement(body).jsonObject
            if (obj.keys != setOf("prompt")) return error(400, "Invalid question payload")
            obj.getValue("prompt")
        } catch (e: Exception) {
            return error(400, "Invalid question payload")
        }
        val rawPrompt = (element as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: return error(400, "Prompt is required")
        val prompt = try {
            Questions.normalizePrompt(rawPrompt)
        } catch (e: IllegalArgumentException) {
            return error(400, e.message ?: "Invalid question prompt")
        }
        if (questionId == Questions.DEFAULT_QUESTION_ID) {
            return error(400, "The default question cannot be edited")
        }
        val existing = records.questions.firstOrNull {
            it.id == questionId && it.archivedAt == null
        } ?: return error(404, "Question not found")
        if (existing.default) {
            return error(400, "The default question cannot be edited")
        }
        val now = Instant.now(clock)
        val updated = existing.copy(prompt = prompt, updatedAt = now)
        try {
            store.updateQuestion(records.club.id, updated, userId, now)
        } catch (e: QuestionConflictException) {
            return error(409, "Question changed concurrently; retry")
        }
        return ok(encodeSnapshot(loadClubOrThrow(records.club.id), userId))
    }

    private fun setAnswer(
        request: ApiRequest,
        records: ClubRecords,
        bookId: String,
        questionId: String,
        userId: String,
    ): ApiResponse {
        val body = request.body?.takeIf { it.isNotBlank() } ?: return error(400, "Request body is required")
        val element = try {
            val obj = json.parseToJsonElement(body).jsonObject
            if (obj.keys != setOf("answer")) return error(400, "Invalid answer payload")
            obj.getValue("answer")
        } catch (e: Exception) {
            return error(400, "Invalid answer payload")
        }
        val rawAnswer: String? = when {
            element is JsonNull -> null
            element is JsonPrimitive && element.isString -> element.content
            else -> return error(400, "Answer must be a string or null")
        }
        val answer = try {
            Questions.normalizeAnswer(rawAnswer)
        } catch (e: IllegalArgumentException) {
            return error(400, e.message ?: "Invalid answer")
        }
        val book = records.books.firstOrNull { it.id == bookId } ?: return error(404, "Book not found")
        val question = activeQuestion(records, questionId) ?: return error(404, "Question not found")
        if (!Questions.appliesTo(question, book.id, book.mediaType)) {
            return error(400, "Question does not apply to this item")
        }
        val existing = records.participationRecord(bookId, userId)
        val current = existing?.participation ?: Participation()
        if (!current.completed) return error(409, "Only completed books can be answered")

        val updated = Questions.withAnswer(current, question.id, answer)
        val answerChanged = current.answers[question.id] != answer
        val now = Instant.now(clock)
        return writeParticipation(
            records = records,
            clubId = records.club.id,
            bookId = bookId,
            mediaId = book.mediaId,
            memberId = userId,
            expectedVersion = existing?.version ?: 0,
            share = existing?.share ?: ItemShare(),
            participation = updated,
            userId = userId,
            recordWriteAt = now,
            notificationKind = if (answerChanged) NotificationKind.ANSWERS_UPDATED else null,
        )
    }

    private fun setAnswers(
        request: ApiRequest,
        records: ClubRecords,
        bookId: String,
        userId: String,
    ): ApiResponse {
        val body = request.body?.takeIf { it.isNotBlank() } ?: return error(400, "Request body is required")
        val element = try {
            json.parseToJsonElement(body)
        } catch (e: SerializationException) {
            return error(400, "Invalid answers payload")
        }
        val obj = element as? JsonObject ?: return error(400, "Invalid answers payload")
        if (obj.keys != setOf("answers")) return error(400, "Invalid answers payload")
        val answersObj = obj["answers"] as? JsonObject
            ?: return error(400, "answers must be an object")
        val requested = linkedMapOf<String, String?>()
        for ((questionId, value) in answersObj) {
            val rawAnswer: String? = when {
                value is JsonNull -> null
                value is JsonPrimitive && value.isString -> value.content
                else -> return error(400, "Answer must be a string or null")
            }
            val normalized = try {
                Questions.normalizeAnswer(rawAnswer)
            } catch (e: IllegalArgumentException) {
                return error(400, e.message ?: "Invalid answer")
            }
            requested[questionId] = normalized
        }
        val book = records.books.firstOrNull { it.id == bookId } ?: return error(404, "Book not found")
        val activeQuestions = activeClubQuestions(records)
        val existing = records.participationRecord(bookId, userId)
        val current = existing?.participation ?: Participation()
        if (!current.completed) return error(409, "Only completed books can be answered")
        var updated = current
        var anyChanged = false
        for ((questionId, answer) in requested) {
            val question = activeQuestions.firstOrNull { it.id == questionId }
                ?: return error(404, "Question not found")
            if (!Questions.appliesTo(question, book.id, book.mediaType)) {
                return error(400, "Question does not apply to this item")
            }
            if (current.answers[question.id] != answer) anyChanged = true
            updated = Questions.withAnswer(updated, question.id, answer)
        }
        if (requested.isEmpty()) return ok(encodeSnapshot(records, userId))
        val now = Instant.now(clock)
        return writeParticipation(
            records = records,
            clubId = records.club.id,
            bookId = bookId,
            mediaId = book.mediaId,
            memberId = userId,
            expectedVersion = existing?.version ?: 0,
            share = existing?.share ?: ItemShare(),
            participation = updated,
            userId = userId,
            recordWriteAt = now,
            notificationKind = if (anyChanged) NotificationKind.ANSWERS_UPDATED else null,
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
        val now = Instant.now(clock)
        return writeParticipation(
            records = records,
            clubId = records.club.id,
            bookId = bookId,
            mediaId = book.mediaId,
            memberId = userId,
            expectedVersion = existing?.version ?: 0,
            share = existing?.share ?: ItemShare(),
            participation = updated,
            userId = userId,
            recordWriteAt = now,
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
        if (!ItemVisibility.allowsSkip(book.mediaType)) {
            return error(400, "Movies cannot be skipped")
        }
        val existing = records.participationRecord(bookId, userId)
        val current = existing?.participation ?: Participation()
        if (skipped && current.completed) {
            return error(409, "Completed items cannot be marked as intending to skip")
        }
        val updated = ItemVisibility.setSkipped(current, skipped)
        val now = Instant.now(clock)
        return writeParticipation(
            records = records,
            clubId = records.club.id,
            bookId = bookId,
            mediaId = book.mediaId,
            memberId = userId,
            expectedVersion = existing?.version ?: 0,
            share = existing?.share ?: ItemShare(),
            participation = updated,
            userId = userId,
            recordWriteAt = now,
            notificationKind = if (skipped) {
                NotificationKind.SKIPPED
            } else {
                NotificationKind.SKIPPED_UNDONE
            },
        )
    }

    private fun createMeeting(
        request: ApiRequest,
        records: ClubRecords,
        userId: String,
    ): ApiResponse {
        val body = request.body?.takeIf { it.isNotBlank() } ?: return error(400, "Request body is required")
        val payload = try {
            json.decodeFromString(CreateMeetingRequest.serializer(), body)
        } catch (e: SerializationException) {
            return error(400, "Invalid meeting payload")
        }
        val now = Instant.now(clock)
        val meeting = try {
            Meetings.create(
                id = "meeting-${UUID.randomUUID()}",
                rawStartsAt = payload.startsAt,
                rawBookId = payload.bookId,
                now = now,
                hasTime = payload.hasTime,
            )
        } catch (e: IllegalArgumentException) {
            return error(400, e.message ?: "Invalid meeting")
        }
        if (meeting.bookId != null && records.books.none { it.id == meeting.bookId }) {
            return error(404, "Book not found")
        }
        val writes = notificationWrites(
            records,
            userId,
            NotificationKind.MEETING_SCHEDULED,
            bookId = meeting.bookId,
            meetingId = meeting.id,
        )
        try {
            store.createMeeting(
                records.club.id,
                meeting,
                userId,
                now,
                notificationWrites = writes,
            )
        } catch (e: MeetingConflictException) {
            return error(409, "Meeting could not be created; retry")
        }
        return ok(encodeMeetings(loadClubOrThrow(records.club.id), userId), status = 201)
    }

    private fun updateMeeting(
        request: ApiRequest,
        records: ClubRecords,
        meetingId: String,
        userId: String,
    ): ApiResponse {
        val body = request.body?.takeIf { it.isNotBlank() } ?: return error(400, "Request body is required")
        val payload = try {
            json.decodeFromString(UpdateMeetingRequest.serializer(), body)
        } catch (e: SerializationException) {
            return error(400, "Invalid meeting payload")
        }
        val now = Instant.now(clock)
        val record = records.meetings.firstOrNull { it.meeting.id == meetingId }
        if (record == null) {
            val (series, occurrence) = findVirtualOccurrence(records, meetingId, now)
                ?: return error(404, "Meeting not found")
            val template = Recurrence.materialize(occurrence, series, now)
            val updated = try {
                Meetings.edit(
                    template,
                    payload.startsAt,
                    payload.bookId,
                    now,
                    hasTime = payload.hasTime ?: template.hasTime,
                )
            } catch (e: IllegalArgumentException) {
                return error(400, e.message ?: "Invalid meeting")
            }
            seriesOccurrenceDateOnlyError(updated, records)?.let { return error(400, it) }
            if (updated.bookId != null && records.books.none { it.id == updated.bookId }) {
                return error(404, "Book not found")
            }
            val writes = notificationWrites(
                records,
                userId,
                NotificationKind.MEETING_CHANGED,
                bookId = updated.bookId,
                meetingId = updated.id,
            )
            return try {
                store.createMeeting(
                    records.club.id,
                    updated,
                    userId,
                    now,
                    notificationWrites = writes,
                )
                ok(encodeMeetings(loadClubOrThrow(records.club.id), userId))
            } catch (e: MeetingConflictException) {
                error(409, "Meeting changed concurrently; reload and retry")
            }
        }
        if (!Meetings.isWritable(record.meeting)) {
            return error(409, "Canceled meetings cannot be edited")
        }
        val updated = try {
            Meetings.edit(
                record.meeting,
                payload.startsAt,
                payload.bookId,
                now,
                hasTime = payload.hasTime ?: record.meeting.hasTime,
            )
        } catch (e: IllegalArgumentException) {
            return error(400, e.message ?: "Invalid meeting")
        }
        seriesOccurrenceDateOnlyError(updated, records)?.let { return error(400, it) }
        if (updated.bookId != null && records.books.none { it.id == updated.bookId }) {
            return error(404, "Book not found")
        }
        return writeMeeting(
            records,
            meetingId,
            record.version,
            withCurrentOccurrenceState(records, updated, now),
            userId,
            now,
            NotificationKind.MEETING_CHANGED,
        )
    }

    private fun cancelMeeting(
        records: ClubRecords,
        meetingId: String,
        userId: String,
    ): ApiResponse {
        val now = Instant.now(clock)
        val record = records.meetings.firstOrNull { it.meeting.id == meetingId }
        if (record == null) {
            val (series, occurrence) = findVirtualOccurrence(records, meetingId, now)
                ?: return error(404, "Meeting not found")
            val template = Recurrence.materialize(occurrence, series, now)
            val canceled = Meetings.cancel(template, now)
            val writes = notificationWrites(
                records,
                userId,
                NotificationKind.MEETING_CANCELLED,
                bookId = canceled.bookId,
                meetingId = canceled.id,
            )
            return try {
                store.createMeeting(
                    records.club.id,
                    canceled,
                    userId,
                    now,
                    notificationWrites = writes,
                )
                ok(encodeMeetings(loadClubOrThrow(records.club.id), userId))
            } catch (e: MeetingConflictException) {
                error(409, "Meeting changed concurrently; reload and retry")
            }
        }
        if (record.meeting.status == MeetingStatus.CANCELED) {
            return ok(encodeMeetings(records, userId))
        }
        val updated = withCurrentOccurrenceState(records, Meetings.cancel(record.meeting, now), now)
        return writeMeeting(
            records,
            meetingId,
            record.version,
            updated,
            userId,
            now,
            NotificationKind.MEETING_CANCELLED,
        )
    }

    /**
     * Finds a projected (virtual) occurrence by its deterministic id. The id
     * encodes the occurrence date, so occurrences arbitrarily far in the future
     * can be materialized without projecting the whole calendar window.
     */
    private fun findVirtualOccurrence(
        records: ClubRecords,
        meetingId: String,
        now: Instant,
    ): Pair<MeetingSeries, SeriesOccurrence>? {
        val noRsvps = noRsvpsByMeeting(records)
        records.series.forEach { seriesRecord ->
            val series = seriesRecord.series
            val slot = Recurrence.occurrenceSlotForId(series, meetingId) ?: return@forEach
            val stored = records.meetings
                .filter { it.meeting.seriesId == series.id }
                .map { it.meeting }
            val occurrence = Recurrence.projectRange(series, stored, now, slot, slot, noRsvps)
                .firstOrNull { it.id == meetingId && it.isVirtual }
            if (occurrence != null) return series to occurrence
        }
        return null
    }

    /** Refreshes the stored picker and status of a series occurrence from the current rotation. */
    private fun withCurrentOccurrenceState(records: ClubRecords, meeting: Meeting, now: Instant): Meeting {
        val seriesId = meeting.seriesId ?: return meeting
        val seriesRecord = records.series.firstOrNull { it.series.id == seriesId } ?: return meeting
        val stored = records.meetings
            .filter { it.meeting.seriesId == seriesId }
            .map { if (it.meeting.id == meeting.id) meeting else it.meeting }
        val occurrence = Recurrence.project(seriesRecord.series, stored, now, noRsvpsByMeeting(records))
            .firstOrNull { it.id == meeting.id } ?: return meeting
        return meeting.copy(pickerId = occurrence.pickerId, status = occurrence.status)
    }

    /** Maps stored meeting ids to the members who responded NO to them. */
    private fun noRsvpsByMeeting(records: ClubRecords): Map<String, Set<String>> =
        records.rsvps
            .filter { it.response == Rsvp.NO }
            .groupBy({ it.meetingId }, { it.memberId })
            .mapValues { (_, members) -> members.toSet() }

    private fun writeMeeting(
        records: ClubRecords,
        meetingId: String,
        expectedVersion: Int,
        updated: Meeting,
        userId: String,
        now: Instant,
        notificationKind: NotificationKind,
    ): ApiResponse = try {
        val writes = notificationWrites(
            records,
            userId,
            notificationKind,
            bookId = updated.bookId,
            meetingId = meetingId,
        )
        store.updateMeeting(
            clubId = records.club.id,
            meetingId = meetingId,
            expectedVersion = expectedVersion,
            meeting = updated,
            memberId = userId,
            now = now,
            notificationWrites = writes,
        )
        ok(encodeMeetings(loadClubOrThrow(records.club.id), userId))
    } catch (e: MeetingConflictException) {
        error(409, "Meeting changed concurrently; reload and retry")
    }

    private fun setRsvp(
        request: ApiRequest,
        records: ClubRecords,
        meetingId: String,
        userId: String,
    ): ApiResponse {
        val body = request.body?.takeIf { it.isNotBlank() } ?: return error(400, "Request body is required")
        val element = try {
            val obj = json.parseToJsonElement(body).jsonObject
            if (obj.keys != setOf("response")) return error(400, "Invalid rsvp payload")
            obj.getValue("response")
        } catch (e: Exception) {
            return error(400, "Invalid rsvp payload")
        }
        val response: Rsvp? = when {
            element is JsonNull -> null
            element is JsonPrimitive && element.isString -> try {
                Rsvps.parse(element.content)
            } catch (e: IllegalArgumentException) {
                return error(400, e.message ?: "Invalid RSVP")
            }
            else -> return error(400, "RSVP must be YES, NO, or null")
        }
        val now = Instant.now(clock)
        val record = records.meetings.firstOrNull { it.meeting.id == meetingId }
        if (record == null) {
            val (series, occurrence) = findVirtualOccurrence(records, meetingId, now)
                ?: return error(404, "Meeting not found")
            if (response == null) {
                // Clearing a response on a projected occurrence changes nothing,
                // so it stays virtual and stores no row.
                return ok(encodeMeetings(records, userId))
            }
            val template = Recurrence.materialize(occurrence, series, now)
            return try {
                store.createMeeting(
                    records.club.id,
                    template,
                    memberId = userId,
                    now = now,
                    rsvpResponse = response,
                )
                ok(encodeMeetings(loadClubOrThrow(records.club.id), userId))
            } catch (e: MeetingConflictException) {
                error(409, "Meeting or membership changed concurrently; reload and retry")
            }
        }
        if (!Meetings.isWritable(record.meeting)) {
            return error(409, "Canceled meetings cannot receive RSVPs")
        }
        return try {
            store.setRsvp(records.club.id, meetingId, userId, response, now)
            ok(encodeMeetings(loadClubOrThrow(records.club.id), userId))
        } catch (e: MeetingConflictException) {
            error(409, "Meeting or membership changed concurrently; reload and retry")
        }
    }

    private fun createSeries(
        request: ApiRequest,
        records: ClubRecords,
        userId: String,
    ): ApiResponse {
        val body = request.body?.takeIf { it.isNotBlank() } ?: return error(400, "Request body is required")
        val payload = try {
            json.decodeFromString(CreateSeriesRequest.serializer(), body)
        } catch (e: SerializationException) {
            return error(400, "Invalid series payload")
        }
        val now = Instant.now(clock)
        val series = try {
            Recurrence.create(
                id = "series-${UUID.randomUUID()}",
                rawDayOfWeek = payload.dayOfWeek,
                rawLocalTime = payload.localTime,
                rawTimeZone = payload.timeZone,
                rotation = payload.rotation,
                now = now,
                hasTime = payload.hasTime,
                rawStartDate = payload.startDate,
                rawFrequency = payload.frequency,
            )
        } catch (e: IllegalArgumentException) {
            return error(400, e.message ?: "Invalid series")
        }
        validateRotation(records, series.rotation)?.let { return error(400, it) }
        val writes = notificationWrites(records, userId, NotificationKind.MEETING_SCHEDULED)
        return try {
            store.createSeries(records.club.id, series, userId, now, notificationWrites = writes)
            ok(encodeMeetings(loadClubOrThrow(records.club.id), userId), status = 201)
        } catch (e: MeetingConflictException) {
            error(409, "Series could not be created; retry")
        }
    }

    private fun updateSeries(
        request: ApiRequest,
        records: ClubRecords,
        seriesId: String,
        userId: String,
    ): ApiResponse {
        val body = request.body?.takeIf { it.isNotBlank() } ?: return error(400, "Request body is required")
        val payload = try {
            json.decodeFromString(UpdateSeriesRequest.serializer(), body)
        } catch (e: SerializationException) {
            return error(400, "Invalid series payload")
        }
        if (
            payload.dayOfWeek == null &&
            payload.startDate == null &&
            payload.frequency == null &&
            payload.localTime == null &&
            payload.rotation == null &&
            payload.hasTime == null
        ) {
            return error(400, "No series changes provided")
        }
        val record = records.series.firstOrNull { it.series.id == seriesId }
            ?: return error(404, "Series not found")
        val day = payload.dayOfWeek?.let {
            try {
                Recurrence.parseDayOfWeek(it)
            } catch (e: IllegalArgumentException) {
                return error(400, e.message ?: "Invalid dayOfWeek")
            }
        }
        val startDate = payload.startDate?.let {
            try {
                Recurrence.parseStartDate(it)
            } catch (e: IllegalArgumentException) {
                return error(400, e.message ?: "Invalid startDate")
            }
        }
        val frequency = payload.frequency?.let {
            try {
                Recurrence.parseFrequency(it)
            } catch (e: IllegalArgumentException) {
                return error(400, e.message ?: "Invalid frequency")
            }
        }
        val time = payload.localTime?.let {
            try {
                Recurrence.parseLocalTime(it)
            } catch (e: IllegalArgumentException) {
                return error(400, e.message ?: "Invalid localTime")
            }
        }
        val rotation = payload.rotation?.let {
            try {
                Recurrence.normalizeRotation(it)
            } catch (e: IllegalArgumentException) {
                return error(400, e.message ?: "Invalid rotation")
            }
        }
        rotation?.let { validateRotation(records, it)?.let { message -> return error(400, message) } }

        val now = Instant.now(clock)
        val stored = records.meetings
            .filter { it.meeting.seriesId == seriesId }
            .map { it.meeting }
        val edit = Recurrence.edit(
            record.series,
            day,
            time,
            rotation,
            stored,
            now,
            noRsvpsByMeeting(records),
            newHasTime = payload.hasTime,
            newStartDate = startDate,
            newFrequency = frequency,
        )
        val writes = edit.updatedMeetings.map { updated ->
            val existing = records.meetings.firstOrNull { it.meeting.id == updated.id }
            MeetingWrite(updated, existing?.version ?: 0)
        }
        val notificationExtras = notificationWrites(
            records,
            userId,
            NotificationKind.MEETING_CHANGED,
            baseTransactionItems = 2 + writes.size,
        )
        return try {
            store.updateSeries(
                records.club.id,
                seriesId,
                record.version,
                edit.series,
                writes,
                userId,
                now,
                notificationWrites = notificationExtras,
            )
            ok(encodeMeetings(loadClubOrThrow(records.club.id), userId))
        } catch (e: MeetingConflictException) {
            error(409, "Series changed concurrently; reload and retry")
        }
    }

    private fun deleteSeries(
        records: ClubRecords,
        seriesId: String,
        userId: String,
    ): ApiResponse {
        val canDelete = isOwner(records, userId) ||
            records.club.permissions.deleteSeries == ActionPermission.DIRECT
        if (!canDelete) {
            return error(403, "You do not have permission to delete regular meetings directly")
        }
        val now = Instant.now(clock)
        val effect = seriesDeleteEffect(records, seriesId, now)
            ?: return error(404, "Series not found")
        val notificationExtras = notificationWrites(
            records,
            userId,
            NotificationKind.MEETING_CANCELLED,
            baseTransactionItems = 2 + effect.meetingIds.size + effect.rsvpKeys.size,
        )
        return try {
            store.deleteSeries(
                records.club.id,
                effect.seriesId,
                effect.expectedVersion,
                effect.meetingIds,
                effect.rsvpKeys,
                userId,
                now,
                notificationWrites = notificationExtras,
            )
            ok(encodeMeetings(loadClubOrThrow(records.club.id), userId))
        } catch (e: MeetingConflictException) {
            error(409, "Series changed concurrently; reload and retry")
        }
    }

    private fun seriesDeleteEffect(
        records: ClubRecords,
        seriesId: String,
        now: Instant,
    ): DeleteSeriesEffect? {
        val record = records.series.firstOrNull { it.series.id == seriesId } ?: return null
        val stored = records.meetings
            .filter { it.meeting.seriesId == seriesId }
            .map { it.meeting }
        val futureIds = Recurrence.futureStoredIds(record.series, stored, now)
        val futureIdSet = futureIds.toSet()
        val rsvpKeys = records.rsvps
            .filter { it.meetingId in futureIdSet }
            .map { it.meetingId to it.memberId }
        return DeleteSeriesEffect(
            seriesId = seriesId,
            expectedVersion = record.version,
            meetingIds = futureIds,
            rsvpKeys = rsvpKeys,
        )
    }

    private fun listProposals(records: ClubRecords, userId: String): ApiResponse =
        ok(encodeProposals(records, userId))

    private fun createProposal(
        request: ApiRequest,
        records: ClubRecords,
        userId: String,
    ): ApiResponse {
        val body = request.body?.takeIf { it.isNotBlank() } ?: return error(400, "Request body is required")
        val payload = try {
            json.decodeFromString(CreateProposalRequest.serializer(), body)
        } catch (e: SerializationException) {
            return error(400, "Invalid proposal payload")
        }
        val kind = when (payload.kind?.trim()) {
            null, "" -> return error(400, "kind is required")
            ProposalKind.DELETE_ITEM.name -> ProposalKind.DELETE_ITEM
            ProposalKind.KICK_MEMBER.name -> ProposalKind.KICK_MEMBER
            ProposalKind.REVOKE_MEMBER_DATA.name -> ProposalKind.REVOKE_MEMBER_DATA
            ProposalKind.DELETE_CLUB.name -> ProposalKind.DELETE_CLUB
            ProposalKind.DELETE_QUESTION.name -> ProposalKind.DELETE_QUESTION
            ProposalKind.DELETE_SERIES.name -> ProposalKind.DELETE_SERIES
            else -> return error(400, "Unsupported proposal kind")
        }
        if (payload.bookId != null && payload.bookId.trim().isEmpty()) {
            return error(400, "bookId must not be blank")
        }
        if (payload.targetId != null && payload.targetId.trim().isEmpty()) {
            return error(400, "targetId must not be blank")
        }
        if (payload.questionId != null && payload.questionId.trim().isEmpty()) {
            return error(400, "questionId must not be blank")
        }
        val bookId = payload.bookId?.trim()?.takeIf { it.isNotEmpty() }
        val targetId = payload.targetId?.trim()?.takeIf { it.isNotEmpty() }
        val questionId = payload.questionId?.trim()?.takeIf { it.isNotEmpty() }
        val owner = isOwner(records, userId)
        val permission = records.club.permissions.forKind(kind)
        if (!owner && permission == ActionPermission.OFF) {
            return error(403, "You do not have permission to propose or perform this action")
        }
        val direct = owner || permission == ActionPermission.DIRECT
        val outcome = if (direct) Outcome.APPROVED else Outcome.PENDING
        val decidedBy = if (direct) userId else null
        val pending = outcome == Outcome.PENDING
        val now = Instant.now(clock)

        val proposal = when (kind) {
            ProposalKind.DELETE_ITEM -> {
                if (payload.targetId != null) {
                    return error(400, "DELETE_ITEM does not take a targetId")
                }
                if (payload.questionId != null) {
                    return error(400, "DELETE_ITEM does not take a questionId")
                }
                val itemId = bookId ?: return error(400, "bookId is required")
                if (records.books.none { it.id == itemId }) return error(404, "Book not found")
                if (pending && records.proposals.any { record ->
                        record.proposal.kind == ProposalKind.DELETE_ITEM &&
                            record.proposal.bookId == itemId &&
                            record.proposal.outcome == Outcome.PENDING
                    }
                ) {
                    return error(409, "A deletion proposal for this book is already pending")
                }
                Proposal(
                    kind = kind,
                    bookId = itemId,
                    outcome = outcome,
                    decidedBy = decidedBy,
                )
            }
            ProposalKind.KICK_MEMBER -> {
                if (payload.bookId != null) {
                    return error(400, "KICK_MEMBER does not take a bookId")
                }
                if (payload.questionId != null) {
                    return error(400, "KICK_MEMBER does not take a questionId")
                }
                val memberId = targetId ?: return error(400, "targetId is required")
                val target = records.members.firstOrNull { it.id == memberId }
                    ?: return error(404, "Member not found")
                if (memberId == userId) {
                    return error(400, "You cannot kick yourself")
                }
                if (memberId == records.club.ownerId) {
                    return error(409, "The club owner cannot be kicked")
                }
                if (target.membership.status != MembershipStatus.ACTIVE) {
                    return error(409, "Only active members can be kicked")
                }
                if (pending && records.proposals.any { record ->
                        record.proposal.kind == ProposalKind.KICK_MEMBER &&
                            record.proposal.targetId == memberId &&
                            record.proposal.outcome == Outcome.PENDING
                    }
                ) {
                    return error(409, "A kick proposal for this member is already pending")
                }
                Proposal(
                    kind = kind,
                    targetId = memberId,
                    outcome = outcome,
                    decidedBy = decidedBy,
                )
            }
            ProposalKind.REVOKE_MEMBER_DATA -> {
                if (payload.bookId != null) {
                    return error(400, "REVOKE_MEMBER_DATA does not take a bookId")
                }
                if (payload.questionId != null) {
                    return error(400, "REVOKE_MEMBER_DATA does not take a questionId")
                }
                val memberId = targetId ?: return error(400, "targetId is required")
                val target = records.members.firstOrNull { it.id == memberId }
                    ?: return error(404, "Member not found")
                if (memberId == records.club.ownerId) {
                    return error(409, "The club owner's data cannot be revoked")
                }
                if (target.membership.clubDataHiddenAt != null) {
                    return error(409, "Access to this member's data is already revoked")
                }
                if (target.membership.memberDeletedAt != null) {
                    return error(409, "This member's data was deleted")
                }
                if (pending && records.proposals.any { record ->
                        record.proposal.kind == ProposalKind.REVOKE_MEMBER_DATA &&
                            record.proposal.targetId == memberId &&
                            record.proposal.outcome == Outcome.PENDING
                    }
                ) {
                    return error(409, "A data revocation proposal for this member is already pending")
                }
                Proposal(
                    kind = kind,
                    targetId = memberId,
                    outcome = outcome,
                    decidedBy = decidedBy,
                )
            }
            ProposalKind.DELETE_CLUB -> {
                if (payload.bookId != null) {
                    return error(400, "DELETE_CLUB does not take a bookId")
                }
                if (payload.targetId != null) {
                    return error(400, "DELETE_CLUB does not take a targetId")
                }
                if (payload.questionId != null) {
                    return error(400, "DELETE_CLUB does not take a questionId")
                }
                if (pending && records.proposals.any { record ->
                        record.proposal.kind == ProposalKind.DELETE_CLUB &&
                            record.proposal.outcome == Outcome.PENDING
                    }
                ) {
                    return error(409, "A club deletion proposal is already pending")
                }
                Proposal(kind = kind, outcome = outcome, decidedBy = decidedBy)
            }
            ProposalKind.DELETE_QUESTION -> {
                if (payload.bookId != null) {
                    return error(400, "DELETE_QUESTION does not take a bookId")
                }
                if (payload.targetId != null) {
                    return error(400, "DELETE_QUESTION does not take a targetId")
                }
                val id = questionId ?: return error(400, "questionId is required")
                activeQuestion(records, id) ?: return error(404, "Question not found")
                if (pending && records.proposals.any { record ->
                        record.proposal.kind == ProposalKind.DELETE_QUESTION &&
                            record.proposal.questionId == id &&
                            record.proposal.outcome == Outcome.PENDING
                    }
                ) {
                    return error(409, "A deletion proposal for this question is already pending")
                }
                Proposal(
                    kind = kind,
                    questionId = id,
                    outcome = outcome,
                    decidedBy = decidedBy,
                )
            }
            ProposalKind.DELETE_SERIES -> {
                if (payload.bookId != null) {
                    return error(400, "DELETE_SERIES does not take a bookId")
                }
                if (payload.questionId != null) {
                    return error(400, "DELETE_SERIES does not take a questionId")
                }
                val id = targetId ?: return error(400, "targetId is required")
                if (records.series.none { it.series.id == id }) {
                    return error(404, "Series not found")
                }
                if (pending && records.proposals.any { record ->
                        record.proposal.kind == ProposalKind.DELETE_SERIES &&
                            record.proposal.targetId == id &&
                            record.proposal.outcome == Outcome.PENDING
                    }
                ) {
                    return error(
                        409,
                        "A deletion proposal for this regular meeting is already pending",
                    )
                }
                Proposal(
                    kind = kind,
                    targetId = id,
                    outcome = outcome,
                    decidedBy = decidedBy,
                )
            }
        }

        val record = ProposalRecord(
            id = "proposal-${UUID.randomUUID()}",
            proposal = proposal,
            createdBy = userId,
            createdAt = now,
            updatedAt = now,
            version = 1,
        )
        val effects = if (proposal.outcome == Outcome.APPROVED) {
            effectsForApproved(records, proposal, now)
        } else {
            emptyList()
        }
        val notificationWrites = if (proposal.outcome == Outcome.PENDING) {
            notificationWritesForRecipients(
                records = records,
                kind = NotificationKind.PROPOSAL_SUBMITTED,
                actorId = userId,
                recipientIds = listOf(records.club.ownerId),
                now = now,
                bookId = proposal.bookId,
            )
        } else {
            seriesDeletedNotificationWrites(
                records = records,
                actorId = userId,
                effects = effects,
                baseTransactionItems = 3,
            )
        }
        try {
            store.createProposal(
                clubId = records.club.id,
                proposal = record,
                memberId = userId,
                now = now,
                effects = effects,
                notificationWrites = notificationWrites,
            )
        } catch (e: ProposalConflictException) {
            return error(409, "Proposal could not be created; retry")
        }
        val deletedClub = effects.any { it is DeleteClubEffect }
        return if (deletedClub) {
            val snapshot = records.copy(proposals = records.proposals + record)
            ok(encodeProposals(snapshot, userId), status = 201)
        } else {
            ok(encodeProposals(loadClubOrThrow(records.club.id), userId), status = 201)
        }
    }

    private fun approveProposal(
        records: ClubRecords,
        proposalId: String,
        userId: String,
    ): ApiResponse {
        if (!isOwner(records, userId)) {
            return error(403, "Only the club owner can approve proposals")
        }
        val record = records.proposals.firstOrNull { it.id == proposalId }
            ?: return error(404, "Proposal not found")
        if (record.proposal.outcome != Outcome.PENDING) {
            return error(409, "Proposal is already decided")
        }
        approvalConflict(records, record.proposal)?.let { return error(409, it) }
        val now = Instant.now(clock)
        val proposal = record.proposal.approve(userId)
        val updated = record.copy(
            proposal = proposal,
            updatedAt = now,
            version = record.version + 1,
        )
        val effects = effectsForApproved(records, proposal, now)
        val notificationWrites = seriesDeletedNotificationWrites(
            records = records,
            actorId = userId,
            effects = effects,
            baseTransactionItems = 4,
        )
        return try {
            store.updateProposal(
                clubId = records.club.id,
                update = ProposalUpdate(
                    proposal = updated,
                    expectedVersion = record.version,
                    effects = effects,
                ),
                memberId = userId,
                now = now,
                requireOwner = true,
                notificationWrites = notificationWrites,
            )
            if (effects.any { it is DeleteClubEffect }) {
                val snapshot = records.copy(
                    proposals = records.proposals.map { if (it.id == updated.id) updated else it },
                )
                ok(encodeProposals(snapshot, userId))
            } else {
                ok(encodeProposals(loadClubOrThrow(records.club.id), userId))
            }
        } catch (e: ProposalConflictException) {
            error(409, "Proposal changed concurrently; reload and retry")
        }
    }

    private fun rejectProposal(
        records: ClubRecords,
        proposalId: String,
        userId: String,
    ): ApiResponse {
        if (!isOwner(records, userId)) {
            return error(403, "Only the club owner can reject proposals")
        }
        val record = records.proposals.firstOrNull { it.id == proposalId }
            ?: return error(404, "Proposal not found")
        if (record.proposal.outcome != Outcome.PENDING) {
            return error(409, "Proposal is already decided")
        }
        val now = Instant.now(clock)
        val updated = record.copy(
            proposal = record.proposal.reject(userId),
            updatedAt = now,
            version = record.version + 1,
        )
        return try {
            store.updateProposal(
                clubId = records.club.id,
                update = ProposalUpdate(
                    proposal = updated,
                    expectedVersion = record.version,
                ),
                memberId = userId,
                now = now,
                requireOwner = true,
            )
            ok(encodeProposals(loadClubOrThrow(records.club.id), userId))
        } catch (e: ProposalConflictException) {
            error(409, "Proposal changed concurrently; reload and retry")
        }
    }

    private fun cancelProposal(
        records: ClubRecords,
        proposalId: String,
        userId: String,
    ): ApiResponse {
        val record = records.proposals.firstOrNull { it.id == proposalId }
            ?: return error(404, "Proposal not found")
        if (record.proposal.outcome != Outcome.PENDING) {
            return error(409, "Proposal is already decided")
        }
        if (record.createdBy != userId) {
            return error(403, "Only the creator can cancel this proposal")
        }
        val now = Instant.now(clock)
        val updated = record.copy(
            proposal = record.proposal.reject(userId),
            updatedAt = now,
            version = record.version + 1,
        )
        return try {
            store.updateProposal(
                clubId = records.club.id,
                update = ProposalUpdate(
                    proposal = updated,
                    expectedVersion = record.version,
                ),
                memberId = userId,
                now = now,
            )
            ok(encodeProposals(loadClubOrThrow(records.club.id), userId))
        } catch (e: ProposalConflictException) {
            error(409, "Proposal changed concurrently; reload and retry")
        }
    }

    /**
     * Re-validates the proposal target at approval time: ownership may have
     * transferred, members may have left, and items/questions may have been
     * deleted since the proposal was created.
     */
    private fun approvalConflict(records: ClubRecords, proposal: Proposal): String? =
        when (proposal.kind) {
            ProposalKind.DELETE_ITEM -> if (records.books.none { it.id == proposal.bookId }) {
                "The item no longer exists"
            } else {
                null
            }
            ProposalKind.DELETE_QUESTION -> {
                val exists = activeQuestion(records, proposal.questionId!!) != null
                if (!exists) "The question no longer exists" else null
            }
            ProposalKind.DELETE_SERIES -> {
                val exists = records.series.any { it.series.id == proposal.targetId }
                if (!exists) "The regular meeting no longer exists" else null
            }
            ProposalKind.KICK_MEMBER -> {
                val targetId = proposal.targetId!!
                if (targetId == records.club.ownerId) {
                    "The club owner cannot be kicked"
                } else {
                    val target = records.members.firstOrNull { it.id == targetId }
                    when {
                        target == null -> "Member not found"
                        target.membership.status != MembershipStatus.ACTIVE ->
                            "Only active members can be kicked"
                        else -> null
                    }
                }
            }
            ProposalKind.REVOKE_MEMBER_DATA -> {
                val targetId = proposal.targetId!!
                if (targetId == records.club.ownerId) {
                    "The club owner's data cannot be revoked"
                } else {
                    val target = records.members.firstOrNull { it.id == targetId }
                    when {
                        target == null -> "Member not found"
                        target.membership.clubDataHiddenAt != null ->
                            "Access to this member's data is already revoked"
                        target.membership.memberDeletedAt != null ->
                            "This member's data was deleted"
                        else -> null
                    }
                }
            }
            ProposalKind.DELETE_CLUB -> null
        }

    private fun effectsForApproved(
        records: ClubRecords,
        proposal: Proposal,
        now: Instant,
    ): List<ProposalEffect> = when (proposal.kind) {
        ProposalKind.DELETE_ITEM -> listOf(deleteItemEffect(records, proposal.bookId!!, now))
        ProposalKind.KICK_MEMBER -> listOf(KickMemberEffect(proposal.targetId!!, now))
        ProposalKind.REVOKE_MEMBER_DATA -> {
            val targetId = proposal.targetId!!
            val memberships = records.members.associate { it.id to it.membership }
            val participantIdsByBook = records.participations
                .filter { record ->
                    ItemSharing.sharesWithClub(
                        memberships[record.memberId] ?: Membership(),
                        record.share,
                        record.participation,
                    )
                }
                .groupBy({ it.bookId }, { it.memberId })
                .mapValues { (_, ids) -> ids.toSet() }
            val archiveIds = itemsToArchiveOnRevocation(
                targetId = targetId,
                bookIds = records.books.map { it.id },
                participantIdsByBook = participantIdsByBook,
                memberships = memberships,
            )
            listOf(
                RevokeMemberDataEffect(
                    targetId = targetId,
                    revokedAt = now,
                    archivedItems = archiveIds.map { deleteItemEffect(records, it, now) },
                ),
            )
        }
        ProposalKind.DELETE_CLUB -> listOf(DeleteClubEffect(records.club.id))
        ProposalKind.DELETE_QUESTION -> {
            val questionId = proposal.questionId!!
            val question = activeQuestion(records, questionId)
            val isDefault = questionId == Questions.DEFAULT_QUESTION_ID
            val hasTombstone = records.questions.any {
                it.id == questionId && it.archivedAt != null
            }
            listOf(
                DeleteQuestionEffect(
                    questionId = questionId,
                    archivedAt = now,
                    archiveQuestion = !isDefault && question != null,
                    tombstoneQuestion = if (isDefault && !hasTombstone) {
                        Questions.defaultQuestion.copy(archivedAt = now)
                    } else {
                        null
                    },
                ),
            )
        }
        ProposalKind.DELETE_SERIES -> listOf(
            checkNotNull(seriesDeleteEffect(records, proposal.targetId!!, now)) {
                "The regular meeting no longer exists"
            },
        )
    }

    private fun seriesDeletedNotificationWrites(
        records: ClubRecords,
        actorId: String,
        effects: List<ProposalEffect>,
        baseTransactionItems: Int,
    ): NotificationWrites {
        val effect = effects.filterIsInstance<DeleteSeriesEffect>().singleOrNull()
            ?: return NotificationWrites()
        return notificationWrites(
            records = records,
            actorId = actorId,
            kind = NotificationKind.MEETING_CANCELLED,
            baseTransactionItems = baseTransactionItems + effect.meetingIds.size + effect.rsvpKeys.size,
        )
    }

    private fun deleteItemEffect(
        records: ClubRecords,
        bookId: String,
        now: Instant,
    ): DeleteItemEffect {
        val linkedMeetings = records.meetings.filter { it.meeting.bookId == bookId }
        val meetingIds = linkedMeetings.map { it.meeting.id }
        val meetingIdSet = meetingIds.toSet()
        val rsvpKeys = records.rsvps
            .filter { it.meetingId in meetingIdSet }
            .map { it.meetingId to it.memberId }
        return DeleteItemEffect(
            bookId = bookId,
            archivedAt = now,
            archiveBook = records.books.any { it.id == bookId },
            meetingIds = meetingIds,
            rsvpKeys = rsvpKeys,
        )
    }

    private fun encodeProposals(records: ClubRecords, userId: String): String =
        json.encodeToString(ProposalsResponse.serializer(), proposalsResponse(records, userId))

    private fun proposalsResponse(records: ClubRecords, userId: String?): ProposalsResponse {
        val owner = userId != null && records.club.ownerId == userId
        return ProposalsResponse(
            club = records.club.toDto(),
            members = records.members.map { MemberDto(it.id, it.name, it.membership.status.name) },
            currentMemberId = userId.orEmpty(),
            proposals = records.proposals
                .filter { owner || it.createdBy == userId.orEmpty() }
                .map { record ->
                    val proposal = record.proposal
                    ProposalDto(
                        id = record.id,
                        kind = proposal.kind.name,
                        bookId = proposal.bookId,
                        questionId = proposal.questionId,
                        targetId = proposal.targetId,
                        outcome = proposal.outcome.name,
                        decidedBy = proposal.decidedBy,
                        createdBy = record.createdBy,
                        createdAt = record.createdAt.toString(),
                        updatedAt = record.updatedAt.toString(),
                    )
                },
        )
    }

    private fun validateRotation(records: ClubRecords, rotation: List<String>): String? {
        rotation.forEach { memberId ->
            val member = records.members.firstOrNull { it.id == memberId }
                ?: return "Unknown rotation member: $memberId"
            if (!MembershipRules.isActive(member.membership)) {
                return "Rotation members must be active: $memberId"
            }
        }
        return null
    }

    /**
     * Best-effort cleanup of old meetings: one-offs whose startsAt is older
     * than the grace period and series occurrences whose slot is before the
     * first occurrence after the cutoff. Series rotation anchors are folded
     * forward before their old rows are deleted.
     */
    private fun prunePastMeetings(records: ClubRecords, now: Instant): ClubRecords {
        val cutoff = now.minus(MEETING_RETENTION)
        val deleteIds = mutableSetOf<String>()
        records.meetings.forEach { record ->
            val meeting = record.meeting
            if (meeting.seriesId == null && meeting.startsAt.isBefore(cutoff)) {
                deleteIds += meeting.id
            }
        }
        val seriesUpdates = mutableListOf<SeriesUpdate>()
        val noRsvps = noRsvpsByMeeting(records)
        records.series.forEach { seriesRecord ->
            val series = seriesRecord.series
            val stored = records.meetings
                .filter { it.meeting.seriesId == series.id }
                .map { it.meeting }
            val folded = Recurrence.normalizeAt(series, stored, cutoff, noRsvps)
            val deleteBefore = Recurrence.firstOccurrenceAfter(series, cutoff)
            stored.forEach { meeting ->
                val slot = meeting.occurrenceSlot
                if (slot != null && slot.isBefore(deleteBefore)) {
                    deleteIds += meeting.id
                }
            }
            if (folded != series) {
                seriesUpdates += SeriesUpdate(folded, seriesRecord.version)
            }
        }
        if (deleteIds.isEmpty() && seriesUpdates.isEmpty()) return records
        val rsvpKeys = records.rsvps
            .filter { it.meetingId in deleteIds }
            .map { it.meetingId to it.memberId }
        return try {
            store.pruneMeetings(records.club.id, deleteIds.toList(), rsvpKeys, seriesUpdates)
            store.loadClub(records.club.id) ?: records
        } catch (e: MeetingConflictException) {
            store.loadClub(records.club.id) ?: records
        }
    }

    private fun encodeMeetings(
        records: ClubRecords,
        userId: String,
        range: MeetingRange? = null,
    ): String = json.encodeToString(
        MeetingsResponse.serializer(),
        meetingsResponse(records, userId, range),
    )

    private fun meetingsResponse(
        records: ClubRecords,
        userId: String?,
        range: MeetingRange? = null,
    ): MeetingsResponse {
        val now = Instant.now(clock)
        val noRsvps = noRsvpsByMeeting(records)
        val projectedById = mutableMapOf<String, SeriesOccurrence>()
        val virtualOccurrences = mutableListOf<Pair<MeetingSeries, SeriesOccurrence>>()
        records.series.forEach { seriesRecord ->
            val series = seriesRecord.series
            val stored = records.meetings
                .filter { it.meeting.seriesId == series.id }
                .map { it.meeting }
            val occurrences = if (range == null) {
                Recurrence.project(series, stored, now, noRsvps)
            } else {
                Recurrence.projectRange(series, stored, now, range.from, range.to, noRsvps)
            }
            occurrences.forEach { occurrence ->
                if (occurrence.stored != null) {
                    projectedById[occurrence.id] = occurrence
                } else {
                    virtualOccurrences += series to occurrence
                }
            }
        }
        val meetings = mutableListOf<Pair<Instant, MeetingDto>>()
        records.meetings.forEach { record ->
            val meeting = record.meeting
            if (range != null && (meeting.startsAt.isBefore(range.from) || meeting.startsAt.isAfter(range.to))) {
                return@forEach
            }
            val projected = projectedById[meeting.id]
            meetings += Instant.parse(meeting.startsAt.toString()) to MeetingDto(
                id = meeting.id,
                startsAt = meeting.startsAt.toString(),
                bookId = meeting.bookId,
                status = meeting.status.name,
                rsvps = records.rsvps
                    .filter { it.meetingId == meeting.id }
                    .associate { it.memberId to it.response.name },
                createdAt = meeting.createdAt.toString(),
                updatedAt = meeting.updatedAt.toString(),
                seriesId = meeting.seriesId,
                pickerId = if (projected != null) projected.pickerId else meeting.pickerId,
                virtual = false,
                hasTime = meeting.hasTime,
            )
        }
        virtualOccurrences.forEach { (series, occurrence) ->
            meetings += Instant.parse(occurrence.startsAt.toString()) to MeetingDto(
                id = occurrence.id,
                startsAt = occurrence.startsAt.toString(),
                bookId = null,
                status = occurrence.status.name,
                rsvps = emptyMap(),
                createdAt = series.createdAt.toString(),
                updatedAt = series.updatedAt.toString(),
                seriesId = series.id,
                pickerId = occurrence.pickerId,
                virtual = true,
                hasTime = occurrence.hasTime,
            )
        }
        return MeetingsResponse(
            club = records.club.toDto(),
            members = records.members.map { MemberDto(it.id, it.name, it.membership.status.name) },
            currentMemberId = userId.orEmpty(),
            meetings = meetings
                .sortedWith(compareBy({ it.first }, { it.second.id }))
                .map { it.second },
            series = records.series.map { record ->
                SeriesDto(
                    id = record.series.id,
                    dayOfWeek = record.series.dayOfWeek.name,
                    localTime = record.series.localTime.toString(),
                    timeZone = record.series.timeZone.id,
                    rotation = record.series.rotation,
                    createdAt = record.series.createdAt.toString(),
                    updatedAt = record.series.updatedAt.toString(),
                    hasTime = record.series.hasTime,
                    startDate = record.series.startDate.toString(),
                    frequency = record.series.frequency.name,
                )
            },
        )
    }

    /**
     * Starter member-owned participation for the member adding an item: tracked
     * 0% when metadata totals exist, otherwise untracked with a 0% reading
     * activity event so the item appears in Club Activity immediately. Skipped
     * when the member already has any item row for that canonical media.
     */
    private fun autoStartParticipation(
        userId: String,
        mediaId: String,
        progress: Progress?,
        now: Instant,
    ): Participation? {
        if (store.loadMemberItems(userId).any { it.media.mediaId == mediaId }) return null
        return ReadingActivity.record(
            participation = Participation(progress = progress ?: Progress.Untracked),
            at = now,
        )
    }

    private fun writeParticipation(
        records: ClubRecords,
        clubId: String,
        bookId: String,
        mediaId: String,
        memberId: String,
        expectedVersion: Int,
        share: ItemShare,
        participation: Participation,
        userId: String,
        recordWriteAt: Instant? = null,
        notificationKind: NotificationKind? = null,
    ): ApiResponse = try {
        val writeAt = recordWriteAt ?: Instant.now(clock)
        val notificationExtras = if (notificationKind != null) {
            notificationWrites(records, memberId, notificationKind, bookId = bookId)
        } else {
            NotificationWrites()
        }
        store.updateParticipation(
            clubId = clubId,
            bookId = bookId,
            mediaId = mediaId,
            memberId = memberId,
            expectedVersion = expectedVersion,
            participation = participation,
            share = share,
            recordWriteAt = writeAt,
            notificationWrites = notificationExtras,
        )
        ok(encodeSnapshot(loadClubOrThrow(clubId), userId))
    } catch (e: VersionConflictException) {
        error(409, "Participation changed concurrently; reload and retry")
    } catch (e: MemberDataConflictException) {
        error(409, "Member data changed concurrently; reload and retry")
    }

    private fun loadClubOrThrow(clubId: String): ClubRecords =
        store.loadClub(clubId) ?: error("Club $clubId disappeared during request")

    private fun encodeSnapshot(records: ClubRecords, userId: String): String =
        json.encodeToString(LibraryResponse.serializer(), libraryResponse(records, userId))

    /**
     * Active club questions in presentation order: the projected built-in
     * default first unless its tombstone row exists, then stored non-archived
     * custom questions ordered by createdAt then id.
     */
    private fun activeClubQuestions(records: ClubRecords): List<Question> {
        val defaultDeleted = records.questions.any {
            it.id == Questions.DEFAULT_QUESTION_ID && it.archivedAt != null
        }
        val stored = records.questions
            .filter { !it.default && it.archivedAt == null }
            .sortedWith(compareBy({ it.createdAt }, { it.id }))
        return (if (defaultDeleted) emptyList() else listOf(Questions.defaultQuestion)) + stored
    }

    private fun activeQuestion(records: ClubRecords, questionId: String): Question? =
        activeClubQuestions(records).firstOrNull { it.id == questionId }

    private fun libraryResponse(records: ClubRecords, userId: String?): LibraryResponse {
        val memberships = records.members.associate { it.id to it.membership }
        val clubQuestions = activeClubQuestions(records)
        return LibraryResponse(
            club = records.club.toDto(),
            members = records.members.map { MemberDto(it.id, it.name, it.membership.status.name) },
            currentMemberId = userId.orEmpty(),
            books = records.books.map { book ->
                val allowedQuestionIds = Questions.applicable(
                    clubQuestions,
                    book.id,
                    book.mediaType,
                )
                    .map { it.id }
                    .toSet()
                BookDto(
                    id = book.id,
                    mediaId = book.mediaId,
                    title = book.title,
                    authors = book.authors,
                    totalPages = book.totalPages,
                    totalChapters = book.totalChapters,
                    chapterStartPages = book.chapterStartPages,
                    audioSeconds = book.audioSeconds,
                    coverUrl = book.coverUrl,
                    releaseYear = book.releaseYear,
                    mediaType = book.mediaType.name,
                    overview = book.overview,
                    genres = Genres.normalize(book.genres),
                    totalSeasons = book.totalSeasons,
                    totalEpisodes = book.totalEpisodes,
                    seasonEpisodeCounts = book.seasonEpisodeCounts,
                    providerRating = book.providerRating,
                    providerRatingCount = book.providerRatingCount,
                    createdAt = book.createdAt.toString(),
                    participation = records.participations
                        .filter { it.bookId == book.id }
                        .filter { record ->
                            val membership = memberships[record.memberId] ?: Membership()
                            if (userId != null && record.memberId == userId) {
                                Access.ownerCanRead(membership, record.share)
                            } else {
                                Access.clubCanRead(membership, record.share)
                            }
                        }
                        .associate { record ->
                            val visible = record.participation.copy(
                                answers = record.participation.answers.filterKeys {
                                    it in allowedQuestionIds
                                },
                            )
                            record.memberId to visible.toDto(
                                hidden = userId?.let { viewerId ->
                                    ItemVisibility.hiddenForViewer(
                                        participation = visible,
                                        ownerId = record.memberId,
                                        viewerId = viewerId,
                                    )
                                },
                            )
                        },
                )
            },
            questions = clubQuestions.map { it.toDto() },
        )
    }

    private fun publicClubResponse(records: ClubRecords): PublicClubResponse {
        val library = libraryResponse(records, userId = null)
        val meetings = meetingsResponse(records, userId = null)
        return PublicClubResponse(
            club = library.club,
            members = library.members,
            books = library.books,
            questions = library.questions,
            meetings = meetings.meetings,
            series = meetings.series,
        )
    }

    private fun Question.toDto(): QuestionDto = QuestionDto(
        id = id,
        prompt = prompt,
        scope = scope.name,
        bookId = bookId,
        mediaType = mediaType?.name,
        createdBy = createdBy,
        createdAt = createdAt.toString(),
        updatedAt = updatedAt.toString(),
        archivedAt = archivedAt?.toString(),
        default = default,
    )

    private fun Participation.toDto(hidden: Boolean?): ParticipationDto = ParticipationDto(
        progress = when (val p = progress) {
            Progress.Untracked -> null
            is Progress.Tracked -> ProgressDto(p.method.name, current = p.current, total = p.total)
            is Progress.SeasonEpisode -> ProgressDto(
                method = ProgressMethod.SEASON_EPISODE.name,
                currentSeason = p.currentSeason,
                currentEpisode = p.currentEpisode,
                totalSeasons = p.totalSeasons,
                totalEpisodes = p.totalEpisodes,
                seasonEpisodeCounts = p.seasonEpisodeCounts,
            )
        },
        completed = completed,
        completedAt = completedAt?.toString(),
        lastReadingActivityAt = lastReadingActivityAt?.toString(),
        rating = rating?.value,
        liked = liked,
        answers = answers,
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
        data class UpdateClubPrivacy(val clubId: String) : Route
        data class UpdateClubPermissions(val clubId: String) : Route
        data class TransferOwner(val clubId: String) : Route
        data class GetPublicInvite(val code: String) : Route
        data class ListJoinRequests(val clubId: String) : Route
        data class ApproveJoinRequest(val clubId: String, val userId: String) : Route
        data class RejectJoinRequest(val clubId: String, val userId: String) : Route
        data object ListNotifications : Route
        data object GetNotificationPreferences : Route
        data object UpdateNotificationPreferences : Route
        data class MarkNotificationRead(val notificationId: String) : Route
        data object MarkAllNotificationsRead : Route
        data object MarkItemNotificationsRead : Route
        data object RegisterDeviceToken : Route
        data object UnregisterDeviceToken : Route
        data object GetPersonalLibrary : Route
        data class RevokePersonalItem(val mediaId: String) : Route
        data class SharePersonalItem(val mediaId: String) : Route
        data object ClearPersonalData : Route
        data object AddPersonalBook : Route
        data object AddPersonalMedia : Route
        data class UpdatePersonalProgress(val mediaId: String) : Route
        data class CompletePersonalItem(val mediaId: String) : Route
        data class UpdatePersonalRating(val mediaId: String) : Route
        data class SetPersonalLiked(val mediaId: String) : Route
        data class SetPersonalHidden(val mediaId: String) : Route
        data class SetPersonalSkipped(val mediaId: String) : Route
        data class GetLibrary(val clubId: String) : Route
        data object SearchBooks : Route
        data object SearchMedia : Route
        data class AddBook(val clubId: String) : Route
        data class AddMedia(val clubId: String) : Route
        data class UpdateProgress(val clubId: String, val bookId: String) : Route
        data class Complete(val clubId: String, val bookId: String) : Route
        data class CompleteBeforeJoining(val clubId: String, val bookId: String) : Route
        data class DeleteUntouchedItem(val clubId: String, val bookId: String) : Route
        data class UpdateRating(val clubId: String, val bookId: String) : Route
        data class SetLiked(val clubId: String, val bookId: String) : Route
        data class SetAnswer(
            val clubId: String,
            val bookId: String,
            val questionId: String,
        ) : Route
        data class SetAnswers(
            val clubId: String,
            val bookId: String,
        ) : Route
        data class CreateQuestion(val clubId: String) : Route
        data class UpdateQuestion(val clubId: String, val questionId: String) : Route
        data class SetHidden(val clubId: String, val bookId: String) : Route
        data class SetSkipped(val clubId: String, val bookId: String) : Route
        data class CreateInvite(val clubId: String) : Route
        data object JoinClub : Route
        data class LeaveClub(val clubId: String) : Route
        data class ListMeetings(val clubId: String) : Route
        data class CreateMeeting(val clubId: String) : Route
        data class UpdateMeeting(val clubId: String, val meetingId: String) : Route
        data class CancelMeeting(val clubId: String, val meetingId: String) : Route
        data class SetRsvp(val clubId: String, val meetingId: String) : Route
        data class CreateSeries(val clubId: String) : Route
        data class UpdateSeries(val clubId: String, val seriesId: String) : Route
        data class DeleteSeries(val clubId: String, val seriesId: String) : Route
        data class ListProposals(val clubId: String) : Route
        data class CreateProposal(val clubId: String) : Route
        data class ApproveProposal(val clubId: String, val proposalId: String) : Route
        data class RejectProposal(val clubId: String, val proposalId: String) : Route
        data class CancelProposal(val clubId: String, val proposalId: String) : Route

        companion object {
            fun match(method: String, segments: List<String>): Route? = when {
                method == "GET" && segments.size == 1 && segments[0] == "clubs" -> ListClubs
                method == "POST" && segments.size == 1 && segments[0] == "clubs" -> CreateClub
                method == "PUT" && segments.size == 3 && segments[0] == "clubs" &&
                    segments[2] == "privacy" -> UpdateClubPrivacy(segments[1])
                method == "PUT" && segments.size == 3 && segments[0] == "clubs" &&
                    segments[2] == "permissions" -> UpdateClubPermissions(segments[1])
                method == "PUT" && segments.size == 3 && segments[0] == "clubs" &&
                    segments[2] == "owner" -> TransferOwner(segments[1])
                method == "GET" && segments.size == 3 && segments[0] == "clubs" &&
                    segments[2] == "join-requests" -> ListJoinRequests(segments[1])
                method == "POST" && segments.size == 5 && segments[0] == "clubs" &&
                    segments[2] == "join-requests" && segments[4] == "approve" ->
                    ApproveJoinRequest(segments[1], segments[3])
                method == "POST" && segments.size == 5 && segments[0] == "clubs" &&
                    segments[2] == "join-requests" && segments[4] == "reject" ->
                    RejectJoinRequest(segments[1], segments[3])
                method == "GET" && segments.size == 3 && segments[0] == "public" &&
                    segments[1] == "invites" -> GetPublicInvite(segments[2])
                method == "GET" && segments.size == 1 && segments[0] == "notifications" ->
                    ListNotifications
                method == "GET" && segments.size == 2 && segments[0] == "notifications" &&
                    segments[1] == "preferences" -> GetNotificationPreferences
                method == "PUT" && segments.size == 2 && segments[0] == "notifications" &&
                    segments[1] == "preferences" -> UpdateNotificationPreferences
                method == "PUT" && segments.size == 3 && segments[0] == "notifications" &&
                    segments[2] == "read" -> MarkNotificationRead(segments[1])
                method == "POST" && segments.size == 2 && segments[0] == "notifications" &&
                    segments[1] == "read-all" -> MarkAllNotificationsRead
                method == "POST" && segments.size == 2 && segments[0] == "notifications" &&
                    segments[1] == "read-item" -> MarkItemNotificationsRead
                method == "POST" && segments.size == 2 && segments[0] == "notifications" &&
                    segments[1] == "device-tokens" -> RegisterDeviceToken
                method == "POST" && segments.size == 3 && segments[0] == "notifications" &&
                    segments[1] == "device-tokens" && segments[2] == "remove" ->
                    UnregisterDeviceToken
                method == "GET" && segments.size == 2 && segments[0] == "me" && segments[1] == "library" ->
                    GetPersonalLibrary
                method == "POST" && segments.size == 4 && segments[0] == "me" && segments[1] == "items" &&
                    segments[3] == "revoke" -> RevokePersonalItem(segments[2])
                method == "POST" && segments.size == 4 && segments[0] == "me" && segments[1] == "items" &&
                    segments[3] == "share" -> SharePersonalItem(segments[2])
                method == "POST" && segments.size == 2 && segments[0] == "me" && segments[1] == "clear" ->
                    ClearPersonalData
                method == "POST" && segments.size == 2 && segments[0] == "me" && segments[1] == "books" ->
                    AddPersonalBook
                method == "POST" && segments.size == 2 && segments[0] == "me" && segments[1] == "media" ->
                    AddPersonalMedia
                method == "PUT" && segments.size == 4 && segments[0] == "me" &&
                    segments[1] == "items" && segments[3] == "progress" ->
                    UpdatePersonalProgress(segments[2])
                method == "POST" && segments.size == 4 && segments[0] == "me" &&
                    segments[1] == "items" && segments[3] == "complete" ->
                    CompletePersonalItem(segments[2])
                method == "PUT" && segments.size == 4 && segments[0] == "me" &&
                    segments[1] == "items" && segments[3] == "rating" ->
                    UpdatePersonalRating(segments[2])
                method == "PUT" && segments.size == 4 && segments[0] == "me" &&
                    segments[1] == "items" && segments[3] == "liked" ->
                    SetPersonalLiked(segments[2])
                method == "PUT" && segments.size == 4 && segments[0] == "me" &&
                    segments[1] == "items" && segments[3] == "hidden" ->
                    SetPersonalHidden(segments[2])
                method == "PUT" && segments.size == 4 && segments[0] == "me" &&
                    segments[1] == "items" && segments[3] == "skipped" ->
                    SetPersonalSkipped(segments[2])
                method == "GET" && segments.size == 2 && segments[0] == "books" && segments[1] == "search" ->
                    SearchBooks
                method == "GET" && segments.size == 2 && segments[0] == "media" && segments[1] == "search" ->
                    SearchMedia
                method == "POST" && segments.size == 2 && segments[0] == "clubs" && segments[1] == "join" ->
                    JoinClub
                method == "GET" && segments.size == 3 && segments[0] == "clubs" && segments[2] == "library" ->
                    GetLibrary(segments[1])
                method == "POST" && segments.size == 3 && segments[0] == "clubs" && segments[2] == "books" ->
                    AddBook(segments[1])
                method == "POST" && segments.size == 3 && segments[0] == "clubs" && segments[2] == "media" ->
                    AddMedia(segments[1])
                method == "POST" && segments.size == 3 && segments[0] == "clubs" && segments[2] == "invites" ->
                    CreateInvite(segments[1])
                method == "POST" && segments.size == 3 && segments[0] == "clubs" && segments[2] == "leave" ->
                    LeaveClub(segments[1])
                method == "PUT" && segments.size == 5 && segments[0] == "clubs" && segments[2] == "books" &&
                    segments[4] == "progress" -> UpdateProgress(segments[1], segments[3])
                method == "POST" && segments.size == 5 && segments[0] == "clubs" && segments[2] == "books" &&
                    segments[4] == "complete" -> Complete(segments[1], segments[3])
                method == "POST" && segments.size == 5 && segments[0] == "clubs" && segments[2] == "books" &&
                    segments[4] == "complete-before-joining" ->
                    CompleteBeforeJoining(segments[1], segments[3])
                method == "DELETE" && segments.size == 4 && segments[0] == "clubs" &&
                    segments[2] == "books" -> DeleteUntouchedItem(segments[1], segments[3])
                method == "PUT" && segments.size == 5 && segments[0] == "clubs" && segments[2] == "books" &&
                    segments[4] == "rating" -> UpdateRating(segments[1], segments[3])
                method == "PUT" && segments.size == 5 && segments[0] == "clubs" && segments[2] == "books" &&
                    segments[4] == "liked" -> SetLiked(segments[1], segments[3])
                method == "PUT" && segments.size == 5 && segments[0] == "clubs" && segments[2] == "books" &&
                    segments[4] == "answers" -> SetAnswers(segments[1], segments[3])
                method == "PUT" && segments.size == 6 && segments[0] == "clubs" && segments[2] == "books" &&
                    segments[4] == "answers" -> SetAnswer(segments[1], segments[3], segments[5])
                method == "POST" && segments.size == 3 && segments[0] == "clubs" && segments[2] == "questions" ->
                    CreateQuestion(segments[1])
                method == "PUT" && segments.size == 4 && segments[0] == "clubs" && segments[2] == "questions" ->
                    UpdateQuestion(segments[1], segments[3])
                method == "PUT" && segments.size == 5 && segments[0] == "clubs" && segments[2] == "books" &&
                    segments[4] == "hidden" -> SetHidden(segments[1], segments[3])
                method == "PUT" && segments.size == 5 && segments[0] == "clubs" && segments[2] == "books" &&
                    segments[4] == "skipped" -> SetSkipped(segments[1], segments[3])
                method == "GET" && segments.size == 3 && segments[0] == "clubs" && segments[2] == "meetings" ->
                    ListMeetings(segments[1])
                method == "POST" && segments.size == 3 && segments[0] == "clubs" && segments[2] == "meetings" ->
                    CreateMeeting(segments[1])
                method == "PUT" && segments.size == 4 && segments[0] == "clubs" && segments[2] == "meetings" ->
                    UpdateMeeting(segments[1], segments[3])
                method == "POST" && segments.size == 5 && segments[0] == "clubs" && segments[2] == "meetings" &&
                    segments[4] == "cancel" -> CancelMeeting(segments[1], segments[3])
                method == "PUT" && segments.size == 5 && segments[0] == "clubs" && segments[2] == "meetings" &&
                    segments[4] == "rsvp" -> SetRsvp(segments[1], segments[3])
                method == "POST" && segments.size == 3 && segments[0] == "clubs" && segments[2] == "series" ->
                    CreateSeries(segments[1])
                method == "PUT" && segments.size == 4 && segments[0] == "clubs" && segments[2] == "series" ->
                    UpdateSeries(segments[1], segments[3])
                method == "DELETE" && segments.size == 4 && segments[0] == "clubs" && segments[2] == "series" ->
                    DeleteSeries(segments[1], segments[3])
                method == "GET" && segments.size == 3 && segments[0] == "clubs" && segments[2] == "proposals" ->
                    ListProposals(segments[1])
                method == "POST" && segments.size == 3 && segments[0] == "clubs" && segments[2] == "proposals" ->
                    CreateProposal(segments[1])
                method == "POST" && segments.size == 5 && segments[0] == "clubs" &&
                    segments[2] == "proposals" && segments[4] == "approve" ->
                    ApproveProposal(segments[1], segments[3])
                method == "POST" && segments.size == 5 && segments[0] == "clubs" &&
                    segments[2] == "proposals" && segments[4] == "reject" ->
                    RejectProposal(segments[1], segments[3])
                method == "POST" && segments.size == 5 && segments[0] == "clubs" && segments[2] == "proposals" &&
                    segments[4] == "cancel" -> CancelProposal(segments[1], segments[3])
                else -> null
            }
        }
    }

    companion object {
        private const val MAX_INVITE_ATTEMPTS = 5
        private const val MAX_TRANSACTION_ITEMS = 100
        private const val MAX_ATOMIC_NOTIFICATION_RECIPIENTS = 35
        private const val MAX_FANOUT_RECIPIENTS_PER_EVENT = 500
        private val MEETING_RETENTION: Duration = Duration.ofDays(7)
        private val MAX_MEETING_RANGE: Duration = Duration.ofDays(366)
        private val MAX_MEETING_LOOKAHEAD: Duration = Duration.ofDays(3650)

        @Deprecated("Use DevIdentity.HEADER_USER_ID", ReplaceWith("DevIdentity.HEADER_USER_ID"))
        const val HEADER_USER_ID = DevIdentity.HEADER_USER_ID
    }
}
