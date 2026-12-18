package com.flo.mediaclub.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import java.time.LocalDate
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
    val today = remember { LocalDate.now(zone) }
    var selectedDate by remember { mutableStateOf(today) }
    var displayedMonth by remember { mutableStateOf(YearMonth.from(today)) }
    var showJumpDialog by remember { mutableStateOf(false) }
    var editorTarget by remember { mutableStateOf<MeetingEditorTarget?>(null) }
    var deleteMeetingTarget by remember { mutableStateOf<ClubMeeting?>(null) }
    var deleteSeriesTarget by remember { mutableStateOf<ClubSeries?>(null) }
    var showAddBook by remember { mutableStateOf(false) }
    var fabExpanded by remember { mutableStateOf(false) }

    val editor = editorTarget
    if (editor != null) {
        MeetingEditorScreen(
            repository = repository,
            target = editor,
            onDismiss = { editorTarget = null },
        )
        return
    }

    LaunchedEffect(displayedMonth) {
        repository.loadCalendar(
            monthGridStart(displayedMonth).atStartOfDay(zone).toInstant(),
            monthGridEndExclusive(displayedMonth).atStartOfDay(zone).toInstant(),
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
            AddFabMenu(
                expanded = fabExpanded,
                onExpandedChange = { fabExpanded = it },
                onAddBook = { showAddBook = true },
                onAddMeeting = { editorTarget = MeetingEditorTarget.New(selectedDate) },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Timed meetings are shown in your local timezone.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { showMonth(YearMonth.from(today)) }) {
                    Text("Today")
                }
            }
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
                today = today,
                meetingsByDay = meetingsByDay,
                onPreviousMonth = { showMonth(displayedMonth.minusMonths(1)) },
                onNextMonth = { showMonth(displayedMonth.plusMonths(1)) },
                onJump = { showJumpDialog = true },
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
                        onEdit = { editorTarget = MeetingEditorTarget.Meeting(meeting) },
                        onDelete = { deleteMeetingTarget = meeting },
                    )
                }
            }
            HorizontalDivider()
            Text(
                text = "Regular meetings",
                style = MaterialTheme.typography.titleSmall,
            )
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
                        onEdit = { editorTarget = MeetingEditorTarget.Series(series) },
                        onDelete = { deleteSeriesTarget = series },
                    )
                }
            }
        }
    }

    if (showJumpDialog) {
        JumpToDateDialog(
            selectedDate = selectedDate,
            onDismiss = { showJumpDialog = false },
            onDate = { date ->
                selectedDate = date
                displayedMonth = YearMonth.from(date)
                showJumpDialog = false
            },
            onMonth = { month ->
                showMonth(month)
                showJumpDialog = false
            },
        )
    }

    if (showAddBook) {
        AddBookDialog(
            onDismiss = { showAddBook = false },
            onSearch = { query, onResult -> repository.searchBooks(query, onResult) },
            onAdd = { candidate, chapters, onResult ->
                repository.addBook(candidate.hardcoverId, chapters, onResult)
            },
        )
    }

    deleteSeriesTarget?.let { series ->
        AlertDialog(
            onDismissRequest = { deleteSeriesTarget = null },
            title = { Text("Delete regular meeting?") },
            text = {
                Text(
                    "This deletes the regular meeting and removes its future occurrences. Past meetings stay.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        repository.deleteSeries(series.id)
                        deleteSeriesTarget = null
                    },
                ) {
                    Text("Delete regular meeting", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteSeriesTarget = null }) {
                    Text("Keep")
                }
            },
        )
    }

    deleteMeetingTarget?.let { meeting ->
        AlertDialog(
            onDismissRequest = { deleteMeetingTarget = null },
            title = { Text("Delete meeting?") },
            text = {
                Text(
                    "Deleted meetings stay visible as canceled and cannot be edited or given RSVPs.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        repository.cancelMeeting(meeting.id)
                        deleteMeetingTarget = null
                    },
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteMeetingTarget = null }) {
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
    onJump: () -> Unit,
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
                TextButton(
                    onClick = onJump,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = month.format(MONTH_FORMAT),
                        style = MaterialTheme.typography.titleMedium,
                    )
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
    val borderModifier = if (today && !selected) {
        baseModifier.border(1.dp, MaterialTheme.colorScheme.primary, shape)
    } else {
        baseModifier
    }
    val background = when {
        selected -> MaterialTheme.colorScheme.primary
        meetings.any { it.status == MeetingStatus.ACTIVE } ->
            MaterialTheme.colorScheme.primary.copy(alpha = 0.24f)
        meetings.isNotEmpty() -> MaterialTheme.colorScheme.error.copy(alpha = 0.22f)
        else -> Color.Transparent
    }
    Box(
        modifier = borderModifier
            .background(background, shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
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
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun JumpToDateDialog(
    selectedDate: LocalDate,
    onDismiss: () -> Unit,
    onDate: (LocalDate) -> Unit,
    onMonth: (YearMonth) -> Unit,
) {
    var dateText by remember { mutableStateOf(selectedDate.toString()) }
    var error by remember { mutableStateOf<String?>(null) }
    var year by remember { mutableStateOf(YearMonth.from(selectedDate).year) }
    val monthNames = listOf(
        "Jan", "Feb", "Mar", "Apr", "May", "Jun",
        "Jul", "Aug", "Sep", "Oct", "Nov", "Dec",
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Jump to date") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = dateText,
                    onValueChange = {
                        dateText = it
                        error = null
                    },
                    label = { Text("Date (YYYY-MM-DD)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Text(
                    text = "Or jump by year and month",
                    style = MaterialTheme.typography.labelLarge,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    IconButton(onClick = { year -= 1 }) {
                        Icon(
                            imageVector = ImageVector.vectorResource(R.drawable.arrow_back),
                            contentDescription = "Previous year",
                        )
                    }
                    Text(
                        text = year.toString(),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    IconButton(onClick = { year += 1 }) {
                        Icon(
                            imageVector = ImageVector.vectorResource(R.drawable.arrow_forward),
                            contentDescription = "Next year",
                        )
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    monthNames.forEachIndexed { index, name ->
                        FilterChip(
                            selected = false,
                            onClick = { onMonth(YearMonth.of(year, index + 1)) },
                            label = { Text(name) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val date = try {
                        LocalDate.parse(dateText.trim())
                    } catch (e: DateTimeParseException) {
                        error = "Use YYYY-MM-DD."
                        null
                    }
                    if (date != null) onDate(date)
                },
            ) {
                Text("Go")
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
private fun SeriesCard(
    series: ClubSeries,
    members: List<Member>,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val names = members.associate { it.id to it.name }
    val dayLabel = DAY_SHORT_LABELS.getValue(series.dayOfWeek)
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
                    Text("Edit")
                }
                TextButton(onClick = onDelete) {
                    Text("Delete regular meeting", color = MaterialTheme.colorScheme.error)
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
    onDelete: () -> Unit,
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
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    SegmentedButton(
                        selected = currentRsvp == Rsvp.YES,
                        onClick = {
                            onRsvp(if (currentRsvp == Rsvp.YES) null else Rsvp.YES)
                        },
                        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                        label = { Text("Yes") },
                    )
                    SegmentedButton(
                        selected = currentRsvp == Rsvp.NO,
                        onClick = {
                            onRsvp(if (currentRsvp == Rsvp.NO) null else Rsvp.NO)
                        },
                        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                        label = { Text("No") },
                    )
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
                    TextButton(onClick = onDelete) {
                        Text("Delete", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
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
