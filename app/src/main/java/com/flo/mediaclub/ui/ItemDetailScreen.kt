package com.flo.mediaclub.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.R
import com.flo.mediaclub.data.ClubBook
import com.flo.mediaclub.data.ClubMeeting
import com.flo.mediaclub.data.ClubRepository
import com.flo.mediaclub.data.DataScope
import com.flo.mediaclub.data.Member
import com.flo.mediaclub.data.NotificationsRepository
import com.flo.mediaclub.data.PersonalLibraryRepository
import com.flo.mediaclub.domain.ItemSharing
import com.flo.mediaclub.domain.ItemVisibility
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.MeetingStatus
import com.flo.mediaclub.domain.OngoingView
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import com.flo.mediaclub.domain.Question
import com.flo.mediaclub.domain.QuestionScope
import com.flo.mediaclub.domain.Questions
import com.flo.mediaclub.domain.Rating
import com.flo.mediaclub.domain.SYSTEM_ACTOR_ID
import com.flo.mediaclub.domain.restarted
import com.flo.mediaclub.ui.components.MediaClubCard
import com.flo.mediaclub.ui.components.MediaClubHeartButton
import com.flo.mediaclub.ui.components.MediaClubPillButton
import com.flo.mediaclub.ui.components.MediaClubProgressBar
import com.flo.mediaclub.ui.components.MediaClubRatingBadge
import com.flo.mediaclub.ui.components.MediaClubTag
import java.time.LocalDate
import java.time.ZoneId

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ItemDetailScreen(
    repository: ClubRepository,
    bookId: String,
    onBack: () -> Unit,
    personalLibrary: PersonalLibraryRepository? = null,
    onMemberDataChanged: (() -> Unit)? = null,
    notificationsRepository: NotificationsRepository? = null,
) {
    val book = repository.books.firstOrNull { it.id == bookId }
    if (book == null) {
        DetailUnavailable(repository = repository, onBack = onBack)
        return
    }
    var showProgressDialog by remember { mutableStateOf(false) }
    var showRatingDialog by remember { mutableStateOf(false) }
    var showQuestionsDialog by remember { mutableStateOf(false) }
    var showAddQuestionDialog by remember { mutableStateOf(false) }
    var showLikeConfirm by remember { mutableStateOf(false) }
    var editMenuExpanded by remember { mutableStateOf(false) }
    var actionSaving by remember { mutableStateOf(false) }
    var editingMeeting by remember { mutableStateOf<ClubMeeting?>(null) }
    var showAddMeetingDialog by remember { mutableStateOf(false) }
    var revokeScope by remember { mutableStateOf<DataScope?>(null) }
    var pendingClearAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var descriptionExpanded by rememberSaveable(bookId) { mutableStateOf(false) }
    var descriptionOverflows by remember(bookId) { mutableStateOf(false) }
    val currentParticipation = book.participationOf(repository.currentMemberId)
    val isMovie = book.mediaType == MediaType.MOVIE
    val watched = currentParticipation.completed ||
        (currentParticipation.progress as? Progress.Tracked)
            ?.let { it.current >= it.total } == true
    val completedForActions = if (isMovie) watched else currentParticipation.completed
    val questions = repository.questions
    val applicableQuestions = repository.applicableQuestions(book.id, book.mediaType)
    val currentNeedsAnswer = book.needsAnswer(questions, repository.currentMemberId)
    val shownRating = currentParticipation.rating
    val ratingMuted = (isMovie && !watched) || (shownRating == null && completedForActions)
    val liked = if (isMovie) watched && currentParticipation.liked else currentParticipation.liked
    val progressLabel = when {
        isMovie -> if (watched) "Watched" else "Unwatched"
        currentParticipation.completed -> "Completed"
        else -> ownProgressLabel(currentParticipation)
    }
    val progressDetail = cardProgressDetail(book, currentParticipation, progressLabel)
    val progressFraction = cardProgressFraction(book.mediaType, currentParticipation, watched)
    val openProgress: () -> Unit = {
        if (currentParticipation.isStartState()) {
            val started = book.startProgress()
            if (started != null) {
                repository.updateProgress(book.id, started)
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
            repository.setMovieLiked(book.id, likedTarget, onResult)
        } else {
            repository.setItemLiked(book.id, likedTarget, onResult)
        }
    }
    val clearCompletion: () -> Unit = {
        if (isMovie) {
            actionSaving = true
            repository.setMovieWatched(book.id, false) { actionSaving = false }
        } else {
            repository.updateProgress(book.id, currentParticipation.progress.restarted())
        }
    }
    val toggleMovieWatched: () -> Unit = {
        if (!actionSaving) {
            if (watched) {
                if (currentParticipation.hasCompletionDataToClear()) {
                    pendingClearAction = clearCompletion
                } else {
                    clearCompletion()
                }
            } else {
                actionSaving = true
                repository.setMovieWatched(book.id, true) { actionSaving = false }
            }
        }
    }

    LaunchedEffect(bookId) {
        repository.loadMeetings()
    }
    LaunchedEffect(bookId, repository.club.id) {
        if (repository.club.id.isNotBlank()) {
            notificationsRepository?.markItemRead(repository.club.id, bookId)
        }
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
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = ImageVector.vectorResource(R.drawable.arrow_back),
                            contentDescription = "Back",
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { showAddMeetingDialog = true },
                    ) {
                        CalendarAddOnIcon(contentDescription = "Add meeting")
                    }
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
                            if (!completedForActions) {
                                DropdownMenuItem(
                                    text = { Text("Completed before joining") },
                                    onClick = {
                                        editMenuExpanded = false
                                        repository.markCompletedBeforeJoining(book.id)
                                    },
                                )
                            }
                            if (currentParticipation.hidden) {
                                DropdownMenuItem(
                                    text = { Text("Show in Club Activity") },
                                    onClick = {
                                        editMenuExpanded = false
                                        repository.setHidden(book.id, false)
                                    },
                                )
                            } else {
                                DropdownMenuItem(
                                    text = { Text("Hide from Club Activity") },
                                    onClick = {
                                        editMenuExpanded = false
                                        repository.setHidden(book.id, true)
                                    },
                                )
                            }
                            if (ItemVisibility.allowsSkip(book.mediaType) && !completedForActions) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            if (currentParticipation.skipped) {
                                                "Undo skip"
                                            } else {
                                                "Intending to skip"
                                            },
                                        )
                                    },
                                    onClick = {
                                        editMenuExpanded = false
                                        repository.setSkipped(book.id, !currentParticipation.skipped)
                                    },
                                )
                            }
                            if (currentParticipation.canResetProgress()) {
                                DropdownMenuItem(
                                    text = { Text("Reset progress") },
                                    onClick = {
                                        editMenuExpanded = false
                                        val clear = {
                                            repository.updateProgress(book.id, Progress.Untracked)
                                        }
                                        if (currentParticipation.hasCompletionDataToClear()) {
                                            pendingClearAction = clear
                                        } else {
                                            clear()
                                        }
                                    },
                                )
                            }
                            if (completedForActions && currentParticipation.rating != null) {
                                DropdownMenuItem(
                                    text = { Text("Clear rating") },
                                    onClick = {
                                        editMenuExpanded = false
                                        repository.setItemRating(book.id, null)
                                    },
                                )
                            }
                            if (personalLibrary != null &&
                                book.mediaId.isNotBlank() &&
                                ItemSharing.hasSharedData(currentParticipation)
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Revoke from clubs") },
                                    onClick = {
                                        editMenuExpanded = false
                                        revokeScope = DataScope.CLUB
                                    },
                                )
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
                    coverUrl = book.coverUrl,
                    title = book.title,
                    width = 88.dp,
                    height = 132.dp,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = book.title,
                        style = MaterialTheme.typography.headlineSmall,
                    )
                    if (book.mediaType == MediaType.BOOK) {
                        Text(
                            text = book.authorsLabel(),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    val details = if (book.mediaType == MediaType.BOOK) {
                        listOfNotNull(
                            book.releaseYear?.toString(),
                            book.totalsLabel().takeIf { it.isNotEmpty() },
                        ).joinToString(" · ")
                    } else {
                        listOfNotNull(
                            mediaTypeLabel(book.mediaType),
                            book.releaseYear?.toString(),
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
                        mediaType = book.mediaType,
                        value = book.providerRating,
                        count = book.providerRatingCount,
                    )?.let { rating ->
                        Text(
                            text = rating,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (book.genres.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            book.genres.forEach { genre ->
                                MediaClubTag(text = genre)
                            }
                        }
                    }
                    if (currentNeedsAnswer) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MissingAnswerDot()
                            Text(
                                text = "Questions need answers",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (currentParticipation.hidden) {
                        Text(
                            text = "Hidden from your Club Activity view",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            ItemProgressCard(
                isMovie = isMovie,
                completed = completedForActions,
                watched = watched,
                progressLabel = progressLabel,
                progressDetail = progressDetail,
                progressFraction = progressFraction,
                liked = liked,
                ratingText = shownRating?.let { "★ ${formatRating(it)}" } ?: "★ —",
                ratingMuted = ratingMuted,
                questionsPending = currentNeedsAnswer,
                saving = actionSaving,
                onProgressClick = if (isMovie) toggleMovieWatched else openProgress,
                onHeartClick = {
                    if (completedForActions) {
                        toggleLiked(!currentParticipation.liked)
                    } else {
                        showLikeConfirm = true
                    }
                },
                onRatingClick = { showRatingDialog = true },
                onQuestionsClick = { showQuestionsDialog = true },
                onUpdateProgress = if (isMovie) toggleMovieWatched else openProgress,
                onToggleCompletion = {
                    when {
                        isMovie -> toggleMovieWatched()
                        completedForActions -> {
                            if (currentParticipation.hasCompletionDataToClear()) {
                                pendingClearAction = clearCompletion
                            } else {
                                clearCompletion()
                            }
                        }
                        else -> {
                            actionSaving = true
                            repository.markComplete(book.id) { actionSaving = false }
                        }
                    }
                },
            )

            book.overview?.takeIf { it.isNotBlank() }?.let { overview ->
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

            BookMeetingsSection(
                book = book,
                repository = repository,
                onEditMeeting = { meeting -> editingMeeting = meeting },
            )

            if (notificationsRepository != null) {
                val activity = notificationsRepository.notifications
                    .filter {
                        it.clubId == repository.club.id &&
                            it.bookId == book.id &&
                            it.actorId != SYSTEM_ACTOR_ID
                    }
                    .sortedByDescending { it.createdAt }
                    .take(20)
                if (activity.isNotEmpty()) {
                    MediaClubCard {
                        Text(
                            text = "Recent activity",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        activity.forEach { notification ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "${notification.actorName} ${notification.itemDetailActionPhrase()}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = formatNotificationTime(notification.createdAt),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            Text(
                text = "Members",
                style = MaterialTheme.typography.titleMedium,
            )
            val orderedMembers = remember(repository.members, repository.currentMemberId) {
                val current = repository.members.filter { it.id == repository.currentMemberId }
                current + repository.members.filter { it.id != repository.currentMemberId }
            }
            orderedMembers.forEach { member ->
                key(member.id) {
                    MemberRow(
                        member = member,
                        participation = book.participationOf(member.id),
                        questions = applicableQuestions,
                        needsAnswer = book.needsAnswer(questions, member.id),
                    )
                }
            }

            MediaClubPillButton(
                label = "Add club question",
                iconRes = R.drawable.add,
                primary = true,
                centered = true,
                fillWidth = true,
                onClick = { showAddQuestionDialog = true },
            )

            HorizontalDivider()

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
            participation = currentParticipation,
            onDismiss = { showProgressDialog = false },
            onSave = { progress ->
                val applyProgress: () -> Unit = {
                    if (book.mediaType == MediaType.MOVIE &&
                        progress is Progress.Tracked &&
                        progress.method == ProgressMethod.WATCHED
                    ) {
                        repository.setMovieWatched(book.id, progress.current >= progress.total)
                    } else {
                        repository.updateProgress(book.id, progress)
                    }
                }
                if (currentParticipation.hasCompletionDataToClear() &&
                    currentParticipation.wouldClearCompletion(progress)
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
            existing = currentParticipation.rating,
            title = if (completedForActions) "Rate this item" else "Complete & rate",
            note = if (completedForActions) {
                null
            } else if (isMovie) {
                "Rating \"${book.title}\" marks it watched."
            } else {
                "Rating \"${book.title}\" marks it complete."
            },
            confirmLabel = if (completedForActions) "Save" else "Complete & rate",
            onDismiss = { showRatingDialog = false },
            onSave = { rating ->
                when {
                    isMovie && !completedForActions -> {
                        repository.setMovieWatched(book.id, true) { result ->
                            if (result.isSuccess) {
                                repository.completeBook(
                                    book.id,
                                    rating,
                                    emptyMap(),
                                    liked = null,
                                ) { }
                            }
                        }
                    }
                    isMovie -> {
                        repository.completeBook(
                            book.id,
                            rating,
                            emptyMap(),
                            liked = null,
                        ) { }
                    }
                    else -> repository.setItemRating(book.id, rating)
                }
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
                        "\"${book.title}\" is not watched yet. Liking it marks it watched."
                    } else {
                        "\"${book.title}\" is not finished yet. Liking it marks it complete."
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

    if (showQuestionsDialog) {
        QuestionsDialog(
            questions = applicableQuestions,
            existingAnswers = currentParticipation.answers,
            completed = completedForActions,
            onDismiss = { showQuestionsDialog = false },
            onSave = { answers, onResult ->
                if (completedForActions) {
                    repository.saveAnswers(book.id, answers) { result ->
                        if (result.isSuccess) showQuestionsDialog = false
                        onResult(result)
                    }
                } else {
                    repository.completeBook(
                        bookId = book.id,
                        rating = null,
                        answers = answers,
                        liked = null,
                    ) { result ->
                        if (result.isSuccess) showQuestionsDialog = false
                        onResult(result)
                    }
                }
            },
        )
    }

    if (showAddQuestionDialog) {
        AddItemQuestionDialog(
            bookTitle = book.title,
            onDismiss = { showAddQuestionDialog = false },
            onCreate = { prompt, onResult ->
                repository.createQuestion(
                    prompt = prompt,
                    scope = QuestionScope.ITEM,
                    bookId = book.id,
                    onResult = onResult,
                )
            },
        )
    }

    if (showAddMeetingDialog) {
        ItemMeetingDialog(
            book = book,
            repository = repository,
            onDismiss = { showAddMeetingDialog = false },
        )
    }

    editingMeeting?.let { meeting ->
        AddMeetingDialog(
            repository = repository,
            initialDate = meeting.displayDate(
                repository.series,
                ZoneId.systemDefault(),
            ),
            onDismiss = { editingMeeting = null },
            fixedBook = book,
            editingMeeting = meeting,
        )
    }

    val pendingRevokeScope = revokeScope
    if (pendingRevokeScope != null && personalLibrary != null) {
        AlertDialog(
            onDismissRequest = { revokeScope = null },
            title = {
                Text(
                    if (pendingRevokeScope == DataScope.CLUB) {
                        "Revoke from clubs?"
                    } else {
                        "Delete personally?"
                    },
                )
            },
            text = {
                Text(
                    if (pendingRevokeScope == DataScope.CLUB) {
                        "Your data stays in My Library, but no club can read it."
                    } else {
                        "This permanently removes your data everywhere."
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        personalLibrary.revokeItem(book.mediaId, pendingRevokeScope) { result ->
                            revokeScope = null
                            if (result.isSuccess) onMemberDataChanged?.invoke()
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
            onConfirm = {
                pendingClearAction = null
                clearAction()
            },
            onDismiss = { pendingClearAction = null },
        )
    }
}

@Composable
internal fun ItemProgressCard(
    isMovie: Boolean,
    completed: Boolean,
    watched: Boolean,
    progressLabel: String,
    progressDetail: String?,
    progressFraction: Float?,
    liked: Boolean,
    ratingText: String,
    ratingMuted: Boolean,
    questionsPending: Boolean,
    saving: Boolean,
    onProgressClick: () -> Unit,
    onHeartClick: () -> Unit,
    onRatingClick: () -> Unit,
    onQuestionsClick: () -> Unit,
    onUpdateProgress: () -> Unit,
    onToggleCompletion: () -> Unit,
    showQuestions: Boolean = true,
) {
    val scheme = MaterialTheme.colorScheme
    val completionLabel = when {
        isMovie && watched -> "Mark unwatched"
        isMovie -> "Mark watched"
        completed -> "Mark in progress"
        else -> "Mark complete"
    }
    val completionIcon = if (completed) null else R.drawable.check
    val stackActionButtons = LocalDensity.current.fontScale > 1.1f
    MediaClubCard(
        contentPadding = 14.dp,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onProgressClick)
                    .padding(horizontal = 2.dp, vertical = 2.dp),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    text = progressLabel,
                    style = MaterialTheme.typography.titleLarge,
                    color = scheme.primary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                progressDetail?.takeIf { it.isNotBlank() }?.let { detail ->
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (showQuestions) {
                    MediaClubPillButton(
                        label = "Questions",
                        primary = questionsPending,
                        enabled = !saving,
                        onClick = onQuestionsClick,
                    )
                }
                MediaClubHeartButton(
                    liked = liked,
                    enabled = !saving,
                    onClick = onHeartClick,
                )
                MediaClubRatingBadge(
                    text = ratingText,
                    muted = ratingMuted,
                    enabled = !saving,
                    onClick = onRatingClick,
                )
            }
        }
        progressFraction?.let { fraction ->
            MediaClubProgressBar(progress = fraction, height = 5.dp)
        }
        if (!isMovie) {
            if (stackActionButtons) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MediaClubPillButton(
                        label = "Update progress",
                        iconRes = R.drawable.book,
                        primary = true,
                        enabled = !saving,
                        centered = true,
                        fillWidth = true,
                        onClick = onUpdateProgress,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    MediaClubPillButton(
                        label = completionLabel,
                        iconRes = completionIcon,
                        enabled = !saving,
                        centered = true,
                        fillWidth = true,
                        onClick = onToggleCompletion,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MediaClubPillButton(
                        label = "Update progress",
                        iconRes = R.drawable.book,
                        primary = true,
                        enabled = !saving,
                        centered = true,
                        fillWidth = true,
                        onClick = onUpdateProgress,
                        modifier = Modifier.weight(1f),
                    )
                    MediaClubPillButton(
                        label = completionLabel,
                        iconRes = completionIcon,
                        enabled = !saving,
                        centered = true,
                        fillWidth = true,
                        onClick = onToggleCompletion,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetailUnavailable(
    repository: ClubRepository,
    onBack: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(repository.club.name.ifBlank { "Item" }) },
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

@Composable
private fun MemberRow(
    member: Member,
    participation: Participation,
    questions: List<Question>,
    needsAnswer: Boolean,
) {
    val skipped = OngoingView.showsIntendingToSkip(participation)
    val fillFraction = if (skipped) {
        0f
    } else {
        ((participation.displayPercent ?: 0) / 100f).coerceIn(0f, 1f)
    }
    val trailing = when {
        skipped -> "Intending to skip"
        else -> listOfNotNull(
            participation.displayPercent?.let { "$it%" },
            participation.rating?.let { "★ ${formatRating(it)}" },
            if (participation.liked) "♥" else null,
        ).joinToString(" · ")
    }
    val answeredQuestions = remember(participation.answers, questions) {
        questions.mapNotNull { question ->
            val answer = participation.answers[question.id]
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: return@mapNotNull null
            question to answer
        }
    }
    var showDetails by remember(member.id) { mutableStateOf(false) }
    var showAnswers by remember(member.id) { mutableStateOf(false) }
    val shape = MaterialTheme.shapes.medium
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, shape)
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
                shape = shape,
            ),
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .clip(shape),
        ) {
            if (fillFraction > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fillFraction)
                        .fillMaxHeight()
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.32f)),
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = member.name,
                    style = MaterialTheme.typography.bodyLarge,
                )
                if (needsAnswer) {
                    MissingAnswerDot()
                }
            }
            Box {
                if (participation.completed && !skipped) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .clip(MaterialTheme.shapes.small)
                                .clickable(role = Role.Button) { showDetails = true }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = ImageVector.vectorResource(
                                    if (participation.liked) {
                                        R.drawable.favorite
                                    } else {
                                        R.drawable.favorite_border
                                    },
                                ),
                                contentDescription = if (participation.liked) {
                                    "Liked"
                                } else {
                                    "Not liked"
                                },
                                tint = if (participation.liked) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = participation.rating?.let { "★ ${formatRating(it)}" }
                                    ?: "★ —",
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (participation.rating != null) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                        if (answeredQuestions.isNotEmpty()) {
                            MemberAnswersButton(
                                memberName = member.name,
                                onClick = { showAnswers = true },
                            )
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(MaterialTheme.shapes.small)
                            .clickable(role = Role.Button) { showDetails = true },
                        contentAlignment = Alignment.CenterEnd,
                    ) {
                        Text(
                            text = trailing.ifEmpty { "—" },
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (trailing.isEmpty()) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        )
                    }
                }
                DropdownMenu(
                    expanded = showDetails,
                    onDismissRequest = { showDetails = false },
                ) {
                    MemberProgressDetails(member = member, participation = participation)
                }
                if (answeredQuestions.isNotEmpty()) {
                    DropdownMenu(
                        expanded = showAnswers,
                        onDismissRequest = { showAnswers = false },
                    ) {
                        MemberAnswersDetails(
                            member = member,
                            answers = answeredQuestions,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MemberAnswersButton(
    memberName: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = ImageVector.vectorResource(R.drawable.chat_bubble_outline),
            contentDescription = "View answers from $memberName",
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(17.dp),
        )
    }
}

@Composable
private fun MemberAnswersDetails(
    member: Member,
    answers: List<Pair<Question, String>>,
) {
    Column(
        modifier = Modifier
            .widthIn(max = 300.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = "${member.name}'s answers",
            style = MaterialTheme.typography.titleSmall,
        )
        answers.forEach { (question, answer) ->
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = question.prompt,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = answer,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
private fun MemberProgressDetails(
    member: Member,
    participation: Participation,
) {
    val mutedColor = MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = member.name,
            style = MaterialTheme.typography.titleSmall,
        )
        if (OngoingView.showsIntendingToSkip(participation)) {
            Text(
                text = "Intending to skip",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = "Shown to the club instead of progress",
                style = MaterialTheme.typography.bodySmall,
                color = mutedColor,
            )
        }
        when (val progress = participation.progress) {
            Progress.Untracked -> {
                Text(
                    text = "No progress tracked",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = "Method: none",
                    style = MaterialTheme.typography.bodySmall,
                    color = mutedColor,
                )
            }
            is Progress.Tracked -> {
                Text(
                    text = progress.rawLabel() ?: "${progress.current} / ${progress.total}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = "Method: ${methodLabel(progress.method)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = mutedColor,
                )
            }
            is Progress.SeasonEpisode -> {
                Text(
                    text = progress.rawLabel() ?: "${progress.percent}%",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = "Method: ${methodLabel(ProgressMethod.SEASON_EPISODE)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = mutedColor,
                )
            }
        }
        if (participation.completed) {
            val completedAt = participation.completedAt
            Text(
                text = if (completedAt != null) {
                    "Completed ${formatDate(completedAt)}"
                } else {
                    "Completed"
                },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        participation.rating?.let { rating ->
            Text(
                text = "Rating: ${formatRating(rating)} / 10",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (participation.liked) {
            Text(
                text = "Liked",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
internal fun RatingDialog(
    existing: Rating?,
    onDismiss: () -> Unit,
    onSave: (Rating) -> Unit,
    title: String = "Rate this item",
    note: String? = null,
    confirmLabel: String = "Save",
) {
    var ratingText by remember { mutableStateOf(existing?.let(::formatRating).orEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                note?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Text(
                    text = "Rate from 0.0 to 10.0, with one decimal place.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = ratingText,
                    onValueChange = { input ->
                        ratingText = sanitizeRatingInput(input)
                        error = null
                    },
                    label = { Text("Rating (0.0–10.0)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                RatingStars(
                    ratingText = ratingText,
                    onRatingSelected = { rating ->
                        ratingText = formatRating(rating)
                        error = null
                    },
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
                onClick = {
                    val parsed = runCatching { Rating.parse(ratingText) }
                    parsed.onSuccess { rating ->
                        error = null
                        onSave(rating)
                    }.onFailure { failure ->
                        error = failure.message ?: "Enter a rating from 0.0 to 10.0."
                    }
                },
            ) {
                Text(confirmLabel)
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
private fun AddItemQuestionDialog(
    bookTitle: String,
    onDismiss: () -> Unit,
    onCreate: (String, (Result<Unit>) -> Unit) -> Unit,
) {
    var prompt by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("Add club question") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Applies only to $bookTitle.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = prompt,
                    onValueChange = { input ->
                        prompt = input
                        error = null
                    },
                    label = { Text("Prompt") },
                    enabled = !saving,
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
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
                onClick = {
                    if (saving) return@TextButton
                    val normalizedPrompt = try {
                        Questions.normalizePrompt(prompt)
                    } catch (e: IllegalArgumentException) {
                        error = e.message ?: "Enter a question prompt."
                        return@TextButton
                    }
                    saving = true
                    error = null
                    onCreate(normalizedPrompt) { result ->
                        saving = false
                        result.onFailure { failure ->
                            error = failure.message ?: "Could not add the question."
                        }
                        if (result.isSuccess) onDismiss()
                    }
                },
            ) {
                Text(if (saving) "Saving..." else "Save")
            }
        },
        dismissButton = {
            TextButton(enabled = !saving, onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun QuestionsDialog(
    questions: List<Question>,
    existingAnswers: Map<String, String>,
    completed: Boolean,
    onDismiss: () -> Unit,
    onSave: (Map<String, String?>, (Result<Unit>) -> Unit) -> Unit,
) {
    var answerTexts by remember {
        mutableStateOf(
            questions.associate { question ->
                question.id to existingAnswers[question.id].orEmpty()
            },
        )
    }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("Questions") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Questions are optional; answers can be changed or cleared at any time.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                questions.forEach { question ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = question.prompt,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        OutlinedTextField(
                            value = answerTexts[question.id].orEmpty(),
                            onValueChange = { input ->
                                answerTexts = answerTexts + (question.id to input)
                                error = null
                            },
                            label = { Text("Answer (optional)") },
                            enabled = !saving,
                            minLines = 2,
                            modifier = Modifier.fillMaxWidth(),
                        )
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
                    val (changed, message) = changedAnswers(
                        questions = questions,
                        answerTexts = answerTexts,
                        existingAnswers = existingAnswers,
                    )
                    if (message != null || changed == null) {
                        error = message ?: "Answers are invalid."
                        return@TextButton
                    }
                    saving = true
                    error = null
                    onSave(changed) { result ->
                        saving = false
                        result.onFailure { failure ->
                            error = failure.message ?: if (completed) {
                                "Could not save answers."
                            } else {
                                "Could not complete the item."
                            }
                        }
                    }
                },
            ) {
                Text(
                    if (saving) {
                        "Saving..."
                    } else if (completed) {
                        "Save"
                    } else {
                        "Complete & answer"
                    },
                )
            }
        },
        dismissButton = {
            TextButton(enabled = !saving, onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

/** Returns only answers whose trimmed value differs from the saved answer. */
private fun changedAnswers(
    questions: List<Question>,
    answerTexts: Map<String, String>,
    existingAnswers: Map<String, String>,
): Pair<Map<String, String?>?, String?> {
    val changed = mutableMapOf<String, String?>()
    for (question in questions) {
        val normalized = try {
            Questions.normalizeAnswer(answerTexts[question.id].orEmpty())
        } catch (e: IllegalArgumentException) {
            return null to (e.message ?: "Answer is too long.")
        }
        val existing = existingAnswers[question.id]?.trim()?.takeIf { it.isNotEmpty() }
        if (normalized != existing) changed[question.id] = normalized
    }
    return changed to null
}

@Composable
private fun BookMeetingsSection(
    book: ClubBook,
    repository: ClubRepository,
    onEditMeeting: (ClubMeeting) -> Unit,
) {
    val zone = remember { ZoneId.systemDefault() }
    val today = LocalDate.now(zone)
    val linkedMeetings = repository.meetings
        .filter { it.bookId == book.id && it.status == MeetingStatus.ACTIVE }
        .filter { !it.displayDate(repository.series, zone).isBefore(today) }
        .sortedWith(
            compareBy(
                { it.displayDate(repository.series, zone) },
                { it.startsAt },
                { it.id },
            ),
        )
    val targetMeeting = linkedMeetings.lastOrNull()

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "Meetings & target date",
            style = MaterialTheme.typography.titleMedium,
        )
        MediaClubCard {
            Text(
                text = "Target date",
                style = MaterialTheme.typography.labelLarge,
            )
            Text(
                text = targetMeeting?.let {
                    formatMeetingDate(it, repository.series, zone)
                } ?: "Not set",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HorizontalDivider()
            Text(
                text = "Linked meetings",
                style = MaterialTheme.typography.labelLarge,
            )
            if (linkedMeetings.isEmpty()) {
                Text(
                    text = "No upcoming linked meetings.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                linkedMeetings.forEach { meeting ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = formatMeetingDate(meeting, repository.series, zone),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { onEditMeeting(meeting) }) {
                            CalendarEditIcon(contentDescription = "Edit meeting")
                        }
                    }
                }
            }
        }
    }
}
