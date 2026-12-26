package com.flo.mediaclub.stylelab

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.R
import java.time.DayOfWeek
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val DUNE_DESCRIPTION =
    "Set on the desert planet Arrakis, Dune is the story of Paul Atreides, a brilliant and gifted young man born into a great destiny beyond his understanding. He must travel to the most dangerous planet in the universe to ensure the future of his family and his people. As malevolent forces explode into conflict over the planet's exclusive supply of the most precious substance in the universe, only those who can conquer their own fear will survive."

@Composable
internal fun LibraryPrototype() {
    var showArchive by rememberSaveable { mutableStateOf(false) }
    var mediaFilter by rememberSaveable { mutableStateOf("All") }
    val scheme = MaterialTheme.colorScheme
    val visibleItems = when (mediaFilter) {
        "Books" -> sampleItems.filter { it.kind == "BOOK" }
        "Movies" -> sampleItems.filter { it.kind == "MOVIE" }
        "TV" -> sampleItems.filter { it.kind == "TV" }
        else -> sampleItems
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(scheme.background),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            ProtoTopBar(
                title = "Book Club",
                showBack = false,
                trailing = {
                    IconButton(onClick = {}) {
                        Icon(
                            imageVector = ImageVector.vectorResource(R.drawable.search),
                            contentDescription = "Search",
                        )
                    }
                    TextButton(onClick = {}) {
                        Text("Add")
                    }
                },
            )
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (showArchive) "Club Archive" else "Club Activity",
                            style = MaterialTheme.typography.headlineMedium,
                        )
                        Text(
                            text = if (showArchive) {
                                "Everything the club has read or watched"
                            } else {
                                "4 items in play · 2 recent updates"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                    FilterPill(
                        label = "Club Activity",
                        selected = !showArchive,
                        onClick = { showArchive = false },
                    )
                    FilterPill(
                        label = "Archive",
                        selected = showArchive,
                        onClick = { showArchive = true },
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf("All", "Books", "Movies", "TV").forEach { filter ->
                        FilterPill(
                            label = filter,
                            selected = mediaFilter == filter,
                            onClick = { mediaFilter = filter },
                        )
                    }
                }

                if (showArchive) {
                    ArchivePrototypeContent()
                } else {
                    visibleItems.forEachIndexed { index, item ->
                        LibraryMediaCard(item = item, index = index)
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryMediaCard(
    item: SampleItem,
    index: Int,
) {
    var liked by remember(item.title) { mutableStateOf(item.liked) }
    val profile = LocalStyleProfile.current
    val scheme = MaterialTheme.colorScheme
    val isBook = item.kind == "BOOK"
    StyleCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            CoverArt(
                title = item.title,
                colors = coverColors(profile, index),
                modifier = Modifier.size(
                    width = if (isBook) 56.dp else 68.dp,
                    height = if (isBook) 82.dp else 68.dp,
                ),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = item.creator,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = item.meta,
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                )
                item.note?.let { note ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(scheme.tertiary),
                        )
                        Text(
                            text = note,
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.tertiary,
                        )
                    }
                }
            }
        }
        ProgressActionCluster(
            progressLabel = item.progressLabel,
            progress = item.progress,
            liked = liked,
            onToggleLiked = { liked = !liked },
            rating = item.rating,
        )
    }
}

@Composable
private fun ArchivePrototypeContent() {
    val scheme = MaterialTheme.colorScheme
    Text(
        text = "Books",
        style = MaterialTheme.typography.titleMedium,
        color = scheme.primary,
    )
    sampleItems.filter { it.kind == "BOOK" }.forEachIndexed { index, item ->
        ArchiveRow(item = item, index = index)
    }
    Text(
        text = "Movies & TV",
        style = MaterialTheme.typography.titleMedium,
        color = scheme.primary,
        modifier = Modifier.padding(top = 4.dp),
    )
    sampleItems.filter { it.kind != "BOOK" }.forEachIndexed { index, item ->
        ArchiveRow(item = item, index = index + 2)
    }
}

