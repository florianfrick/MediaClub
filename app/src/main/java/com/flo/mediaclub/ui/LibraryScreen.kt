package com.flo.mediaclub.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.R
import com.flo.mediaclub.ui.components.MediaClubCard
import com.flo.mediaclub.ui.components.MediaClubDropdownFilterPill
import com.flo.mediaclub.ui.components.MediaClubFilterPill
import com.flo.mediaclub.ui.components.MediaClubHeartButton
import com.flo.mediaclub.ui.components.MediaClubPillButton
import com.flo.mediaclub.ui.components.MediaClubProgressBar
import com.flo.mediaclub.ui.components.MediaClubRatingBadge
import com.flo.mediaclub.data.ClubBook
import com.flo.mediaclub.data.ClubNotification
import com.flo.mediaclub.data.ClubRepository
import com.flo.mediaclub.data.InviteInfo
import com.flo.mediaclub.data.Member
import com.flo.mediaclub.domain.InviteKind
import com.flo.mediaclub.data.NotificationsRepository
import com.flo.mediaclub.domain.ArchiveQuery
import com.flo.mediaclub.domain.ArchiveSort
import com.flo.mediaclub.domain.ClubArchive
import com.flo.mediaclub.domain.ClubRatingComparison
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.OngoingQuery
import com.flo.mediaclub.domain.OngoingView
import com.flo.mediaclub.domain.ReadingRange
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import com.flo.mediaclub.domain.Question
import com.flo.mediaclub.domain.Rating
import com.flo.mediaclub.domain.SYSTEM_ACTOR_ID
import java.time.Instant

enum class LibraryView { ONGOING, CLUB_LIBRARY, CHARTS }

