package com.flo.mediaclub.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.TimePickerDialogDefaults
import androidx.compose.material3.TimePickerDisplayMode
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.R
import com.flo.mediaclub.data.ClubBook
import com.flo.mediaclub.data.ClubMeeting
import com.flo.mediaclub.data.ClubRepository
import com.flo.mediaclub.data.ClubSeries
import com.flo.mediaclub.data.Member
import com.flo.mediaclub.domain.SeriesFrequency
import com.flo.mediaclub.ui.components.MediaClubCard
import com.flo.mediaclub.ui.components.MediaClubFilterPill
import com.flo.mediaclub.ui.components.MediaClubPillButton
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

/** The repeat choices offered by the meeting editor. */
internal enum class MeetingRecurrence { NONE, WEEKLY, MONTHLY }

private fun MeetingRecurrence.toFrequency(): SeriesFrequency? = when (this) {
    MeetingRecurrence.NONE -> null
    MeetingRecurrence.WEEKLY -> SeriesFrequency.WEEKLY
    MeetingRecurrence.MONTHLY -> SeriesFrequency.MONTHLY
}

internal fun recurrenceOptionLabel(choice: MeetingRecurrence, date: LocalDate): String = when (choice) {
    MeetingRecurrence.NONE -> "Does not repeat"
    MeetingRecurrence.WEEKLY -> weeklyRecurrenceLabel(date)
    MeetingRecurrence.MONTHLY -> monthlyRecurrenceLabel(date)
}

/** What the shared meeting editor is opened for. */
internal sealed interface MeetingEditorTarget {
    data class New(val date: LocalDate, val bookId: String? = null) : MeetingEditorTarget
    data class Meeting(val meeting: ClubMeeting) : MeetingEditorTarget
    data class Series(val series: ClubSeries) : MeetingEditorTarget
}

