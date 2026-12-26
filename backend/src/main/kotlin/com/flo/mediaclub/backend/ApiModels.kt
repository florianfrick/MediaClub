package com.flo.mediaclub.backend

import kotlinx.serialization.Serializable

@Serializable
data class ClubPermissionsDto(
    val deleteItem: String = "PROPOSE",
    val deleteQuestion: String = "PROPOSE",
    val deleteSeries: String = "PROPOSE",
    val kickMember: String = "PROPOSE",
    val revokeMemberData: String = "PROPOSE",
    val deleteClub: String = "PROPOSE",
    val linkPermission: String = "REQUEST",
)

@Serializable
data class ClubDto(
    val id: String,
    val name: String,
    val privacy: String,
    val ownerId: String = "",
    val permissions: ClubPermissionsDto = ClubPermissionsDto(),
)

@Serializable
data class ClubsResponse(
    val clubs: List<ClubDto>,
)

@Serializable
data class CreateClubRequest(
    val name: String? = null,
    val memberName: String? = null,
    val privacy: String? = null,
)

@Serializable
data class UpdateClubPrivacyRequest(
    val privacy: String? = null,
)

@Serializable
data class UpdateClubPermissionsRequest(
    val deleteItem: String? = null,
    val deleteQuestion: String? = null,
    val deleteSeries: String? = null,
    val kickMember: String? = null,
    val revokeMemberData: String? = null,
    val deleteClub: String? = null,
    val linkPermission: String? = null,
)

@Serializable
data class TransferOwnerRequest(
    val ownerId: String? = null,
)

@Serializable
data class MemberDto(
    val id: String,
    val name: String,
    /** Membership status: ACTIVE, LEFT, or KICKED. */
    val status: String = "ACTIVE",
)

@Serializable
data class ProgressDto(
    val method: String,
    val current: Int? = null,
    val total: Int? = null,
    val currentSeason: Int? = null,
    val currentEpisode: Int? = null,
    val totalSeasons: Int? = null,
    val totalEpisodes: Int? = null,
    val seasonEpisodeCounts: List<Int>? = null,
)

@Serializable
data class ParticipationDto(
    val progress: ProgressDto? = null,
    val completed: Boolean,
    /** ISO-8601 instant of the single current completion; null when incomplete or completed before joining. */
    val completedAt: String? = null,
    /** Latest progress/completion action; null when none or completed before joining. */
    val lastReadingActivityAt: String? = null,
    val rating: Double? = null,
    /** Binary heart flag: true = liked, false = default neutral. */
    val liked: Boolean = false,
    /** Answers keyed by question id; legacy participation rows have an empty map. */
    val answers: Map<String, String> = emptyMap(),
    /** Present only for the caller's own participation; null for other members. */
    val hidden: Boolean? = null,
    val skipped: Boolean = false,
)

@Serializable
data class QuestionDto(
    val id: String,
    val prompt: String,
    val scope: String,
    val bookId: String? = null,
    val mediaType: String? = null,
    val createdBy: String,
    val createdAt: String,
    val updatedAt: String,
    val archivedAt: String? = null,
    val default: Boolean = false,
)

@Serializable
data class BookDto(
    val id: String,
    /** Canonical shared-catalogue id (`hardcover:<id>`, `tmdb_movie:<id>`, `tmdb_tv:<id>`). */
    val mediaId: String? = null,
    val title: String,
    val authors: List<String>,
    val totalPages: Int? = null,
    val totalChapters: Int? = null,
    /** Optional 1-based start page per chapter (books); empty when not provided. */
    val chapterStartPages: List<Int> = emptyList(),
    val audioSeconds: Int? = null,
    val coverUrl: String? = null,
    val releaseYear: Int? = null,
    /** BOOK, MOVIE, or TV. */
    val mediaType: String = "BOOK",
    /** Description/overview from the metadata provider (TMDB overview or Hardcover description). */
    val overview: String? = null,
    /** Genre labels from the metadata provider; legacy rows may be empty. */
    val genres: List<String> = emptyList(),
    /** TMDB TV metadata: total seasons/episodes and episodes per season (season 1 first). */
    val totalSeasons: Int? = null,
    val totalEpisodes: Int? = null,
    val seasonEpisodeCounts: List<Int>? = null,
    /** Provider overall rating normalized to 0.0-10.0, rounded to one decimal. */
    val providerRating: Double? = null,
    val providerRatingCount: Int? = null,
    /** Club item creation instant; fallback for Archive recent-activity sorting. */
    val createdAt: String,
    val participation: Map<String, ParticipationDto>,
)

