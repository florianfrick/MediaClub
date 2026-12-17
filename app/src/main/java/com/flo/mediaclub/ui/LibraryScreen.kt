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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.R
import com.flo.mediaclub.data.ClubBook
import com.flo.mediaclub.data.ClubRepository
import com.flo.mediaclub.data.InviteInfo
import com.flo.mediaclub.data.Member
import com.flo.mediaclub.domain.OngoingView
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
            onAdd = { title, author, pages, chapters ->
                repository.addBook(title, author, pages, chapters)
                showAddDialog = false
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
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = book.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = book.author,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (book.activity.isOngoing(now)) {
                    OngoingBadge()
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
    onAdd: (title: String, author: String, pages: Int?, chapters: Int?) -> Unit,
) {
    var title by remember { mutableStateOf("") }
    var author by remember { mutableStateOf("") }
    var pages by remember { mutableStateOf("") }
    var chapters by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add a book") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = author,
                    onValueChange = { author = it },
                    label = { Text("Author") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = pages,
                    onValueChange = { pages = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Total pages (optional)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = chapters,
                    onValueChange = { chapters = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Total chapters (optional)") },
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
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val trimmedTitle = title.trim()
                    val trimmedAuthor = author.trim()
                    val totalPages = pages.toIntOrNull()
                    val totalChapters = chapters.toIntOrNull()
                    error = when {
                        trimmedTitle.isEmpty() -> "Title is required."
                        trimmedAuthor.isEmpty() -> "Author is required."
                        pages.isNotEmpty() && (totalPages == null || totalPages <= 0) ->
                            "Total pages must be a positive number."
                        chapters.isNotEmpty() && (totalChapters == null || totalChapters <= 0) ->
                            "Total chapters must be a positive number."
                        else -> null
                    }
                    if (error == null) {
                        onAdd(trimmedTitle, trimmedAuthor, totalPages, totalChapters)
                    }
                },
            ) {
                Text("Add")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}
