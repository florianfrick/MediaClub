package com.flo.mediaclub.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.flo.mediaclub.R
import com.flo.mediaclub.data.BookCandidate
import com.flo.mediaclub.data.ClubBook
import com.flo.mediaclub.data.ClubRepository
import com.flo.mediaclub.data.MediaCandidate
import com.flo.mediaclub.data.PersonalItem
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.OngoingView
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import com.flo.mediaclub.domain.ProgressRules
import com.flo.mediaclub.domain.Question
import com.flo.mediaclub.domain.QuestionScope
import com.flo.mediaclub.domain.Questions
import com.flo.mediaclub.domain.Rating
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Small indicator shown when a completed book still has unanswered questions. */
@Composable
fun MissingAnswerDot(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(8.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.tertiary)
            .semantics { contentDescription = "Questions need answers" },
    )
}

/** Questions that apply to an item, built-in default first, excluding archived. */
fun ClubRepository.applicableQuestions(bookId: String, mediaType: MediaType): List<Question> =
    Questions.applicable(questions, bookId, mediaType)

/** True when [memberId] completed the item and any applicable answer is missing. */
fun ClubBook.needsAnswer(questions: List<Question>, memberId: String): Boolean =
    Questions.needsAnswer(questions, id, participationOf(memberId), mediaType)

fun mediaTypePluralLabel(mediaType: MediaType): String = when (mediaType) {
    MediaType.BOOK -> "Books"
    MediaType.MOVIE -> "Movies"
    MediaType.TV -> "TV shows"
}

fun Question.scopeLabel(bookTitle: String?): String = when (scope) {
    QuestionScope.CLUB -> "Club-wide"
    QuestionScope.MEDIA_TYPE -> mediaType?.let { "For ${mediaTypePluralLabel(it)}" }
        ?: "For a media type"
    QuestionScope.ITEM -> bookTitle?.let { "For $it" } ?: "For one item"
}

@Composable
fun BookCover(
    coverUrl: String?,
    title: String,
    width: Dp,
    height: Dp,
    modifier: Modifier = Modifier,
) {
    if (coverUrl.isNullOrBlank()) return
    AsyncImage(
        model = coverUrl,
        contentDescription = "Cover of $title",
        contentScale = ContentScale.Crop,
        modifier = modifier
            .size(width = width, height = height)
            .clip(RoundedCornerShape(4.dp)),
    )
}

fun ClubBook.authorsLabel(): String =
    authors.ifEmpty { listOf("Unknown author") }.joinToString(", ")

fun mediaTypeLabel(mediaType: MediaType): String = when (mediaType) {
    MediaType.BOOK -> "Book"
    MediaType.MOVIE -> "Movie"
    MediaType.TV -> "TV show"
}

/** Synthetic member id used by the personal library's single-viewer models. */
const val PERSONAL_MEMBER_ID = "me"

/** Provider overall rating on the 0-10 scale with its provider source count. */
fun providerRatingLabel(
    mediaType: MediaType,
    value: Double?,
    count: Int?,
): String? {
    val valid = value?.takeIf { it.isFinite() && it in 0.0..10.0 } ?: return null
    val normalized = formatRating(valid)
    val formattedCount = count?.takeIf { it > 0 }?.let {
        String.format(Locale.US, "%,d", it)
    }
    return when (mediaType) {
        MediaType.BOOK -> listOfNotNull(
            normalized,
            formattedCount?.let { "$it Hardcover ratings" },
        ).joinToString(" · ")
        MediaType.MOVIE, MediaType.TV -> listOfNotNull(
            normalized,
            formattedCount?.let { "$it TMDB votes" },
        ).joinToString(" · ")
    }
}

/** Label used on item pages and add-media search results. */
fun generalRatingLabel(
    mediaType: MediaType,
    value: Double?,
    count: Int?,
): String? = providerRatingLabel(mediaType, value, count)?.let { "General rating: $it" }

