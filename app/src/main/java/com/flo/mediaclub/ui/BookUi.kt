package com.flo.mediaclub.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.flo.mediaclub.data.BookCandidate
import com.flo.mediaclub.data.ClubBook
import com.flo.mediaclub.data.ClubRepository
import com.flo.mediaclub.domain.ProgressMethod
import com.flo.mediaclub.domain.Question
import com.flo.mediaclub.domain.QuestionScope
import com.flo.mediaclub.domain.Questions
import com.flo.mediaclub.domain.Rating
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun OngoingBadge(modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Text(
            text = "Ongoing",
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

/** Small indicator shown when a completed book still has unanswered questions. */
@Composable
fun MissingAnswerDot(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(8.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.tertiary)
            .semantics { contentDescription = "Missing answers" },
    )
}

/** Questions that apply to [bookId], built-in default first, excluding archived. */
fun ClubRepository.applicableQuestions(bookId: String): List<Question> =
    Questions.applicable(questions, bookId)

/** True when [memberId] completed the book and any applicable answer is missing. */
fun ClubBook.needsAnswer(questions: List<Question>, memberId: String): Boolean =
    Questions.needsAnswer(questions, id, participationOf(memberId))

fun Question.scopeLabel(bookTitle: String?): String = when (scope) {
    QuestionScope.CLUB -> "Club-wide"
    QuestionScope.ITEM -> bookTitle?.let { "For $it" } ?: "For one book"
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

fun formatAudioDuration(seconds: Int): String {
    val totalMinutes = seconds / 60
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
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
}

fun unitLabel(method: ProgressMethod): String = when (method) {
    ProgressMethod.PAGES -> "pages"
    ProgressMethod.CHAPTERS -> "chapters"
}

fun formatDate(instant: Instant): String =
    DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.getDefault())
        .withZone(ZoneId.systemDefault())
        .format(instant)

/** Meeting times are stored in UTC and displayed in the device's local timezone. */
fun formatMeetingDateTime(instant: Instant): String =
    DateTimeFormatter.ofPattern("EEE, MMM d, yyyy 'at' h:mm a", Locale.getDefault())
        .withZone(ZoneId.systemDefault())
        .format(instant)

fun formatRating(rating: Rating): String =
    String.format(Locale.getDefault(), "%.1f", rating.value)
