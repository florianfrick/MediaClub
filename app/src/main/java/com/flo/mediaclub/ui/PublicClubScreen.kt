package com.flo.mediaclub.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.data.ClubBook
import com.flo.mediaclub.data.ClubMeeting
import com.flo.mediaclub.data.ClubProposal
import com.flo.mediaclub.data.ClubSeries
import com.flo.mediaclub.data.Member
import com.flo.mediaclub.data.PublicClub
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import com.flo.mediaclub.domain.Question
import java.time.ZoneId

/**
 * Read-only public club preview shown from an invite link before sign-in.
 * Everything is readable, but there are no mutation controls.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PublicClubScreen(
    preview: PublicClub,
    signingIn: Boolean = false,
    signInError: String? = null,
    onSignIn: () -> Unit,
) {
    var selectedMemberId by remember { mutableStateOf<String?>(null) }
    val memberName: (String) -> String = { id ->
        preview.members.firstOrNull { it.id == id }?.name ?: id
    }
    val questionPrompt: (String) -> String? = { id ->
        preview.questions.firstOrNull { it.id == id }?.prompt
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(preview.club.name, maxLines = 1) },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Public club · Read-only preview",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = "Anyone with this invite link can view the club. Sign in to join and track your own progress.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(
                            onClick = onSignIn,
                            enabled = !signingIn,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(if (signingIn) "Waiting for sign-in..." else "Sign in to join")
                        }
                        signInError?.let { message ->
                            Text(
                                text = message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }

            item {
                HorizontalDivider()
                Text(
                    text = "Library",
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = selectedMemberId == null,
                        onClick = { selectedMemberId = null },
                        label = { Text("Everyone") },
                    )
                    preview.members.forEach { member ->
                        FilterChip(
                            selected = selectedMemberId == member.id,
                            onClick = { selectedMemberId = member.id },
                            label = { Text(member.name) },
                        )
                    }
                }
            }
            val selectedMember = selectedMemberId
            if (preview.books.isEmpty()) {
                item {
                    Text(
                        text = "No items yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                MediaType.entries.forEach { mediaType ->
                    val books = preview.books.filter { it.mediaType == mediaType }
                    if (books.isNotEmpty()) {
                        item(key = "public-header-$mediaType") {
                            Text(
                                text = "${mediaTypePluralLabel(mediaType)} (${books.size})",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        items(books, key = { "public-${it.id}" }) { book ->
                            PublicBookCard(
                                book = book,
                                members = preview.members,
                                selectedMemberId = selectedMember,
                                memberName = memberName,
                                questionPrompt = questionPrompt,
                            )
                        }
                    }
                }
            }

            item {
                HorizontalDivider()
                Text(
                    text = "Meetings",
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            if (preview.meetings.isEmpty()) {
                item {
                    Text(
                        text = "No meetings yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                items(preview.meetings, key = { "public-meeting-${it.id}" }) { meeting ->
                    PublicMeetingCard(
                        meeting = meeting,
                        series = preview.series,
                        seriesFrequency = preview.series
                            .firstOrNull { it.id == meeting.seriesId }
                            ?.frequency
                            ?.name,
                        bookTitle = meeting.bookId?.let { id ->
                            preview.books.firstOrNull { it.id == id }?.title
                        },
                        memberName = memberName,
                    )
                }
            }
            if (preview.series.isNotEmpty()) {
                item {
                    Text(
                        text = "Recurring series",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                items(preview.series, key = { "public-series-${it.id}" }) { series ->
                    Text(
                        text = "${series.frequency.name.lowercase().replaceFirstChar { it.uppercase() }} · " +
                            "${series.localTime} ${series.timeZone} · picker rotation: " +
                            series.rotation.joinToString(" → ") { memberName(it) },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            item {
                HorizontalDivider()
                Text(
                    text = "Proposals",
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            if (preview.proposals.isEmpty()) {
                item {
                    Text(
                        text = "No proposals yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                items(preview.proposals, key = { "public-proposal-${it.id}" }) { proposal ->
                    PublicProposalCard(proposal = proposal, memberName = memberName)
                }
            }
            if (preview.books.any { it.mediaType != MediaType.BOOK }) {
                item(key = "public-tmdb-attribution") {
                    TmdbAttribution(modifier = Modifier.padding(top = 8.dp))
                }
            }
        }
    }
}

@Composable
private fun PublicBookCard(
    book: ClubBook,
    members: List<Member>,
    selectedMemberId: String?,
    memberName: (String) -> String,
    questionPrompt: (String) -> String?,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BookCover(
                    coverUrl = book.coverUrl,
                    title = book.title,
                    width = 56.dp,
                    height = 84.dp,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = book.title,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    if (book.mediaType == MediaType.BOOK) {
                        Text(
                            text = book.authorsLabel(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        book.overview?.takeIf { it.isNotBlank() }?.let { overview ->
                            Text(
                                text = overview,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 3,
                            )
                        }
                    }
                    val details = listOfNotNull(
                        book.releaseYear?.toString(),
                        book.totalsLabel().takeIf { it.isNotEmpty() },
                    ).joinToString(" · ")
                    if (details.isNotEmpty()) {
                        Text(
                            text = details,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            val selectedId = selectedMemberId
            if (selectedId != null) {
                val participation = book.participationOf(selectedId)
                if (participation == Participation()) {
                    Text(
                        text = "${memberName(selectedId)}: no shared data",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    PublicParticipationDetails(
                        memberLabel = memberName(selectedId),
                        participation = participation,
                        questionPrompt = questionPrompt,
                    )
                }
            } else {
                val entries = book.participation.entries.sortedBy { memberName(it.key) }
                if (entries.isEmpty()) {
                    Text(
                        text = "No member activity yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    entries.forEach { (memberId, participation) ->
                        val label = participation.let { p ->
                            when {
                                p.skipped -> "Intending to skip"
                                p.displayPercent != null -> "${p.displayPercent}%"
                                p.completed -> "Completed"
                                else -> "No progress"
                            }
                        }
                        Text(
                            text = "${memberName(memberId)}: $label",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PublicParticipationDetails(
    memberLabel: String,
    participation: Participation,
    questionPrompt: (String) -> String?,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = memberLabel,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
        )
        if (participation.skipped) {
            Text(
                text = "Intending to skip",
                style = MaterialTheme.typography.bodySmall,
            )
        } else {
            when (val progress = participation.progress) {
                Progress.Untracked -> Text(
                    text = "No progress tracked",
                    style = MaterialTheme.typography.bodySmall,
                )
                is Progress.Tracked -> {
                    Text(
                        text = progress.rawLabel() ?: "${progress.current} / ${progress.total}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        text = "Method: ${methodLabel(progress.method)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                is Progress.SeasonEpisode -> {
                    Text(
                        text = progress.rawLabel() ?: "${progress.percent}%",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        text = "Method: ${methodLabel(ProgressMethod.SEASON_EPISODE)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (participation.completed) {
                val last = participation.completionDates.lastOrNull()
                Text(
                    text = if (last != null) "Completed ${formatDate(last)}" else "Completed",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        participation.rating?.let { rating ->
            Text(
                text = "Rating: ${formatRating(rating)} / 10",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (participation.liked) {
            Text(text = "Liked", style = MaterialTheme.typography.bodySmall)
        }
        participation.answers.forEach { (questionId, answer) ->
            val prompt = questionPrompt(questionId) ?: questionId
            Text(
                text = "$prompt: $answer",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun PublicMeetingCard(
    meeting: ClubMeeting,
    series: List<ClubSeries>,
    seriesFrequency: String?,
    bookTitle: String?,
    memberName: (String) -> String,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val dateText = formatMeetingDate(meeting, series, ZoneId.systemDefault())
            Text(text = dateText, style = MaterialTheme.typography.titleSmall)
            if (meeting.status != com.flo.mediaclub.domain.MeetingStatus.ACTIVE) {
                Text(
                    text = "Status: ${meeting.status.name.lowercase()}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            meeting.pickerId?.let { picker ->
                Text(
                    text = "Picker: ${memberName(picker)}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            bookTitle?.let { title ->
                Text(
                    text = "Linked item: $title",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (seriesFrequency != null) {
                Text(
                    text = "Recurring (${seriesFrequency.lowercase()})",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (meeting.rsvps.isNotEmpty()) {
                val yes = meeting.rsvps.filterValues { it.name == "YES" }.keys
                    .sortedBy(memberName).joinToString(", ") { memberName(it) }
                val no = meeting.rsvps.filterValues { it.name == "NO" }.keys
                    .sortedBy(memberName).joinToString(", ") { memberName(it) }
                if (yes.isNotEmpty()) {
                    Text(text = "Yes: $yes", style = MaterialTheme.typography.bodySmall)
                }
                if (no.isNotEmpty()) {
                    Text(text = "No: $no", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun PublicProposalCard(
    proposal: ClubProposal,
    memberName: (String) -> String,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "${proposal.kind.name.lowercase().replace('_', ' ')} · ${proposal.outcome.name.lowercase()}",
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = "Created by ${memberName(proposal.createdBy)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (proposal.votes.isNotEmpty()) {
                Text(
                    text = "Votes: " + proposal.votes.entries.joinToString(", ") { (id, vote) ->
                        "${memberName(id)} ${vote.name}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (proposal.eligibleVoterIds.isNotEmpty()) {
                Text(
                    text = "Eligible: " + proposal.eligibleVoterIds.joinToString(", ") { memberName(it) },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            proposal.cancelledBy?.let { cancelledBy ->
                Text(
                    text = "Cancelled by ${memberName(cancelledBy)}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}