@Composable
private fun ArchiveRow(
    item: SampleItem,
    index: Int,
) {
    val profile = LocalStyleProfile.current
    val scheme = MaterialTheme.colorScheme
    StyleCard(contentPadding = 10.dp) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CoverArt(
                title = item.title,
                colors = coverColors(profile, index),
                modifier = Modifier.size(width = 32.dp, height = 46.dp),
                compact = true,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "You ${item.progressLabel} · Maya 100% ★ 9.0 · Alex 25%",
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (item.liked) {
                Icon(
                    imageVector = ImageVector.vectorResource(R.drawable.favorite),
                    contentDescription = null,
                    tint = scheme.primary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
internal fun ItemDetailPrototype() {
    var liked by rememberSaveable { mutableStateOf(true) }
    var expandedDescription by rememberSaveable { mutableStateOf(false) }
    var rsvp by rememberSaveable { mutableStateOf<String?>("Yes") }
    val profile = LocalStyleProfile.current
    val scheme = MaterialTheme.colorScheme

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(scheme.background),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            ProtoTopBar(
                title = "Dune",
                trailing = {
                    TextButton(onClick = {}) {
                        Text("Edit")
                    }
                },
            )
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    CoverArt(
                        title = "Dune",
                        colors = coverColors(profile, 0),
                        modifier = Modifier.size(width = 104.dp, height = 156.dp),
                        large = true,
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "Dune",
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        Text(
                            text = "Frank Herbert",
                            style = MaterialTheme.typography.bodyLarge,
                            color = scheme.onSurfaceVariant,
                        )
                        Text(
                            text = "1965 · 528 pages · 11 chapters",
                            style = MaterialTheme.typography.labelMedium,
                            color = scheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf("Sci-fi", "Classic", "Adventure").forEach { genre ->
                                MetaPill(text = genre)
                            }
                        }
                    }
                }

                StyleCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "YOUR PROGRESS",
                                style = MaterialTheme.typography.labelSmall,
                                color = scheme.onSurfaceVariant,
                            )
                            Row(
                                verticalAlignment = Alignment.Bottom,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = "62%",
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = scheme.primary,
                                )
                                Text(
                                    text = "328 / 528 pages",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = scheme.onSurfaceVariant,
                                    modifier = Modifier.padding(bottom = 3.dp),
                                )
                            }
                        }
                        HeartButton(liked = liked, onToggle = { liked = !liked })
                        RatingBadge(rating = "8.5")
                    }
                    ThinProgressBar(progress = 0.62f)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "11 chapters · Page 328",
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant,
                        )
                        TextButton(onClick = {}) {
                            Text("Update")
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    InlineActionPill("Update progress", R.drawable.book, primary = true)
                    InlineActionPill("Add meeting", R.drawable.event)
                    InlineActionPill("Complete", R.drawable.check)
                }

                StyleCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Description",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { expandedDescription = !expandedDescription }) {
                            Text(if (expandedDescription) "Show less" else "Show more")
                        }
                    }
                    Text(
                        text = DUNE_DESCRIPTION,
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant,
                        maxLines = if (expandedDescription) Int.MAX_VALUE else 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Members",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "4 sharing",
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                    sampleMembers.forEach { member ->
                        MemberProgressRow(member = member)
                    }
                }

                StyleCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier
                                .clip(MaterialTheme.shapes.medium)
                                .background(
                                    if (profile.darkTheme) {
                                        scheme.secondaryContainer
                                    } else {
                                        scheme.primaryContainer
                                    },
                                )
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            val dateContentColor = if (profile.darkTheme) {
                                scheme.onSecondaryContainer
                            } else {
                                scheme.onPrimaryContainer
                            }
                            Text(
                                text = "JAN",
                                style = MaterialTheme.typography.labelSmall,
                                color = dateContentColor,
                            )
                            Text(
                                text = "08",
                                style = MaterialTheme.typography.titleLarge,
                                color = dateContentColor,
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Mid-month check-in",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = "Thu, 7:30 PM · Linked to Dune",
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Coming?",
                            style = MaterialTheme.typography.labelMedium,
                            color = scheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        RsvpControl(
                            selected = rsvp,
                            onSelect = { option -> rsvp = if (rsvp == option) null else option },
                        )
                    }
                }

                StyleCard(contentPadding = 12.dp) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Recent activity",
                            style = MaterialTheme.typography.labelMedium,
                            color = scheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "Maya finished Dune · 2d",
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InlineActionPill(
    label: String,
    iconRes: Int,
    primary: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(50)
    Row(
        modifier = Modifier
            .clip(shape)
            .background(if (primary) scheme.primary else scheme.surfaceContainerHigh)
            .border(
                width = 1.dp,
                color = if (primary) scheme.primary else scheme.outlineVariant,
                shape = shape,
            )
            .clickable(onClick = {})
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = ImageVector.vectorResource(iconRes),
            contentDescription = null,
            tint = if (primary) scheme.onPrimary else scheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (primary) scheme.onPrimary else scheme.onSurface,
        )
    }
}

