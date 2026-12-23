package com.flo.mediaclub.data

import com.flo.mediaclub.domain.ActionPermission
import com.flo.mediaclub.domain.ClubPermissions
import com.flo.mediaclub.domain.InviteKind
import com.flo.mediaclub.domain.ItemActivity
import com.flo.mediaclub.domain.LinkPermission
import com.flo.mediaclub.domain.MeetingStatus
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.Outcome
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import com.flo.mediaclub.domain.ProposalKind
import com.flo.mediaclub.domain.Question
import com.flo.mediaclub.domain.QuestionScope
import com.flo.mediaclub.domain.Rating
import com.flo.mediaclub.domain.Rsvp
import com.flo.mediaclub.domain.SeriesFrequency
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

internal data class LibrarySnapshot(
    val club: Club,
    val members: List<Member>,
    val currentMemberId: String,
    val books: List<ClubBook>,
    val questions: List<Question>,
)

internal data class MeetingsSnapshot(
    val members: List<Member>,
    val currentMemberId: String,
    val meetings: List<ClubMeeting>,
    val series: List<ClubSeries>,
)

internal data class ProposalsSnapshot(
    val members: List<Member>,
    val currentMemberId: String,
    val proposals: List<ClubProposal>,
)

internal fun parseClubJson(item: JSONObject): Club = Club(
    id = item.getString("id"),
    name = item.getString("name"),
    privacy = item.optString("privacy").ifBlank { "PRIVATE" },
    ownerId = item.optString("ownerId"),
    permissions = parseClubPermissions(item.optJSONObject("permissions")),
)

internal fun parseClubPermissions(item: JSONObject?): ClubPermissions {
    fun action(name: String, fallback: ActionPermission): ActionPermission =
        item?.optString(name)?.let { raw ->
            runCatching { ActionPermission.valueOf(raw) }.getOrNull()
        } ?: fallback
    val link = item?.optString("linkPermission")?.let { raw ->
        runCatching { LinkPermission.valueOf(raw) }.getOrNull()
    } ?: LinkPermission.REQUEST
    return ClubPermissions(
        deleteItem = action("deleteItem", ActionPermission.PROPOSE),
        deleteQuestion = action("deleteQuestion", ActionPermission.PROPOSE),
        deleteSeries = action("deleteSeries", ActionPermission.PROPOSE),
        kickMember = action("kickMember", ActionPermission.PROPOSE),
        revokeMemberData = action("revokeMemberData", ActionPermission.PROPOSE),
        deleteClub = action("deleteClub", ActionPermission.PROPOSE),
        linkPermission = link,
    )
}

internal fun parseInviteKind(raw: String?): InviteKind =
    raw?.let { runCatching { InviteKind.valueOf(it) }.getOrNull() } ?: InviteKind.REQUEST

internal fun encodeClubJson(club: Club): JSONObject {
    val permissions = JSONObject()
        .put("deleteItem", club.permissions.deleteItem.name)
        .put("deleteQuestion", club.permissions.deleteQuestion.name)
        .put("deleteSeries", club.permissions.deleteSeries.name)
        .put("kickMember", club.permissions.kickMember.name)
        .put("revokeMemberData", club.permissions.revokeMemberData.name)
        .put("deleteClub", club.permissions.deleteClub.name)
        .put("linkPermission", club.permissions.linkPermission.name)
    return JSONObject()
        .put("id", club.id)
        .put("name", club.name)
        .put("privacy", club.privacy)
        .put("ownerId", club.ownerId)
        .put("permissions", permissions)
}

/** Serializes the clubs list in the `GET /clubs` response shape for local cache write-through. */
internal fun encodeClubsJson(clubs: List<Club>): String {
    val array = JSONArray()
    clubs.forEach { array.put(encodeClubJson(it)) }
    return JSONObject().put("clubs", array).toString()
}

/** Rewrites one club entry in cached `GET /clubs` JSON; null when the club is absent. */
internal fun replaceClubInClubsJson(text: String, club: Club): String? {
    val root = JSONObject(text)
    val array = root.optJSONArray("clubs") ?: return null
    val updated = JSONArray()
    var changed = false
    for (index in 0 until array.length()) {
        val item = array.getJSONObject(index)
        if (item.optString("id") == club.id) {
            updated.put(encodeClubJson(club))
            changed = true
        } else {
            updated.put(item)
        }
    }
    return if (changed) root.put("clubs", updated).toString() else null
}

/** Removes one club entry from cached `GET /clubs` JSON; null when the club is absent. */
internal fun removeClubFromClubsJson(text: String, clubId: String): String? {
    val root = JSONObject(text)
    val array = root.optJSONArray("clubs") ?: return null
    val updated = JSONArray()
    var changed = false
    for (index in 0 until array.length()) {
        val item = array.getJSONObject(index)
        if (item.optString("id") == clubId) {
            changed = true
        } else {
            updated.put(item)
        }
    }
    return if (changed) root.put("clubs", updated).toString() else null
}

