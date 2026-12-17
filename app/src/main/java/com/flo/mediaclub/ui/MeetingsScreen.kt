package com.flo.mediaclub.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.R
import com.flo.mediaclub.data.ClubBook
import com.flo.mediaclub.data.ClubMeeting
import com.flo.mediaclub.data.ClubRepository
import com.flo.mediaclub.data.Member
import com.flo.mediaclub.domain.MeetingStatus
import com.flo.mediaclub.domain.Rsvp
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MeetingsScreen(
    repository: ClubRepository,
    onBack: () -> Unit,
) {
    var showEditor by remember { mutableStateOf(false) }
    var editingMeetingId by remember { mutableStateOf<String?>(null) }
    var cancelTarget by remember { mutableStateOf<ClubMeeting?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Meetings") },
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
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    editingMeetingId = null
                    showEditor = true
                },
            ) {
                Icon(
                    imageVector = ImageVector.vectorResource(R.drawable.add),
                    contentDescription = "Schedule meeting",
                )
            }
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 88.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(
                    text = "One-off meetings. Times are shown in your local timezone.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (repository.isLoading && repository.meetings.isEmpty()) {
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
                        TextButton(onClick = { repository.refresh() }) {
                            Text("Retry")
                        }
                    }
                }
            }
            if (repository.meetings.isEmpty() && !repository.isLoading) {
                item {
                    Text(
                        text = "No meetings scheduled yet. Tap + to create one.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(repository.meetings, key = { it.id }) { meeting ->
                MeetingCard(
                    meeting = meeting,
                    books = repository.books,
                    members = repository.members,
                    currentMemberId = repository.currentMemberId,
                    onRsvp = { response -> repository.setRsvp(meeting.id, response) },
                    onEdit = {
                        editingMeetingId = meeting.id
                        showEditor = true
                    },
                    onToggleSkip = {
                        repository.setMeetingSkipped(
                            meeting.id,
                            meeting.status != MeetingStatus.SKIPPED,
                        )
                    },
                    onCancel = { cancelTarget = meeting },
                )
            }
        }
    }

    if (showEditor) {
        val editing = editingMeetingId?.let { id -> repository.meetings.firstOrNull { it.id == id } }
        MeetingEditorDialog(
            existing = editing,
            books = repository.books,
            onDismiss = {
                showEditor = false
                editingMeetingId = null
            },
            onSave = { startsAt, bookId, onResult ->
                if (editing == null) {
                    repository.createMeeting(startsAt, bookId, onResult)
                } else {
                    repository.updateMeeting(editing.id, startsAt, bookId, onResult)
                }
            },
        )
    }

    cancelTarget?.let { meeting ->
        AlertDialog(
            onDismissRequest = { cancelTarget = null },
            title = { Text("Cancel meeting?") },
            text = {
                Text(
                    "Canceled meetings stay visible with canceled state and cannot be edited, skipped, or un-canceled.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        repository.cancelMeeting(meeting.id)
                        cancelTarget = null
                    },
                ) {
                    Text("Cancel meeting", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { cancelTarget = null }) {
                    Text("Keep")
                }
            },
        )
    }
}