/** Maps one personal-library item onto the shared club card/detail model for a single viewer. */
fun PersonalItem.toClubBook(memberId: String = PERSONAL_MEMBER_ID): ClubBook = ClubBook(
    id = mediaId,
    mediaId = mediaId,
    title = title,
    authors = authors,
    totalPages = totalPages,
    totalChapters = totalChapters,
    chapterStartPages = chapterStartPages,
    audioSeconds = audioSeconds,
    coverUrl = coverUrl,
    releaseYear = releaseYear,
    createdAt = createdAt ?: Instant.EPOCH,
    participation = mapOf(memberId to participation),
    mediaType = mediaType,
    overview = overview,
    genres = genres,
    totalSeasons = totalSeasons,
    totalEpisodes = totalEpisodes,
    seasonEpisodeCounts = seasonEpisodeCounts,
    providerRating = providerRating,
    providerRatingCount = providerRatingCount,
)

const val TMDB_ATTRIBUTION =
    "This product uses the TMDB API but is not endorsed or certified by TMDB."

/** Required TMDB mark and attribution, shown wherever TMDB metadata appears. */
@Composable
fun TmdbAttribution(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painter = painterResource(R.drawable.tmdb_logo),
            contentDescription = "TMDB",
            contentScale = ContentScale.Fit,
            modifier = Modifier.size(width = 107.8.dp, height = 14.dp),
        )
        Text(
            text = TMDB_ATTRIBUTION,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
    }
}

fun MediaCandidate.metadataLabel(): String = listOfNotNull(
    mediaTypeLabel(mediaType),
    releaseYear?.toString(),
).joinToString(" · ")

fun audioHoursMinutes(seconds: Int): Pair<Int, Int> {
    val totalMinutes = seconds / 60
    return (totalMinutes / 60) to (totalMinutes % 60)
}

fun audioSeconds(hours: Int, minutes: Int): Int {
    val seconds = hours.toLong() * 3600 + minutes.toLong() * 60
    require(seconds in 0..Int.MAX_VALUE) { "Audio duration is out of range" }
    return seconds.toInt()
}

fun formatAudioDuration(seconds: Int): String {
    val (hours, minutes) = audioHoursMinutes(seconds)
    return when {
        hours > 0 && minutes > 0 -> "${hours}h ${minutes}m"
        hours > 0 -> "${hours}h"
        else -> "${minutes}m"
    }
}

fun ClubBook.totalsLabel(): String = listOfNotNull(
    totalPages?.let { "$it pages" },
    totalChapters?.let { "$it chapters" },
    audioSeconds?.let { "${formatAudioDuration(it)} audio" },
).joinToString(" · ")

fun BookCandidate.metadataLabel(): String = listOfNotNull(
    releaseYear?.toString(),
    totalPages?.let { "$it pages" },
    audioSeconds?.let { formatAudioDuration(it) },
).joinToString(" · ")

fun methodLabel(method: ProgressMethod): String = when (method) {
    ProgressMethod.PAGES -> "Pages"
    ProgressMethod.CHAPTERS -> "Chapters"
    ProgressMethod.AUDIO_POSITION -> "Audio"
    ProgressMethod.WATCHED -> "Watched"
    ProgressMethod.SEASON_EPISODE -> "Seasons & episodes"
}

fun unitLabel(method: ProgressMethod): String = when (method) {
    ProgressMethod.PAGES -> "pages"
    ProgressMethod.CHAPTERS -> "chapters"
    ProgressMethod.AUDIO_POSITION -> "audio"
    ProgressMethod.WATCHED -> "watched"
    ProgressMethod.SEASON_EPISODE -> "seasons/episodes"
}

fun ClubBook.tvMetadataLabel(): String = listOfNotNull(
    totalSeasons?.let { "$it ${if (it == 1) "season" else "seasons"}" },
    totalEpisodes?.let { "$it ${if (it == 1) "episode" else "episodes"}" },
).joinToString(" · ")