internal fun parsePublicClub(text: String): PublicClub {
    val root = JSONObject(text)
    val library = parseLibrarySnapshot(text)
    val meetings = parseMeetingsSnapshot(text)
    return PublicClub(
        club = parseClubJson(root.getJSONObject("club")),
        members = library.members,
        books = library.books,
        questions = library.questions,
        meetings = meetings.meetings,
        series = meetings.series,
    )
}

internal fun parseLibrarySnapshot(text: String): LibrarySnapshot {
    val root = JSONObject(text)
    val membersJson = root.getJSONArray("members")
    val parsedMembers = (0 until membersJson.length()).map { index ->
        val item = membersJson.getJSONObject(index)
        Member(
            item.getString("id"),
            item.getString("name"),
            item.optString("status", "ACTIVE"),
        )
    }
    val booksJson = root.getJSONArray("books")
    val parsedBooks = (0 until booksJson.length()).map { index ->
        val item = booksJson.getJSONObject(index)
        val activityJson = item.getJSONObject("activity")
        val participationJson = item.getJSONObject("participation")
        val participation = participationJson.keys().asSequence().associateWith { memberId ->
            val p = participationJson.getJSONObject(memberId)
            val progress = parseProgressJson(p.optJSONObject("progress"))
            val completedAt = if (p.isNull("completedAt")) {
                null
            } else {
                p.optString("completedAt").takeIf { it.isNotBlank() }?.let(Instant::parse)
            }
            val rating = if (p.isNull("rating")) {
                null
            } else {
                Rating.of(p.getDouble("rating"))
            }
            val answersJson = p.optJSONObject("answers")
            val answers = if (answersJson == null) {
                emptyMap()
            } else {
                answersJson.keys().asSequence().mapNotNull { key ->
                    val value = answersJson.optString(key).trim()
                    if (value.isEmpty()) null else key to value
                }.toMap()
            }
            Participation(
                progress = progress,
                completed = p.getBoolean("completed"),
                completedAt = completedAt,
                rating = rating,
                liked = p.optBoolean("liked", false),
                answers = answers,
                hidden = p.optBoolean("hidden", false),
                skipped = p.optBoolean("skipped", false),
            )
        }
        ClubBook(
            id = item.getString("id"),
            mediaId = item.optString("mediaId"),
            title = item.getString("title"),
            authors = item.optJSONArray("authors").toStringList(),
            totalPages = item.optNullableInt("totalPages"),
            totalChapters = item.optNullableInt("totalChapters"),
            chapterStartPages = item.optNullableIntList("chapterStartPages").orEmpty(),
            audioSeconds = item.optNullableInt("audioSeconds"),
            coverUrl = item.optNullableString("coverUrl"),
            releaseYear = item.optNullableInt("releaseYear"),
            activity = ItemActivity(
                lastActivityAt = Instant.parse(activityJson.getString("lastActivityAt")),
                window = Duration.ofDays(activityJson.getInt("windowDays").toLong()),
            ),
            participation = participation,
            mediaType = runCatching {
                MediaType.valueOf(item.optString("mediaType", "BOOK"))
            }.getOrDefault(MediaType.BOOK),
            overview = item.optNullableString("overview"),
            genres = item.optJSONArray("genres").toStringList(),
            totalSeasons = item.optNullableInt("totalSeasons"),
            totalEpisodes = item.optNullableInt("totalEpisodes"),
            seasonEpisodeCounts = item.optNullableIntList("seasonEpisodeCounts"),
            providerRating = item.optNullableDouble("providerRating"),
            providerRatingCount = item.optNullableInt("providerRatingCount"),
        )
    }
    val questionsJson = root.optJSONArray("questions") ?: JSONArray()
    val parsedQuestions = (0 until questionsJson.length()).mapNotNull { index ->
        val item = questionsJson.getJSONObject(index)
        val scope = runCatching { QuestionScope.valueOf(item.getString("scope")) }.getOrNull()
            ?: return@mapNotNull null
        runCatching {
            Question(
                id = item.getString("id"),
                prompt = item.getString("prompt"),
                scope = scope,
                bookId = item.optNullableString("bookId"),
                mediaType = item.optNullableString("mediaType")?.let { raw ->
                    MediaType.valueOf(raw)
                },
                createdBy = item.optString("createdBy"),
                createdAt = item.optNullableInstant("createdAt") ?: Instant.EPOCH,
                updatedAt = item.optNullableInstant("updatedAt") ?: Instant.EPOCH,
                archivedAt = item.optNullableInstant("archivedAt"),
                default = item.optBoolean("default", false),
            )
        }.getOrNull()
    }
    val questions = parsedQuestions
    return LibrarySnapshot(
        club = parseClubJson(root.getJSONObject("club")),
        members = parsedMembers,
        currentMemberId = root.optString("currentMemberId"),
        books = parsedBooks,
        questions = questions,
    )
}

