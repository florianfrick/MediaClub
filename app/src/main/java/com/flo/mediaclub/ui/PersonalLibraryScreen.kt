package com.flo.mediaclub.ui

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.R
import com.flo.mediaclub.data.Member
import com.flo.mediaclub.data.PersonalItem
import com.flo.mediaclub.data.PersonalLibraryRepository
import com.flo.mediaclub.domain.ArchiveQuery
import com.flo.mediaclub.domain.ArchiveSort
import com.flo.mediaclub.domain.ClubArchive
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.OngoingQuery
import com.flo.mediaclub.domain.OngoingView
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import com.flo.mediaclub.domain.ReadingRange
import com.flo.mediaclub.ui.components.MediaClubCard
import com.flo.mediaclub.ui.components.MediaClubDropdownFilterPill
import com.flo.mediaclub.ui.components.MediaClubFilterPill
import com.flo.mediaclub.ui.components.MediaClubHeartButton
import com.flo.mediaclub.ui.components.MediaClubProgressBar
import com.flo.mediaclub.ui.components.MediaClubRatingBadge
import java.time.Instant

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonalLibraryScreen(
    repository: PersonalLibraryRepository,
    onBack: () -> Unit,
    onSettings: (() -> Unit)? = null,
    onItemClick: (String) -> Unit = {},
    initialView: LibraryView = LibraryView.ONGOING,
    onViewChange: (LibraryView) -> Unit = {},
    initialActivityOrder: List<String> = emptyList(),
    onActivityOrderChange: (List<String>) -> Unit = {},
) {
    var libraryView by rememberSaveable { mutableStateOf(initialView) }
    var archiveMediaType by rememberSaveable { mutableStateOf<MediaType?>(null) }
    var archiveSearch by rememberSaveable { mutableStateOf("") }
    var archiveSort by rememberSaveable { mutableStateOf(ArchiveSort.NEWEST_FIRST) }
    var showArchiveMediaTypeMenu by remember { mutableStateOf(false) }
    var showArchiveSortMenu by remember { mutableStateOf(false) }
    var activityRange by rememberSaveable { mutableStateOf(ReadingRange.SEVEN_DAYS) }
    var showActivityRangeMenu by remember { mutableStateOf(false) }
    var showAddMedia by remember { mutableStateOf(false) }
    var progressMediaId by remember { mutableStateOf<String?>(null) }
    var ratingMediaId by remember { mutableStateOf<String?>(null) }
    var pendingLikeMediaId by remember { mutableStateOf<String?>(null) }
    var pendingClearAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var activityOrder by remember { mutableStateOf(initialActivityOrder) }
    var pendingActivityOrderReset by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(Unit) { repository.refresh() }

    val now = Instant.now()
    val activityItems = if (libraryView == LibraryView.ONGOING) {
        OngoingView.filter(
            items = repository.items,
            query = OngoingQuery(range = activityRange, memberId = null),
            now = now,
            activeMemberIds = setOf(PERSONAL_MEMBER_ID),
            viewerParticipationOf = { it.participation },
            participationOf = { item, _ -> item.participation },
        )
    } else {
        emptyList()
    }
    var lastActivityFilterKey by remember { mutableStateOf(activityRange.name) }
    LaunchedEffect(activityRange.name) {
        if (activityRange.name != lastActivityFilterKey) {
            lastActivityFilterKey = activityRange.name
            activityOrder = activityItems.map { it.mediaId }
        }
    }
    LaunchedEffect(activityItems, repository.isLoading, pendingActivityOrderReset) {
        when {
            pendingActivityOrderReset && !repository.isLoading -> {
                activityOrder = activityItems.map { it.mediaId }
                pendingActivityOrderReset = false
            }
            activityOrder.isEmpty() && activityItems.isNotEmpty() -> {
                activityOrder = activityItems.map { it.mediaId }
            }
        }
    }
    LaunchedEffect(activityOrder) {
        onActivityOrderChange(activityOrder)
    }
    val orderedActivityItems = remember(activityItems, activityOrder) {
        if (activityOrder.isEmpty()) {
            activityItems
        } else {
            val byId = activityItems.associateBy { it.mediaId }
            val seen = mutableSetOf<String>()
            buildList {
                activityOrder.forEach { id ->
                    byId[id]?.let { item ->
                        if (seen.add(item.mediaId)) add(item)
                    }
                }
                activityItems.forEach { item ->
                    if (seen.add(item.mediaId)) add(item)
                }
            }
        }
    }
    val refreshWithActivityReset: () -> Unit = {
        if (libraryView == LibraryView.ONGOING) {
            activityOrder = activityItems.map { it.mediaId }
            pendingActivityOrderReset = true
        }
        repository.refresh()
    }
    val archiveQuery = ArchiveQuery(
        mediaType = archiveMediaType,
        memberId = null,
        search = archiveSearch,
        sort = archiveSort,
    )
    val archiveSections = if (libraryView == LibraryView.CLUB_LIBRARY) {
        ClubArchive.sections(
            items = repository.items,
            query = archiveQuery,
            idOf = { it.mediaId },
            mediaTypeOf = { it.mediaType },
            titleOf = { it.title },
            authorsOf = { it.authors },
            latestReadingActivityOf = {
                it.participation.lastReadingActivityAt ?: it.participation.completedAt
            },
            createdAtOf = { it.createdAt },
            participationOf = { item, _ -> item.participation },
        )
    } else {
        emptyList()
    }

    val openProgress: (PersonalItem) -> Unit = { item ->
        val participation = item.participation
        if (participation.isStartState()) {
            val started = item.toClubBook().startProgress()
            if (started != null) {
                repository.updateProgress(item.mediaId, started)
            } else {
                progressMediaId = item.mediaId
            }
        } else {
            progressMediaId = item.mediaId
        }
    }

    val restoreMovieCompletion: (PersonalItem, Participation) -> Unit = { item, previous ->
        if (previous.completed) {
            val previousRating = previous.rating
            repository.setMovieWatched(item.mediaId, true) { result ->
                if (result.isSuccess) {
                    if (previous.liked) {
                        if (previousRating != null) {
                            repository.setItemRating(item.mediaId, previousRating) {
                                repository.setItemLiked(item.mediaId, true)
                            }
                        } else {
                            repository.setItemLiked(item.mediaId, true)
                        }
                    } else if (previousRating != null) {
                        repository.setItemRating(item.mediaId, previousRating)
                    }
                }
            }
        } else {
            repository.updateProgress(item.mediaId, previous.progress)
        }
    }
    val showUnwatchUndo: (PersonalItem, Participation) -> Unit = { item, previous ->
        coroutineScope.launch {
            val result = snackbarHostState.showSnackbar(
                message = "Unwatched \"${item.title}\"",
                actionLabel = "Undo",
                duration = SnackbarDuration.Long,
            )
            if (result == SnackbarResult.ActionPerformed) {
                restoreMovieCompletion(item, previous)
            }
        }
    }
    val toggleMovieWatched: (PersonalItem, (Result<Unit>) -> Unit, Boolean) -> Unit =
        { item, onResult, withUndo ->
            val participation = item.participation
            val watched = participation.completed ||
                (participation.progress as? Progress.Tracked)
                    ?.let { it.current >= it.total } == true
            if (watched && participation.hasCompletionDataToClear()) {
                pendingClearAction = {
                    repository.setMovieWatched(item.mediaId, false) { result ->
                        if (result.isSuccess && withUndo) {
                            showUnwatchUndo(item, participation)
                        }
                    }
                }
                onResult(Result.success(Unit))
            } else if (watched) {
                repository.setMovieWatched(item.mediaId, false) { result ->
                    onResult(result)
                    if (result.isSuccess && withUndo) {
                        showUnwatchUndo(item, participation)
                    }
                }
            } else {
                repository.setMovieWatched(item.mediaId, true, onResult)
            }
        }

    val renderActivityCard: @Composable (PersonalItem) -> Unit = { item ->
        PersonalActivityCard(
            item = item,
            onClick = { onItemClick(item.mediaId) },
            onProgressClick = { openProgress(item) },
            onMovieWatchedClick = { onResult -> toggleMovieWatched(item, onResult, false) },
            onHeartClick = { onResult ->
                val isMovie = item.mediaType == MediaType.MOVIE
                val participation = item.participation
                val watched = participation.completed ||
                    (participation.progress as? Progress.Tracked)
                        ?.let { it.current >= it.total } == true
                val completed = if (isMovie) watched else participation.completed
                if (completed) {
                    if (isMovie) {
                        repository.setMovieLiked(item.mediaId, !participation.liked, onResult)
                    } else {
                        repository.setItemLiked(item.mediaId, !participation.liked, onResult)
                    }
                } else {
                    pendingLikeMediaId = item.mediaId
                    onResult(Result.success(Unit))
                }
            },
            onRatingClick = { ratingMediaId = item.mediaId },
        )
    }

    val renderArchiveCard: @Composable (PersonalItem) -> Unit = { item ->
        PersonalArchiveCard(
            item = item,
            onClick = { onItemClick(item.mediaId) },
            onEditProgress = { openProgress(item) },
            onToggleMovieWatched = { onResult -> toggleMovieWatched(item, onResult, true) },
            onToggleMovieLiked = { liked, onResult ->
                repository.setMovieLiked(item.mediaId, liked, onResult)
            },
            onEditMovieRating = { onDone ->
                ratingMediaId = item.mediaId
                onDone(Result.success(Unit))
            },
            onToggleLiked = { liked, onResult ->
                repository.setItemLiked(item.mediaId, liked, onResult)
            },
            onEditRating = { onDone ->
                ratingMediaId = item.mediaId
                onDone(Result.success(Unit))
            },
        )
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "My Library",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = ImageVector.vectorResource(R.drawable.arrow_back),
                            contentDescription = "Back",
                        )
                    }
                },
                actions = {
                    if (onSettings != null) {
                        IconButton(onClick = onSettings) {
                            Icon(
                                imageVector = ImageVector.vectorResource(R.drawable.settings),
                                contentDescription = "Settings",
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
                item(key = "header") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            MediaClubFilterPill(
                                label = "Activity",
                                selected = libraryView == LibraryView.ONGOING,
                                onClick = {
                                    libraryView = LibraryView.ONGOING
                                    onViewChange(LibraryView.ONGOING)
                                },
                            )
                            MediaClubFilterPill(
                                label = "Archive",
                                selected = libraryView == LibraryView.CLUB_LIBRARY,
                                onClick = {
                                    libraryView = LibraryView.CLUB_LIBRARY
                                    onViewChange(LibraryView.CLUB_LIBRARY)
                                },
                            )
                            MediaClubFilterPill(
                                label = "Charts",
                                selected = libraryView == LibraryView.CHARTS,
                                onClick = {
                                    libraryView = LibraryView.CHARTS
                                    onViewChange(LibraryView.CHARTS)
                                },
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
                                    label = ongoingRangeLabel(activityRange),
                                    selected = activityRange != ReadingRange.SEVEN_DAYS,
                                    expanded = showActivityRangeMenu,
                                    onExpandedChange = { showActivityRangeMenu = it },
                                ) {
                                    ReadingRange.entries.forEach { option ->
                                        DropdownMenuItem(
                                            text = { Text(ongoingRangeLabel(option)) },
                                            onClick = {
                                                activityRange = option
                                                showActivityRangeMenu = false
                                            },
                                        )
                                    }
                                }
                                if (activityRange != ReadingRange.SEVEN_DAYS) {
                                    TextButton(onClick = { activityRange = ReadingRange.SEVEN_DAYS }) {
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
                                    label = archiveMediaType?.let { mediaTypePluralLabel(it) }
                                        ?: "All media",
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
                                    listOf(MediaType.BOOK, MediaType.MOVIE, MediaType.TV)
                                        .forEach { type ->
                                            DropdownMenuItem(
                                                text = { Text(mediaTypePluralLabel(type)) },
                                                onClick = {
                                                    archiveMediaType = type
                                                    showArchiveMediaTypeMenu = false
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
                                if (archiveMediaType != null || archiveSearch.isNotBlank()) {
                                    TextButton(
                                        onClick = {
                                            archiveMediaType = null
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
                if (repository.isLoading && repository.items.isEmpty()) {
                    item(key = "loading") {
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
                    item(key = "error") {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                            TextButton(onClick = refreshWithActivityReset) { Text("Retry") }
                        }
                    }
                }
                val visibleItems = when (libraryView) {
                    LibraryView.ONGOING -> orderedActivityItems
                    LibraryView.CLUB_LIBRARY -> archiveSections.flatMap { it.items }
                    LibraryView.CHARTS -> emptyList()
                }
                if (libraryView != LibraryView.CHARTS && visibleItems.isEmpty() &&
                    !repository.isLoading
                ) {
                    item(key = "empty") {
                        Text(
                            text = when {
                                repository.items.isEmpty() ->
                                    "Nothing tracked yet. Add a title to start your personal library."
                                libraryView == LibraryView.ONGOING &&
                                    activityRange == ReadingRange.SEVEN_DAYS ->
                                    "No recent activity right now."
                                libraryView == LibraryView.ONGOING ->
                                    "No items match these filters."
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
                        items(section.items, key = { it.mediaId }) { item ->
                            renderArchiveCard(item)
                        }
                    }
                    LibraryView.ONGOING -> items(orderedActivityItems, key = { it.mediaId }) { item ->
                        renderActivityCard(item)
                    }
                    LibraryView.CHARTS -> item(key = "charts-tab") {
                        ClubChartsTab(
                            books = repository.items.map { it.toClubBook() },
                            members = listOf(Member(PERSONAL_MEMBER_ID, "You")),
                            onBookClick = onItemClick,
                            personal = true,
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

    val progressItem = progressMediaId?.let { id ->
        repository.items.firstOrNull { it.mediaId == id }
    }
    if (progressItem != null) {
        val participation = progressItem.participation
        ItemProgressDialog(
            book = progressItem.toClubBook(),
            participation = participation,
            onDismiss = { progressMediaId = null },
            onSave = { progress ->
                val applyProgress: () -> Unit = {
                    if (progressItem.mediaType == MediaType.MOVIE &&
                        progress is Progress.Tracked &&
                        progress.method == ProgressMethod.WATCHED
                    ) {
                        repository.setMovieWatched(
                            progressItem.mediaId,
                            progress.current >= progress.total,
                        )
                    } else {
                        repository.updateProgress(progressItem.mediaId, progress)
                    }
                }
                if (participation.hasCompletionDataToClear() &&
                    participation.wouldClearCompletion(progress)
                ) {
                    pendingClearAction = applyProgress
                } else {
                    applyProgress()
                }
                progressMediaId = null
            },
        )
    }

    val ratingItem = ratingMediaId?.let { id ->
        repository.items.firstOrNull { it.mediaId == id }
    }
    if (ratingItem != null) {
        val participation = ratingItem.participation
        val isMovie = ratingItem.mediaType == MediaType.MOVIE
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
                "Rating \"${ratingItem.title}\" marks it watched."
            } else {
                "Rating \"${ratingItem.title}\" marks it complete."
            },
            confirmLabel = if (completed) "Save" else "Complete & rate",
            onDismiss = { ratingMediaId = null },
            onSave = { rating ->
                repository.setItemRating(ratingItem.mediaId, rating)
                ratingMediaId = null
            },
        )
    }

    val pendingLikeItem = pendingLikeMediaId?.let { id ->
        repository.items.firstOrNull { it.mediaId == id }
    }
    if (pendingLikeItem != null) {
        val isMovie = pendingLikeItem.mediaType == MediaType.MOVIE
        AlertDialog(
            onDismissRequest = { pendingLikeMediaId = null },
            title = { Text("Complete to like?") },
            text = {
                Text(
                    if (isMovie) {
                        "\"${pendingLikeItem.title}\" is not watched yet. Liking it marks it watched."
                    } else {
                        "\"${pendingLikeItem.title}\" is not finished yet. Liking it marks it complete."
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingLikeMediaId = null
                        if (isMovie) {
                            repository.setMovieLiked(pendingLikeItem.mediaId, true)
                        } else {
                            repository.setItemLiked(pendingLikeItem.mediaId, true)
                        }
                    },
                ) {
                    Text("Complete & like")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingLikeMediaId = null }) { Text("Cancel") }
            },
        )
    }

    val clearAction = pendingClearAction
    if (clearAction != null) {
        ClearCompletionDialog(
            message = "This also removes your rating and like for this item.",
            onConfirm = {
                pendingClearAction = null
                clearAction()
            },
            onDismiss = { pendingClearAction = null },
        )
    }
}

@Composable
private fun PersonalActivityCard(
    item: PersonalItem,
    onClick: () -> Unit,
    onProgressClick: () -> Unit,
    onMovieWatchedClick: ((Result<Unit>) -> Unit) -> Unit,
    onHeartClick: (((Result<Unit>) -> Unit) -> Unit),
    onRatingClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val participation = item.participation
    val isBook = item.mediaType == MediaType.BOOK
    val isMovie = item.mediaType == MediaType.MOVIE
    val watched = participation.completed ||
        (participation.progress as? Progress.Tracked)?.let { it.current >= it.total } == true
    val completed = if (isMovie) watched else participation.completed
    val liked = if (isMovie) watched && participation.liked else participation.liked
    val progressLabel = if (isMovie) {
        if (watched) "Watched" else "Unwatched"
    } else {
        ownProgressLabel(participation)
    }
    val progressFraction = cardProgressFraction(item.mediaType, participation, watched)
    val progressDetail = cardProgressDetail(item.toClubBook(), participation, progressLabel)
    val progressColor = if (isMovie && !watched) scheme.onSurfaceVariant else scheme.primary
    val shownRating = participation.rating
    val ratingMuted = if (isMovie && !watched) true else shownRating == null && completed
    var saving by remember(item.mediaId) { mutableStateOf(false) }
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
                coverUrl = item.coverUrl,
                title = item.title,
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
                            text = item.title,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val meta = if (isBook) {
                            item.authors.ifEmpty { listOf("Unknown author") }.joinToString(", ")
                        } else {
                            listOfNotNull(
                                mediaTypeLabel(item.mediaType),
                                item.releaseYear?.toString(),
                            ).joinToString(" · ")
                        }
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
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
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (isMovie) {
                        MovieWatchedIconButton(
                            watched = watched,
                            enabled = !saving,
                            onClick = progressClick,
                        )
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
                            Text(
                                text = progressLabel,
                                style = MaterialTheme.typography.titleLarge,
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
                    }
                }
            }
        }
        progressFraction?.let { fraction ->
            MediaClubProgressBar(progress = fraction, height = 5.dp)
        }
    }
}

@Composable
private fun PersonalArchiveCard(
    item: PersonalItem,
    onClick: () -> Unit,
    onEditProgress: () -> Unit,
    onToggleMovieWatched: ((Result<Unit>) -> Unit) -> Unit,
    onToggleMovieLiked: (Boolean, (Result<Unit>) -> Unit) -> Unit,
    onEditMovieRating: ((Result<Unit>) -> Unit) -> Unit,
    onToggleLiked: (Boolean, (Result<Unit>) -> Unit) -> Unit,
    onEditRating: ((Result<Unit>) -> Unit) -> Unit,
) {
    val participation = item.participation
    MediaClubCard(
        contentPadding = 10.dp,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.Top,
        ) {
            BookCover(
                coverUrl = item.coverUrl,
                title = item.title,
                width = 36.dp,
                height = 54.dp,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val meta = if (item.mediaType == MediaType.BOOK) {
                    item.authors.joinToString(", ")
                } else {
                    listOfNotNull(
                        mediaTypeLabel(item.mediaType),
                        item.releaseYear?.toString(),
                    ).joinToString(" · ")
                }
                if (meta.isNotBlank()) {
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ArchiveCardActions(
                    isMovie = item.mediaType == MediaType.MOVIE,
                    participation = participation,
                    onEditProgress = onEditProgress,
                    onToggleMovieWatched = onToggleMovieWatched,
                    onToggleMovieLiked = onToggleMovieLiked,
                    onEditMovieRating = onEditMovieRating,
                    onToggleLiked = onToggleLiked,
                    onEditRating = onEditRating,
                )
            }
        }
        if (item.clubRevokedAt != null) {
            Text(
                text = "Not shared with clubs",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun PersonalDataSummary(participation: Participation) {
    val labels = mutableListOf<String>()
    val progressLabel = participation.progress.rawLabel()
        ?: participation.displayPercent?.let { "$it%" }
    if (progressLabel != null) labels += progressLabel
    if (participation.completed) labels += "Completed"
    participation.rating?.let { labels += "★ ${formatRating(it)}" }
    if (participation.liked) labels += "Liked"
    if (OngoingView.showsIntendingToSkip(participation)) labels += "Intending to skip"
    if (labels.isNotEmpty()) {
        Text(
            text = labels.joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    if (participation.completed) {
        Text(
            text = participation.completedAt?.let { "Completed ${formatDate(it)}" } ?: "Completed",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
