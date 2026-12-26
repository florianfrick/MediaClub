package com.flo.mediaclub.data

import com.flo.mediaclub.domain.ClubPermissions
import com.flo.mediaclub.domain.InviteKind
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.MeetingStatus
import com.flo.mediaclub.domain.Outcome
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import com.flo.mediaclub.domain.ProposalKind
import com.flo.mediaclub.domain.Rsvp
import com.flo.mediaclub.domain.SeriesFrequency
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

data class Member(
    val id: String,
    val name: String,
    /** Membership status: ACTIVE, LEFT, or KICKED. */
    val status: String = "ACTIVE",
) {
    val isFormer: Boolean get() = status != "ACTIVE"
}

/** A club the current user belongs to, as returned by `GET /clubs` and `POST /clubs`. */
data class Club(
    val id: String,
    val name: String,
    val privacy: String = "PRIVATE",
    val ownerId: String = "",
    val permissions: ClubPermissions = ClubPermissions(),
)

/** A freshly created invite/request code and deep link for a club. */
data class InviteInfo(
    val code: String,
    val link: String,
    val expiresAt: String,
    val kind: InviteKind = InviteKind.REQUEST,
)

enum class JoinStatus { JOINED, REQUESTED, PENDING }

data class JoinResult(
    val status: JoinStatus,
    val club: Club? = null,
)

data class ClubJoinRequest(
    val userId: String,
    val name: String,
    val requestedAt: Instant,
)

/**
 * One book in the club library. The book is club-owned; [participation] is
 * member-owned and keyed by member id. A missing entry means that member has
 * not tracked the book. [createdAt] is the fallback recency value for Archive
 * sorting when no member has reading activity yet.
 */
data class ClubBook(
    val id: String,
    /** Canonical media id shared by every club item for the same title. */
    val mediaId: String = "",
    val title: String,
    val authors: List<String>,
    val totalPages: Int?,
    val totalChapters: Int?,
    /** Optional 1-based page start per chapter, for pages/chapters translation. */
    val chapterStartPages: List<Int> = emptyList(),
    val audioSeconds: Int? = null,
    val coverUrl: String? = null,
    val releaseYear: Int? = null,
    val createdAt: Instant = Instant.EPOCH,
    val participation: Map<String, Participation> = emptyMap(),
    val mediaType: MediaType = MediaType.BOOK,
    val overview: String? = null,
    val genres: List<String> = emptyList(),
    val totalSeasons: Int? = null,
    val totalEpisodes: Int? = null,
    val seasonEpisodeCounts: List<Int>? = null,
    /** Provider overall rating normalized to 0.0-10.0, or null when unavailable. */
    val providerRating: Double? = null,
    val providerRatingCount: Int? = null,
) {
    fun participationOf(memberId: String): Participation =
        participation[memberId] ?: Participation()

    /** The book's own total for [method], used as a default in the UI. */
    fun defaultTotal(method: ProgressMethod): Int? = when (method) {
        ProgressMethod.PAGES -> totalPages
        ProgressMethod.CHAPTERS -> totalChapters
        ProgressMethod.AUDIO_POSITION -> audioSeconds
        ProgressMethod.WATCHED -> 1
        ProgressMethod.SEASON_EPISODE -> null
    }

    /** TV totals from TMDB metadata, falling back to uniform counts when only totals exist. */
    fun defaultSeasonEpisodeCounts(): List<Int>? {
        seasonEpisodeCounts
            ?.takeIf { counts -> counts.isNotEmpty() && counts.all { it > 0 } }
            ?.let { return it }
        val seasons = totalSeasons ?: return null
        val episodes = totalEpisodes ?: return null
        return runCatching { Progress.SeasonEpisode.countsFor(seasons, episodes) }.getOrNull()
    }
}

/**
 * One member-owned item from `GET /me/library`. Unlike [ClubBook] this is not
 * club-scoped: [mediaId] is the canonical id shared by every club that has the
 * title, and [participation] is the owner's single copy of the data.
 */