@Composable
internal fun MeetingsPrototype() {
    val scheme = MaterialTheme.colorScheme
    val month = YearMonth.of(2026, 12)
    val meetingDays = setOf(8, 12, 18, 24)
    var selectedDay by rememberSaveable { mutableIntStateOf(12) }
    var rsvpFirst by rememberSaveable { mutableStateOf<String?>("Yes") }
    var rsvpSecond by rememberSaveable { mutableStateOf<String?>(null) }
    val firstOffset = month.atDay(1).dayOfWeek.value - DayOfWeek.MONDAY.value
    val calendarCells: List<Int?> = List(firstOffset) { null } +
        (1..month.lengthOfMonth()).map<Int, Int?> { it } +
        List((7 - (firstOffset + month.lengthOfMonth()) % 7) % 7) { null }
    val selectedDate = month.atDay(selectedDay)
    val dateLabel = selectedDate.format(
        DateTimeFormatter.ofPattern("EEEE, MMMM d", Locale.getDefault()),
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(scheme.background),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            ProtoTopBar(
                title = "Meetings",
                trailing = {
                    TextButton(onClick = {}) {
                        Text("New meeting")
                    }
                },
            )
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                StyleCard(contentPadding = 12.dp) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = {}) {
                            Icon(
                                imageVector = ImageVector.vectorResource(R.drawable.arrow_back),
                                contentDescription = "Previous month",
                            )
                        }
                        Text(
                            text = "December 2026",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f),
                            textAlign = TextAlign.Center,
                        )
                        IconButton(onClick = {}) {
                            Icon(
                                imageVector = ImageVector.vectorResource(R.drawable.arrow_forward),
                                contentDescription = "Next month",
                            )
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth()) {
                        listOf("M", "T", "W", "T", "F", "S", "S").forEach { day ->
                            Text(
                                text = day,
                                style = MaterialTheme.typography.labelSmall,
                                color = scheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    calendarCells.chunked(7).forEach { week ->
                        Row(modifier = Modifier.fillMaxWidth()) {
                            week.forEach { day ->
                                CalendarDayCell(
                                    day = day,
                                    selected = day == selectedDay,
                                    today = day == 21,
                                    hasMeeting = day != null && day in meetingDays,
                                    onClick = { if (day != null) selectedDay = day },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }

                Text(
                    text = dateLabel,
                    style = MaterialTheme.typography.titleMedium,
                )

                if (selectedDay !in meetingDays) {
                    Text(
                        text = "No meetings on this day.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant,
                    )
                } else {
                    MeetingCard(
                        title = if (selectedDay == 12) "Mid-month check-in" else "Club meetup",
                        timeLine = "7:30 PM · Repeated monthly",
                        linkedTitle = "Dune",
                        attendees = "Alex, Maya · 2 going",
                        rsvp = rsvpFirst,
                        onSelectRsvp = { option ->
                            rsvpFirst = if (rsvpFirst == option) null else option
                        },
                    )
                    if (selectedDay == 12) {
                        MeetingCard(
                            title = "Winter social",
                            timeLine = "All day · Date only",
                            linkedTitle = null,
                            attendees = "No RSVPs yet",
                            rsvp = rsvpSecond,
                            onSelectRsvp = { option ->
                                rsvpSecond = if (rsvpSecond == option) null else option
                            },
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Regular meetings",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "1 series",
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
                StyleCard(contentPadding = 12.dp) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = ImageVector.vectorResource(R.drawable.event),
                            contentDescription = null,
                            tint = scheme.primary,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Monthly book club",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                text = "2nd Thursday · Next: Jan 8, 2027",
                                style = MaterialTheme.typography.labelSmall,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CalendarDayCell(
    day: Int?,
    selected: Boolean,
    today: Boolean,
    hasMeeting: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier = modifier.height(40.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (day == null) return@Box
        val shape = CircleShape
        val cellModifier = Modifier
            .size(34.dp)
            .clip(shape)
            .background(if (selected) scheme.primary else Color.Transparent)
            .then(
                if (today && !selected) {
                    Modifier.border(1.dp, scheme.outline, shape)
                } else {
                    Modifier
                },
            )
            .clickable(onClick = onClick)
        Box(
            modifier = cellModifier,
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = day.toString(),
                style = MaterialTheme.typography.labelMedium,
                color = if (selected) scheme.onPrimary else scheme.onSurface,
            )
            if (hasMeeting) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 3.dp)
                        .size(4.dp)
                        .clip(CircleShape)
                        .background(if (selected) scheme.onPrimary else scheme.secondary),
                )
            }
        }
    }
}

@Composable
private fun MeetingCard(
    title: String,
    timeLine: String,
    linkedTitle: String?,
    attendees: String,
    rsvp: String?,
    onSelectRsvp: (String) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    StyleCard {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = timeLine,
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
            )
            linkedTitle?.let { linked ->
                Surface(
                    shape = RoundedCornerShape(50),
                    color = scheme.secondaryContainer,
                    contentColor = scheme.onSecondaryContainer,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = ImageVector.vectorResource(R.drawable.book),
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = linked,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
            Text(
                text = attendees,
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "Coming?",
                style = MaterialTheme.typography.labelMedium,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            RsvpControl(selected = rsvp, onSelect = onSelectRsvp)
        }
    }
}

@Composable
private fun RsvpControl(
    selected: String?,
    onSelect: (String) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("Yes", "No").forEach { option ->
            FilterPill(
                label = option,
                selected = selected == option,
                onClick = { onSelect(option) },
            )
        }
    }
}

@Composable
private fun MetaPill(text: String) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(50),
        color = scheme.surfaceContainerHigh,
        contentColor = scheme.onSurfaceVariant,
        border = BorderStroke(1.dp, scheme.outlineVariant),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
internal fun FoundationsPrototype() {
    val profile = LocalStyleProfile.current
    val direction = profile.direction
    val scheme = MaterialTheme.colorScheme
    val swatches = listOf(
        "Primary" to scheme.primary,
        "Secondary" to scheme.secondary,
        "Tertiary" to scheme.tertiary,
        "Error" to scheme.error,
        "Surface" to scheme.surface,
        "Variant" to scheme.surfaceVariant,
        "Background" to scheme.background,
        "Outline" to scheme.outline,
    )
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        StyleCard {
            Text(
                text = direction.label,
                style = MaterialTheme.typography.headlineMedium,
            )
            Text(
                text = direction.tagline,
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant,
            )
            Text(
                text = "Top-bar Add + inline item pills; no FAB",
                style = MaterialTheme.typography.labelMedium,
                color = scheme.primary,
            )
            Text(
                text = if (profile.darkTheme) {
                    "Previewing Carbon dark: neutral carbon surfaces, ${direction.darkAccents}, serif headings, and flat bordered cards on every screen."
                } else {
                    "Previewing Editorial paper light: warm paper, ink text, brick/forest/ochre accents, serif headings, and flat bordered cards."
                },
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
            )
        }

        StyleCard {
            Text(
                text = "Palette",
                style = MaterialTheme.typography.titleMedium,
            )
            swatches.chunked(4).forEach { row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    row.forEach { (name, color) ->
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(46.dp)
                                    .clip(MaterialTheme.shapes.medium)
                                    .background(color)
                                    .border(1.dp, scheme.outlineVariant, MaterialTheme.shapes.medium),
                            )
                            Text(
                                text = name,
                                style = MaterialTheme.typography.labelSmall,
                                color = scheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        StyleCard {
            Text(
                text = "Typography",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = "The Left Hand of Darkness",
                style = MaterialTheme.typography.headlineSmall,
            )
            Text(
                text = "Piranesi",
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                text = "A club for books, movies, and TV shows.",
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant,
            )
            Text(
                text = "ONGOING · 4 ITEMS · 2 UPDATES",
                style = MaterialTheme.typography.labelSmall,
                color = scheme.primary,
            )
        }

        StyleCard {
            Text(
                text = "Controls",
                style = MaterialTheme.typography.titleMedium,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val buttonShape = RoundedCornerShape(50)
                Button(
                    onClick = {},
                    shape = buttonShape,
                    contentPadding = PaddingValues(horizontal = 18.dp),
                ) {
                    Text("Primary")
                }
                FilledTonalButton(
                    onClick = {},
                    shape = buttonShape,
                    contentPadding = PaddingValues(horizontal = 18.dp),
                ) {
                    Text("Tonal")
                }
                OutlinedButton(
                    onClick = {},
                    shape = buttonShape,
                    contentPadding = PaddingValues(horizontal = 18.dp),
                ) {
                    Text("Outlined")
                }
                TextButton(
                    onClick = {},
                    contentPadding = PaddingValues(horizontal = 8.dp),
                ) {
                    Text("Text")
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HeartButton(liked = true, onToggle = {})
                RatingBadge(rating = "8.5")
                FilterPill(label = "Filter", selected = true, onClick = {})
                FilterPill(label = "Chip", selected = false, onClick = {})
            }
            ThinProgressBar(progress = 0.62f)
        }

        StyleCard {
            Text(
                text = "Shapes",
                style = MaterialTheme.typography.titleMedium,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                    "Small" to MaterialTheme.shapes.small,
                    "Medium" to MaterialTheme.shapes.medium,
                    "Large" to MaterialTheme.shapes.large,
                ).forEach { (label, shape) ->
                    val shapeFill = if (profile.darkTheme) scheme.secondaryContainer else scheme.primaryContainer
                    val shapeText = if (profile.darkTheme) scheme.onSecondaryContainer else scheme.onPrimaryContainer
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(56.dp)
                            .clip(shape)
                            .background(shapeFill)
                            .border(1.dp, scheme.outlineVariant, shape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            color = shapeText,
                        )
                    }
                }
            }
        }

        StyleCard {
            Text(
                text = "Prototype checks",
                style = MaterialTheme.typography.titleMedium,
            )
            listOf(
                "Direction: ${direction.label}",
                "Action entry: top-bar Add and inline item pills; no FAB",
                "Progress, heart, and rating grouped inline with no inner outline",
                "Flat bordered cards on Library, Item detail, and Meetings",
                "Description collapsed to two lines by default",
                "Archive uses dense rows with one-line member summaries",
                "Meetings agenda uses explicit Yes / No RSVP pills",
                "Both variants share the same light theme and card structure; only dark accent roles swap",
            ).forEach { note ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Box(
                        modifier = Modifier
                            .padding(top = 6.dp)
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(scheme.primary),
                    )
                    Text(
                        text = note,
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
