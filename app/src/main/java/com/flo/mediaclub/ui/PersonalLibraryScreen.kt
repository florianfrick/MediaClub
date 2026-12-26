package com.flo.mediaclub.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.R
import com.flo.mediaclub.data.DataScope
import com.flo.mediaclub.data.PersonalItem
import com.flo.mediaclub.data.PersonalLibraryRepository
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.OngoingView
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.PersonalLibrary
import com.flo.mediaclub.domain.Questions
import com.flo.mediaclub.ui.components.MediaClubCard
import com.flo.mediaclub.ui.components.MediaClubPillButton

private sealed class PersonalConfirmation {
    data class Revoke(val item: PersonalItem) : PersonalConfirmation()
    data class Delete(val item: PersonalItem) : PersonalConfirmation()
    object ClearClubs : PersonalConfirmation()
    object ClearAll : PersonalConfirmation()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonalLibraryScreen(
    repository: PersonalLibraryRepository,
    onBack: () -> Unit,
    onSettings: (() -> Unit)? = null,
) {
    var confirmation by remember { mutableStateOf<PersonalConfirmation?>(null) }

    LaunchedEffect(Unit) { repository.refresh() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "My Library",
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = ImageVector.vectorResource(R.drawable.arrow_back),
                            contentDescription = "Back",
                        )
                    }
                },
                actions = {
                    if (onSettings != null) {
                        IconButton(onClick = onSettings) {
                            Icon(
                                imageVector = ImageVector.vectorResource(R.drawable.settings),
                                contentDescription = "Settings",
                            )
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                MediaClubCard {
                    Text(
                        text = "Your items",
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Text(
                        text = "Your progress, completion date, ratings, likes, and answers to questions are stored once for each title, outside clubs. Only you can change them.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (repository.isDemoSession) {
                        Text(
                            text = "Demo session",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        MediaClubPillButton(
                            label = "Clear from clubs",
                            centered = true,
                            fillWidth = true,
                            enabled = repository.items.isNotEmpty(),
                            onClick = { confirmation = PersonalConfirmation.ClearClubs },
                            modifier = Modifier.weight(1f),
                        )
                        MediaClubPillButton(
                            label = "Delete all",
                            centered = true,
                            fillWidth = true,
                            contentColor = MaterialTheme.colorScheme.error,
                            enabled = repository.items.isNotEmpty(),
                            onClick = { confirmation = PersonalConfirmation.ClearAll },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            if (repository.isLoading && repository.items.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }
            }
            repository.errorMessage?.let { message ->
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                        TextButton(onClick = { repository.refresh() }) { Text("Retry") }
                    }
                }
            }
            if (repository.items.isEmpty() && !repository.isLoading) {
                item {
                    Text(
                        text = "Nothing tracked yet. Items you track, finish, rate, like or answer in a club appear here.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                    )
                }
            }
            items(repository.items, key = { it.mediaId }) { item ->
                PersonalItemCard(
                    item = item,
                    onRevoke = { confirmation = PersonalConfirmation.Revoke(item) },
                    onDelete = { confirmation = PersonalConfirmation.Delete(item) },
                    onShare = { repository.shareItem(item.mediaId) },
                )
            }
            item {
                Text(
                    text = "Deleting an item removes it permanently. Rejoining a club never restores deleted data.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    val action = confirmation
    if (action != null) {
        ConfirmationDialog(
            action = action,
            onDismiss = { confirmation = null },
            onConfirm = {
                when (action) {
                    is PersonalConfirmation.Revoke ->
                        repository.revokeItem(action.item.mediaId, DataScope.CLUB)
                    is PersonalConfirmation.Delete ->
                        repository.revokeItem(action.item.mediaId, DataScope.PERSONAL)
                    PersonalConfirmation.ClearClubs -> repository.clearAll(DataScope.CLUB)
                    PersonalConfirmation.ClearAll -> repository.clearAll(DataScope.PERSONAL)
                }
                confirmation = null
            },
        )
    }
}

@Composable
private fun ConfirmationDialog(
    action: PersonalConfirmation,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val title = when (action) {
        is PersonalConfirmation.Revoke -> "Revoke from clubs?"
        is PersonalConfirmation.Delete -> "Delete this item?"
        PersonalConfirmation.ClearClubs -> "Clear everything from clubs?"
        PersonalConfirmation.ClearAll -> "Delete all my data?"
    }
    val text = when (action) {
        is PersonalConfirmation.Revoke ->
            "Hide ${action.item.title} from every club. Your data stays in your personal library."
        is PersonalConfirmation.Delete ->
            "Permanently delete ${action.item.title} everywhere."
        PersonalConfirmation.ClearClubs ->
            "Hide all of your items from clubs. Your personal library is kept."
        PersonalConfirmation.ClearAll ->
            "Permanently delete every item, rating, answer and completion date. This cannot be undone."
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Confirm") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PersonalItemCard(
    item: PersonalItem,
    onRevoke: () -> Unit,
    onDelete: () -> Unit,
    onShare: () -> Unit,
) {
    val participation = item.participation
    MediaClubCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            BookCover(
                coverUrl = item.coverUrl,
                title = item.title,
                width = 48.dp,
                height = 72.dp,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val metadata = if (item.mediaType == MediaType.BOOK) {
                    listOfNotNull(
                        item.authors.joinToString(", ").takeIf { it.isNotBlank() },
                        item.releaseYear?.toString(),
                    )
                } else {
                    listOfNotNull(
                        mediaTypeLabel(item.mediaType),
                        item.releaseYear?.toString(),
                    )
                }.joinToString(" · ")
                if (metadata.isNotBlank()) {
                    Text(
                        text = metadata,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        PersonalDataSummary(participation = participation)

        if (participation.answers.isNotEmpty()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text(
                text = "Questions",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            participation.answers.toSortedMap().forEach { (questionId, answer) ->
                val prompt = if (questionId == Questions.DEFAULT_QUESTION_ID) {
                    Questions.defaultQuestion.prompt
                } else {
                    "Question"
                }
                Text(
                    text = "$prompt: $answer",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        if (item.clubRevokedAt != null) {
            Text(
                text = "Not shared with clubs since ${formatDate(item.clubRevokedAt)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (item.clubRevokedAt != null) {
                MediaClubPillButton(label = "Share with clubs again", onClick = onShare)
            } else {
                MediaClubPillButton(label = "Revoke from clubs", onClick = onRevoke)
            }
            MediaClubPillButton(
                label = "Delete personally",
                contentColor = MaterialTheme.colorScheme.error,
                onClick = onDelete,
            )
        }
    }
}

@Composable
private fun PersonalDataSummary(participation: Participation) {
    val labels = mutableListOf<String>()
    val progressLabel = participation.progress.rawLabel()
        ?: participation.displayPercent?.let { "$it%" }
    if (progressLabel != null) labels += progressLabel
    if (participation.completed) labels += "Completed"
    participation.rating?.let { labels += "★ ${formatRating(it)}" }
    if (participation.liked) labels += "Liked"
    if (OngoingView.showsIntendingToSkip(participation)) labels += "Intending to skip"
    if (participation.hidden) labels += "Hidden from Club Activity"
    if (labels.isNotEmpty()) {
        Text(
            text = labels.joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    if (participation.completed) {
        Text(
            text = participation.completedAt?.let { "Completed ${formatDate(it)}" } ?: "Completed",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
