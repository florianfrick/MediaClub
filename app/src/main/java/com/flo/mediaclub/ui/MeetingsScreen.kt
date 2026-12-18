package com.flo.mediaclub.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.material3.Switch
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.R
import com.flo.mediaclub.data.ClubBook
import com.flo.mediaclub.data.ClubMeeting
import com.flo.mediaclub.data.ClubRepository
import com.flo.mediaclub.data.ClubSeries
import com.flo.mediaclub.data.Member
import com.flo.mediaclub.domain.MeetingStatus
import com.flo.mediaclub.domain.Rsvp
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MeetingsScreen(
    repository: ClubRepository,
    onBack: () -> Unit,
) {
    val zone = remember { ZoneId.systemDefault() }
    var displayedMonth by remember { mutableStateOf(YearMonth.now(zone)) }
    var selectedDate by remember { mutableStateOf(LocalDate.now(zone)) }
    var showEditor by remember { mutableStateOf(false) }
    var editingMeetingId by remember { mutableStateOf<String?>(null) }
    var cancelTarget by remember { mutableStateOf<ClubMeeting?>(null) }
    var showSeriesEditor by remember { mutableStateOf(false) }
    var editingSeriesId by remember { mutableStateOf<String?>(null) }
    var stopSeriesTarget by remember { mutableStateOf<ClubSeries?>(null) }

    val gridStart = remember(displayedMonth) { monthGridStart(displayedMonth) }
    val gridEndExclusive = remember(displayedMonth) { monthGridEndExclusive(displayedMonth) }

    LaunchedEffect(gridStart, gridEndExclusive) {
        repository.loadCalendar(
            gridStart.atStartOfDay(zone).toInstant(),
            gridEndExclusive.atStartOfDay(zone).toInstant(),
        )
    }

    val meetingsByDay = remember(repository.meetings, repository.series, zone) {
        repository.meetings.groupBy { it.displayDate(repository.series, zone) }
    }
    val selectedDayMeetings = meetingsByDay[selectedDate].orEmpty()
        .sortedWith(compareBy({ it.startsAt }, { it.id }))

    val showMonth: (YearMonth) -> Unit = { month ->
        displayedMonth = month
        if (YearMonth.from(selectedDate) != month) {
            val today = LocalDate.now(zone)
            selectedDate = if (YearMonth.from(today) == month) today else month.atDay(1)
        }
    }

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
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 88.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Timed meetings are shown in your local timezone.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            repository.errorMessage?.let { message ->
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
            if (repository.isLoading && repository.meetings.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
            }
            MonthCalendar(
                month = displayedMonth,
                selectedDate = selectedDate,
                today = LocalDate.now(zone),
                meetingsByDay = meetingsByDay,
                onPreviousMonth = { showMonth(displayedMonth.minusMonths(1)) },
                onNextMonth = { showMonth(displayedMonth.plusMonths(1)) },
                onToday = { showMonth(YearMonth.now(zone)) },
                onSelectDate = { selectedDate = it },
            )
            Text(
                text = selectedDate.format(DAY_HEADER_FORMAT),
                style = MaterialTheme.typography.titleMedium,
            )
            if (selectedDayMeetings.isEmpty()) {
                Text(
                    text = "No meetings on this day.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                selectedDayMeetings.forEach { meeting ->
                    MeetingCard(
                        meeting = meeting,
                        series = repository.series,
                        books = repository.books,
                        members = repository.members,
                        currentMemberId = repository.currentMemberId,
                        onRsvp = { response -> repository.setRsvp(meeting.id, response) },
                        onEdit = {
                            editingMeetingId = meeting.id
                            showEditor = true
                        },
                        onCancel = { cancelTarget = meeting },
                    )
                }
            }
            HorizontalDivider()
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Regular meetings",
                    style = MaterialTheme.typography.titleSmall,
                )
                TextButton(
                    onClick = {
                        editingSeriesId = null
                        showSeriesEditor = true
                    },
                ) {
                    Text("New regular meeting")
                }
            }
            if (repository.series.isEmpty()) {
                Text(
                    text = "No regular meetings yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                repository.series.forEach { series ->
                    SeriesCard(
                        series = series,
                        members = repository.members,
                        onEdit = {
                            editingSeriesId = series.id
                            showSeriesEditor = true
                        },
                        onStop = { stopSeriesTarget = series },
                    )
                }
            }
        }
    }

    if (showEditor) {
        val editing = editingMeetingId?.let { id -> repository.meetings.firstOrNull { it.id == id } }
        MeetingEditorDialog(
            existing = editing,
            series = repository.series,
            books = repository.books,
            onDismiss = {
                showEditor = false
                editingMeetingId = null
            },
            onSave = { startsAt, bookId, hasTime, onResult ->
                if (editing == null) {
                    repository.createMeeting(startsAt, bookId, hasTime, onResult)
                } else {
                    repository.updateMeeting(editing.id, startsAt, bookId, hasTime, onResult)
                }
            },
        )
    }

    if (showSeriesEditor) {
        val editingSeries = editingSeriesId?.let { id -> repository.series.firstOrNull { it.id == id } }
        SeriesEditorDialog(
            existing = editingSeries,
            members = repository.members,
            onDismiss = {
                showSeriesEditor = false
                editingSeriesId = null
            },
            onSave = { dayOfWeek, localTime, rotation, hasTime, onResult ->
                if (editingSeries == null) {
                    repository.createSeries(
                        dayOfWeek = dayOfWeek,
                        localTime = localTime,
                        timeZone = ZoneId.systemDefault().id,
                        rotation = rotation,
                        hasTime = hasTime,
                        onResult = onResult,
                    )
                } else {
                    val dayChange = dayOfWeek.takeIf { it != editingSeries.dayOfWeek }
                    val timeChange = localTime.takeIf { it != editingSeries.localTime }
                    val rotationChange = rotation.takeIf { it != editingSeries.rotation }
                    val hasTimeChange = hasTime.takeIf { it != editingSeries.hasTime }
                    if (
                        dayChange == null &&
                        timeChange == null &&
                        rotationChange == null &&
                        hasTimeChange == null
                    ) {
                        onResult(Result.success(Unit))
                    } else {
                        repository.updateSeries(
                            seriesId = editingSeries.id,
                            dayOfWeek = dayChange,
                            localTime = timeChange,
                            rotation = rotationChange,
                            hasTime = hasTimeChange,
                            onResult = onResult,
                        )
                    }
                }
            },
        )
    }

    stopSeriesTarget?.let { series ->
        AlertDialog(
            onDismissRequest = { stopSeriesTarget = null },
            title = { Text("Stop regular meeting?") },
            text = {
                Text(
                    "This stops the regular meeting and removes its future occurrences. Past meetings stay.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        repository.deleteSeries(series.id)
                        stopSeriesTarget = null
                    },
                ) {
                    Text("Stop regular meeting", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { stopSeriesTarget = null }) {
                    Text("Keep")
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
                    "Canceled meetings stay visible with canceled state and cannot be edited or given RSVPs.",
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
private fun MonthCalendar(
    month: YearMonth,
    selectedDate: LocalDate,
    today: LocalDate,
    meetingsByDay: Map<LocalDate, List<ClubMeeting>>,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onToday: () -> Unit,
    onSelectDate: (LocalDate) -> Unit,
) {
    val gridStart = remember(month) { monthGridStart(month) }
    val gridEndExclusive = remember(month) { monthGridEndExclusive(month) }
    val weeks = remember(gridStart, gridEndExclusive) {
        val dayCount = ChronoUnit.DAYS.between(gridStart, gridEndExclusive).toInt()
        (0 until dayCount / 7).map { week ->
            (0 until 7).map { day -> gridStart.plusDays((week * 7 + day).toLong()) }
        }
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onPreviousMonth) {
                    Icon(
                        imageVector = ImageVector.vectorResource(R.drawable.arrow_back),
                        contentDescription = "Previous month",
                    )
                }
                Text(
                    text = month.format(MONTH_FORMAT),
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onToday) {
                    Text("Today")
                }
                IconButton(onClick = onNextMonth) {
                    Icon(
                        imageVector = ImageVector.vectorResource(R.drawable.arrow_forward),
                        contentDescription = "Next month",
                    )
                }
            }
            Row(modifier = Modifier.fillMaxWidth()) {
                WEEKDAY_LABELS.forEach { label ->
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            weeks.forEach { week ->
                Row(modifier = Modifier.fillMaxWidth()) {
                    week.forEach { date ->
                        DayCell(
                            date = date,
                            inMonth = YearMonth.from(date) == month,
                            selected = date == selectedDate,
                            today = date == today,
                            meetings = meetingsByDay[date].orEmpty(),
                            onClick = { onSelectDate(date) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.DayCell(
    date: LocalDate,
    inMonth: Boolean,
    selected: Boolean,
    today: Boolean,
    meetings: List<ClubMeeting>,
    onClick: () -> Unit,
) {
    val shape = CircleShape
    val baseModifier = Modifier
        .weight(1f)
        .aspectRatio(1f)
        .padding(2.dp)
        .clip(shape)
    val borderedModifier = if (today && !selected) {
        baseModifier.border(1.dp, MaterialTheme.colorScheme.primary, shape)
    } else {
        baseModifier
    }
    Box(
        modifier = borderedModifier
            .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = date.dayOfMonth.toString(),
                style = MaterialTheme.typography.bodyMedium,
                color = when {
                    selected -> MaterialTheme.colorScheme.onPrimary
                    inMonth -> MaterialTheme.colorScheme.onSurface
                    else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                },
            )
            if (meetings.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    meetings.take(3).forEach { meeting ->
                        val dotColor = when {
                            selected -> MaterialTheme.colorScheme.onPrimary
                            meeting.status == MeetingStatus.CANCELED -> MaterialTheme.colorScheme.error
                            else -> MaterialTheme.colorScheme.primary
                        }
                        Box(
                            modifier = Modifier
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(dotColor),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SeriesCard(
    series: ClubSeries,
    members: List<Member>,
    onEdit: () -> Unit,
    onStop: () -> Unit,
) {
    val names = members.associate { it.id to it.name }
    val dayLabel = DAY_LABELS.getValue(series.dayOfWeek)
    val rotationLabel = if (series.rotation.isEmpty()) {
        "No picker rotation"
    } else {
        series.rotation.joinToString(" → ") { id -> names[id] ?: id }
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = if (series.hasTime) {
                    "Every $dayLabel at ${series.localTime.format(MEETING_TIME_FORMAT)}"
                } else {
                    "Every $dayLabel"
                },
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = "Timezone: ${series.timeZone}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "Picker order: $rotationLabel",
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onEdit) {
                    Text("Edit regular meeting")
                }
                TextButton(onClick = onStop) {
                    Text("Stop regular meeting", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
private fun MeetingCard(
    meeting: ClubMeeting,
    series: List<ClubSeries>,
    books: List<ClubBook>,
    members: List<Member>,
    currentMemberId: String,
    onRsvp: (Rsvp?) -> Unit,
    onEdit: () -> Unit,
    onCancel: () -> Unit,
) {
    val statusLabel = when (meeting.status) {
        MeetingStatus.ACTIVE -> "Scheduled"
        MeetingStatus.CANCELED -> "Canceled"
    } + if (meeting.seriesId != null) " · Regular" else ""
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
                    text = formatMeetingDate(meeting, series, ZoneId.systemDefault()),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = when (meeting.status) {
                        MeetingStatus.ACTIVE -> MaterialTheme.colorScheme.primary
                        MeetingStatus.CANCELED -> MaterialTheme.colorScheme.error
                    },
                )
            }
            if (meeting.seriesId != null) {
                val pickerName = meeting.pickerId?.let { id ->
                    members.firstOrNull { it.id == id }?.name ?: id
                }
                val isMyTurn = meeting.pickerId != null && meeting.pickerId == currentMemberId
                Text(
                    text = when {
                        pickerName == null -> "No picker set"
                        isMyTurn -> "Picker: $pickerName (your turn to pick)"
                        else -> "Picker: $pickerName"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isMyTurn) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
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
                if (meeting.seriesId != null) {
                    Text(
                        text = "Responding No also skips your picker turn for this occurrence.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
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
    series: List<ClubSeries>,
    books: List<ClubBook>,
    onDismiss: () -> Unit,
    onSave: (Instant, String?, Boolean, (Result<Unit>) -> Unit) -> Unit,
) {
    val zone = remember { ZoneId.systemDefault() }
    val initialLocal = remember(existing?.id) {
        (existing?.startsAt ?: Instant.now().plusSeconds(3600))
            .atZone(zone)
            .toLocalDateTime()
            .withSecond(0)
            .withNano(0)
    }
    val initialDate = remember(existing?.id) {
        existing?.displayDate(series, zone) ?: initialLocal.toLocalDate()
    }
    var dateText by remember(existing?.id) { mutableStateOf(initialDate.toString()) }
    var hasTime by remember(existing?.id) { mutableStateOf(existing?.hasTime ?: true) }
    var timeText by remember(existing?.id) {
        mutableStateOf(
            if (existing?.hasTime == false) "19:30" else initialLocal.toLocalTime().format(MEETING_TIME_FORMAT),
        )
    }
    var linkedBookId by remember(existing?.id) { mutableStateOf(existing?.bookId) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = {
            Text(
                when {
                    existing == null -> "Schedule meeting"
                    existing.seriesId != null -> "Edit regular occurrence"
                    else -> "Edit meeting"
                },
            )
        },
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Include time",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Switch(
                        checked = hasTime,
                        onCheckedChange = {
                            hasTime = it
                            error = null
                        },
                        enabled = !saving,
                    )
                }
                if (hasTime) {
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
                }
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
                        val time = if (hasTime) {
                            LocalTime.parse(timeText.trim(), MEETING_TIME_FORMAT)
                        } else {
                            null
                        }
                        meetingStartsAt(
                            date = date,
                            time = time,
                            deviceZone = zone,
                            dateOnlyZone = existing?.dateOnlyZone(series) ?: java.time.ZoneOffset.UTC,
                        )
                    } catch (e: DateTimeParseException) {
                        error = if (hasTime) {
                            "Use YYYY-MM-DD for date and 24h HH:mm for time."
                        } else {
                            "Use YYYY-MM-DD for date."
                        }
                        null
                    }
                    if (startsAt != null) {
                        saving = true
                        error = null
                        onSave(startsAt, linkedBookId, hasTime) { result ->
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
private fun SeriesEditorDialog(
    existing: ClubSeries?,
    members: List<Member>,
    onDismiss: () -> Unit,
    onSave: (DayOfWeek, LocalTime, List<String>, Boolean, (Result<Unit>) -> Unit) -> Unit,
) {
    var dayOfWeek by remember(existing?.id) {
        mutableStateOf(existing?.dayOfWeek ?: DayOfWeek.FRIDAY)
    }
    var hasTime by remember(existing?.id) {
        mutableStateOf(existing?.hasTime ?: true)
    }
    var timeText by remember(existing?.id) {
        mutableStateOf(
            if (existing?.hasTime == false) "19:30" else existing?.localTime?.format(MEETING_TIME_FORMAT) ?: "19:30",
        )
    }
    var rotation by remember(existing?.id) {
        mutableStateOf(existing?.rotation ?: emptyList())
    }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val names = members.associate { it.id to it.name }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(if (existing == null) "New regular meeting" else "Edit regular meeting") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Meets weekly with no end date.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(text = "Day of week", style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    DayOfWeek.entries.forEach { day ->
                        FilterChip(
                            selected = dayOfWeek == day,
                            onClick = { dayOfWeek = day },
                            enabled = !saving,
                            label = { Text(DAY_LABELS.getValue(day)) },
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Include time",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Switch(
                        checked = hasTime,
                        onCheckedChange = {
                            hasTime = it
                            error = null
                        },
                        enabled = !saving,
                    )
                }
                if (hasTime) {
                    OutlinedTextField(
                        value = timeText,
                        onValueChange = {
                            timeText = it
                            error = null
                        },
                        label = { Text("Local time (24h HH:mm)") },
                        singleLine = true,
                        enabled = !saving,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Text(
                    text = if (existing == null) {
                        "Times use your device timezone (${ZoneId.systemDefault().id})."
                    } else {
                        "Timezone: ${existing.timeZone}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(text = "Picker rotation", style = MaterialTheme.typography.labelLarge)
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
                                rotation = next
                            },
                            enabled = !saving && index > 0,
                        ) {
                            Text("Up")
                        }
                        TextButton(
                            onClick = {
                                val next = rotation.toMutableList()
                                val moved = next.removeAt(index)
                                next.add(index + 1, moved)
                                rotation = next
                            },
                            enabled = !saving && index < rotation.lastIndex,
                        ) {
                            Text("Down")
                        }
                        TextButton(
                            onClick = { rotation = rotation - memberId },
                            enabled = !saving,
                        ) {
                            Text("Remove")
                        }
                    }
                }
                val available = members.filter { it.id !in rotation }
                if (available.isNotEmpty()) {
                    Text(text = "Add member", style = MaterialTheme.typography.labelLarge)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        available.forEach { member ->
                            FilterChip(
                                selected = false,
                                onClick = { rotation = rotation + member.id },
                                enabled = !saving,
                                label = { Text(member.name) },
                            )
                        }
                    }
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
                    val time = if (hasTime) {
                        try {
                            LocalTime.parse(timeText.trim(), MEETING_TIME_FORMAT)
                        } catch (e: DateTimeParseException) {
                            error = "Use 24h HH:mm for the time."
                            null
                        }
                    } else {
                        LocalTime.MIDNIGHT
                    }
                    if (time != null) {
                        saving = true
                        error = null
                        onSave(dayOfWeek, time, rotation, hasTime) { result ->
                            saving = false
                            result.onSuccess { onDismiss() }
                                .onFailure { error = it.message ?: "Could not save the regular meeting." }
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

private fun monthGridStart(month: YearMonth): LocalDate {
    val first = month.atDay(1)
    return first.minusDays((first.dayOfWeek.value - DayOfWeek.MONDAY.value).toLong())
}

private fun monthGridEndExclusive(month: YearMonth): LocalDate {
    val last = month.atEndOfMonth()
    return last.plusDays((DayOfWeek.SUNDAY.value - last.dayOfWeek.value + 1).toLong())
}

private val MONTH_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault())

private val DAY_HEADER_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("EEEE, MMM d, yyyy", Locale.getDefault())

private val WEEKDAY_LABELS = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

private val DAY_LABELS: Map<DayOfWeek, String> = mapOf(
    DayOfWeek.MONDAY to "Mon",
    DayOfWeek.TUESDAY to "Tue",
    DayOfWeek.WEDNESDAY to "Wed",
    DayOfWeek.THURSDAY to "Thu",
    DayOfWeek.FRIDAY to "Fri",
    DayOfWeek.SATURDAY to "Sat",
    DayOfWeek.SUNDAY to "Sun",
)