@Composable
private fun MeetingCard(
    meeting: ClubMeeting,
    books: List<ClubBook>,
    members: List<Member>,
    currentMemberId: String,
    onRsvp: (Rsvp?) -> Unit,
    onEdit: () -> Unit,
    onToggleSkip: () -> Unit,
    onCancel: () -> Unit,
) {
    val statusLabel = when (meeting.status) {
        MeetingStatus.ACTIVE -> "Scheduled"
        MeetingStatus.SKIPPED -> "Skipped"
        MeetingStatus.CANCELED -> "Canceled"
    }
    val linkedBookTitle = meeting.bookId?.let { id ->
        books.firstOrNull { it.id == id }?.title ?: id
    }
    val currentRsvp = meeting.rsvpOf(currentMemberId)

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Text(
                    text = formatMeetingDateTime(meeting.startsAt),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = when (meeting.status) {
                        MeetingStatus.ACTIVE -> MaterialTheme.colorScheme.primary
                        MeetingStatus.SKIPPED -> MaterialTheme.colorScheme.tertiary
                        MeetingStatus.CANCELED -> MaterialTheme.colorScheme.error
                    },
                )
            }
            Text(
                text = if (linkedBookTitle != null) {
                    "Linked book: $linkedBookTitle"
                } else {
                    "No linked book"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            HorizontalDivider()

            members.forEach { member ->
                val response = meeting.rsvpOf(member.id)
                val responseLabel = when (response) {
                    Rsvp.YES -> "Yes"
                    Rsvp.NO -> "No"
                    null -> "No response"
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (member.id == currentMemberId) {
                            "${member.name} (you)"
                        } else {
                            member.name
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = responseLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (response == null) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    )
                }
            }

            if (meeting.status != MeetingStatus.CANCELED) {
                Text(
                    text = "Your RSVP",
                    style = MaterialTheme.typography.labelLarge,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilterChip(
                        selected = currentRsvp == Rsvp.YES,
                        onClick = { onRsvp(Rsvp.YES) },
                        label = { Text("Yes") },
                    )
                    FilterChip(
                        selected = currentRsvp == Rsvp.NO,
                        onClick = { onRsvp(Rsvp.NO) },
                        label = { Text("No") },
                    )
                    TextButton(
                        onClick = { onRsvp(null) },
                        enabled = currentRsvp != null,
                    ) {
                        Text("Clear")
                    }
                }
            }

            if (meeting.status != MeetingStatus.CANCELED) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onEdit) {
                        Text("Edit")
                    }
                    TextButton(onClick = onToggleSkip) {
                        Text(if (meeting.status == MeetingStatus.SKIPPED) "Undo skip" else "Skip")
                    }
                    TextButton(onClick = onCancel) {
                        Text("Cancel", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

@Composable
private fun MeetingEditorDialog(
    existing: ClubMeeting?,
    books: List<ClubBook>,
    onDismiss: () -> Unit,
    onSave: (Instant, String?, (Result<Unit>) -> Unit) -> Unit,
) {
    val zone = remember { ZoneId.systemDefault() }
    val initialLocal = remember(existing?.id) {
        (existing?.startsAt ?: Instant.now().plusSeconds(3600))
            .atZone(zone)
            .toLocalDateTime()
            .withSecond(0)
            .withNano(0)
    }
    var dateText by remember(existing?.id) { mutableStateOf(initialLocal.toLocalDate().toString()) }
    var timeText by remember(existing?.id) {
        mutableStateOf(initialLocal.toLocalTime().format(TIME_FORMAT))
    }
    var linkedBookId by remember(existing?.id) { mutableStateOf(existing?.bookId) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(if (existing == null) "Schedule meeting" else "Edit meeting") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Local date and time (your device timezone).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = dateText,
                    onValueChange = {
                        dateText = it
                        error = null
                    },
                    label = { Text("Date (YYYY-MM-DD)") },
                    singleLine = true,
                    enabled = !saving,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = timeText,
                    onValueChange = {
                        timeText = it
                        error = null
                    },
                    label = { Text("Time (24h HH:mm)") },
                    singleLine = true,
                    enabled = !saving,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = "Linked book (optional)",
                    style = MaterialTheme.typography.labelLarge,
                )
                BookOption(
                    label = "No linked book",
                    selected = linkedBookId == null,
                    enabled = !saving,
                    onSelect = { linkedBookId = null },
                )
                books.forEach { book ->
                    BookOption(
                        label = book.title,
                        selected = linkedBookId == book.id,
                        enabled = !saving,
                        onSelect = { linkedBookId = book.id },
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
                enabled = !saving,
                onClick = {
                    if (saving) return@TextButton
                    val startsAt = try {
                        val date = LocalDate.parse(dateText.trim())
                        val time = LocalTime.parse(timeText.trim(), TIME_FORMAT)
                        LocalDateTime.of(date, time).atZone(zone).toInstant()
                    } catch (e: DateTimeParseException) {
                        error = "Use YYYY-MM-DD for date and 24h HH:mm for time."
                        null
                    }
                    if (startsAt != null) {
                        saving = true
                        error = null
                        onSave(startsAt, linkedBookId) { result ->
                            saving = false
                            result.onSuccess { onDismiss() }
                                .onFailure { error = it.message ?: "Could not save the meeting." }
                        }
                    }
                },
            ) {
                Text(if (saving) "Saving..." else "Save")
            }
        },
        dismissButton = {
            TextButton(
                enabled = !saving,
                onClick = onDismiss,
            ) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun BookOption(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(
                selected = selected,
                enabled = enabled,
                onClick = onSelect,
                role = Role.RadioButton,
            )
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

private val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