/**
 * One editor for one-time meetings and weekly regular meetings, mirroring how
 * calendar apps add both from the same screen. Editing a meeting also hosts
 * Unlink and Delete so the item page stays uncluttered.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MeetingEditorScreen(
    repository: ClubRepository,
    target: MeetingEditorTarget,
    onDismiss: () -> Unit,
) {
    val zone = remember { ZoneId.systemDefault() }
    val existingMeeting = (target as? MeetingEditorTarget.Meeting)?.meeting
    val existingSeries = (target as? MeetingEditorTarget.Series)?.series
    val newTarget = target as? MeetingEditorTarget.New
    val books = repository.books
    val members = repository.members

    val initialDate = remember(target) {
        existingSeries?.startDate
            ?: existingMeeting?.displayDate(repository.series, zone)
            ?: newTarget?.date
            ?: LocalDate.now(zone)
    }
    var date by remember(target) { mutableStateOf(initialDate) }
    var recurrence by remember(target) {
        mutableStateOf(
            when (existingSeries?.frequency) {
                SeriesFrequency.WEEKLY -> MeetingRecurrence.WEEKLY
                SeriesFrequency.MONTHLY -> MeetingRecurrence.MONTHLY
                null -> MeetingRecurrence.NONE
            },
        )
    }
    val recurrenceOptions = remember(target) {
        when {
            existingSeries != null -> listOf(MeetingRecurrence.WEEKLY, MeetingRecurrence.MONTHLY)
            existingMeeting != null -> listOf(MeetingRecurrence.NONE)
            else -> listOf(
                MeetingRecurrence.NONE,
                MeetingRecurrence.WEEKLY,
                MeetingRecurrence.MONTHLY,
            )
        }
    }
    var hasTime by remember(target) {
        mutableStateOf(existingSeries?.hasTime ?: existingMeeting?.hasTime ?: true)
    }
    var time by remember(target) {
        mutableStateOf(
            when {
                existingSeries != null ->
                    if (existingSeries.hasTime) existingSeries.localTime else DEFAULT_MEETING_TIME
                existingMeeting != null ->
                    if (existingMeeting.hasTime) {
                        existingMeeting.startsAt.atZone(zone).toLocalTime()
                            .withSecond(0)
                            .withNano(0)
                    } else {
                        DEFAULT_MEETING_TIME
                    }
                else -> defaultMeetingTime(zone)
            },
        )
    }
    var rotation by remember(target) {
        mutableStateOf(existingSeries?.rotation ?: emptyList())
    }
    var linkedBookId by remember(target) {
        mutableStateOf(existingMeeting?.bookId ?: newTarget?.bookId)
    }
    var showDatePicker by remember { mutableStateOf(false) }
    var showTimePicker by remember { mutableStateOf(false) }
    var showRecurrenceMenu by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var unlinking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val busy = saving || unlinking

    val title = when {
        existingSeries != null -> "Edit regular meeting"
        existingMeeting != null -> "Edit meeting"
        else -> "New meeting"
    }

    fun save() {
        if (busy) return
        error = null
        val frequency = recurrence.toFrequency()
        if (frequency != null) {
            val timeValue = if (hasTime) time else LocalTime.MIDNIGHT
            if (existingSeries != null) {
                val startDateChange = date.takeIf { it != existingSeries.startDate }
                val frequencyChange = frequency.takeIf { it != existingSeries.frequency }
                val timeChange = if (
                    hasTime && (!existingSeries.hasTime || time != existingSeries.localTime)
                ) {
                    time
                } else {
                    null
                }
                val rotationChange = rotation.takeIf { it != existingSeries.rotation }
                val hasTimeChange = hasTime.takeIf { it != existingSeries.hasTime }
                if (
                    startDateChange == null &&
                    frequencyChange == null &&
                    timeChange == null &&
                    rotationChange == null &&
                    hasTimeChange == null
                ) {
                    onDismiss()
                } else {
                    saving = true
                    repository.updateSeries(
                        seriesId = existingSeries.id,
                        startDate = startDateChange,
                        frequency = frequencyChange,
                        localTime = timeChange,
                        rotation = rotationChange,
                        hasTime = hasTimeChange,
                    ) { result ->
                        saving = false
                        result.onSuccess { onDismiss() }
                            .onFailure {
                                error = it.message ?: "Could not save the regular meeting."
                            }
                    }
                }
            } else {
                saving = true
                repository.createSeries(
                    startDate = date,
                    frequency = frequency,
                    localTime = timeValue,
                    timeZone = zone.id,
                    rotation = rotation,
                    hasTime = hasTime,
                ) { result ->
                    saving = false
                    result.onSuccess { onDismiss() }
                        .onFailure {
                            error = it.message ?: "Could not create the regular meeting."
                        }
                }
            }
        } else {
            val startsAt = meetingStartsAt(
                date = date,
                time = if (hasTime) time else null,
                deviceZone = zone,
                dateOnlyZone = existingMeeting?.dateOnlyZone(repository.series) ?: ZoneOffset.UTC,
            )
            saving = true
            val callback: (Result<Unit>) -> Unit = { result ->
                saving = false
                result.onSuccess { onDismiss() }
                    .onFailure { error = it.message ?: "Could not save the meeting." }
            }
            if (existingMeeting != null) {
                repository.updateMeeting(
                    meetingId = existingMeeting.id,
                    startsAt = startsAt,
                    bookId = linkedBookId,
                    hasTime = hasTime,
                    onResult = callback,
                )
            } else {
                repository.createMeeting(
                    startsAt = startsAt,
                    bookId = linkedBookId,
                    hasTime = hasTime,
                    onResult = callback,
                )
            }
        }
    }

    fun unlink() {
        val meeting = existingMeeting ?: return
        if (busy) return
        unlinking = true
        error = null
        repository.updateMeeting(
            meetingId = meeting.id,
            startsAt = meeting.startsAt,
            bookId = null,
            hasTime = meeting.hasTime,
        ) { result ->
            unlinking = false
            result.onSuccess { onDismiss() }
                .onFailure { error = it.message ?: "Could not unlink the meeting." }
        }
    }

    fun delete() {
        if (busy) return
        when {
            existingSeries != null -> {
                repository.deleteSeries(existingSeries.id)
                onDismiss()
            }
            existingMeeting != null -> {
                repository.cancelMeeting(existingMeeting.id)
                onDismiss()
            }
        }
    }

    BackHandler {
        if (!busy) onDismiss()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = { if (!busy) onDismiss() }, enabled = !busy) {
                        Icon(
                            imageVector = ImageVector.vectorResource(R.drawable.arrow_back),
                            contentDescription = "Back",
                        )
                    }
                },
            )
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.onSurface,
                tonalElevation = 0.dp,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MediaClubPillButton(
                        label = "Cancel",
                        centered = true,
                        fillWidth = true,
                        enabled = !busy,
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                    )
                    MediaClubPillButton(
                        label = if (saving) "Saving..." else "Save",
                        primary = true,
                        centered = true,
                        fillWidth = true,
                        enabled = !busy,
                        onClick = { save() },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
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
            MediaClubCard(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = if (recurrence == MeetingRecurrence.NONE) "Date" else "Start date",
                        style = MaterialTheme.typography.labelLarge,
                    )
                    MediaClubPillButton(
                        label = date.format(MEETING_DAY_FORMAT),
                        centered = true,
                        fillWidth = true,
                        enabled = !busy,
                        onClick = { showDatePicker = true },
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Repeat",
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Box {
                        MediaClubPillButton(
                            label = recurrenceOptionLabel(recurrence, date),
                            centered = true,
                            fillWidth = true,
                            enabled = !busy && recurrenceOptions.size > 1,
                            onClick = { showRecurrenceMenu = true },
                        )
                        DropdownMenu(
                            expanded = showRecurrenceMenu,
                            onDismissRequest = { showRecurrenceMenu = false },
                        ) {
                            recurrenceOptions.forEach { option ->
                                DropdownMenuItem(
                                    text = { Text(recurrenceOptionLabel(option, date)) },
                                    onClick = {
                                        recurrence = option
                                        showRecurrenceMenu = false
                                        error = null
                                    },
                                )
                            }
                        }
                    }
                    Text(
                        text = when (recurrence) {
                            MeetingRecurrence.NONE -> "One-time meeting."
                            else -> "Starts on the selected date and repeats with no end date."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Include time",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Switch(
                        checked = hasTime,
                        onCheckedChange = {
                            hasTime = it
                            error = null
                        },
                        enabled = !busy,
                    )
                }
                if (hasTime) {
                    MediaClubPillButton(
                        label = "Time: ${time.format(MEETING_TIME_FORMAT)}",
                        centered = true,
                        fillWidth = true,
                        enabled = !busy,
                        onClick = { showTimePicker = true },
                    )
                }
                Text(
                    text = when {
                        existingSeries != null -> "Timezone: ${existingSeries.timeZone}"
                        else -> "Times use your device timezone ($zone)."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (recurrence == MeetingRecurrence.NONE) {
                LinkedBookList(
                    books = books,
                    linkedBookId = linkedBookId,
                    enabled = !busy,
                    onSelect = {
                        linkedBookId = it
                        error = null
                    },
                )
            }

            if (recurrence != MeetingRecurrence.NONE) {
                RotationEditor(
                    rotation = rotation,
                    members = members,
                    enabled = !busy,
                    onChange = { rotation = it },
                )
            }

            error?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            if (existingMeeting != null) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                if (existingMeeting.bookId != null) {
                    MediaClubPillButton(
                        label = if (unlinking) "Unlinking..." else "Unlink",
                        centered = true,
                        fillWidth = true,
                        enabled = !busy,
                        onClick = { unlink() },
                    )
                }
                MediaClubPillButton(
                    label = "Delete",
                    centered = true,
                    fillWidth = true,
                    contentColor = MaterialTheme.colorScheme.error,
                    enabled = !busy,
                    onClick = { showDeleteDialog = true },
                )
            }

            if (existingSeries != null) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                MediaClubPillButton(
                    label = "Delete regular meeting",
                    centered = true,
                    fillWidth = true,
                    contentColor = MaterialTheme.colorScheme.error,
                    enabled = !busy,
                    onClick = { showDeleteDialog = true },
                )
            }
        }
    }

    if (showDatePicker) {
        val state = rememberDatePickerState(initialSelectedDateMillis = date.toPickerMillis())
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        state.selectedDateMillis?.let { date = pickerMillisToLocalDate(it) }
                        showDatePicker = false
                        error = null
                    },
                ) {
                    Text("OK")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text("Cancel")
                }
            },
        ) {
            DatePicker(state = state, showModeToggle = true)
        }
    }

    if (showTimePicker) {
        MeetingTimePickerDialog(
            initialTime = time,
            onDismiss = { showTimePicker = false },
            onConfirm = {
                time = it
                showTimePicker = false
                error = null
            },
        )
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = {
                Text(if (existingSeries != null) "Delete regular meeting?" else "Delete meeting?")
            },
            text = {
                Text(
                    if (existingSeries != null) {
                        "This deletes the regular meeting and removes its future occurrences. Past meetings stay."
                    } else {
                        "Deleted meetings stay visible as canceled and cannot be edited or given RSVPs."
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteDialog = false
                        delete()
                    },
                ) {
                    Text(
                        text = if (existingSeries != null) "Delete regular meeting" else "Delete",
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text("Keep")
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MeetingTimePickerDialog(
    initialTime: LocalTime,
    onDismiss: () -> Unit,
    onConfirm: (LocalTime) -> Unit,
) {
    val state = rememberTimePickerState(
        initialHour = initialTime.hour,
        initialMinute = initialTime.minute,
        is24Hour = true,
    )
    var displayMode by remember { mutableStateOf(TimePickerDisplayMode.Picker) }
    TimePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = { onConfirm(LocalTime.of(state.hour, state.minute)) }) {
                Text("OK")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
        title = { TimePickerDialogDefaults.Title(displayMode = displayMode) },
        modeToggleButton = {
            TimePickerDialogDefaults.DisplayModeToggle(
                onDisplayModeChange = {
                    displayMode = if (displayMode == TimePickerDisplayMode.Picker) {
                        TimePickerDisplayMode.Input
                    } else {
                        TimePickerDisplayMode.Picker
                    }
                },
                displayMode = displayMode,
            )
        },
    ) {
        if (displayMode == TimePickerDisplayMode.Input) {
            TimeInput(state = state)
        } else {
            TimePicker(state = state)
        }
    }
}

@Composable
private fun LinkedBookList(
    books: List<ClubBook>,
    linkedBookId: String?,
    enabled: Boolean,
    onSelect: (String?) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "Linked book (optional)",
            style = MaterialTheme.typography.labelLarge,
        )
        MediaClubCard(contentPadding = 6.dp) {
            if (books.isEmpty()) {
                Text(
                    text = "No books in the library yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(12.dp),
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp)
                        .padding(vertical = 4.dp),
                ) {
                    item(key = "none") {
                        BookOptionRow(
                            label = "No linked book",
                            selected = linkedBookId == null,
                            enabled = enabled,
                            onSelect = { onSelect(null) },
                        )
                    }
                    items(books, key = { it.id }) { book ->
                        BookOptionRow(
                            label = book.title,
                            selected = linkedBookId == book.id,
                            enabled = enabled,
                            onSelect = { onSelect(book.id) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BookOptionRow(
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
            .padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun RotationEditor(
    rotation: List<String>,
    members: List<Member>,
    enabled: Boolean,
    onChange: (List<String>) -> Unit,
) {
    val names = members.associate { it.id to it.name }
    MediaClubCard(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "Picker rotation",
            style = MaterialTheme.typography.labelLarge,
        )
        if (rotation.isEmpty()) {
            Text(
                text = "No one is in the rotation yet.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        rotation.forEachIndexed { index, memberId ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = names[memberId] ?: memberId,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = {
                        val next = rotation.toMutableList()
                        val moved = next.removeAt(index)
                        next.add(index - 1, moved)
                        onChange(next)
                    },
                    enabled = enabled && index > 0,
                ) {
                    Text("Up")
                }
                TextButton(
                    onClick = {
                        val next = rotation.toMutableList()
                        val moved = next.removeAt(index)
                        next.add(index + 1, moved)
                        onChange(next)
                    },
                    enabled = enabled && index < rotation.lastIndex,
                ) {
                    Text("Down")
                }
                TextButton(
                    onClick = { onChange(rotation - memberId) },
                    enabled = enabled,
                ) {
                    Text("Remove")
                }
            }
        }
        val available = members.filter { it.id !in rotation }
        if (available.isNotEmpty()) {
            Text(
                text = "Add member",
                style = MaterialTheme.typography.labelLarge,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                available.forEach { member ->
                    MediaClubFilterPill(
                        label = member.name,
                        selected = false,
                        enabled = enabled,
                        onClick = { onChange(rotation + member.id) },
                    )
                }
            }
        }
    }
}

private val DEFAULT_MEETING_TIME: LocalTime = LocalTime.of(19, 30)

private fun defaultMeetingTime(zone: ZoneId): LocalTime {
    val now = LocalTime.now(zone)
    val next = now.plusHours(1)
    return if (next.hour == 0) DEFAULT_MEETING_TIME else next.withMinute(0).withSecond(0).withNano(0)
}
