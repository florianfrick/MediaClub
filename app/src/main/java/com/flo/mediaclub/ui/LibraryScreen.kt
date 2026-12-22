package com.flo.mediaclub.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.R
import com.flo.mediaclub.ui.components.MediaClubCard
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
import com.flo.mediaclub.domain.ItemSharing
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.OngoingView
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import com.flo.mediaclub.domain.Question
import com.flo.mediaclub.domain.Rating
import com.flo.mediaclub.domain.SYSTEM_ACTOR_ID
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch

private enum class LibraryView { ONGOING, CLUB_LIBRARY }

/** Require a long swipe (~80% of the card width) before hiding an Ongoing card. */
private val hidePositionalThreshold: (Float) -> Float = { totalDistance ->
    totalDistance * 0.8f
}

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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LibraryScreen(
    repository: ClubRepository,
    onBookClick: (String) -> Unit,
    onSignOut: (() -> Unit)? = null,
    onBackToClubs: (() -> Unit)? = null,
    onMeetings: (() -> Unit)? = null,
    onSettings: (() -> Unit)? = null,
    onPersonalLibrary: (() -> Unit)? = null,
    notificationsRepository: NotificationsRepository? = null,
    onNotifications: (() -> Unit)? = null,
) {
    var showAddBook by remember { mutableStateOf(false) }
    var showAddMedia by remember { mutableStateOf(false) }
    var progressBookId by remember { mutableStateOf<String?>(null) }
    var completeBookId by remember { mutableStateOf<String?>(null) }
    var ratingBookId by remember { mutableStateOf<String?>(null) }
    var pendingLikeBookId by remember { mutableStateOf<String?>(null) }
    var pendingClearAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var showMeetingEditor by remember { mutableStateOf(false) }
    var showAddMenu by remember { mutableStateOf(false) }
    var questionsBookId by remember { mutableStateOf<String?>(null) }
    var libraryView by rememberSaveable { mutableStateOf(LibraryView.ONGOING) }
    var archiveMediaType by rememberSaveable { mutableStateOf<MediaType?>(null) }
    var archiveMemberId by rememberSaveable { mutableStateOf<String?>(null) }
    var archiveSearch by rememberSaveable { mutableStateOf("") }
    var archiveSort by rememberSaveable { mutableStateOf(ArchiveSort.RECENT_ACTIVITY) }
    var showArchiveMemberMenu by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val now = Instant.now()
    val archiveQuery = ArchiveQuery(
        mediaType = archiveMediaType,
        memberId = archiveMemberId,
        search = archiveSearch,
        sort = archiveSort,
    )
    val ongoingBooks = if (libraryView == LibraryView.ONGOING) {
        OngoingView.filter(
            items = repository.books,
            now = now,
            activityOf = { it.activity },
            viewerParticipationOf = { it.participationOf(repository.currentMemberId) },
        ).sortedByDescending { book ->
            ItemSharing.hasSharedData(book.participationOf(repository.currentMemberId))
        }
    } else {
        emptyList()
    }
    val archiveSections = if (libraryView == LibraryView.CLUB_LIBRARY) {
        ClubArchive.sections(
            items = repository.books,
            query = archiveQuery,
            idOf = { it.id },
            mediaTypeOf = { it.mediaType },
            titleOf = { it.title },
            authorsOf = { it.authors },
            activityOf = { it.activity },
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
                pendingClearAction = { repository.setMovieWatched(book.id, false) }
                onResult(Result.success(Unit))
            } else {
                repository.setMovieWatched(book.id, !watched, onResult)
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

    if (showMeetingEditor) {
        MeetingEditorScreen(
            repository = repository,
            target = MeetingEditorTarget.New(LocalDate.now(ZoneId.systemDefault())),
            onDismiss = { showMeetingEditor = false },
        )
        return
    }

    Scaffold(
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
                    if (onSettings != null) {
                        IconButton(onClick = onSettings) {
                            Icon(
                                imageVector = ImageVector.vectorResource(R.drawable.settings),
                                contentDescription = "Club settings",
                            )
                        }
                    }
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
                    Box {
                        IconButton(onClick = { showAddMenu = true }) {
                            Icon(
                                imageVector = ImageVector.vectorResource(R.drawable.add),
                                contentDescription = "Add",
                            )
                        }
                        DropdownMenu(
                            expanded = showAddMenu,
                            onDismissRequest = { showAddMenu = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("Add book") },
                                onClick = {
                                    showAddMenu = false
                                    showAddBook = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Add movie or TV") },
                                onClick = {
                                    showAddMenu = false
                                    showAddMedia = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Add meeting") },
                                onClick = {
                                    showAddMenu = false
                                    showMeetingEditor = true
                                },
                            )
                        }
                    }
                    if (onSignOut != null) {
                        IconButton(onClick = onSignOut) {
                            Icon(
                                imageVector = ImageVector.vectorResource(R.drawable.logout),
                                contentDescription = "Sign out",
                            )
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Library",
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MediaClubFilterPill(
                            label = "Ongoing",
                            selected = libraryView == LibraryView.ONGOING,
                            onClick = { libraryView = LibraryView.ONGOING },
                        )
                        MediaClubFilterPill(
                            label = "Club Archive",
                            selected = libraryView == LibraryView.CLUB_LIBRARY,
                            onClick = { libraryView = LibraryView.CLUB_LIBRARY },
                        )
                    }
                    if (repository.currentMemberId.isNotBlank()) {
                        val memberName = repository.currentMember.name
                        val suffix = if (repository.isDemoSession) " (demo)" else ""
                        Text(
                            text = "Signed in as $memberName$suffix",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (libraryView == LibraryView.CLUB_LIBRARY) {
                        OutlinedTextField(
                            value = archiveSearch,
                            onValueChange = { archiveSearch = it },
                            placeholder = { Text("Search titles or authors") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            MediaClubFilterPill(
                                label = "All types",
                                selected = archiveMediaType == null,
                                onClick = { archiveMediaType = null },
                            )
                            ClubArchive.sectionOrder.forEach { type ->
                                MediaClubFilterPill(
                                    label = archiveSectionLabel(type),
                                    selected = archiveMediaType == type,
                                    onClick = { archiveMediaType = type },
                                )
                            }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box {
                                val selectedMemberName = repository.members
                                    .firstOrNull { it.id == archiveMemberId }
                                    ?.name
                                MediaClubFilterPill(
                                    label = "Member: ${selectedMemberName ?: "All"}",
                                    selected = archiveMemberId != null,
                                    onClick = { showArchiveMemberMenu = true },
                                )
                                DropdownMenu(
                                    expanded = showArchiveMemberMenu,
                                    onDismissRequest = { showArchiveMemberMenu = false },
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("All members") },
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
                            }
                            MediaClubFilterPill(
                                label = "Recent activity",
                                selected = archiveSort == ArchiveSort.RECENT_ACTIVITY,
                                onClick = { archiveSort = ArchiveSort.RECENT_ACTIVITY },
                            )
                            MediaClubFilterPill(
                                label = "Title",
                                selected = archiveSort == ArchiveSort.TITLE,
                                onClick = { archiveSort = ArchiveSort.TITLE },
                            )
                        }
                        if (!archiveQuery.isDefault) {
                            MediaClubPillButton(
                                label = "Clear filters",
                                onClick = {
                                    archiveMediaType = null
                                    archiveMemberId = null
                                    archiveSearch = ""
                                    archiveSort = ArchiveSort.RECENT_ACTIVITY
                                },
                            )
                        }
                    }
                }
            }
            if (onMeetings != null) {
                item(key = "meetings-card") {
                    MediaClubCard(onClick = onMeetings) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = ImageVector.vectorResource(R.drawable.event),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(24.dp),
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = "Meetings",
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Text(
                                    text = "Calendar and regular meetings",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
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
                        TextButton(onClick = { repository.refresh() }) {
                            Text("Retry")
                        }
                    }
                }
            }
            val visibleBooks = if (libraryView == LibraryView.ONGOING) ongoingBooks else archiveItems
            if (visibleBooks.isEmpty() && !repository.isLoading) {
                item {
                    Text(
                        text = when {
                            libraryView == LibraryView.ONGOING -> "No ongoing items right now."
                            repository.books.isEmpty() -> "No items in the Club Archive yet."
                            else -> "No items match these filters."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (libraryView == LibraryView.CLUB_LIBRARY) {
                archiveSections.forEach { section ->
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
            } else {
                items(ongoingBooks, key = { it.id }) { book ->
                    // Not saveable: a hidden card leaves the list, and restoring a
                    // saved dismissed state would immediately re-hide it on Undo.
                    val dismissState = remember(book.id) {
                        SwipeToDismissBoxState(
                            initialValue = SwipeToDismissBoxValue.Settled,
                            positionalThreshold = hidePositionalThreshold,
                        )
                    }
                    val hideFromOngoing: () -> Unit = remember(book.id, repository, dismissState) {
                        {
                            scope.launch {
                                val stored = CompletableDeferred<Result<Unit>>()
                                repository.setHidden(book.id, true) { stored.complete(it) }
                                if (stored.await().isFailure) {
                                    // The card never left Ongoing, so make it swipeable again.
                                    dismissState.snapTo(SwipeToDismissBoxValue.Settled)
                                    return@launch
                                }
                                // The card leaves Ongoing; settle the state so an Undo
                                // that recomposes the same key starts from Settled.
                                dismissState.snapTo(SwipeToDismissBoxValue.Settled)
                                val result = snackbarHostState.showSnackbar(
                                    message = "Hidden from Ongoing",
                                    actionLabel = "Undo",
                                    duration = SnackbarDuration.Short,
                                )
                                if (result == SnackbarResult.ActionPerformed) {
                                    repository.setHidden(book.id, false)
                                }
                            }
                        }
                    }
                    SwipeToDismissBox(
                        state = dismissState,
                        onDismiss = { hideFromOngoing() },
                        backgroundContent = {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(
                                        if (dismissState.targetValue != SwipeToDismissBoxValue.Settled) {
                                            MaterialTheme.colorScheme.errorContainer
                                        } else {
                                            MaterialTheme.colorScheme.surface
                                        },
                                    )
                                    .padding(horizontal = 24.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "Hide from Ongoing",
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                    )
                                }
                            }
                        },
                    ) {
                        renderCard(book, false)
                    }
                }
            }
            if (visibleBooks.any { it.mediaType != MediaType.BOOK }) {
                item {
                    TmdbAttribution(modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(innerPadding)
                    .padding(top = 8.dp),
            )
        }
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

    if (showAddMedia) {
        AddMediaDialog(
            onDismiss = { showAddMedia = false },
            onSearch = { mediaType, query, onResult ->
                repository.searchMedia(mediaType, query, onResult)
            },
            onAdd = { mediaType, tmdbId, onResult ->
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

    val completeBook = completeBookId?.let { id -> repository.books.firstOrNull { it.id == id } }
    if (completeBook != null) {
        val participation = completeBook.participationOf(repository.currentMemberId)
        CompleteBookDialog(
            questions = repository.applicableQuestions(completeBook.id, completeBook.mediaType),
            existingRating = participation.rating,
            existingLiked = participation.liked,
            existingAnswers = participation.answers,
            onDismiss = { completeBookId = null },
            onSave = { rating, liked, answers, onResult ->
                repository.completeBook(completeBook.id, rating, answers, liked) { result ->
                    if (result.isSuccess) completeBookId = null
                    onResult(result)
                }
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

@Composable
private fun OwnProgressText(
    participation: Participation,
    onClick: () -> Unit,
) {
    val clickModifier = Modifier
        .clip(RoundedCornerShape(8.dp))
        .clickable(onClick = onClick)
        .padding(horizontal = 4.dp, vertical = 2.dp)
    Text(
        text = ownProgressLabel(participation),
        style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.primary,
        textAlign = TextAlign.End,
        maxLines = 2,
        modifier = clickModifier,
    )
}

internal fun ownProgressLabel(participation: Participation): String {
    if (OngoingView.showsIntendingToSkip(participation)) return "Intending to skip"
    val progress = participation.progress
    return when {
        progress is Progress.Tracked -> "${progress.percent}%"
        progress is Progress.SeasonEpisode -> if (progress.currentSeason == 0) {
            "0%"
        } else {
            "S${progress.currentSeason}E${progress.currentEpisode}"
        }
        participation.displayPercent != null -> "${participation.displayPercent}%"
        else -> "Start"
    }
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
private fun MovieActions(
    participation: Participation,
    onToggleWatched: ((Result<Unit>) -> Unit) -> Unit,
    onToggleLiked: (Boolean, (Result<Unit>) -> Unit) -> Unit,
    onEditRating: ((Result<Unit>) -> Unit) -> Unit,
) {
    val watched = participation.completed ||
        (participation.progress as? Progress.Tracked)?.let { it.current >= it.total } == true
    var saving by remember { mutableStateOf(false) }
    val shownRating = participation.rating
    val placeholderLook = shownRating == null
    val ratingLabel = shownRating?.let(::formatRating) ?: "0.0"

    Column(
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = if (watched) "Watched" else "Unwatched",
                style = MaterialTheme.typography.bodyMedium,
                color = if (watched) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = !saving) {
                        saving = true
                        onToggleWatched { saving = false }
                    }
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .clickable(enabled = !saving) {
                        saving = true
                        val targetLiked = if (watched) !participation.liked else true
                        onToggleLiked(targetLiked) { saving = false }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = ImageVector.vectorResource(
                        if (watched && participation.liked) {
                            R.drawable.favorite
                        } else {
                            R.drawable.favorite_border
                        },
                    ),
                    contentDescription = if (watched && participation.liked) {
                        "Liked"
                    } else {
                        "Not liked"
                    },
                    tint = if (watched && participation.liked) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Text(
            text = ratingLabel,
            style = MaterialTheme.typography.bodyMedium,
            color = if (placeholderLook) {
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
            } else {
                MaterialTheme.colorScheme.primary
            },
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = !saving) {
                    saving = true
                    onEditRating { saving = false }
                }
                .padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun BookShowActions(
    participation: Participation,
    onEditProgress: () -> Unit,
    onToggleLiked: (Boolean, (Result<Unit>) -> Unit) -> Unit,
    onEditRating: ((Result<Unit>) -> Unit) -> Unit,
) {
    var saving by remember { mutableStateOf(false) }
    val placeholderLook = !participation.completed || participation.rating == null
    Column(
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        OwnProgressText(
            participation = participation,
            onClick = onEditProgress,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .clickable(enabled = !saving) {
                        saving = true
                        onToggleLiked(!participation.liked) { saving = false }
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
                text = participation.rating?.let(::formatRating) ?: "0.0",
                style = MaterialTheme.typography.bodyMedium,
                color = if (placeholderLook) {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                } else {
                    MaterialTheme.colorScheme.primary
                },
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = !saving) {
                        saving = true
                        onEditRating { saving = false }
                    }
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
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
                    if (book.mediaType == MediaType.MOVIE) {
                        MovieActions(
                            participation = ownParticipation,
                            onToggleWatched = onToggleMovieWatched,
                            onToggleLiked = onToggleMovieLiked,
                            onEditRating = onEditMovieRating,
                        )
                    } else {
                        BookShowActions(
                            participation = ownParticipation,
                            onEditProgress = onEditProgress,
                            onToggleLiked = onToggleLiked,
                            onEditRating = onEditRating,
                        )
                    }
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

            // The viewer's own progress is already shown at the top of the card,
            // and members with nothing to show (no progress, rating, like, or
            // skip) are omitted to keep the card compact. Ongoing also omits
            // former (LEFT/KICKED) members; the Club Archive retains them.
            val shownMembers = members.filter { member ->
                if (member.id == currentMemberId) return@filter false
                if (!dense && member.isFormer) return@filter false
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
                if (dense) {
                    Text(
                        text = shownMembers.joinToString(" · ") { memberText(it.id) },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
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
                // The viewer's progress sits directly below the title/meta
                // inside this column so cards stay compact. For movies the
                // Watched/Unwatched label itself toggles watched state.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(
                                enabled = !(isMovie && saving),
                                onClick = progressClick,
                            )
                            .padding(vertical = 2.dp),
                        verticalArrangement = Arrangement.spacedBy(1.dp),
                    ) {
                        Text(
                            text = progressLabel,
                            style = MaterialTheme.typography.titleMedium,
                            color = progressColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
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

        if (progressFraction != null || completed) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (progressFraction != null) {
                    MediaClubProgressBar(
                        progress = progressFraction,
                        height = 5.dp,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }
                if (completed) {
                    MediaClubPillButton(
                        label = "Questions",
                        onClick = onQuestionsClick,
                        primary = needsAnswer,
                    )
                }
            }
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
            val memberSummary: (String) -> String = { memberId ->
                val memberParticipation = book.participationOf(memberId)
                if (OngoingView.showsIntendingToSkip(memberParticipation)) {
                    "Intending to skip"
                } else {
                    listOfNotNull(
                        memberParticipation.displayPercent?.let { "$it%" },
                        memberParticipation.rating?.let { "★ ${formatRating(it)}" },
                        if (memberParticipation.liked) "♥" else null,
                    ).joinToString(" · ")
                }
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
                        text = memberSummary(member.id),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
}

private fun archiveSectionLabel(mediaType: MediaType): String = when (mediaType) {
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