internal fun parseMeetingsSnapshot(text: String): MeetingsSnapshot {
    val root = JSONObject(text)
    val membersJson = root.getJSONArray("members")
    val parsedMembers = (0 until membersJson.length()).map { index ->
        val item = membersJson.getJSONObject(index)
        Member(
            item.getString("id"),
            item.getString("name"),
            item.optString("status", "ACTIVE"),
        )
    }
    val meetingsJson = root.getJSONArray("meetings")
    val parsedMeetings = (0 until meetingsJson.length()).map { index ->
        val item = meetingsJson.getJSONObject(index)
        val rsvpsJson = item.optJSONObject("rsvps")
        val rsvps = if (rsvpsJson == null) {
            emptyMap()
        } else {
            rsvpsJson.keys().asSequence().associateWith { memberId ->
                Rsvp.valueOf(rsvpsJson.getString(memberId))
            }
        }
        ClubMeeting(
            id = item.getString("id"),
            startsAt = Instant.parse(item.getString("startsAt")),
            bookId = item.optNullableString("bookId"),
            status = MeetingStatus.valueOf(item.getString("status")),
            rsvps = rsvps,
            seriesId = item.optNullableString("seriesId"),
            pickerId = item.optNullableString("pickerId"),
            virtual = item.optBoolean("virtual", false),
            hasTime = item.optBoolean("hasTime", true),
        )
    }
    val seriesJson = root.optJSONArray("series") ?: JSONArray()
    val parsedSeries = (0 until seriesJson.length()).map { index ->
        val item = seriesJson.getJSONObject(index)
        ClubSeries(
            id = item.getString("id"),
            dayOfWeek = DayOfWeek.valueOf(item.getString("dayOfWeek")),
            localTime = LocalTime.parse(item.getString("localTime")),
            timeZone = item.getString("timeZone"),
            rotation = item.optJSONArray("rotation").toStringList(),
            hasTime = item.optBoolean("hasTime", true),
            startDate = item.optNullableString("startDate")?.let { LocalDate.parse(it) }
                ?: LocalDate.now(),
            frequency = runCatching {
                SeriesFrequency.valueOf(item.optString("frequency", "WEEKLY"))
            }.getOrDefault(SeriesFrequency.WEEKLY),
        )
    }
    return MeetingsSnapshot(
        members = parsedMembers,
        currentMemberId = root.optString("currentMemberId"),
        meetings = parsedMeetings,
        series = parsedSeries,
    )
}

internal fun parseProposalsSnapshot(text: String): ProposalsSnapshot {
    val root = JSONObject(text)
    val membersJson = root.getJSONArray("members")
    val parsedMembers = (0 until membersJson.length()).map { index ->
        val item = membersJson.getJSONObject(index)
        Member(
            item.getString("id"),
            item.getString("name"),
            item.optString("status", "ACTIVE"),
        )
    }
    val proposalsJson = root.optJSONArray("proposals") ?: JSONArray()
    val parsedProposals = (0 until proposalsJson.length()).mapNotNull { index ->
        val item = proposalsJson.getJSONObject(index)
        val kind = runCatching { ProposalKind.valueOf(item.getString("kind")) }.getOrNull()
            ?: return@mapNotNull null
        ClubProposal(
            id = item.getString("id"),
            kind = kind,
            bookId = item.optNullableString("bookId"),
            questionId = item.optNullableString("questionId"),
            targetId = item.optNullableString("targetId"),
            outcome = Outcome.valueOf(item.getString("outcome")),
            decidedBy = item.optNullableString("decidedBy"),
            createdBy = item.optString("createdBy"),
            createdAt = item.optString("createdAt"),
            updatedAt = item.optString("updatedAt"),
        )
    }
    return ProposalsSnapshot(
        members = parsedMembers,
        currentMemberId = root.optString("currentMemberId"),
        proposals = parsedProposals,
    )
}

internal fun parseJoinRequestsSnapshot(text: String): List<ClubJoinRequest> {
    val array = JSONObject(text).optJSONArray("requests") ?: JSONArray()
    return (0 until array.length()).mapNotNull { index ->
        val item = array.getJSONObject(index)
        val userId = item.optString("userId").takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val requestedAt = item.optNullableString("requestedAt")
            ?.let { runCatching { Instant.parse(it) }.getOrNull() }
            ?: return@mapNotNull null
        ClubJoinRequest(
            userId = userId,
            name = item.optString("name").ifBlank { userId },
            requestedAt = requestedAt,
        )
    }
}

internal data class CachedMeetingsRange(
    val from: Instant,
    val to: Instant,
    val payload: String,
)

/** Wraps one calendar-range meetings response with the exact queried bounds. */
internal fun encodeMeetingsRangeCache(from: Instant, to: Instant, payload: String): String =
    JSONObject()
        .put("from", from.toString())
        .put("to", to.toString())
        .put("payload", payload)
        .toString()

internal fun parseMeetingsRangeCache(text: String): CachedMeetingsRange {
    val root = JSONObject(text)
    return CachedMeetingsRange(
        from = Instant.parse(root.getString("from")),
        to = Instant.parse(root.getString("to")),
        payload = root.getString("payload"),
    )
}

internal fun JSONObject.optNullableDouble(name: String): Double? =
    if (!has(name) || isNull(name)) null else optDouble(name).takeIf { it.isFinite() }

internal fun JSONObject.optNullableInstant(name: String): Instant? =
    optNullableString(name)?.let { runCatching { Instant.parse(it) }.getOrNull() }
