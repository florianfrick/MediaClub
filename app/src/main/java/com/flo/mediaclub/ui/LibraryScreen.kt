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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.R
import com.flo.mediaclub.data.BookCandidate
import com.flo.mediaclub.data.ClubBook
import com.flo.mediaclub.data.ClubRepository
import com.flo.mediaclub.data.InviteInfo
import com.flo.mediaclub.data.Member
import com.flo.mediaclub.domain.OngoingView
import com.flo.mediaclub.domain.Question
import java.time.Instant

private enum class LibraryView { ONGOING, CLUB_LIBRARY }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    repository: ClubRepository,
    onBookClick: (String) -> Unit,
    onSignOut: (() -> Unit)? = null,
    onLeft: () -> Unit = {},
    onBackToClubs: (() -> Unit)? = null,
    onMeetings: (() -> Unit)? = null,
    onSettings: (() -> Unit)? = null,
) {
    var showAddDialog by remember { mutableStateOf(false) }
    var showInviteDialog by remember { mutableStateOf(false) }
    var inviteLoading by remember { mutableStateOf(false) }
    var inviteInfo by remember { mutableStateOf<InviteInfo?>(null) }
    var inviteError by remember { mutableStateOf<String?>(null) }
    var showLeaveDialog by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    var leaveError by remember { mutableStateOf<String?>(null) }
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
            FloatingActionButton(onClick = { showAddDialog = true }) {
                Icon(
                    imageVector = ImageVector.vectorResource(R.drawable.add),
                    contentDescription = "Add book",
                )
            }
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
                        text = "Books",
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
                            "No ongoing books right now."
                        } else {
                            "No books in the Club Library yet."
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
                    now = now,
                    onClick = { onBookClick(book.id) },
                )
            }
            item {
                TextButton(
                    onClick = {
                        leaveError = null
                        showLeaveDialog = true
                    },
                ) {
                    Text(
                        text = "Leave club",
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }

    if (showAddDialog) {
        AddBookDialog(
            onDismiss = { showAddDialog = false },
            onSearch = { query, onResult -> repository.searchBooks(query, onResult) },
            onAdd = { candidate, chapters, onResult ->
                repository.addBook(candidate.hardcoverId, chapters, onResult)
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

    if (showLeaveDialog) {
        AlertDialog(
            onDismissRequest = {
                if (!leaving) showLeaveDialog = false
            },
            title = { Text("Leave club?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Your progress and data stay in the club library, and you can rejoin later with an invite.",
                    )
                    leaveError?.let { message ->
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
                    enabled = !leaving,
                    onClick = {
                        leaving = true
                        leaveError = null
                        repository.leaveClub { result ->
                            leaving = false
                            result.onSuccess {
                                showLeaveDialog = false
                                onLeft()
                            }.onFailure { error ->
                                leaveError = error.message ?: "Could not leave the club."
                            }
                        }
                    },
                ) {
                    Text(if (leaving) "Leaving..." else "Leave")
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !leaving,
                    onClick = { showLeaveDialog = false },
                ) {
                    Text("Cancel")
                }
            },
        )
    }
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
    now: Instant,
    onClick: () -> Unit,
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
                if (book.activity.isOngoing(now) || book.needsAnswer(questions, currentMemberId)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (book.activity.isOngoing(now)) {
                            OngoingBadge()
                        }
                        if (book.needsAnswer(questions, currentMemberId)) {
                            MissingAnswerDot()
                        }
                    }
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

            HorizontalDivider()

            members.forEach { member ->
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
                        text = if (member.id == currentMemberId) {
                            "${member.name} (you)"
                        } else {
                            member.name
                        },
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

@Composable
private fun AddBookDialog(
    onDismiss: () -> Unit,
    onSearch: (String, (Result<List<BookCandidate>>) -> Unit) -> Unit,
    onAdd: (BookCandidate, Int?, (Result<Unit>) -> Unit) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<BookCandidate>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var hasSearched by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<BookCandidate?>(null) }
    var chapters by remember { mutableStateOf("") }
    var adding by remember { mutableStateOf(false) }
    var addError by remember { mutableStateOf<String?>(null) }
    val requestGate = remember { UiRequestGate() }
    DisposableEffect(requestGate) {
        onDispose { requestGate.close() }
    }

    val runSearch = {
        val trimmed = query.trim()
        when {
            searching || adding -> Unit
            trimmed.isEmpty() -> {
                searchError = "Enter a title or author."
            }
            else -> {
                val token = requestGate.begin()
                searching = true
                hasSearched = false
                searchError = null
                addError = null
                selected = null
                results = emptyList()
                onSearch(trimmed) { result ->
                    if (!requestGate.isCurrent(token)) return@onSearch
                    searching = false
                    hasSearched = true
                    result.onSuccess { results = it }
                        .onFailure { searchError = it.message ?: "Search failed." }
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = {
            if (!adding) onDismiss()
        },
        title = { Text("Add a book") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = {
                            query = it
                            searchError = null
                            if (searching) {
                                // Typing a new query invalidates the in-flight search result.
                                requestGate.cancel()
                                searching = false
                            }
                        },
                        label = { Text("Search books") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { runSearch() }),
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = runSearch,
                        enabled = !searching && !adding,
                    ) {
                        Text(if (searching) "Searching..." else "Search")
                    }
                }
                if (searching) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp))
                }
                searchError?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (hasSearched && !searching && searchError == null && results.isEmpty()) {
                    Text(
                        text = "No books found.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (results.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        results.forEach { candidate ->
                            val isSelected = selected?.hardcoverId == candidate.hardcoverId
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !adding) {
                                        selected = candidate
                                        addError = null
                                    },
                                colors = CardDefaults.cardColors(
                                    containerColor = if (isSelected) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant
                                    },
                                ),
                            ) {
                                Row(
                                    modifier = Modifier.padding(8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.Top,
                                ) {
                                    BookCover(
                                        coverUrl = candidate.coverUrl,
                                        title = candidate.title,
                                        width = 40.dp,
                                        height = 60.dp,
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = candidate.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        val authors = candidate.authors.joinToString(", ")
                                        if (authors.isNotBlank()) {
                                            Text(
                                                text = authors,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        val meta = candidate.metadataLabel()
                                        if (meta.isNotBlank()) {
                                            Text(
                                                text = meta,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                selected?.let { candidate ->
                    Text(
                        text = "Selected: ${candidate.title}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                OutlinedTextField(
                    value = chapters,
                    onValueChange = { input ->
                        chapters = input.filter { ch -> ch.isDigit() }
                        addError = null
                    },
                    label = { Text("Total chapters (optional)") },
                    singleLine = true,
                    enabled = !adding,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                addError?.let { message ->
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
                enabled = selected != null && !adding && !searching,
                onClick = {
                    if (adding || searching) return@TextButton
                    val candidate = selected ?: return@TextButton
                    val totalChapters = chapters.toIntOrNull()
                    if (chapters.isNotEmpty() && (totalChapters == null || totalChapters <= 0)) {
                        addError = "Total chapters must be a positive number."
                        return@TextButton
                    }
                    val token = requestGate.begin()
                    adding = true
                    addError = null
                    onAdd(candidate, totalChapters) { result ->
                        if (!requestGate.isCurrent(token)) return@onAdd
                        adding = false
                        result.onSuccess { onDismiss() }
                            .onFailure { addError = it.message ?: "Could not add the book." }
                    }
                },
            ) {
                Text(if (adding) "Adding..." else "Add")
            }
        },
        dismissButton = {
            TextButton(
                enabled = !adding,
                onClick = onDismiss,
            ) {
                Text("Cancel")
            }
        },
    )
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