internal fun unreadItemActivityByBook(
    notifications: List<ClubNotification>,
    clubId: String,
    currentMemberId: String,
): Map<String, List<String>> = notifications
    .filter {
        !it.read &&
            it.clubId == clubId &&
            it.bookId != null &&
            it.actorId != currentMemberId &&
            it.actorId != SYSTEM_ACTOR_ID
    }
    .groupBy({ it.bookId!! }, { it.actorName })
    .mapValues { (_, names) -> names.distinct() }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    repository: ClubRepository,
    onBookClick: (String) -> Unit,
    libraryView: LibraryView = LibraryView.ONGOING,
    onLibraryViewChange: (LibraryView) -> Unit = {},
    onBackToClubs: (() -> Unit)? = null,
    onMeetings: (() -> Unit)? = null,
    onSettings: (() -> Unit)? = null,
    notificationsRepository: NotificationsRepository? = null,
    onNotifications: (() -> Unit)? = null,
    initialActivityOrder: List<String> = emptyList(),
    onActivityOrderChange: (List<String>) -> Unit = {},
) {
    var showAddMedia by remember { mutableStateOf(false) }
    var progressBookId by remember { mutableStateOf<String?>(null) }
    var ratingBookId by remember { mutableStateOf<String?>(null) }
    var pendingLikeBookId by remember { mutableStateOf<String?>(null) }
    var pendingClearAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var questionsBookId by remember { mutableStateOf<String?>(null) }
    var archiveMediaType by rememberSaveable { mutableStateOf<MediaType?>(null) }
    var archiveMemberId by rememberSaveable { mutableStateOf<String?>(null) }
    var archiveSearch by rememberSaveable { mutableStateOf("") }
    var archiveSort by rememberSaveable { mutableStateOf(ArchiveSort.NEWEST_FIRST) }
    var showArchiveMediaTypeMenu by remember { mutableStateOf(false) }
    var showArchiveMemberMenu by remember { mutableStateOf(false) }
    var showArchiveSortMenu by remember { mutableStateOf(false) }
    var ongoingRange by rememberSaveable { mutableStateOf(ReadingRange.SEVEN_DAYS) }
    var ongoingMemberId by rememberSaveable { mutableStateOf<String?>(null) }
    var showOngoingRangeMenu by remember { mutableStateOf(false) }
    var showOngoingMemberMenu by remember { mutableStateOf(false) }
    var activityOrder by remember(repository.club.id) {
        mutableStateOf(initialActivityOrder)
    }
    var pendingActivityOrderReset by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    val now = Instant.now()
    val activeMembers = repository.members.filter { !it.isFormer }
    val activeMemberIds = activeMembers.map { it.id }.toSet()
    val archiveQuery = ArchiveQuery(
        mediaType = archiveMediaType,
        memberId = archiveMemberId,
        search = archiveSearch,
        sort = archiveSort,
    )
    val ongoingQuery = OngoingQuery(
        range = ongoingRange,
        memberId = ongoingMemberId?.takeIf { it in activeMemberIds },
    )
    val ongoingBooks = if (libraryView == LibraryView.ONGOING) {
        OngoingView.filter(
            items = repository.books,
            query = ongoingQuery,
            now = now,
            activeMemberIds = activeMemberIds,
            viewerParticipationOf = { it.participationOf(repository.currentMemberId) },
            participationOf = { book, memberId -> book.participation[memberId] },
        )
    } else {
        emptyList()
    }
    val activityFilterKey = "${ongoingRange.name}|${ongoingMemberId.orEmpty()}"
    var lastActivityFilterKey by remember(repository.club.id) {
        mutableStateOf(activityFilterKey)
    }
    LaunchedEffect(activityFilterKey) {
        if (activityFilterKey != lastActivityFilterKey) {
            lastActivityFilterKey = activityFilterKey
            activityOrder = ongoingBooks.map { it.id }
        }
    }
    LaunchedEffect(ongoingBooks, repository.isLoading, pendingActivityOrderReset) {
        when {
            pendingActivityOrderReset && !repository.isLoading -> {
                activityOrder = ongoingBooks.map { it.id }
                pendingActivityOrderReset = false
            }
            activityOrder.isEmpty() && ongoingBooks.isNotEmpty() -> {
                activityOrder = ongoingBooks.map { it.id }
            }
        }
    }
    LaunchedEffect(activityOrder) {
        onActivityOrderChange(activityOrder)
    }
    val orderedOngoingBooks = remember(ongoingBooks, activityOrder) {
        if (activityOrder.isEmpty()) {
            ongoingBooks
        } else {
            val byId = ongoingBooks.associateBy { it.id }
            val seen = mutableSetOf<String>()
            buildList {
                activityOrder.forEach { id ->
                    byId[id]?.let { book ->
                        if (seen.add(book.id)) add(book)
                    }
                }
                ongoingBooks.forEach { book ->
                    if (seen.add(book.id)) add(book)
                }
            }
        }
    }
    val refreshWithActivityReset: () -> Unit = {
        if (libraryView == LibraryView.ONGOING) {
            activityOrder = ongoingBooks.map { it.id }
            pendingActivityOrderReset = true
        }
        repository.refresh()
    }
    val archiveSections = if (libraryView == LibraryView.CLUB_LIBRARY) {
        ClubArchive.sections(
            items = repository.books,
            query = archiveQuery,
            idOf = { it.id },
            mediaTypeOf = { it.mediaType },
            titleOf = { it.title },
            authorsOf = { it.authors },
            latestReadingActivityOf = { book ->
                book.participation.values.mapNotNull { it.lastReadingActivityAt }.maxOrNull()
            },
            createdAtOf = { it.createdAt },
            participationOf = { book, memberId -> book.participationOf(memberId) },
        )
    } else {
        emptyList()
    }
    val archiveItems = archiveSections.flatMap { it.items }
    val unreadActivityByBook = remember(
        notificationsRepository?.notifications,
        repository.club.id,
        repository.currentMemberId,
    ) {
        unreadItemActivityByBook(
            notifications = notificationsRepository?.notifications.orEmpty(),
            clubId = repository.club.id,
            currentMemberId = repository.currentMemberId,
        )
    }
    val restoreMovieCompletion: (ClubBook, Participation) -> Unit = { book, previous ->
        when {
            previous.completed -> {
                val previousRating = previous.rating
                val restoreAnswers = {
                    if (previous.answers.isNotEmpty()) {
                        repository.saveAnswers(
                            book.id,
                            previous.answers.mapValues { it.value },
                        ) {}
                    }
                }
                val restoreLike = {
                    if (previous.liked) {
                        repository.setItemLiked(book.id, true) { restoreAnswers() }
                    } else {
                        restoreAnswers()
                    }
                }
                repository.setMovieWatched(book.id, true) { result ->
                    if (result.isSuccess) {
                        if (previousRating != null) {
                            repository.setItemRating(book.id, previousRating) { restoreLike() }
                        } else {
                            restoreLike()
                        }
                    }
                }
            }
            else -> repository.updateProgress(book.id, previous.progress)
        }
    }
    val showUnwatchUndo: (ClubBook, Participation) -> Unit = { book, previous ->
        coroutineScope.launch {
            val result = snackbarHostState.showSnackbar(
                message = "Unwatched \"${book.title}\"",
                actionLabel = "Undo",
                duration = SnackbarDuration.Long,
            )
            if (result == SnackbarResult.ActionPerformed) {
                restoreMovieCompletion(book, previous)
            }
        }
    }

    val renderCard: @Composable (ClubBook, Boolean) -> Unit = { book, dense ->
        val participation = book.participationOf(repository.currentMemberId)
        val watched = participation.completed ||
            (participation.progress as? Progress.Tracked)
                ?.let { it.current >= it.total } == true
        val editProgress: () -> Unit = {
            if (participation.isStartState()) {
                val started = book.startProgress()
                if (started != null) {
                    repository.updateProgress(book.id, started)
                } else {
                    progressBookId = book.id
                }
            } else {
                progressBookId = book.id
            }
        }
        val toggleMovieWatched: ((Result<Unit>) -> Unit) -> Unit = { onResult ->
            if (watched && participation.hasCompletionDataToClear()) {
                pendingClearAction = {
                    repository.setMovieWatched(book.id, false) { result ->
                        if (result.isSuccess && dense) showUnwatchUndo(book, participation)
                    }
                }
                onResult(Result.success(Unit))
            } else if (watched) {
                repository.setMovieWatched(book.id, false) { result ->
                    onResult(result)
                    if (result.isSuccess && dense) showUnwatchUndo(book, participation)
                }
            } else {
                repository.setMovieWatched(book.id, true, onResult)
            }
        }
        if (dense) {
            ItemCard(
                book = book,
                members = repository.members,
                currentMemberId = repository.currentMemberId,
                questions = repository.questions,
                dense = true,
                onClick = { onBookClick(book.id) },
                onEditProgress = editProgress,
                onToggleMovieWatched = toggleMovieWatched,
                onToggleMovieLiked = { liked, onResult ->
                    repository.setMovieLiked(book.id, liked, onResult)
                },
                onEditMovieRating = { onDone ->
                    if (watched) {
                        ratingBookId = book.id
                        onDone(Result.success(Unit))
                    } else {
                        repository.setMovieWatched(book.id, true) { result ->
                            if (result.isSuccess) ratingBookId = book.id
                            onDone(result)
                        }
                    }
                },
                onToggleLiked = { liked, onResult ->
                    repository.setItemLiked(book.id, liked, onResult)
                },
                onEditRating = { onDone ->
                    if (participation.completed) {
                        ratingBookId = book.id
                        onDone(Result.success(Unit))
                    } else {
                        repository.markComplete(book.id) { result ->
                            if (result.isSuccess) ratingBookId = book.id
                            onDone(result)
                        }
                    }
                },
                newActivityNames = unreadActivityByBook[book.id].orEmpty(),
            )
        } else {
            OngoingItemCard(
                book = book,
                participation = participation,
                members = repository.members,
                currentMemberId = repository.currentMemberId,
                questions = repository.questions,
                watched = watched,
                newActivityNames = unreadActivityByBook[book.id].orEmpty(),
                onClick = { onBookClick(book.id) },
                onProgressClick = editProgress,
                onMovieWatchedClick = toggleMovieWatched,
                onHeartClick = { onResult ->
                    val completed = if (book.mediaType == MediaType.MOVIE) {
                        watched
                    } else {
                        participation.completed
                    }
                    if (completed) {
                        if (book.mediaType == MediaType.MOVIE) {
                            repository.setMovieLiked(book.id, !participation.liked, onResult)
                        } else {
                            repository.setItemLiked(book.id, !participation.liked, onResult)
                        }
                    } else {
                        pendingLikeBookId = book.id
                        onResult(Result.success(Unit))
                    }
                },
                onRatingClick = { ratingBookId = book.id },
                onQuestionsClick = { questionsBookId = book.id },
            )
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = repository.club.name,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    if (onBackToClubs != null) {
                        IconButton(onClick = onBackToClubs) {
                            Icon(
                                imageVector = ImageVector.vectorResource(R.drawable.arrow_back),
                                contentDescription = "My Clubs",
                            )
                        }
                    }
                },
                actions = {
                    if (onNotifications != null) {
                        val unread = notificationsRepository?.unreadCount ?: 0
                        Box {
                            IconButton(onClick = onNotifications) {
                                Icon(
                                    imageVector = ImageVector.vectorResource(R.drawable.inbox),
                                    contentDescription = if (unread > 0) {
                                        "Notifications ($unread unread)"
                                    } else {
                                        "Notifications"
                                    },
                                )
                            }
                            if (unread > 0) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(top = 8.dp, end = 8.dp)
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primary),
                                )
                            }
                        }
                    }
                    if (onMeetings != null) {
                        IconButton(onClick = onMeetings) {
                            Icon(
                                imageVector = ImageVector.vectorResource(R.drawable.event),
                                contentDescription = "Meetings",
                            )
                        }
                    }
                    if (onSettings != null) {
                        IconButton(onClick = onSettings) {
                            Icon(
                                imageVector = ImageVector.vectorResource(R.drawable.settings),
                                contentDescription = "Club settings",
                            )
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            if (libraryView != LibraryView.CHARTS) {
                FloatingActionButton(
                    onClick = { showAddMedia = true },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ) {
                    Icon(
                        imageVector = ImageVector.vectorResource(R.drawable.add),
                        contentDescription = "Add",
                    )
                }
            }
        },
    ) { innerPadding ->
        PullToRefreshBox(
            isRefreshing = repository.isLoading,
            onRefresh = refreshWithActivityReset,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 88.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        MediaClubFilterPill(
                            label = "Club Activity",
                            selected = libraryView == LibraryView.ONGOING,
                            onClick = { onLibraryViewChange(LibraryView.ONGOING) },
                        )
                        MediaClubFilterPill(
                            label = "Club Archive",
                            selected = libraryView == LibraryView.CLUB_LIBRARY,
                            onClick = { onLibraryViewChange(LibraryView.CLUB_LIBRARY) },
                        )
                        MediaClubFilterPill(
                            label = "Charts",
                            selected = libraryView == LibraryView.CHARTS,
                            onClick = { onLibraryViewChange(LibraryView.CHARTS) },
                        )
                    }
                    if (libraryView == LibraryView.ONGOING) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            MediaClubDropdownFilterPill(
                                label = ongoingRangeLabel(ongoingRange),
                                selected = ongoingRange != ReadingRange.SEVEN_DAYS,
                                expanded = showOngoingRangeMenu,
                                onExpandedChange = { showOngoingRangeMenu = it },
                            ) {
                                ReadingRange.entries.forEach { option ->
                                    DropdownMenuItem(
                                        text = { Text(ongoingRangeLabel(option)) },
                                        onClick = {
                                            ongoingRange = option
                                            showOngoingRangeMenu = false
                                        },
                                    )
                                }
                            }
                            val selectedMemberName = activeMembers
                                .firstOrNull { it.id == ongoingMemberId }
                                ?.name
                            MediaClubDropdownFilterPill(
                                label = selectedMemberName ?: "All Members",
                                selected = selectedMemberName != null,
                                expanded = showOngoingMemberMenu,
                                onExpandedChange = { showOngoingMemberMenu = it },
                            ) {
                                DropdownMenuItem(
                                    text = { Text("All Members") },
                                    onClick = {
                                        ongoingMemberId = null
                                        showOngoingMemberMenu = false
                                    },
                                )
                                activeMembers.forEach { member ->
                                    DropdownMenuItem(
                                        text = { Text(member.name) },
                                        onClick = {
                                            ongoingMemberId = member.id
                                            showOngoingMemberMenu = false
                                        },
                                    )
                                }
                            }
                            if (ongoingRange != ReadingRange.SEVEN_DAYS || ongoingMemberId != null) {
                                TextButton(
                                    onClick = {
                                        ongoingRange = ReadingRange.SEVEN_DAYS
                                        ongoingMemberId = null
                                    },
                                ) {
                                    Text("Clear filters")
                                }
                            }
                        }
                    }
                    if (libraryView == LibraryView.CLUB_LIBRARY) {
                        ArchiveSearchField(
                            value = archiveSearch,
                            onValueChange = { archiveSearch = it },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            MediaClubDropdownFilterPill(
                                label = archiveMediaType?.let { mediaTypePluralLabel(it) } ?: "All media",
                                selected = archiveMediaType != null,
                                expanded = showArchiveMediaTypeMenu,
                                onExpandedChange = { showArchiveMediaTypeMenu = it },
                            ) {
                                DropdownMenuItem(
                                    text = { Text("All media") },
                                    onClick = {
                                        archiveMediaType = null
                                        showArchiveMediaTypeMenu = false
                                    },
                                )
                                listOf(MediaType.BOOK, MediaType.MOVIE, MediaType.TV).forEach { type ->
                                    DropdownMenuItem(
                                        text = { Text(mediaTypePluralLabel(type)) },
                                        onClick = {
                                            archiveMediaType = type
                                            showArchiveMediaTypeMenu = false
                                        },
                                    )
                                }
                            }
                            val selectedMemberName = repository.members
                                .firstOrNull { it.id == archiveMemberId }
                                ?.name
                            MediaClubDropdownFilterPill(
                                label = selectedMemberName ?: "All Members",
                                selected = archiveMemberId != null,
                                expanded = showArchiveMemberMenu,
                                onExpandedChange = { showArchiveMemberMenu = it },
                            ) {
                                DropdownMenuItem(
                                    text = { Text("All Members") },
                                    onClick = {
                                        archiveMemberId = null
                                        showArchiveMemberMenu = false
                                    },
                                )
                                repository.members.forEach { member ->
                                    DropdownMenuItem(
                                        text = { Text(member.name) },
                                        onClick = {
                                            archiveMemberId = member.id
                                            showArchiveMemberMenu = false
                                        },
                                    )
                                }
                            }
                            MediaClubDropdownFilterPill(
                                label = archiveSortLabel(archiveSort),
                                selected = false,
                                expanded = showArchiveSortMenu,
                                onExpandedChange = { showArchiveSortMenu = it },
                            ) {
                                ArchiveSort.entries.forEach { option ->
                                    DropdownMenuItem(
                                        text = { Text(archiveSortLabel(option)) },
                                        onClick = {
                                            archiveSort = option
                                            showArchiveSortMenu = false
                                        },
                                    )
                                }
                            }
                            if (archiveMediaType != null || archiveMemberId != null ||
                                archiveSearch.isNotBlank()
                            ) {
                                TextButton(
                                    onClick = {
                                        archiveMediaType = null
                                        archiveMemberId = null
                                        archiveSearch = ""
                                    },
                                ) {
                                    Text("Clear filters")
                                }
                            }
                        }
                    }
                }
            }
            if (repository.isLoading && repository.books.isEmpty()) {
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
                        TextButton(onClick = refreshWithActivityReset) {
                            Text("Retry")
                        }
                    }
                }
            }
            val visibleBooks = when (libraryView) {
                LibraryView.ONGOING -> orderedOngoingBooks
                LibraryView.CLUB_LIBRARY -> archiveItems
                LibraryView.CHARTS -> emptyList()
            }
            if (libraryView != LibraryView.CHARTS && visibleBooks.isEmpty() && !repository.isLoading) {
                item {
                    Text(
                        text = when {
                            libraryView == LibraryView.ONGOING && ongoingQuery.isDefault ->
                                "No items in Club Activity right now."
                            libraryView == LibraryView.ONGOING ->
                                "No items match these filters."
                            repository.books.isEmpty() -> "No items in the Club Archive yet."
                            else -> "No items match these filters."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            when (libraryView) {
                LibraryView.CLUB_LIBRARY -> archiveSections.forEach { section ->
                    item(key = "archive-header-${section.mediaType}") {
                        Text(
                            text = "${archiveSectionLabel(section.mediaType)} (${section.items.size})",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    items(section.items, key = { it.id }) { book ->
                        renderCard(book, true)
                    }
                }
                LibraryView.ONGOING -> items(orderedOngoingBooks, key = { it.id }) { book ->
                    renderCard(book, false)
                }
                LibraryView.CHARTS -> item(key = "charts-tab") {
                    ClubChartsTab(
                        books = repository.books,
                        members = repository.members,
                        onBookClick = onBookClick,
                    )
                }
            }
        }
        }
    }

    if (showAddMedia) {
        AddMediaDialog(
            onDismiss = { showAddMedia = false },
            onSearchBooks = { query, onResult -> repository.searchBooks(query, onResult) },
            onAddBook = { candidate, chapters, onResult ->
                repository.addBook(candidate.hardcoverId, chapters, onResult)
            },
            onSearchMedia = { mediaType, query, onResult ->
                repository.searchMedia(mediaType, query, onResult)
            },
            onAddMedia = { mediaType, tmdbId, onResult ->
                repository.addMedia(mediaType, tmdbId, onResult)
            },
        )
    }

    val progressBook = progressBookId?.let { id -> repository.books.firstOrNull { it.id == id } }
    if (progressBook != null) {
        val progressParticipation = progressBook.participationOf(repository.currentMemberId)
        ItemProgressDialog(
            book = progressBook,
            participation = progressParticipation,
            onDismiss = { progressBookId = null },
            onSave = { progress ->
                val applyProgress: () -> Unit = {
                    if (progressBook.mediaType == MediaType.MOVIE &&
                        progress is Progress.Tracked &&
                        progress.method == ProgressMethod.WATCHED
                    ) {
                        repository.setMovieWatched(progressBook.id, progress.current >= progress.total)
                    } else {
                        repository.updateProgress(progressBook.id, progress)
                    }
                }
                if (progressParticipation.hasCompletionDataToClear() &&
                    progressParticipation.wouldClearCompletion(progress)
                ) {
                    pendingClearAction = applyProgress
                } else {
                    applyProgress()
                }
                progressBookId = null
            },
        )
    }

    val ratingBook = ratingBookId?.let { id -> repository.books.firstOrNull { it.id == id } }
    if (ratingBook != null) {
        val participation = ratingBook.participationOf(repository.currentMemberId)
        val isMovie = ratingBook.mediaType == MediaType.MOVIE
        val watched = participation.completed ||
            (participation.progress as? Progress.Tracked)
                ?.let { it.current >= it.total } == true
        val completed = if (isMovie) watched else participation.completed
        RatingDialog(
            existing = participation.rating,
            title = if (completed) "Rate this item" else "Complete & rate",
            note = if (completed) {
                null
            } else if (isMovie) {
                "Rating \"${ratingBook.title}\" marks it watched."
            } else {
                "Rating \"${ratingBook.title}\" marks it complete."
            },
            confirmLabel = if (completed) "Save" else "Complete & rate",
            onDismiss = { ratingBookId = null },
            onSave = { rating ->
                when {
                    isMovie && !completed -> {
                        repository.setMovieWatched(ratingBook.id, true) { result ->
                            if (result.isSuccess) {
                                repository.completeBook(
                                    ratingBook.id,
                                    rating,
                                    emptyMap(),
                                    liked = null,
                                ) { }
                            }
                        }
                    }
                    isMovie -> {
                        repository.completeBook(
                            ratingBook.id,
                            rating,
                            emptyMap(),
                            liked = null,
                        ) { }
                    }
                    else -> repository.setItemRating(ratingBook.id, rating)
                }
                ratingBookId = null
            },
        )
    }

    val pendingLikeBook = pendingLikeBookId?.let { id ->
        repository.books.firstOrNull { it.id == id }
    }
    if (pendingLikeBook != null) {
        val isMovie = pendingLikeBook.mediaType == MediaType.MOVIE
        AlertDialog(
            onDismissRequest = { pendingLikeBookId = null },
            title = { Text("Complete to like?") },
            text = {
                Text(
                    if (isMovie) {
                        "\"${pendingLikeBook.title}\" is not watched yet. Liking it marks it watched."
                    } else {
                        "\"${pendingLikeBook.title}\" is not finished yet. Liking it marks it complete."
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingLikeBookId = null
                        if (isMovie) {
                            repository.setMovieLiked(pendingLikeBook.id, true)
                        } else {
                            repository.setItemLiked(pendingLikeBook.id, true)
                        }
                    },
                ) {
                    Text("Complete & like")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingLikeBookId = null }) {
                    Text("Cancel")
                }
            },
        )
    }

    val clearAction = pendingClearAction
    if (clearAction != null) {
        ClearCompletionDialog(
            onConfirm = {
                pendingClearAction = null
                clearAction()
            },
            onDismiss = { pendingClearAction = null },
        )
    }

    val questionsBook = questionsBookId?.let { id ->
        repository.books.firstOrNull { it.id == id }
    }
    if (questionsBook != null) {
        val participation = questionsBook.participationOf(repository.currentMemberId)
        LibraryQuestionsDialog(
            questions = repository.applicableQuestions(
                questionsBook.id,
                questionsBook.mediaType,
            ),
            existingAnswers = participation.answers,
            onDismiss = { questionsBookId = null },
            onSave = { answers, onResult ->
                repository.saveAnswers(questionsBook.id, answers) { result ->
                    if (result.isSuccess) questionsBookId = null
                    onResult(result)
                }
            },
        )
    }
}

internal fun ownProgressLabel(participation: Participation): String {
    if (OngoingView.showsIntendingToSkip(participation)) return "Intending to skip"
    val progress = participation.progress
    return when {
        progress is Progress.Tracked -> "${progress.percent}%"
        progress is Progress.SeasonEpisode -> if (progress.currentSeason == 0) {
            "S1 E0"
        } else {
            "S${progress.currentSeason} E${progress.currentEpisode}"
        }
        participation.displayPercent != null -> "${participation.displayPercent}%"
        else -> "Start"
    }
}

@Composable
internal fun MovieWatchedIconButton(
    watched: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(RoundedCornerShape(4.dp))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = ImageVector.vectorResource(
                if (watched) R.drawable.visibility else R.drawable.visibility_off,
            ),
            contentDescription = if (watched) "Watched" else "Unwatched",
            tint = if (watched) scheme.primary else scheme.onSurfaceVariant,
            modifier = Modifier.size(24.dp),
        )
    }
}

