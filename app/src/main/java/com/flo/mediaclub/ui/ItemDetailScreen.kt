package com.flo.mediaclub.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.R
import com.flo.mediaclub.data.ClubBook
import com.flo.mediaclub.data.ClubRepository
import com.flo.mediaclub.data.Member
import com.flo.mediaclub.domain.OngoingView
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import com.flo.mediaclub.domain.Rating
import java.time.Instant

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ItemDetailScreen(
    repository: ClubRepository,
    bookId: String,
    onBack: () -> Unit,
) {
    val book = repository.books.firstOrNull { it.id == bookId }
    if (book == null) {
        DetailUnavailable(repository = repository, onBack = onBack)
        return
    }
    var selectedMemberId by rememberSaveable(bookId) {
        mutableStateOf(repository.currentMemberId)
    }
    var showProgressDialog by remember { mutableStateOf(false) }
    var showRatingDialog by remember { mutableStateOf(false) }
    val now = Instant.now()
    val currentParticipation = book.participationOf(repository.currentMemberId)

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = book.title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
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
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                BookCover(
                    coverUrl = book.coverUrl,
                    title = book.title,
                    width = 88.dp,
                    height = 132.dp,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = book.title,
                        style = MaterialTheme.typography.headlineSmall,
                    )
                    Text(
                        text = book.authorsLabel(),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val details = listOfNotNull(
                            book.releaseYear?.toString(),
                            book.totalsLabel().takeIf { it.isNotEmpty() },
                        ).joinToString(" · ")
                        if (details.isNotEmpty()) {
                            Text(
                                text = details,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (book.activity.isOngoing(now)) {
                            OngoingBadge()
                        }
                    }
                    if (currentParticipation.hidden) {
                        Text(
                            text = "Hidden from your Ongoing view",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            HorizontalDivider()

            Text(
                text = "Members",
                style = MaterialTheme.typography.titleMedium,
            )
            repository.members.forEach { member ->
                MemberRow(
                    member = member,
                    isCurrentMember = member.id == repository.currentMemberId,
                    participation = book.participationOf(member.id),
                    selected = member.id == selectedMemberId,
                    onClick = { selectedMemberId = member.id },
                )
            }

            HorizontalDivider()

            repository.errorMessage?.let { message ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { repository.refresh() }) {
                        Text("Retry")
                    }
                }
            }

            val selectedMember = repository.members.firstOrNull { it.id == selectedMemberId }
                ?: repository.members.first()
            SelectedMemberDetails(
                member = selectedMember,
                isCurrentMember = selectedMember.id == repository.currentMemberId,
                participation = book.participationOf(selectedMember.id),
                onEditProgress = { showProgressDialog = true },
                onMarkComplete = { repository.markComplete(book.id) },
                onRate = { showRatingDialog = true },
                onClearRating = { repository.setRating(book.id, null) },
                onToggleHidden = {
                    repository.setHidden(book.id, !currentParticipation.hidden)
                },
                onToggleSkipped = {
                    repository.setSkipped(book.id, !currentParticipation.skipped)
                },
            )
        }
    }

    if (showProgressDialog) {
        ProgressDialog(
            book = book,
            participation = book.participationOf(repository.currentMemberId),
            onDismiss = { showProgressDialog = false },
            onSave = { progress ->
                repository.updateProgress(book.id, progress)
                showProgressDialog = false
            },
        )
    }

    if (showRatingDialog) {
        RatingDialog(
            existing = currentParticipation.rating,
            onDismiss = { showRatingDialog = false },
            onSave = { rating ->
                repository.setRating(book.id, rating)
                showRatingDialog = false
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetailUnavailable(
    repository: ClubRepository,
    onBack: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Book") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = ImageVector.vectorResource(R.drawable.arrow_back),
                            contentDescription = "Back",
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (repository.isLoading) {
                CircularProgressIndicator()
            } else {
                Text(
                    text = repository.errorMessage ?: "Book not found.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                TextButton(onClick = { repository.refresh() }) {
                    Text("Retry")
                }
            }
        }
    }
}

@Composable
private fun MemberRow(
    member: Member,
    isCurrentMember: Boolean,
    participation: Participation,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val trailing = when {
        OngoingView.showsIntendingToSkip(participation) -> "Intending to skip"
        else -> listOfNotNull(
            participation.displayPercent?.let { "$it%" },
            participation.rating?.let { "★ ${formatRating(it)}" },
        ).joinToString(" · ")
    }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            },
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (isCurrentMember) "${member.name} (you)" else member.name,
                style = MaterialTheme.typography.bodyLarge,
            )
            if (trailing.isNotEmpty()) {
                Text(
                    text = trailing,
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
    }
}

@Composable
private fun SelectedMemberDetails(
    member: Member,
    isCurrentMember: Boolean,
    participation: Participation,
    onEditProgress: () -> Unit,
    onMarkComplete: () -> Unit,
    onRate: () -> Unit,
    onClearRating: () -> Unit,
    onToggleHidden: () -> Unit,
    onToggleSkipped: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = if (isCurrentMember) "${member.name} (you)" else member.name,
            style = MaterialTheme.typography.titleMedium,
        )

        if (OngoingView.showsIntendingToSkip(participation)) {
            Text(
                text = "Intending to skip",
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = "Shown to the club instead of progress",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            when (val progress = participation.progress) {
                Progress.Untracked -> {
                    Text(
                        text = "No progress tracked",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Text(
                        text = "Method: none",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                is Progress.Tracked -> {
                    Text(
                        text = "${progress.current} / ${progress.total} ${unitLabel(progress.method)}",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Text(
                        text = "Method: ${methodLabel(progress.method)}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            participation.displayPercent?.let { percent ->
                Text(
                    text = "Shown to the club as $percent%",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (participation.completed) {
                val lastCompletion = participation.completionDates.lastOrNull()
                Text(
                    text = if (lastCompletion != null) {
                        "Completed ${formatDate(lastCompletion)}"
                    } else {
                        "Completed"
                    },
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }

        participation.rating?.let { rating ->
            Text(
                text = "Rating: ${formatRating(rating)} / 10",
                style = MaterialTheme.typography.bodyLarge,
            )
        }

        if (isCurrentMember) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(onClick = onEditProgress) {
                    Text(
                        if (participation.progress is Progress.Untracked && !participation.completed) {
                            "Track progress"
                        } else {
                            "Update progress"
                        },
                    )
                }
                if (!participation.completed) {
                    FilledTonalButton(onClick = onMarkComplete) {
                        Text("Mark complete")
                    }
                }
            }
            if (participation.completed) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(onClick = onRate) {
                        Text(if (participation.rating == null) "Rate" else "Change rating")
                    }
                    if (participation.rating != null) {
                        TextButton(onClick = onClearRating) {
                            Text("Clear rating")
                        }
                    }
                }
                Text(
                    text = "Editing progress below 100% starts a new read and keeps your rating and read history.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(onClick = onToggleHidden) {
                    Text(
                        if (participation.hidden) {
                            "Unhide from Ongoing"
                        } else {
                            "Hide from Ongoing"
                        },
                    )
                }
                OutlinedButton(onClick = onToggleSkipped) {
                    Text(
                        if (participation.skipped) {
                            "Undo skip"
                        } else {
                            "Intending to skip"
                        },
                    )
                }
            }
            if (participation.hidden) {
                Text(
                    text = "Hidden from your Ongoing view only; the club can still see this item in the Club Library.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ProgressDialog(
    book: ClubBook,
    participation: Participation,
    onDismiss: () -> Unit,
    onSave: (Progress) -> Unit,
) {
    val existing = participation.progress as? Progress.Tracked
    var method by remember { mutableStateOf(existing?.method ?: ProgressMethod.PAGES) }
    var currentText by remember { mutableStateOf(existing?.current?.toString() ?: "0") }
    var totalText by remember {
        mutableStateOf(
            existing?.total?.toString() ?: book.defaultTotal(method)?.toString().orEmpty(),
        )
    }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Update progress") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Method",
                    style = MaterialTheme.typography.labelLarge,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MethodOption(
                        label = "Pages",
                        selected = method == ProgressMethod.PAGES,
                        onSelect = {
                            if (method != ProgressMethod.PAGES) {
                                method = ProgressMethod.PAGES
                                totalText = book.defaultTotal(ProgressMethod.PAGES)?.toString().orEmpty()
                            }
                        },
                    )
                    MethodOption(
                        label = "Chapters",
                        selected = method == ProgressMethod.CHAPTERS,
                        onSelect = {
                            if (method != ProgressMethod.CHAPTERS) {
                                method = ProgressMethod.CHAPTERS
                                totalText = book.defaultTotal(ProgressMethod.CHAPTERS)?.toString().orEmpty()
                            }
                        },
                    )
                }
                OutlinedTextField(
                    value = currentText,
                    onValueChange = { currentText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Current ${unitLabel(method)}") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = totalText,
                    onValueChange = { totalText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Total ${unitLabel(method)}") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (participation.completed) {
                    Text(
                        text = "Saving below 100% starts a new read. Your rating and read history stay.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                error?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val current = currentText.toIntOrNull()
                    val total = totalText.toIntOrNull()
                    error = when {
                        current == null -> "Enter your current ${unitLabel(method)}."
                        total == null || total <= 0 -> "Total must be a positive number."
                        current > total -> "Current cannot exceed total."
                        else -> null
                    }
                    if (error == null && current != null && total != null) {
                        onSave(Progress.Tracked(method, current, total))
                    }
                },
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun RatingDialog(
    existing: Rating?,
    onDismiss: () -> Unit,
    onSave: (Rating) -> Unit,
) {
    var ratingText by remember { mutableStateOf(existing?.let(::formatRating).orEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rate this book") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Rate from 0.0 to 10.0, with one decimal place.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = ratingText,
                    onValueChange = { input ->
                        ratingText = input.filter { it.isDigit() || it == '.' }
                    },
                    label = { Text("Rating (0.0–10.0)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val parsed = runCatching { Rating.parse(ratingText) }
                    parsed.onSuccess { rating ->
                        error = null
                        onSave(rating)
                    }.onFailure { failure ->
                        error = failure.message ?: "Enter a rating from 0.0 to 10.0."
                    }
                },
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun MethodOption(
    label: String,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    Row(
        modifier = Modifier
            .selectable(selected = selected, onClick = onSelect, role = Role.RadioButton)
            .padding(end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