@Serializable
data class BookSearchResultDto(
    val hardcoverId: String,
    val title: String,
    val authors: List<String>,
    val totalPages: Int? = null,
    val audioSeconds: Int? = null,
    val coverUrl: String? = null,
    val releaseYear: Int? = null,
    /** Provider overall rating normalized to 0.0-10.0, or null when unavailable. */
    val providerRating: Double? = null,
    val providerRatingCount: Int? = null,
)

@Serializable
data class BookSearchResponse(
    val results: List<BookSearchResultDto>,
)

@Serializable
data class MediaSearchResultDto(
    val tmdbId: String,
    val mediaType: String,
    val title: String,
    val overview: String? = null,
    val coverUrl: String? = null,
    val releaseYear: Int? = null,
    /** Provider overall rating normalized to 0.0-10.0, or null when unavailable. */
    val providerRating: Double? = null,
    val providerRatingCount: Int? = null,
)

@Serializable
data class MediaSearchResponse(
    val results: List<MediaSearchResultDto>,
)

@Serializable
data class AddMediaRequest(
    val mediaType: String? = null,
    val tmdbId: String? = null,
)

@Serializable
data class LibraryResponse(
    val club: ClubDto,
    val members: List<MemberDto>,
    val currentMemberId: String,
    val books: List<BookDto>,
    /** Default question first, then stored non-archived questions. */
    val questions: List<QuestionDto> = emptyList(),
)

@Serializable
data class PublicClubResponse(
    val club: ClubDto,
    val members: List<MemberDto>,
    val books: List<BookDto>,
    val questions: List<QuestionDto> = emptyList(),
    val meetings: List<MeetingDto> = emptyList(),
    val series: List<SeriesDto> = emptyList(),
)

@Serializable
data class PersonalItemDto(
    val mediaId: String,
    val title: String,
    val authors: List<String>,
    val totalPages: Int? = null,
    val totalChapters: Int? = null,
    val chapterStartPages: List<Int> = emptyList(),
    val audioSeconds: Int? = null,
    val coverUrl: String? = null,
    val releaseYear: Int? = null,
    val mediaType: String = "BOOK",
    val overview: String? = null,
    val genres: List<String> = emptyList(),
    val totalSeasons: Int? = null,
    val totalEpisodes: Int? = null,
    val seasonEpisodeCounts: List<Int>? = null,
    /** Provider overall rating normalized to 0.0-10.0, or null when unavailable. */
    val providerRating: Double? = null,
    val providerRatingCount: Int? = null,
    /** When the member first added/started this item; fallback for personal archive recency. */
    val createdAt: String? = null,
    val participation: ParticipationDto,
    /** Set when the member revoked this item from the club view only. */
    val clubRevokedAt: String? = null,
)

@Serializable
data class PersonalLibraryResponse(
    val currentMemberId: String,
    val items: List<PersonalItemDto>,
)

@Serializable
data class RevokeItemRequest(
    val scope: String? = null,
)

@Serializable
data class ClearDataRequest(
    val scope: String? = null,
)

@Serializable
data class MeetingDto(
    val id: String,
    val startsAt: String,
    val bookId: String? = null,
    val status: String,
    /** Per-member RSVP states, keyed by member id; absent means no response. */
    val rsvps: Map<String, String> = emptyMap(),
    val createdAt: String,
    val updatedAt: String,
    val seriesId: String? = null,
    /** Member whose turn it is to pick the media for this occurrence. */
    val pickerId: String? = null,
    /** True for a projected occurrence that has no stored row yet. */
    val virtual: Boolean = false,
    /** False for a date-only meeting. */
    val hasTime: Boolean = true,
)

@Serializable
data class SeriesDto(
    val id: String,
    val dayOfWeek: String,
    val localTime: String,
    val timeZone: String,
    val rotation: List<String>,
    val createdAt: String,
    val updatedAt: String,
    /** False for a date-only regular meeting. */
    val hasTime: Boolean = true,
    /** Local start date (YYYY-MM-DD) in the series timezone; no occurrence before it. */
    val startDate: String,
    /** WEEKLY or MONTHLY (on the start date's ordinal weekday). */
    val frequency: String = "WEEKLY",
)

@Serializable
data class MeetingsResponse(
    val club: ClubDto,
    val members: List<MemberDto>,
    val currentMemberId: String,
    val meetings: List<MeetingDto>,
    val series: List<SeriesDto> = emptyList(),
)

@Serializable
data class CreateMeetingRequest(
    val startsAt: String? = null,
    val bookId: String? = null,
    val hasTime: Boolean = true,
)