data class PersonalItem(
    val mediaId: String,
    val title: String,
    val authors: List<String> = emptyList(),
    val totalPages: Int? = null,
    val totalChapters: Int? = null,
    val chapterStartPages: List<Int> = emptyList(),
    val audioSeconds: Int? = null,
    val coverUrl: String? = null,
    val releaseYear: Int? = null,
    val mediaType: MediaType = MediaType.BOOK,
    val overview: String? = null,
    val genres: List<String> = emptyList(),
    val totalSeasons: Int? = null,
    val totalEpisodes: Int? = null,
    val seasonEpisodeCounts: List<Int>? = null,
    val participation: Participation = Participation(),
    /** Set when the member revoked this item from the club view only. */
    val clubRevokedAt: Instant? = null,
    /** Provider overall rating normalized to 0.0-10.0, or null when unavailable. */
    val providerRating: Double? = null,
    val providerRatingCount: Int? = null,
    /** When the member first added/started this item; fallback for personal archive recency. */
    val createdAt: Instant? = null,
)

/** One Hardcover search candidate returned by `GET /books/search`. */
data class BookCandidate(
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

/** One TMDB search candidate returned by `GET /media/search`. */
data class MediaCandidate(
    val tmdbId: String,
    val mediaType: MediaType,
    val title: String,
    val overview: String? = null,
    val coverUrl: String? = null,
    val releaseYear: Int? = null,
    val genres: List<String> = emptyList(),
    val totalSeasons: Int? = null,
    val totalEpisodes: Int? = null,
    val seasonEpisodeCounts: List<Int>? = null,
    /** Provider overall rating normalized to 0.0-10.0, or null when unavailable. */
    val providerRating: Double? = null,
    val providerRatingCount: Int? = null,
)

/**
 * One club-owned meeting or projected series occurrence. [startsAt] is stored
 * in UTC and displayed in the device's local timezone. [rsvps] maps member id
 * to YES/NO; a missing entry means that member has not responded. A series
 * occurrence carries [seriesId], the assigned [pickerId], and [virtual] = true
 * while it is only projected (no stored row yet); the first member change
 * (RSVP, linked media, date, cancel) materializes it. Responding NO to a series
 * occurrence also skips that member for its picker turn.
 */
data class ClubMeeting(
    val id: String,
    val startsAt: Instant,
    val bookId: String? = null,
    val status: MeetingStatus = MeetingStatus.ACTIVE,
    val rsvps: Map<String, Rsvp> = emptyMap(),
    val seriesId: String? = null,
    val pickerId: String? = null,
    val virtual: Boolean = false,
    /** Series slot overridden by a stored occurrence (in-memory repository only). */
    val occurrenceSlot: Instant? = null,
    /** False for a date-only meeting (stored at 00:00 UTC; series at 00:00 local). */
    val hasTime: Boolean = true,
) {
    fun rsvpOf(memberId: String): Rsvp? = rsvps[memberId]
}

/** An open-ended recurring meeting series (weekly or monthly) with an ordered picker rotation. */
data class ClubSeries(
    val id: String,
    val dayOfWeek: DayOfWeek,
    val localTime: LocalTime,
    val timeZone: String,
    val rotation: List<String>,
    val hasTime: Boolean = true,
    val startDate: LocalDate,
    val frequency: SeriesFrequency = SeriesFrequency.WEEKLY,
)

/**
 * A destructive club action awaiting owner approval or already decided.
 * [bookId] is set for `DELETE_ITEM`; [questionId] is set for `DELETE_QUESTION`;
 * [targetId] is the member for `KICK_MEMBER` and `REVOKE_MEMBER_DATA`.
 */
data class ClubProposal(
    val id: String,
    val kind: ProposalKind,
    val bookId: String? = null,
    val questionId: String? = null,
    val targetId: String? = null,
    val outcome: Outcome = Outcome.PENDING,
    val decidedBy: String? = null,
    val createdBy: String = "",
    val createdAt: String = "",
    val updatedAt: String = "",
)
