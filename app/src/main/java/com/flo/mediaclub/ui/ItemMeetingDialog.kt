package com.flo.mediaclub.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.data.ClubBook
import com.flo.mediaclub.data.ClubMeeting
import com.flo.mediaclub.data.ClubRepository
import com.flo.mediaclub.ui.components.MediaClubPillButton
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * Add-to-calendar picker opened from an item's top bar. The new meeting is
 * always linked to [book], one-off, and optionally timed.
 */
@Composable
internal fun ItemMeetingDialog(
    book: ClubBook,
    repository: ClubRepository,
    onDismiss: () -> Unit,
) {
    AddMeetingDialog(
        repository = repository,
        initialDate = LocalDate.now(ZoneId.systemDefault()),
        fixedBook = book,
        onDismiss = onDismiss,
    )
}

/**
 * Shared one-off add-meeting dialog used by the item detail and meetings
 * screens. When [fixedBook] is null, a linked-book dropdown is shown; there is
 * no repeat option.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddMeetingDialog(
    repository: ClubRepository,
    initialDate: LocalDate,
    onDismiss: () -> Unit,
    fixedBook: ClubBook? = null,
    editingMeeting: ClubMeeting? = null,
) {
    val zone = remember { ZoneId.systemDefault() }
    val dateState = rememberDatePickerState(
        initialSelectedDateMillis = initialDate.toPickerMillis(),
    )
    val initialTime = remember(editingMeeting?.id, editingMeeting?.startsAt) {
        editingMeeting
            ?.takeIf { it.hasTime }
            ?.startsAt
            ?.atZone(zone)
            ?.toLocalTime()
            ?.withSecond(0)
            ?.withNano(0)
    }
    var linkedBookId by remember(initialDate, fixedBook?.id, editingMeeting?.id) {
        mutableStateOf(fixedBook?.id ?: editingMeeting?.bookId)
    }
    var showBookMenu by remember { mutableStateOf(false) }
    var selectedTime by remember(initialDate, fixedBook?.id, editingMeeting?.id) {
        mutableStateOf(initialTime)
    }
    var showTimePicker by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val linkedBooks = repository.books

    fun save() {
        if (saving) return
        val date = dateState.selectedDateMillis?.let(::pickerMillisToLocalDate) ?: initialDate
        val startsAt = meetingStartsAt(
            date = date,
            time = selectedTime,
            deviceZone = zone,
            dateOnlyZone = editingMeeting?.dateOnlyZone(repository.series) ?: ZoneOffset.UTC,
        )
        saving = true
        error = null
        val onResult: (Result<Unit>) -> Unit = { result ->
            saving = false
            result.onSuccess { onDismiss() }
                .onFailure { failure ->
                    error = failure.message ?: if (editingMeeting != null) {
                        "Could not save the meeting."
                    } else {
                        "Could not add the meeting."
                    }
                }
        }
        if (editingMeeting != null) {
            repository.updateMeeting(
                meetingId = editingMeeting.id,
                startsAt = startsAt,
                bookId = editingMeeting.bookId,
                hasTime = selectedTime != null,
                onResult = onResult,
            )
        } else {
            repository.createMeeting(
                startsAt = startsAt,
                bookId = fixedBook?.id ?: linkedBookId,
                hasTime = selectedTime != null,
                onResult = onResult,
            )
        }
    }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(if (editingMeeting != null) "Edit meeting" else "Add meeting") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (fixedBook != null) {
                    Text(
                        text = "Linked to ${fixedBook.title}",
                        style = MaterialTheme.typography.titleMedium,
                    )
                } else {
                    Text(
                        text = "Linked book (optional)",
                        style = MaterialTheme.typography.labelLarge,
                    )
                    val selectedBookTitle = linkedBooks
                        .firstOrNull { it.id == linkedBookId }
                        ?.title
                        ?: "No linked book"
                    Box {
                        MediaClubPillButton(
                            label = selectedBookTitle,
                            centered = true,
                            fillWidth = true,
                            enabled = !saving,
                            onClick = { showBookMenu = true },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        DropdownMenu(
                            expanded = showBookMenu,
                            onDismissRequest = { showBookMenu = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("No linked book") },
                                onClick = {
                                    linkedBookId = null
                                    showBookMenu = false
                                    error = null
                                },
                            )
                            linkedBooks.forEach { book ->
                                DropdownMenuItem(
                                    text = { Text(book.title) },
                                    onClick = {
                                        linkedBookId = book.id
                                        showBookMenu = false
                                        error = null
                                    },
                                )
                            }
                        }
                    }
                }
                DatePicker(
                    state = dateState,
                    title = null,
                    headline = null,
                    showModeToggle = true,
                )
                MediaClubPillButton(
                    label = selectedTime?.format(MEETING_TIME_12H) ?: "Pick a time",
                    centered = true,
                    fillWidth = true,
                    enabled = !saving,
                    onClick = { showTimePicker = true },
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
                enabled = !saving,
                onClick = { save() },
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

    if (showTimePicker) {
        ItemMeetingTimePickerDialog(
            initialTime = selectedTime ?: defaultItemMeetingTime(zone),
            onDismiss = { showTimePicker = false },
            onConfirm = { picked ->
                selectedTime = picked
                showTimePicker = false
                error = null
            },
        )
    }
}

private fun defaultItemMeetingTime(zone: ZoneId): LocalTime {
    val next = LocalTime.now(zone).plusHours(1)
    return if (next.hour == 0) {
        LocalTime.of(19, 30)
    } else {
        next.withMinute(0).withSecond(0).withNano(0)
    }
}
