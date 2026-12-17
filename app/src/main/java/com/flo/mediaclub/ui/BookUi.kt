package com.flo.mediaclub.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.data.ClubBook
import com.flo.mediaclub.domain.ProgressMethod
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

fun ClubBook.totalsLabel(): String = listOfNotNull(
    totalPages?.let { "$it pages" },
    totalChapters?.let { "$it chapters" },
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

fun formatRating(rating: Rating): String =
    String.format(Locale.getDefault(), "%.1f", rating.value)