@Composable
internal fun ArchiveSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "Search titles or authors",
) {
    val scheme = MaterialTheme.colorScheme
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = scheme.onSurface),
        cursorBrush = SolidColor(scheme.primary),
        modifier = modifier.semantics {
            contentDescription = "Search titles or authors"
        },
        decorationBox = { innerTextField ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(scheme.surface)
                    .border(1.dp, scheme.outline, RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant,
                    )
                }
                innerTextField()
            }
        },
    )
}

internal fun ongoingRangeLabel(range: ReadingRange): String = when (range) {
    ReadingRange.ONE_DAY -> "1 day"
    ReadingRange.THREE_DAYS -> "3 days"
    ReadingRange.SEVEN_DAYS -> "7 days"
    ReadingRange.ONE_MONTH -> "1 month"
    ReadingRange.SIX_MONTHS -> "6 months"
    ReadingRange.ONE_YEAR -> "1 year"
    ReadingRange.ALL_TIME -> "All time"
}

internal fun archiveSortLabel(sort: ArchiveSort): String = when (sort) {
    ArchiveSort.TITLE_AZ -> "A-Z"
    ArchiveSort.TITLE_ZA -> "Z-A"
    ArchiveSort.NEWEST_FIRST -> "Newest first"
    ArchiveSort.OLDEST_FIRST -> "Oldest first"
}

