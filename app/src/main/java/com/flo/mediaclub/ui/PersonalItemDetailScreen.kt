package com.flo.mediaclub.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.R
import com.flo.mediaclub.data.DataScope
import com.flo.mediaclub.data.PersonalLibraryRepository
import com.flo.mediaclub.domain.ItemSharing
import com.flo.mediaclub.domain.ItemVisibility
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import com.flo.mediaclub.domain.restarted
import com.flo.mediaclub.ui.components.MediaClubCard
import com.flo.mediaclub.ui.components.MediaClubTag

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonalItemDetailScreen(
    repository: PersonalLibraryRepository,
    mediaId: String,
    onBack: () -> Unit,
) {
    val item = repository.items.firstOrNull { it.mediaId == mediaId }
    if (item == null) {
        PersonalDetailUnavailable(repository = repository, onBack = onBack)
        return
    }
    val book = item.toClubBook()
    val participation = item.participation
    val isMovie = item.mediaType == MediaType.MOVIE
    val watched = participation.completed ||
        (participation.progress as? Progress.Tracked)
            ?.let { it.current >= it.total } == true
    val completed = if (isMovie) watched else participation.completed
    val progressLabel = when {
        isMovie -> if (watched) "Watched" else "Unwatched"
        participation.completed -> "Completed"
        else -> ownProgressLabel(participation)
    }
    val progressDetail = cardProgressDetail(book, participation, progressLabel)
    val progressFraction = cardProgressFraction(item.mediaType, participation, watched)
    val shownRating = participation.rating
    val ratingMuted = (isMovie && !watched) || (shownRating == null && completed)
    val liked = if (isMovie) watched && participation.liked else participation.liked

    var showProgressDialog by remember { mutableStateOf(false) }
    var showRatingDialog by remember { mutableStateOf(false) }
    var showLikeConfirm by remember { mutableStateOf(false) }
    var editMenuExpanded by remember { mutableStateOf(false) }
    var actionSaving by remember { mutableStateOf(false) }
    var revokeScope by remember { mutableStateOf<DataScope?>(null) }
    var pendingClearAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var descriptionExpanded by rememberSaveable(mediaId) { mutableStateOf(false) }
    var descriptionOverflows by remember(mediaId) { mutableStateOf(false) }

    val openProgress: () -> Unit = {
        if (participation.isStartState()) {
            val started = book.startProgress()
            if (started != null) {
                repository.updateProgress(item.mediaId, started)
            } else {
                showProgressDialog = true
            }
        } else {
            showProgressDialog = true
        }
    }
    val toggleLiked: (Boolean) -> Unit = { likedTarget ->
        actionSaving = true
        val onResult: (Result<Unit>) -> Unit = { actionSaving = false }
        if (isMovie) {
            repository.setMovieLiked(item.mediaId, likedTarget, onResult)
        } else {
            repository.setItemLiked(item.mediaId, likedTarget, onResult)
        }
    }
    val clearCompletion: () -> Unit = {
        if (isMovie) {
            actionSaving = true
            repository.setMovieWatched(item.mediaId, false) { actionSaving = false }
        } else {
            repository.updateProgress(item.mediaId, participation.progress.restarted())
        }
    }
    val toggleMovieWatched: () -> Unit = {
        if (!actionSaving) {
            if (watched) {
                if (participation.hasCompletionDataToClear()) {
                    pendingClearAction = clearCompletion
                } else {
                    clearCompletion()
                }
            } else {
                actionSaving = true
                repository.setMovieWatched(item.mediaId, true) { actionSaving = false }
            }
        }
    }

    Scaffold(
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
                    Box {
                        IconButton(onClick = { editMenuExpanded = true }) {
                            Icon(
                                imageVector = ImageVector.vectorResource(R.drawable.settings),
                                contentDescription = "Item settings",
                            )
                        }
                        DropdownMenu(
                            expanded = editMenuExpanded,
                            onDismissRequest = { editMenuExpanded = false },
                        ) {
                            if (participation.hidden) {
                                DropdownMenuItem(
                                    text = { Text("Show in Activity") },
                                    onClick = {
                                        editMenuExpanded = false
                                        repository.setHidden(item.mediaId, false)
                                    },
                                )
                            } else {
                                DropdownMenuItem(
                                    text = { Text("Hide from Activity") },
                                    onClick = {
                                        editMenuExpanded = false
                                        repository.setHidden(item.mediaId, true)
                                    },
                                )
                            }
                            if (ItemVisibility.allowsSkip(item.mediaType) && !completed) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            if (participation.skipped) {
                                                "Undo skip"
                                            } else {
                                                "Intending to skip"
                                            },
                                        )
                                    },
                                    onClick = {
                                        editMenuExpanded = false
                                        repository.setSkipped(
                                            item.mediaId,
                                            !participation.skipped,
                                        )
                                    },
                                )
                            }
                            if (participation.canResetProgress()) {
                                DropdownMenuItem(
                                    text = { Text("Reset progress") },
                                    onClick = {
                                        editMenuExpanded = false
                                        val clear = {
                                            repository.updateProgress(
                                                item.mediaId,
                                                Progress.Untracked,
                                            )
                                        }
                                        if (participation.hasCompletionDataToClear()) {
                                            pendingClearAction = clear
                                        } else {
                                            clear()
                                        }
                                    },
                                )
                            }
                            if (completed && participation.rating != null) {
                                DropdownMenuItem(
                                    text = { Text("Clear rating") },
                                    onClick = {
                                        editMenuExpanded = false
                                        repository.setItemRating(item.mediaId, null)
                                    },
                                )
                            }
                            if (item.clubRevokedAt == null &&
                                ItemSharing.hasSharedData(participation)
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Revoke from clubs") },
                                    onClick = {
                                        editMenuExpanded = false
                                        revokeScope = DataScope.CLUB
                                    },
                                )
                            }
                            if (item.clubRevokedAt != null) {
                                DropdownMenuItem(
                                    text = { Text("Share with clubs again") },
                                    onClick = {
                                        editMenuExpanded = false
                                        repository.shareItem(item.mediaId)
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = "Delete personally",
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                },
                                onClick = {
                                    editMenuExpanded = false
                                    revokeScope = DataScope.PERSONAL
                                },
                            )
                        }
                    }
                },
            )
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                BookCover(
                    coverUrl = item.coverUrl,
                    title = item.title,
                    width = 88.dp,
                    height = 132.dp,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.headlineSmall,
                    )
                    if (item.mediaType == MediaType.BOOK) {
                        Text(
                            text = item.authors.ifEmpty { listOf("Unknown author") }
                                .joinToString(", "),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    val details = if (item.mediaType == MediaType.BOOK) {
                        listOfNotNull(
                            item.releaseYear?.toString(),
                            book.totalsLabel().takeIf { it.isNotEmpty() },
                        ).joinToString(" · ")
                    } else {
                        listOfNotNull(
                            mediaTypeLabel(item.mediaType),
                            item.releaseYear?.toString(),
                            book.tvMetadataLabel().takeIf { it.isNotEmpty() },
                        ).joinToString(" · ")
                    }
                    if (details.isNotEmpty()) {
                        Text(
                            text = details,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    generalRatingLabel(
                        mediaType = item.mediaType,
                        value = item.providerRating,
                        count = item.providerRatingCount,
                    )?.let { rating ->
                        Text(
                            text = rating,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (item.genres.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            item.genres.forEach { genre ->
                                MediaClubTag(text = genre)
                            }
                        }
                    }
                    if (item.clubRevokedAt != null) {
                        Text(
                            text = "Not shared with clubs since ${formatDate(item.clubRevokedAt!!)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            ItemProgressCard(
                isMovie = isMovie,
                completed = completed,
                watched = watched,
                progressLabel = progressLabel,
                progressDetail = progressDetail,
                progressFraction = progressFraction,
                liked = liked,
                ratingText = shownRating?.let { "★ ${formatRating(it)}" } ?: "★ —",
                ratingMuted = ratingMuted,
                questionsPending = false,
                saving = actionSaving,
                onProgressClick = if (isMovie) toggleMovieWatched else openProgress,
                onHeartClick = {
                    if (completed) {
                        toggleLiked(!participation.liked)
                    } else {
                        showLikeConfirm = true
                    }
                },
                onRatingClick = { showRatingDialog = true },
                onQuestionsClick = {},
                onUpdateProgress = if (isMovie) toggleMovieWatched else openProgress,
                onToggleCompletion = {
                    when {
                        isMovie -> toggleMovieWatched()
                        completed -> {
                            if (participation.hasCompletionDataToClear()) {
                                pendingClearAction = clearCompletion
                            } else {
                                clearCompletion()
                            }
                        }
                        else -> {
                            actionSaving = true
                            repository.markComplete(item.mediaId) { actionSaving = false }
                        }
                    }
                },
                showQuestions = false,
            )

            item.overview?.takeIf { it.isNotBlank() }?.let { overview ->
                MediaClubCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Description",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f),
                        )
                        if (descriptionExpanded || descriptionOverflows) {
                            TextButton(
                                onClick = { descriptionExpanded = !descriptionExpanded },
                            ) {
                                Text(if (descriptionExpanded) "Show less" else "Show more")
                            }
                        }
                    }
                    Text(
                        text = overview,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = if (descriptionExpanded) Int.MAX_VALUE else 2,
                        overflow = TextOverflow.Ellipsis,
                        onTextLayout = { layout ->
                            if (!descriptionExpanded) {
                                descriptionOverflows = layout.hasVisualOverflow
                            }
                        },
                    )
                }
            }

            repository.errorMessage?.let { message ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { repository.refresh() }) {
                        Text("Retry")
                    }
                }
            }
        }
    }

    if (showProgressDialog) {
        ItemProgressDialog(
            book = book,
            participation = participation,
            onDismiss = { showProgressDialog = false },
            onSave = { progress ->
                val applyProgress: () -> Unit = {
                    if (item.mediaType == MediaType.MOVIE &&
                        progress is Progress.Tracked &&
                        progress.method == ProgressMethod.WATCHED
                    ) {
                        repository.setMovieWatched(
                            item.mediaId,
                            progress.current >= progress.total,
                        )
                    } else {
                        repository.updateProgress(item.mediaId, progress)
                    }
                }
                if (participation.hasCompletionDataToClear() &&
                    participation.wouldClearCompletion(progress)
                ) {
                    pendingClearAction = applyProgress
                } else {
                    applyProgress()
                }
                showProgressDialog = false
            },
        )
    }

    if (showRatingDialog) {
        RatingDialog(
            existing = participation.rating,
            title = if (completed) "Rate this item" else "Complete & rate",
            note = if (completed) {
                null
            } else if (isMovie) {
                "Rating \"${item.title}\" marks it watched."
            } else {
                "Rating \"${item.title}\" marks it complete."
            },
            confirmLabel = if (completed) "Save" else "Complete & rate",
            onDismiss = { showRatingDialog = false },
            onSave = { rating ->
                repository.setItemRating(item.mediaId, rating)
                showRatingDialog = false
            },
        )
    }

    if (showLikeConfirm) {
        AlertDialog(
            onDismissRequest = { showLikeConfirm = false },
            title = { Text("Complete to like?") },
            text = {
                Text(
                    if (isMovie) {
                        "\"${item.title}\" is not watched yet. Liking it marks it watched."
                    } else {
                        "\"${item.title}\" is not finished yet. Liking it marks it complete."
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showLikeConfirm = false
                        toggleLiked(true)
                    },
                ) {
                    Text("Complete & like")
                }
            },
            dismissButton = {
                TextButton(onClick = { showLikeConfirm = false }) {
                    Text("Cancel")
                }
            },
        )
    }

    val pendingScope = revokeScope
    if (pendingScope != null) {
        AlertDialog(
            onDismissRequest = { revokeScope = null },
            title = {
                Text(
                    if (pendingScope == DataScope.CLUB) {
                        "Revoke from clubs?"
                    } else {
                        "Delete personally?"
                    },
                )
            },
            text = {
                Text(
                    if (pendingScope == DataScope.CLUB) {
                        "Your data stays in My Library, but no club can read it."
                    } else {
                        "This permanently removes your data everywhere."
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        repository.revokeItem(item.mediaId, pendingScope) { result ->
                            revokeScope = null
                            if (result.isSuccess && pendingScope == DataScope.PERSONAL) {
                                onBack()
                            }
                        }
                    },
                ) {
                    Text("Confirm")
                }
            },
            dismissButton = {
                TextButton(onClick = { revokeScope = null }) { Text("Cancel") }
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PersonalDetailUnavailable(
    repository: PersonalLibraryRepository,
    onBack: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("My Library") },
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
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (repository.isLoading) {
                CircularProgressIndicator()
            } else {
                Text(
                    text = repository.errorMessage ?: "Item not found.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                TextButton(onClick = { repository.refresh() }) {
                    Text("Retry")
                }
            }
        }
    }
}
