package com.flo.mediaclub.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.flo.mediaclub.R
import com.flo.mediaclub.data.ClubBook
import com.flo.mediaclub.data.ClubMeeting
import com.flo.mediaclub.data.ClubRepository
import com.flo.mediaclub.data.ClubSeries
import com.flo.mediaclub.data.Member
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.OngoingView
import com.flo.mediaclub.domain.SeriesFrequency
import com.flo.mediaclub.ui.components.MediaClubFilterPill
import com.flo.mediaclub.ui.components.MediaClubPillButton
import com.flo.mediaclub.ui.components.MediaTypeSegmentedButton
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.WeekFields
import java.util.Locale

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
 * Shared add/edit meeting dialog used by item detail, the meetings screen, and
 * club settings. Regular meetings add the repeat and picker-rotation controls;
 * regular creation is opened from club settings.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddMeetingDialog(
    repository: ClubRepository,
    initialDate: LocalDate,
    onDismiss: () -> Unit,
    fixedBook: ClubBook? = null,
    editingMeeting: ClubMeeting? = null,
    editingSeries: ClubSeries? = null,
    regularMeeting: Boolean = false,
) {
    val zone = remember { ZoneId.systemDefault() }
    val regularMode = regularMeeting || editingSeries != null
    val effectiveInitialDate = editingSeries?.startDate ?: initialDate
    val dateState = rememberDatePickerState(
        initialSelectedDateMillis = effectiveInitialDate.toPickerMillis(),
    )
    val initialTime = remember(
        editingSeries?.id,
        editingSeries?.hasTime,
        editingSeries?.localTime,
        editingMeeting?.id,
        editingMeeting?.hasTime,
        editingMeeting?.startsAt,
    ) {
        when {
            editingSeries != null -> editingSeries.localTime.takeIf { editingSeries.hasTime }
            editingMeeting != null -> editingMeeting.startsAt
                .takeIf { editingMeeting.hasTime }
                ?.atZone(zone)
                ?.toLocalTime()
                ?.withSecond(0)
                ?.withNano(0)
            else -> null
        }
    }
    var linkedBookId by remember(
        effectiveInitialDate,
        fixedBook?.id,
        editingMeeting?.id,
        editingSeries?.id,
    ) {
        mutableStateOf(fixedBook?.id ?: editingMeeting?.bookId)
    }
    var showBookMenu by remember { mutableStateOf(false) }
    var mediaSearch by remember { mutableStateOf("") }
    var ongoingOnly by remember { mutableStateOf(true) }
    var mediaTypeFilter by remember { mutableStateOf(MediaType.values().toSet()) }
    val bookFocusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    var selectedTime by remember(
        effectiveInitialDate,
        fixedBook?.id,
        editingMeeting?.id,
        editingSeries?.id,
        editingSeries?.hasTime,
        editingSeries?.localTime,
    ) {
        mutableStateOf(initialTime)
    }
    var frequency by remember(editingSeries?.id, editingSeries?.frequency) {
        mutableStateOf(editingSeries?.frequency ?: SeriesFrequency.WEEKLY)
    }
    var rotation by remember(editingSeries?.id) {
        mutableStateOf(editingSeries?.rotation ?: emptyList())
    }
    var showRepeatMenu by remember { mutableStateOf(false) }
    var showTimePicker by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val selectedDate = dateState.selectedDateMillis?.let(::pickerMillisToLocalDate)
        ?: effectiveInitialDate
    val linkedBooks = repository.books
    val ongoingIds = remember(linkedBooks, repository.currentMemberId) {
        OngoingView.filter(
            items = linkedBooks,
            now = Instant.now(),
            activityOf = { it.activity },
            viewerParticipationOf = { it.participationOf(repository.currentMemberId) },
        ).mapTo(mutableSetOf()) { it.id }
    }
    val visibleLinkedBooks = remember(
        linkedBooks,
        mediaSearch,
        mediaTypeFilter,
        ongoingOnly,
        ongoingIds,
    ) {
        filterMeetingLinkedMedia(
            books = linkedBooks,
            query = mediaSearch,
            mediaTypes = mediaTypeFilter,
            ongoingIds = ongoingIds.takeIf { ongoingOnly },
        )
    }
    val dialogTitle = when {
        editingSeries != null -> "Edit regular meeting"
        regularMeeting -> "Add regular meeting"
        editingMeeting != null -> "Edit meeting"
        else -> "Add meeting"
    }

    LaunchedEffect(showBookMenu) {
        if (showBookMenu) {
            bookFocusRequester.requestFocus()
        } else {
            mediaSearch = ""
            focusManager.clearFocus()
        }
    }

    fun save() {
        if (saving) return
        val fallbackError = when {
            editingSeries != null -> "Could not save the regular meeting."
            regularMeeting -> "Could not create the regular meeting."
            editingMeeting != null -> "Could not save the meeting."
            else -> "Could not add the meeting."
        }
        val onResult: (Result<Unit>) -> Unit = { result ->
            saving = false
            result.onSuccess { onDismiss() }
                .onFailure { failure ->
                    error = failure.message ?: fallbackError
                }
        }
        error = null
        if (regularMode) {
            val hasTime = selectedTime != null
            val timeValue = selectedTime ?: LocalTime.MIDNIGHT
            if (editingSeries != null) {
                val startDateChange = selectedDate.takeIf { it != editingSeries.startDate }
                val frequencyChange = frequency.takeIf { it != editingSeries.frequency }
                val timeChange = selectedTime?.takeIf {
                    !editingSeries.hasTime || it != editingSeries.localTime
                }
                val rotationChange = rotation.takeIf { it != editingSeries.rotation }
                val hasTimeChange = hasTime.takeIf { it != editingSeries.hasTime }
                if (
                    startDateChange == null &&
                    frequencyChange == null &&
                    timeChange == null &&
                    rotationChange == null &&
                    hasTimeChange == null
                ) {
                    onDismiss()
                    return
                }
                saving = true
                repository.updateSeries(
                    seriesId = editingSeries.id,
                    startDate = startDateChange,
                    frequency = frequencyChange,
                    localTime = timeChange,
                    rotation = rotationChange,
                    hasTime = hasTimeChange,
                    onResult = onResult,
                )
            } else {
                saving = true
                repository.createSeries(
                    startDate = selectedDate,
                    frequency = frequency,
                    localTime = timeValue,
                    timeZone = zone.id,
                    rotation = rotation,
                    hasTime = hasTime,
                    onResult = onResult,
                )
            }
        } else {
            val startsAt = meetingStartsAt(
                date = selectedDate,
                time = selectedTime,
                deviceZone = zone,
                dateOnlyZone = editingMeeting?.dateOnlyZone(repository.series) ?: ZoneOffset.UTC,
            )
            saving = true
            if (editingMeeting != null) {
                repository.updateMeeting(
                    meetingId = editingMeeting.id,
                    startsAt = startsAt,
                    bookId = fixedBook?.id ?: linkedBookId,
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
    }

    Dialog(
        onDismissRequest = { if (!saving) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(vertical = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            // Material3's DatePicker needs a 360 dp container for its 7 x 48 dp
            // day grid. Keep a small margin when the phone is wide enough, and
            // use the full width on 360 dp phones so Friday/Saturday never clip.
            val horizontalMargin = if (maxWidth >= 376.dp) 12.dp else 0.dp
            Surface(
                modifier = Modifier
                    .padding(horizontal = horizontalMargin)
                    .widthIn(max = 420.dp)
                    .fillMaxWidth(),
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 6.dp,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = dialogTitle,
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.padding(horizontal = 24.dp),
                    )
                    if (!regularMode) {
                        if (fixedBook != null) {
                            Text(
                                text = "Linked to ${fixedBook.title}",
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.padding(horizontal = 24.dp),
                            )
                        } else {
                            val selectedMediaTitle = linkedBooks
                                .firstOrNull { it.id == linkedBookId }
                                ?.title
                            ExposedDropdownMenuBox(
                                expanded = showBookMenu && !saving,
                                onExpandedChange = { expanded ->
                                    if (!saving) {
                                        if (expanded) {
                                            mediaSearch = ""
                                            ongoingOnly = true
                                            mediaTypeFilter = MediaType.values().toSet()
                                        }
                                        showBookMenu = expanded
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 24.dp),
                            ) {
                                val menuOpen = showBookMenu && !saving
                                OutlinedTextField(
                                    value = if (showBookMenu) {
                                        mediaSearch
                                    } else {
                                        selectedMediaTitle.orEmpty()
                                    },
                                    onValueChange = { input ->
                                        if (showBookMenu) mediaSearch = input
                                    },
                                    readOnly = !showBookMenu,
                                    singleLine = true,
                                    enabled = !saving,
                                    placeholder = {
                                        Text(
                                            text = selectedMediaTitle ?: "No linked media (optional)",
                                            style = MaterialTheme.typography.titleMedium,
                                        )
                                    },
                                    textStyle = MaterialTheme.typography.titleMedium,
                                    shape = if (showBookMenu) {
                                        RoundedCornerShape(
                                            topStart = 14.dp,
                                            topEnd = 14.dp,
                                        )
                                    } else {
                                        MaterialTheme.shapes.large
                                    },
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedContainerColor = if (showBookMenu) {
                                            MaterialTheme.colorScheme.surfaceContainerHigh
                                        } else {
                                            Color.Transparent
                                        },
                                        unfocusedContainerColor = Color.Transparent,
                                        disabledContainerColor = Color.Transparent,
                                        focusedBorderColor = if (showBookMenu) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            Color.Transparent
                                        },
                                        unfocusedBorderColor = Color.Transparent,
                                        disabledBorderColor = Color.Transparent,
                                        focusedTextColor = if (!showBookMenu) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                        unfocusedTextColor = if (!showBookMenu) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                        disabledTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        focusedPlaceholderColor = if (!showBookMenu) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        unfocusedPlaceholderColor = if (!showBookMenu) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        focusedTrailingIconColor = MaterialTheme.colorScheme.primary,
                                        unfocusedTrailingIconColor = if (!showBookMenu) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        cursorColor = MaterialTheme.colorScheme.primary,
                                    ),
                                    trailingIcon = {
                                        ExposedDropdownMenuDefaults.TrailingIcon(
                                            expanded = showBookMenu,
                                            modifier = Modifier.size(28.dp),
                                        )
                                    },
                                    modifier = Modifier
                                        .menuAnchor(
                                            ExposedDropdownMenuAnchorType.PrimaryEditable,
                                            enabled = !saving,
                                        )
                                        .focusRequester(bookFocusRequester)
                                        .fillMaxWidth(),
                                )
                                ExposedDropdownMenu(
                                    expanded = menuOpen,
                                    onDismissRequest = {
                                        showBookMenu = false
                                    },
                                    shape = RoundedCornerShape(
                                        topStart = 0.dp,
                                        topEnd = 0.dp,
                                        bottomStart = 14.dp,
                                        bottomEnd = 14.dp,
                                    ),
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                                    tonalElevation = 0.dp,
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(max = 220.dp)
                                            .verticalScroll(rememberScrollState()),
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("No linked media (optional)") },
                                            onClick = {
                                                linkedBookId = null
                                                showBookMenu = false
                                                error = null
                                            },
                                            trailingIcon = if (linkedBookId == null) {
                                                {
                                                    Icon(
                                                        imageVector = ImageVector.vectorResource(
                                                            R.drawable.check,
                                                        ),
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.primary,
                                                    )
                                                }
                                            } else {
                                                null
                                            },
                                        )
                                        visibleLinkedBooks.forEach { book ->
                                            DropdownMenuItem(
                                                text = {
                                                    Column(
                                                        verticalArrangement = Arrangement.spacedBy(
                                                            2.dp,
                                                        ),
                                                    ) {
                                                        Text(
                                                            text = book.title,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                        )
                                                        val subtitle = buildList {
                                                            add(mediaTypeLabel(book.mediaType))
                                                            book.releaseYear?.let {
                                                                add(it.toString())
                                                            }
                                                            if (book.authors.isNotEmpty()) {
                                                                add(book.authorsLabel())
                                                            }
                                                        }.joinToString(" · ")
                                                        Text(
                                                            text = subtitle,
                                                            style = MaterialTheme.typography
                                                                .bodySmall,
                                                            color = MaterialTheme.colorScheme
                                                                .onSurfaceVariant,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                        )
                                                    }
                                                },
                                                onClick = {
                                                    linkedBookId = book.id
                                                    showBookMenu = false
                                                    error = null
                                                },
                                                trailingIcon = if (linkedBookId == book.id) {
                                                    {
                                                        Icon(
                                                            imageVector = ImageVector.vectorResource(
                                                                R.drawable.check,
                                                            ),
                                                            contentDescription = null,
                                                            tint = MaterialTheme.colorScheme.primary,
                                                        )
                                                    }
                                                } else {
                                                    null
                                                },
                                            )
                                        }
                                        if (visibleLinkedBooks.isEmpty()) {
                                            Text(
                                                text = "No matching media.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.padding(
                                                    horizontal = 16.dp,
                                                    vertical = 12.dp,
                                                ),
                                            )
                                        }
                                    }
                                    HorizontalDivider()
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 6.dp),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        MediaClubFilterPill(
                                            label = "Ongoing",
                                            selected = ongoingOnly,
                                            onClick = { ongoingOnly = !ongoingOnly },
                                            modifier = Modifier.height(30.dp),
                                        )
                                        MediaTypeSegmentedButton(
                                            selected = mediaTypeFilter,
                                            onSelectionChange = { mediaTypeFilter = it },
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(
                                    enabled = !saving,
                                    role = Role.Button,
                                    onClick = { showTimePicker = true },
                                )
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            Text(
                                text = selectedTime?.format(MEETING_TIME_12H)
                                    ?: "Pick a time (optional)",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        if (selectedTime != null) {
                            TextButton(
                                enabled = !saving,
                                onClick = {
                                    selectedTime = null
                                    error = null
                                },
                            ) {
                                Text("Clear")
                            }
                        }
                    }
                    val displayedMonth = pickerMillisToLocalDate(dateState.displayedMonthMillis)
                    val weekRows = calendarWeekRows(
                        monthStart = displayedMonth,
                        firstDayOfWeek = WeekFields.of(Locale.getDefault()).firstDayOfWeek,
                    )
                    // Month/year header (56 dp) + weekday row (48 dp) + one row per
                    // week actually needed, so short months don't leave empty calendar
                    // rows between the grid and the dialog actions. Measure the picker
                    // unbounded so its internal 6-row grid isn't compressed or shifted
                    // into the weekday header; the box clips the unused bottom rows.
                    val datePickerHeight = 104.dp + 48.dp * weekRows
                    Text(
                        text = formatMeetingDialogDate(selectedDate),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 40.dp, top = 16.dp, end = 24.dp),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(datePickerHeight)
                            .clipToBounds(),
                    ) {
                        DatePicker(
                            state = dateState,
                            title = null,
                            headline = null,
                            showModeToggle = false,
                            modifier = Modifier
                                .fillMaxWidth()
                                .wrapContentHeight(
                                    unbounded = true,
                                    align = Alignment.Top,
                                ),
                        )
                    }
                    if (regularMode) {
                        Column(
                            modifier = Modifier.padding(horizontal = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "Repeat",
                                style = MaterialTheme.typography.labelLarge,
                            )
                            Box {
                                MediaClubPillButton(
                                    label = seriesFrequencyLabel(frequency, selectedDate),
                                    centered = true,
                                    fillWidth = true,
                                    enabled = !saving,
                                    onClick = { showRepeatMenu = true },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                DropdownMenu(
                                    expanded = showRepeatMenu,
                                    onDismissRequest = { showRepeatMenu = false },
                                ) {
                                    listOf(SeriesFrequency.WEEKLY, SeriesFrequency.MONTHLY)
                                        .forEach { option ->
                                            DropdownMenuItem(
                                                text = {
                                                    Text(seriesFrequencyLabel(option, selectedDate))
                                                },
                                                onClick = {
                                                    frequency = option
                                                    showRepeatMenu = false
                                                    error = null
                                                },
                                            )
                                        }
                                }
                            }
                            Text(
                                text = "Starts on the selected date and repeats with no end date.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (regularMode) {
                        Text(
                            text = "Timezone: ${editingSeries?.timeZone ?: zone.id}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 24.dp),
                        )
                        RotationEditor(
                            rotation = rotation,
                            members = repository.members,
                            enabled = !saving,
                            onChange = {
                                rotation = it
                                error = null
                            },
                            modifier = Modifier.padding(horizontal = 24.dp),
                        )
                    }
                    error?.let { message ->
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(horizontal = 24.dp),
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(
                            enabled = !saving,
                            onClick = onDismiss,
                        ) {
                            Text(
                                text = "Cancel",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(
                            enabled = !saving,
                            onClick = { save() },
                        ) {
                            Text(if (saving) "Saving..." else "Save")
                        }
                    }
                }
            }
        }
    }

    if (showTimePicker) {
        MeetingTimePickerDialog(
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

@Composable
private fun RotationEditor(
    rotation: List<String>,
    members: List<Member>,
    enabled: Boolean,
    onChange: (List<String>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val names = members.associate { it.id to it.name }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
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
        val available = members.filter { !it.isFormer && it.id !in rotation }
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
                    MediaClubPillButton(
                        label = member.name,
                        enabled = enabled,
                        onClick = { onChange(rotation + member.id) },
                    )
                }
            }
        }
    }
}

internal fun filterMeetingLinkedMedia(
    books: List<ClubBook>,
    query: String,
    mediaTypes: Set<MediaType>,
    ongoingIds: Set<String>?,
): List<ClubBook> {
    val normalizedQuery = query.trim()
    return books.filter { book ->
        val matchesOngoing = ongoingIds == null || book.id in ongoingIds
        val matchesType = book.mediaType in mediaTypes
        val matchesSearch = normalizedQuery.isEmpty() ||
            book.title.contains(normalizedQuery, ignoreCase = true) ||
            book.authors.any { it.contains(normalizedQuery, ignoreCase = true) }
        matchesOngoing && matchesType && matchesSearch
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