internal fun cardProgressFraction(
    mediaType: MediaType,
    participation: Participation,
    watched: Boolean,
): Float? {
    if (mediaType == MediaType.MOVIE) return if (watched) 1f else 0f
    if (OngoingView.showsIntendingToSkip(participation)) return null
    if (participation.completed) return 1f
    return when (val progress = participation.progress) {
        Progress.Untracked -> null
        is Progress.Tracked -> progress.current.toFloat() / progress.total
        is Progress.SeasonEpisode -> progress.completedEpisodes.toFloat() / progress.totalEpisodes
    }
}

internal fun cardProgressDetail(
    book: ClubBook,
    participation: Participation,
    progressLabel: String,
): String? {
    if (book.mediaType == MediaType.MOVIE) return null
    val raw = participation.progress.rawLabel()
    if (raw != null && raw != progressLabel) return raw
    return book.totalsLabel().takeIf { it.isNotEmpty() }
        ?: book.tvMetadataLabel().takeIf { it.isNotEmpty() }
}

@Composable
internal fun ArchiveCardActions(
    isMovie: Boolean,
    participation: Participation,
    onEditProgress: () -> Unit,
    onToggleMovieWatched: ((Result<Unit>) -> Unit) -> Unit,
    onToggleMovieLiked: (Boolean, (Result<Unit>) -> Unit) -> Unit,
    onEditMovieRating: ((Result<Unit>) -> Unit) -> Unit,
    onToggleLiked: (Boolean, (Result<Unit>) -> Unit) -> Unit,
    onEditRating: ((Result<Unit>) -> Unit) -> Unit,
) {
    val watched = participation.completed ||
        (participation.progress as? Progress.Tracked)?.let { it.current >= it.total } == true
    var saving by remember { mutableStateOf(false) }
    val shownRating = participation.rating
    val placeholderLook = shownRating == null || (!isMovie && !participation.completed)
    val progressLabel = if (isMovie) {
        if (watched) "Watched" else "Unwatched"
    } else {
        ownProgressLabel(participation)
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (isMovie) {
            MovieWatchedIconButton(
                watched = watched,
                enabled = !saving,
                onClick = {
                    if (!saving) {
                        saving = true
                        onToggleMovieWatched { saving = false }
                    }
                },
            )
        } else {
            Text(
                text = progressLabel,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.primary,
                textAlign = TextAlign.End,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = !saving) {
                        onEditProgress()
                    }
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(4.dp))
                .clickable(enabled = !saving) {
                    saving = true
                    if (isMovie) {
                        val targetLiked = if (watched) !participation.liked else true
                        onToggleMovieLiked(targetLiked) { saving = false }
                    } else {
                        onToggleLiked(!participation.liked) { saving = false }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = ImageVector.vectorResource(
                    if (participation.liked) R.drawable.favorite else R.drawable.favorite_border,
                ),
                contentDescription = if (participation.liked) "Liked" else "Not liked",
                tint = if (participation.liked) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(20.dp),
            )
        }
        Text(
            text = shownRating?.let(::formatRating) ?: "0.0",
            style = MaterialTheme.typography.bodyLarge,
            color = if (placeholderLook) {
                MaterialTheme.colorScheme.onSurfaceVariant
            } else {
                MaterialTheme.colorScheme.primary
            },
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = !saving) {
                    saving = true
                    if (isMovie) {
                        onEditMovieRating { saving = false }
                    } else {
                        onEditRating { saving = false }
                    }
                }
                .padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

@Composable
internal fun InviteDialog(
    isLoading: Boolean,
    invite: InviteInfo?,
    errorMessage: String?,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Invite members") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    isLoading -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CircularProgressIndicator()
                            Text("Creating invite...")
                        }
                    }
                    errorMessage != null -> {
                        Text(
                            text = errorMessage,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    invite != null -> {
                        Text(
                            text = "Share this code or link. It works until it expires.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = invite.code,
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        Text(
                            text = invite.link,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(
                                onClick = {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE)
                                        as ClipboardManager
                                    clipboard.setPrimaryClip(
                                        ClipData.newPlainText("Invite code", invite.code),
                                    )
                                },
                            ) {
                                Text("Copy code")
                            }
                            TextButton(
                                onClick = {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE)
                                        as ClipboardManager
                                    clipboard.setPrimaryClip(
                                        ClipData.newPlainText("Invite link", invite.link),
                                    )
                                },
                            ) {
                                Text("Copy link")
                            }
                            TextButton(
                                onClick = {
                                    val share = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(
                                            Intent.EXTRA_TEXT,
                                            if (invite.kind == InviteKind.INVITE) {
                                                "Join my club on MediaClub with code ${invite.code}: ${invite.link}"
                                            } else {
                                                "Request to join my club on MediaClub with code ${invite.code}: ${invite.link}"
                                            },
                                        )
                                    }
                                    runCatching {
                                        context.startActivity(
                                            Intent.createChooser(share, "Share invite"),
                                        )
                                    }
                                },
                            ) {
                                Text("Share")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done")
            }
        },
    )
}

