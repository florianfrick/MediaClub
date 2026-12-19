package com.flo.mediaclub.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.R
import com.flo.mediaclub.data.ClubBook
import com.flo.mediaclub.data.ClubRepository
import com.flo.mediaclub.data.InviteInfo
import com.flo.mediaclub.data.Member
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.OngoingView
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import com.flo.mediaclub.domain.Question
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private enum class LibraryView { ONGOING, CLUB_LIBRARY }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    repository: ClubRepository,
    onBookClick: (String) -> Unit,
    onSignOut: (() -> Unit)? = null,
    onBackToClubs: (() -> Unit)? = null,
    onMeetings: (() -> Unit)? = null,
    onSettings: (() -> Unit)? = null,
) {
    var showAddBook by remember { mutableStateOf(false) }
    var showAddMedia by remember { mutableStateOf(false) }
    var progressBookId by remember { mutableStateOf<String?>(null) }
    var showMeetingEditor by remember { mutableStateOf(false) }
    var fabExpanded by remember { mutableStateOf(false) }
    var showInviteDialog by remember { mutableStateOf(false) }
    var inviteLoading by remember { mutableStateOf(false) }
    var inviteInfo by remember { mutableStateOf<InviteInfo?>(null) }
    var inviteError by remember { mutableStateOf<String?>(null) }
    var libraryView by rememberSaveable { mutableStateOf(LibraryView.ONGOING) }
    val now = Instant.now()
    val visibleBooks = when (libraryView) {
        LibraryView.ONGOING -> OngoingView.filter(
            items = repository.books,
            now = now,
            activityOf = { it.activity },
            viewerParticipationOf = { it.participationOf(repository.currentMemberId) },
        )
        LibraryView.CLUB_LIBRARY -> repository.books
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
                title = { Text("Club Library") },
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
                    if (onMeetings != null) {
                        TextButton(onClick = onMeetings) {
                            Text("Meetings")
                        }
                    }
                    TextButton(
                        onClick = {
                            inviteInfo = null
                            inviteError = null
                            inviteLoading = true
                            showInviteDialog = true
                            repository.createInvite { result ->
                                inviteLoading = false
                                result.onSuccess { inviteInfo = it }
                                    .onFailure {
                                        inviteError = it.message ?: "Could not create an invite."
                                    }
                            }
                        },
                    ) {
                        Text("Invite")
                    }
                    if (onSignOut != null) {
                        TextButton(onClick = onSignOut) {
                            Text("Sign out")
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            AddFabMenu(
                expanded = fabExpanded,
                onExpandedChange = { fabExpanded = it },
                onAddBook = { showAddBook = true },
                onAddMeeting = { showMeetingEditor = true },
                onAddMedia = { showAddMedia = true },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 88.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Library",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = libraryView == LibraryView.ONGOING,
                            onClick = { libraryView = LibraryView.ONGOING },
                            label = { Text("Ongoing") },
                        )
                        FilterChip(
                            selected = libraryView == LibraryView.CLUB_LIBRARY,
                            onClick = { libraryView = LibraryView.CLUB_LIBRARY },
                            label = { Text("Club Library") },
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
                    if (repository.members.isNotEmpty()) {
                        val names = repository.members.joinToString(", ") { member ->
                            if (member.id == repository.currentMemberId) {
                                "${member.name} (you)"
                            } else {
                                member.name
                            }
                        }
                        Text(
                            text = "Members: $names",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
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
            if (visibleBooks.isEmpty() && !repository.isLoading) {
                item {
                    Text(
                        text = if (libraryView == LibraryView.ONGOING) {
                            "No ongoing items right now."
                        } else {
                            "No items in the Club Library yet."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(visibleBooks, key = { it.id }) { book ->
                BookCard(
                    book = book,
                    members = repository.members,
                    currentMemberId = repository.currentMemberId,
                    questions = repository.questions,
                    onClick = { onBookClick(book.id) },
                    onEditProgress = { progressBookId = book.id },
                    onToggleMovieProgress = {
                        val participation = book.participationOf(repository.currentMemberId)
                        val watched = participation.completed ||
                            (participation.progress as? Progress.Tracked)
                                ?.let { it.current >= it.total } == true
                        repository.updateProgress(
                            book.id,
                            Progress.Tracked(
                                method = ProgressMethod.WATCHED,
                                current = if (watched) 0 else 1,
                                total = 1,
                            ),
                        )
                    },
                )
            }
            if (visibleBooks.any { it.mediaType != MediaType.BOOK }) {
                item {
                    TmdbAttribution(modifier = Modifier.padding(top = 4.dp))
                }
            }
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
        ItemProgressDialog(
            book = progressBook,
            participation = progressBook.participationOf(repository.currentMemberId),
            onDismiss = { progressBookId = null },
            onSave = { progress ->
                repository.updateProgress(progressBook.id, progress)
                progressBookId = null
            },
        )
    }

    if (showInviteDialog) {
        InviteDialog(
            isLoading = inviteLoading,
            invite = inviteInfo,
            errorMessage = inviteError,
            onDismiss = { showInviteDialog = false },
        )
    }
}

@Composable
private fun OwnProgressText(
    book: ClubBook,
    participation: Participation,
    onClick: () -> Unit,
    onToggleMovieProgress: () -> Unit,
) {
    val clickModifier = Modifier
        .clip(RoundedCornerShape(8.dp))
        .clickable(onClick = onClick)
        .padding(horizontal = 4.dp, vertical = 2.dp)
    if (OngoingView.showsIntendingToSkip(participation)) {
        Text(
            text = "Intending to skip",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.primary,
            textAlign = TextAlign.End,
            maxLines = 2,
            modifier = clickModifier,
        )
        return
    }

    val progress = participation.progress
    if (book.mediaType == MediaType.MOVIE) {
        val hasMovieProgress = progress is Progress.Tracked || participation.completed
        if (hasMovieProgress) {
            val watched = participation.completed ||
                (progress as? Progress.Tracked)?.let { it.current >= it.total } == true
            IconButton(onClick = onToggleMovieProgress) {
                Icon(
                    imageVector = ImageVector.vectorResource(
                        if (watched) R.drawable.visibility else R.drawable.visibility_off,
                    ),
                    contentDescription = if (watched) "Watched" else "Unwatched",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp),
                )
            }
        } else {
            Text(
                text = "Start",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.primary,
                textAlign = TextAlign.End,
                maxLines = 2,
                modifier = clickModifier,
            )
        }
        return
    }

    val label = when {
        progress is Progress.Tracked -> when (progress.method) {
            ProgressMethod.SEASONS -> "S${progress.current}/${progress.total}"
            ProgressMethod.EPISODES -> "E${progress.current}/${progress.total}"
            else -> "${progress.percent}%"
        }
        participation.displayPercent != null -> "${participation.displayPercent}%"
        else -> "Start"
    }
    Text(
        text = label,
        style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.primary,
        textAlign = TextAlign.End,
        maxLines = 2,
        modifier = clickModifier,
    )
}

@Composable
private fun InviteDialog(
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
                                            "Join my club on MediaClub with code ${invite.code}: ${invite.link}",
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
private fun BookCard(
    book: ClubBook,
    members: List<Member>,
    currentMemberId: String,
    questions: List<Question>,
    onClick: () -> Unit,
    onEditProgress: () -> Unit,
    onToggleMovieProgress: () -> Unit,
) {
    if (book.mediaType != MediaType.BOOK) {
        MediaCard(
            book = book,
            members = members,
            currentMemberId = currentMemberId,
            onClick = onClick,
            onEditProgress = onEditProgress,
            onToggleMovieProgress = onToggleMovieProgress,
        )
        return
    }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top,
            ) {
                BookCover(
                    coverUrl = book.coverUrl,
                    title = book.title,
                    width = 48.dp,
                    height = 72.dp,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = book.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = book.authorsLabel(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (book.needsAnswer(questions, currentMemberId)) {
                        MissingAnswerDot()
                    }
                    OwnProgressText(
                        book = book,
                        participation = book.participationOf(currentMemberId),
                        onClick = onEditProgress,
                        onToggleMovieProgress = onToggleMovieProgress,
                    )
                }
            }

            val totals = book.totalsLabel()
            if (totals.isNotEmpty()) {
                Text(
                    text = totals,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (book.participationOf(currentMemberId).hidden) {
                Text(
                    text = "Hidden from your Ongoing",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // The viewer's own progress is already shown at the top of the card,
            // and members with nothing to show (no progress, rating, or skip) are
            // omitted to keep the card compact.
            val shownMembers = members.filter { member ->
                if (member.id == currentMemberId) return@filter false
                val participation = book.participationOf(member.id)
                OngoingView.showsIntendingToSkip(participation) ||
                    participation.displayPercent != null ||
                    participation.rating != null
            }
            if (shownMembers.isNotEmpty()) {
                HorizontalDivider()
                shownMembers.forEach { member ->
                    val participation = book.participationOf(member.id)
                    val trailing = when {
                        OngoingView.showsIntendingToSkip(participation) -> "Intending to skip"
                        else -> listOfNotNull(
                            participation.displayPercent?.let { "$it%" },
                            participation.rating?.let { "★ ${formatRating(it)}" },
                        ).joinToString(" · ")
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = member.name,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (trailing.isNotEmpty()) {
                            Text(
                                text = trailing,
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
private fun MediaCard(
    book: ClubBook,
    members: List<Member>,
    currentMemberId: String,
    onClick: () -> Unit,
    onEditProgress: () -> Unit,
    onToggleMovieProgress: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                BookCover(
                    coverUrl = book.coverUrl,
                    title = book.title,
                    width = 56.dp,
                    height = 84.dp,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = book.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val meta = listOfNotNull(
                        mediaTypeLabel(book.mediaType),
                        book.releaseYear?.toString(),
                    ).joinToString(" · ")
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    book.overview?.takeIf { it.isNotBlank() }?.let { overview ->
                        Text(
                            text = overview,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                OwnProgressText(
                    book = book,
                    participation = book.participationOf(currentMemberId),
                    onClick = onEditProgress,
                    onToggleMovieProgress = onToggleMovieProgress,
                )
            }

            val shownMembers = members.filter { member ->
                if (member.id == currentMemberId) return@filter false
                val participation = book.participationOf(member.id)
                participation.displayPercent != null
            }
            if (shownMembers.isNotEmpty()) {
                HorizontalDivider()
                shownMembers.forEach { member ->
                    val participation = book.participationOf(member.id)
                    val trailing = participation.displayPercent?.let { "$it%" }.orEmpty()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = member.name,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (trailing.isNotEmpty()) {
                            Text(
                                text = trailing,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
            }
        }
    }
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