@Serializable
data class UpdateMeetingRequest(
    val startsAt: String? = null,
    val bookId: String? = null,
    /** Omitted/null keeps the meeting's current hasTime. */
    val hasTime: Boolean? = null,
)

@Serializable
data class CreateSeriesRequest(
    /** Legacy clients may send dayOfWeek instead of startDate. */
    val dayOfWeek: String? = null,
    val startDate: String? = null,
    val frequency: String? = null,
    val localTime: String? = null,
    val timeZone: String? = null,
    val rotation: List<String>? = null,
    val hasTime: Boolean = true,
)

@Serializable
data class UpdateSeriesRequest(
    val dayOfWeek: String? = null,
    val startDate: String? = null,
    val frequency: String? = null,
    val localTime: String? = null,
    val rotation: List<String>? = null,
    val hasTime: Boolean? = null,
)

@Serializable
data class AddBookRequest(
    val hardcoverId: String? = null,
    val totalChapters: Int? = null,
)

@Serializable
data class ProgressRequest(
    val method: String? = null,
    val current: Int? = null,
    val total: Int? = null,
    val currentSeason: Int? = null,
    val currentEpisode: Int? = null,
    val totalSeasons: Int? = null,
    val totalEpisodes: Int? = null,
    val seasonEpisodeCounts: List<Int>? = null,
)

@Serializable
data class HiddenRequest(
    val hidden: Boolean? = null,
)

@Serializable
data class SkippedRequest(
    val skipped: Boolean? = null,
)

@Serializable
data class CreateQuestionRequest(
    val prompt: String? = null,
    val scope: String? = null,
    val bookId: String? = null,
    val mediaType: String? = null,
)

@Serializable
data class InviteRequest(
    val kind: String? = null,
    val memberName: String? = null,
)

@Serializable
data class InviteResponse(
    val code: String,
    val link: String,
    val expiresAt: String,
    val kind: String = "REQUEST",
)

@Serializable
data class JoinClubRequest(
    val code: String? = null,
    val memberName: String? = null,
)

@Serializable
data class JoinClubResponse(
    val status: String,
    val club: ClubDto? = null,
)

@Serializable
data class JoinRequestDto(
    val userId: String,
    val name: String,
    val requestedAt: String,
)

@Serializable
data class JoinRequestsResponse(
    val requests: List<JoinRequestDto>,
)

@Serializable
data class LeaveRequest(
    val newOwnerId: String? = null,
)

@Serializable
data class LeaveResponse(
    val clubId: String,
    val status: String,
)

@Serializable
data class ProposalDto(
    val id: String,
    val kind: String,
    val bookId: String? = null,
    val questionId: String? = null,
    val targetId: String? = null,
    val outcome: String,
    val decidedBy: String? = null,
    val createdBy: String,
    val createdAt: String,
    val updatedAt: String,
)

@Serializable
data class ProposalsResponse(
    val club: ClubDto,
    val members: List<MemberDto>,
    val currentMemberId: String,
    val proposals: List<ProposalDto>,
)

@Serializable
data class CreateProposalRequest(
    val kind: String? = null,
    val bookId: String? = null,
    val targetId: String? = null,
    val questionId: String? = null,
)

@Serializable
data class NotificationDto(
    val id: String,
    val clubId: String,
    val clubName: String,
    val kind: String,
    val actorId: String,
    val actorName: String,
    val bookId: String? = null,
    val bookTitle: String? = null,
    val meetingId: String? = null,
    val meetingStartsAt: String? = null,
    /** False when the linked meeting is date-only; null when unknown/no meeting. */
    val meetingHasTime: Boolean? = null,
    /** Series timezone for a date-only regular occurrence, else null. */
    val meetingTimeZone: String? = null,
    val createdAt: String,
    val read: Boolean,
)

@Serializable
data class NotificationsResponse(
    val notifications: List<NotificationDto>,
    val unreadCount: Int,
)

@Serializable
data class ReadItemNotificationsRequest(
    val clubId: String? = null,
    val bookId: String? = null,
)

@Serializable
data class NotificationPreferencesDto(
    val enabledKinds: List<String>,
)

@Serializable
data class UpdateNotificationPreferencesRequest(
    val enabledKinds: List<String>? = null,
)

@Serializable
data class DeviceTokenRequest(
    val fid: String? = null,
    val platform: String? = "ANDROID",
)

@Serializable
data class DeviceTokenResponse(
    val registered: Boolean,
)

@Serializable
data class ErrorResponse(
    val error: String,
)