@Composable
private fun ItemCard(
    book: ClubBook,
    members: List<Member>,
    currentMemberId: String,
    questions: List<Question>,
    dense: Boolean,
    onClick: () -> Unit,
    onEditProgress: () -> Unit,
    onToggleMovieWatched: ((Result<Unit>) -> Unit) -> Unit,
    onToggleMovieLiked: (Boolean, (Result<Unit>) -> Unit) -> Unit,
    onEditMovieRating: ((Result<Unit>) -> Unit) -> Unit,
    onToggleLiked: (Boolean, (Result<Unit>) -> Unit) -> Unit,
    onEditRating: ((Result<Unit>) -> Unit) -> Unit,
    newActivityNames: List<String> = emptyList(),
) {
    val ownParticipation = book.participationOf(currentMemberId)
    MediaClubCard(
        contentPadding = if (dense) 10.dp else 16.dp,
        verticalArrangement = Arrangement.spacedBy(if (dense) 4.dp else 8.dp),
        onClick = onClick,
    ) {
        run {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(if (dense) 6.dp else 8.dp),
                verticalAlignment = Alignment.Top,
            ) {
                BookCover(
                    coverUrl = book.coverUrl,
                    title = book.title,
                    width = if (dense) 36.dp else if (book.mediaType == MediaType.BOOK) 48.dp else 56.dp,
                    height = if (dense) 54.dp else if (book.mediaType == MediaType.BOOK) 72.dp else 84.dp,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = book.title,
                        style = if (dense) {
                            MaterialTheme.typography.bodyMedium
                        } else {
                            MaterialTheme.typography.titleMedium
                        },
                        maxLines = if (dense) 1 else 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (book.mediaType == MediaType.BOOK) {
                        Text(
                            text = book.authorsLabel(),
                            style = if (dense) {
                                MaterialTheme.typography.labelSmall
                            } else {
                                MaterialTheme.typography.bodyMedium
                            },
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        val meta = listOfNotNull(
                            mediaTypeLabel(book.mediaType),
                            book.releaseYear?.toString(),
                        ).joinToString(" · ")
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    // Reserve a fixed slot so the missing-answer dot never
                    // shifts the progress/heart/rating controls below it.
                    Box(
                        modifier = Modifier.size(8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (book.needsAnswer(questions, currentMemberId)) {
                            MissingAnswerDot()
                        }
                    }
                    ArchiveCardActions(
                        isMovie = book.mediaType == MediaType.MOVIE,
                        participation = ownParticipation,
                        onEditProgress = onEditProgress,
                        onToggleMovieWatched = onToggleMovieWatched,
                        onToggleMovieLiked = onToggleMovieLiked,
                        onEditMovieRating = onEditMovieRating,
                        onToggleLiked = onToggleLiked,
                        onEditRating = onEditRating,
                    )
                }
            }

            if (newActivityNames.isNotEmpty()) {
                Text(
                    text = "New activity: ${newActivityNames.joinToString(", ")}",
                    style = if (dense) {
                        MaterialTheme.typography.labelSmall
                    } else {
                        MaterialTheme.typography.labelMedium
                    },
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (book.mediaType == MediaType.BOOK && !dense) {
                val totals = book.totalsLabel()
                if (totals.isNotEmpty()) {
                    Text(
                        text = totals,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (dense) {
                val averageCompletion = ClubArchive.averageCompletionPercent(
                    members.map { member -> book.participationOf(member.id) },
                )
                val averageRating = ClubRatingComparison.averageRating(
                    members.mapNotNull { member -> book.participationOf(member.id).rating },
                )
                Text(
                    text = "Avg completion: ${averageCompletion?.let { "$it%" } ?: "—"} · " +
                        "Avg rating: ${averageRating?.let { "★ ${formatRating(it)}" } ?: "—"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                val shownMembers = members.filter { member ->
                    if (member.id == currentMemberId) return@filter false
                    if (member.isFormer) return@filter false
                    val participation = book.participationOf(member.id)
                    OngoingView.showsIntendingToSkip(participation) ||
                        participation.displayPercent != null ||
                        participation.rating != null ||
                        participation.liked
                }
                if (shownMembers.isNotEmpty()) {
                    val memberText: (String) -> String = { memberId ->
                        val member = members.first { it.id == memberId }
                        val participation = book.participationOf(memberId)
                        val trailing = when {
                            OngoingView.showsIntendingToSkip(participation) -> "Intending to skip"
                            else -> listOfNotNull(
                                participation.displayPercent?.let { "$it%" },
                                participation.rating?.let { "★ ${formatRating(it)}" },
                                if (participation.liked) "♥" else null,
                            ).joinToString(" · ")
                        }
                        if (trailing.isEmpty()) member.name else "${member.name} $trailing"
                    }
                    HorizontalDivider()
                    shownMembers.forEach { member ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = member.name,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                text = memberText(member.id).removePrefix("${member.name} "),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OngoingItemCard(
    book: ClubBook,
    participation: Participation,
    members: List<Member>,
    currentMemberId: String,
    questions: List<Question>,
    watched: Boolean,
    newActivityNames: List<String>,
    onClick: () -> Unit,
    onProgressClick: () -> Unit,
    onMovieWatchedClick: ((Result<Unit>) -> Unit) -> Unit,
    onHeartClick: (((Result<Unit>) -> Unit) -> Unit),
    onRatingClick: () -> Unit,
    onQuestionsClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val isBook = book.mediaType == MediaType.BOOK
    val isMovie = book.mediaType == MediaType.MOVIE
    val completed = if (isMovie) watched else participation.completed
    val liked = if (isMovie) watched && participation.liked else participation.liked
    val progressLabel = if (isMovie) {
        if (watched) "Watched" else "Unwatched"
    } else {
        ownProgressLabel(participation)
    }
    val progressFraction = cardProgressFraction(book.mediaType, participation, watched)
    val progressDetail = cardProgressDetail(book, participation, progressLabel)
    val progressColor = if (isMovie && !watched) scheme.onSurfaceVariant else scheme.primary
    val shownRating = participation.rating
    val ratingMuted = if (isMovie && !watched) true else shownRating == null && completed
    val needsAnswer = book.needsAnswer(questions, currentMemberId)
    var saving by remember(book.id) { mutableStateOf(false) }
    val progressClick: () -> Unit = {
        if (isMovie) {
            if (!saving) {
                saving = true
                onMovieWatchedClick { saving = false }
            }
        } else {
            onProgressClick()
        }
    }

    MediaClubCard(
        contentPadding = 14.dp,
        verticalArrangement = Arrangement.spacedBy(10.dp),
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            BookCover(
                coverUrl = book.coverUrl,
                title = book.title,
                width = if (isBook) 48.dp else 56.dp,
                height = if (isBook) 72.dp else 84.dp,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            text = book.title,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (isBook) {
                            Text(
                                text = book.authorsLabel(),
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        } else {
                            val meta = listOfNotNull(
                                mediaTypeLabel(book.mediaType),
                                book.releaseYear?.toString(),
                            ).joinToString(" · ")
                            Text(
                                text = meta,
                                style = MaterialTheme.typography.labelSmall,
                                color = scheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    MediaClubHeartButton(
                        liked = liked,
                        enabled = !saving,
                        onClick = {
                            if (!saving) {
                                saving = true
                                onHeartClick { saving = false }
                            }
                        },
                    )
                    MediaClubRatingBadge(
                        text = shownRating?.let { "★ ${formatRating(it)}" } ?: "★ —",
                        muted = ratingMuted,
                        enabled = !saving,
                        onClick = onRatingClick,
                    )
                }
                // Progress and Questions share a fixed-height row so the
                // Questions button never changes card height or shifts the bar.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (isMovie) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            MovieWatchedIconButton(
                                watched = watched,
                                enabled = !saving,
                                onClick = progressClick,
                            )
                            participation.activityTimestampLabel()?.let { timestamp ->
                                Text(
                                    text = timestamp,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = scheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(
                                    enabled = true,
                                    onClick = progressClick,
                                )
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                            verticalArrangement = Arrangement.spacedBy(1.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = progressLabel,
                                    style = MaterialTheme.typography.titleLarge,
                                    color = progressColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                participation.activityTimestampLabel()?.let { timestamp ->
                                    Text(
                                        text = timestamp,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = scheme.onSurfaceVariant,
                                        maxLines = 1,
                                    )
                                }
                            }
                            progressDetail?.let { detail ->
                                Text(
                                    text = detail,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = scheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    if (completed) {
                        MediaClubPillButton(
                            label = "Questions",
                            onClick = onQuestionsClick,
                            primary = needsAnswer,
                        )
                    }
                }
                if (newActivityNames.isNotEmpty()) {
                    Text(
                        text = "New activity: ${newActivityNames.joinToString(", ")}",
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Box(
                modifier = Modifier.size(8.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (needsAnswer) {
                    MissingAnswerDot()
                }
            }
        }

        progressFraction?.let { fraction ->
            MediaClubProgressBar(progress = fraction, height = 5.dp)
        }

        val shownMembers = members.filter { member ->
            if (member.id == currentMemberId) return@filter false
            if (member.isFormer) return@filter false
            val memberParticipation = book.participationOf(member.id)
            OngoingView.showsIntendingToSkip(memberParticipation) ||
                memberParticipation.displayPercent != null ||
                memberParticipation.rating != null ||
                memberParticipation.liked
        }
        if (shownMembers.isNotEmpty()) {
            HorizontalDivider()
            shownMembers.forEach { member ->
                val memberParticipation = book.participationOf(member.id)
                val memberProgress = if (OngoingView.showsIntendingToSkip(memberParticipation)) {
                    "Intending to skip"
                } else {
                    memberParticipation.displayPercent?.let { "$it%" }.orEmpty()
                }
                val memberTimestamp = memberParticipation.activityTimestampLabel()
                val memberRating = memberParticipation.rating
                    ?.let { "★ ${formatRating(it)}" }
                    ?: "★ —"
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = member.name,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Row(
                        modifier = Modifier.width(68.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = memberRating,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (memberParticipation.rating != null) {
                                scheme.primary
                            } else {
                                scheme.onSurfaceVariant
                            },
                            textAlign = TextAlign.End,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Icon(
                            imageVector = ImageVector.vectorResource(
                                if (memberParticipation.liked) {
                                    R.drawable.favorite
                                } else {
                                    R.drawable.favorite_border
                                },
                            ),
                            contentDescription = if (memberParticipation.liked) {
                                "Liked"
                            } else {
                                "Not liked"
                            },
                            tint = if (memberParticipation.liked) {
                                scheme.primary
                            } else {
                                scheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(14.dp),
                        )
                    }
                    Text(
                        text = "·",
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.width(14.dp),
                    )
                    Text(
                        text = memberProgress,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Start,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.width(44.dp),
                    )
                    Text(
                        text = "·",
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.width(14.dp),
                    )
                    Text(
                        text = memberTimestamp.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                        textAlign = TextAlign.Start,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.width(82.dp),
                    )
                }
            }
        }
    }
}

internal fun archiveSectionLabel(mediaType: MediaType): String = when (mediaType) {
    MediaType.BOOK -> "Books"
    MediaType.MOVIE -> "Movies"
    MediaType.TV -> "TV shows"
}

/** Ignores stale search/add callbacks after a newer request, cancel, or dialog disposal. */
internal class UiRequestGate {
    private var generation = 0
    private var closed = false

    @Synchronized
    fun begin(): Int {
        generation += 1
        return generation
    }

    @Synchronized
    fun isCurrent(token: Int): Boolean = !closed && token == generation

    @Synchronized
    fun cancel() {
        generation += 1
    }

    @Synchronized
    fun close() {
        closed = true
        generation += 1
    }
}