/** Raw progress text shown when a member is selected on an item detail screen. */
fun Progress.rawLabel(): String? = when (this) {
    Progress.Untracked -> null
    is Progress.Tracked -> when (method) {
        ProgressMethod.WATCHED -> if (current >= total) "Watched" else "Unwatched"
        ProgressMethod.AUDIO_POSITION ->
            "${formatAudioDuration(current)} / ${formatAudioDuration(total)} audio"
        else -> "$current / $total ${unitLabel(method)}"
    }
    is Progress.SeasonEpisode ->
        if (currentSeason == 0) {
            "0 / $totalEpisodes episodes"
        } else {
            "S${currentSeason} E$currentEpisode / S${totalSeasons} E$finalSeasonEpisodes"
        }
}

/** True when tapping the progress control should begin tracking at 0%. */
fun Participation.isStartState(): Boolean =
    progress is Progress.Untracked && !completed && !skipped

/** True when the member has tracked progress (including TV) or a completion to clear. */
fun Participation.canResetProgress(): Boolean =
    progress !is Progress.Untracked || completed

/**
 * The default real 0% progress saved when an untracked book/show taps Start.
 * Books use metadata pages, then chapters, then audio; shows use combined
 * TMDB season/episode counts. Returns null when no positive metadata total
 * exists, in which case the UI falls back to the progress dialog.
 */
fun ClubBook.startProgress(): Progress? =
    if (mediaType == MediaType.MOVIE) {
        null
    } else {
        ProgressRules.initialProgress(
            mediaType = mediaType,
            totalPages = totalPages,
            totalChapters = totalChapters,
            audioSeconds = audioSeconds,
            seasonEpisodeCounts = seasonEpisodeCounts,
            totalSeasons = totalSeasons,
            totalEpisodes = totalEpisodes,
        )
    }

/** Compact label for the always-visible progress control at the top of item detail. */
fun Participation.detailProgressLabel(): String {
    val progress = progress
    return when {
        OngoingView.showsIntendingToSkip(this) -> "Intending to skip"
        progress is Progress.Tracked -> progress.rawLabel() ?: "${progress.percent}%"
        progress is Progress.SeasonEpisode ->
            progress.rawLabel() ?: "${progress.percent}%"
        displayPercent != null -> "$displayPercent%"
        else -> "Start"
    }
}

fun formatDate(instant: Instant): String =
    DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.getDefault())
        .withZone(ZoneId.systemDefault())
        .format(instant)

/** Compact activity timestamp, e.g. `Dec. 26, 26`. */
fun formatActivityTimestamp(
    instant: Instant,
    zone: ZoneId = ZoneId.systemDefault(),
): String =
    DateTimeFormatter.ofPattern("MMM. d, yy", Locale.getDefault())
        .withZone(zone)
        .format(instant)

/**
 * Most recent reading timestamp for a participation, or `before joining` when
 * the member completed the item without a completion date or reading event.
 */
fun Participation.activityTimestampLabel(): String? {
    val started = completed || when (val current = progress) {
        Progress.Untracked -> false
        is Progress.Tracked -> current.current > 0
        is Progress.SeasonEpisode ->
            current.currentSeason > 0 || current.currentEpisode > 0
    }
    if (!started) return null
    val latest = lastReadingActivityAt ?: completedAt
    return when {
        latest != null -> formatActivityTimestamp(latest)
        completed -> "before joining"
        else -> null
    }
}

/** Meeting times are stored in UTC and displayed in the device's local timezone. */
fun formatMeetingDateTime(instant: Instant): String =
    DateTimeFormatter.ofPattern("EEE, MMM d, yyyy 'at' h:mm a", Locale.getDefault())
        .withZone(ZoneId.systemDefault())
        .format(instant)

fun formatRating(rating: Rating): String =
    String.format(Locale.US, "%.1f", rating.value)

/** Accepts both dot and comma decimal separators while editing a rating. */
fun sanitizeRatingInput(input: CharSequence): String =
    input.toString().replace(',', '.').filter { it.isDigit() || it == '.' }
