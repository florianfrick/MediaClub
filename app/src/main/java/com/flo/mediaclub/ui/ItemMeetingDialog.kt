package com.flo.mediaclub.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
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
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ItemMeetingDialog(
    book: ClubBook,
    repository: ClubRepository,
    onDismiss: () -> Unit,
) {
    val zone = remember { ZoneId.systemDefault() }
    val initialDate = remember(book.id) { LocalDate.now(zone) }
    val dateState = rememberDatePickerState(
        initialSelectedDateMillis = initialDate.toPickerMillis(),
    )
    var selectedTime by remember(book.id) { mutableStateOf<LocalTime?>(null) }
    var showTimePicker by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun save() {
        if (saving) return
        val date = dateState.selectedDateMillis?.let(::pickerMillisToLocalDate) ?: initialDate
        val startsAt = meetingStartsAt(
            date = date,
            time = selectedTime,
            deviceZone = zone,
            dateOnlyZone = ZoneOffset.UTC,
        )
        saving = true
        error = null
        repository.createMeeting(
            startsAt = startsAt,
            bookId = book.id,
            hasTime = selectedTime != null,
        ) { result ->
            saving = false
            result.onSuccess { onDismiss() }
                .onFailure { failure ->
                    error = failure.message ?: "Could not add the meeting."
                }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("Add meeting") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Linked to ${book.title}",
                    style = MaterialTheme.typography.titleMedium,
                )
                DatePicker(
                    state = dateState,
                    showModeToggle = false,
                )
                MediaClubPillButton(
                    label = selectedTime?.format(MEETING_TIME_12H) ?: "Pick a time",
                    centered = true,
                    fillWidth = true,
                    enabled = !saving,
                    onClick = { showTimePicker = true },
                )
                Text(
                    text = "Time is optional; leave it unpicked to add a date-only meeting.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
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
