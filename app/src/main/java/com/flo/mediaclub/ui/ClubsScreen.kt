package com.flo.mediaclub.ui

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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.BuildConfig
import com.flo.mediaclub.R
import com.flo.mediaclub.data.Club
import com.flo.mediaclub.data.ClubsRepository
import com.flo.mediaclub.data.JoinStatus
import com.flo.mediaclub.domain.ClubCreation
import com.flo.mediaclub.domain.Invites
import com.flo.mediaclub.ui.components.AppLogo
import com.flo.mediaclub.ui.components.MediaClubCard
import com.flo.mediaclub.ui.components.MediaClubFilterPill
import com.flo.mediaclub.ui.components.MediaClubPillButton
import com.flo.mediaclub.ui.components.MediaClubTag

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClubsScreen(
    repository: ClubsRepository,
    onOpenClub: (String) -> Unit,
    onPersonalLibrary: (() -> Unit)? = null,
    onSettings: (() -> Unit)? = null,
) {
    var showCreateDialog by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    var createError by remember { mutableStateOf<String?>(null) }
    var showJoinDialog by remember { mutableStateOf(false) }
    var joining by remember { mutableStateOf(false) }
    var joinError by remember { mutableStateOf<String?>(null) }
    var joinNotice by remember { mutableStateOf<String?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        AppLogo(modifier = Modifier.size(28.dp))
                        Text(stringResource(R.string.app_name))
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
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 48.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "my-library") {
                    MyLibraryCard(onClick = onPersonalLibrary)
                }
                item(key = "my-clubs-heading") {
                    Text(
                        text = "My Clubs",
                        style = MaterialTheme.typography.titleLarge,
                    )
                }
                when {
                    repository.isLoading && repository.clubs.isEmpty() -> {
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
                    repository.errorMessage != null && repository.clubs.isEmpty() -> {
                        item(key = "error") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = repository.errorMessage.orEmpty(),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error,
                                    textAlign = TextAlign.Center,
                                )
                                TextButton(onClick = { repository.refresh() }) {
                                    Text("Retry")
                                }
                            }
                        }
                    }
                    repository.clubs.isEmpty() -> {
                        item(key = "empty") {
                            EmptyClubsState(
                                onCreate = {
                                    createError = null
                                    showCreateDialog = true
                                },
                                onJoin = {
                                    joinError = null
                                    showJoinDialog = true
                                },
                            )
                        }
                    }
                    else -> {
                        if (repository.isDemoSession) {
                            item(key = "demo") {
                                Text(
                                    text = "Signed in as demo user (${repository.clubs.size} ${if (repository.clubs.size == 1) "club" else "clubs"})",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        item(key = "actions") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                MediaClubPillButton(
                                    label = "Create club",
                                    iconRes = R.drawable.add,
                                    primary = true,
                                    centered = true,
                                    fillWidth = true,
                                    onClick = {
                                        createError = null
                                        showCreateDialog = true
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                                MediaClubPillButton(
                                    label = "Join with code",
                                    centered = true,
                                    fillWidth = true,
                                    onClick = {
                                        joinError = null
                                        showJoinDialog = true
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                        repository.errorMessage?.let { message ->
                            item(key = "list-error") {
                                RowWithRetry(message = message, onRetry = { repository.refresh() })
                            }
                        }
                        items(repository.clubs, key = { it.id }) { club ->
                            ClubCard(club = club, onClick = { onOpenClub(club.id) })
                        }
                    }
                }
            }
            Text(
                text = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }
    }

    if (showCreateDialog) {
        CreateClubDialog(
            isCreating = creating,
            errorMessage = createError,
            onDismiss = {
                if (!creating) showCreateDialog = false
            },
            onCreate = { name, privacy ->
                creating = true
                createError = null
                repository.createClub(name, privacy) { result ->
                    creating = false
                    result.onSuccess { club ->
                        showCreateDialog = false
                        onOpenClub(club.id)
                    }.onFailure { error ->
                        createError = error.message ?: "Could not create the club."
                    }
                }
            },
        )
    }

    joinNotice?.let { message ->
        AlertDialog(
            onDismissRequest = { joinNotice = null },
            title = { Text("Join request") },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = { joinNotice = null }) {
                    Text("OK")
                }
            },
        )
    }

    if (showJoinDialog) {
        JoinClubDialog(
            isJoining = joining,
            errorMessage = joinError,
            onDismiss = {
                if (!joining) showJoinDialog = false
            },
            onJoin = { code ->
                joining = true
                joinError = null
                repository.joinClub(code) { result ->
                    joining = false
                    result.onSuccess { joined ->
                        showJoinDialog = false
                        val club = joined.club
                        if (joined.status == JoinStatus.JOINED && club != null) {
                            onOpenClub(club.id)
                        } else {
                            joinNotice = when (joined.status) {
                                JoinStatus.REQUESTED ->
                                    "Your join request was sent. The club owner must approve it before you join."
                                JoinStatus.PENDING ->
                                    "You already have a pending join request for this club."
                                JoinStatus.JOINED -> "Joined the club."
                            }
                        }
                    }.onFailure { error ->
                        joinError = error.message ?: "Could not join the club."
                    }
                }
            },
        )
    }
}

@Composable
private fun MyLibraryCard(onClick: (() -> Unit)?) {
    MediaClubCard(onClick = onClick) {
        Text(
            text = "My Library",
            style = MaterialTheme.typography.titleLarge,
        )
        Text(
            text = "Personal progress, ratings, likes, and answers",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun EmptyClubsState(
    modifier: Modifier = Modifier,
    onCreate: () -> Unit,
    onJoin: () -> Unit,
) {
    MediaClubCard(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "No clubs yet",
                style = MaterialTheme.typography.headlineSmall,
            )
            Text(
                text = "Create a club to start building a shared library with your members.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            MediaClubPillButton(
                label = "Create a club",
                primary = true,
                centered = true,
                fillWidth = true,
                onClick = onCreate,
            )
            MediaClubPillButton(
                label = "Join with code",
                centered = true,
                fillWidth = true,
                onClick = onJoin,
            )
        }
    }
}

@Composable
private fun JoinClubDialog(
    isJoining: Boolean,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onJoin: (String) -> Unit,
) {
    var code by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Join with code") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = code,
                    onValueChange = {
                        code = it
                        localError = null
                    },
                    label = { Text("Invite code") },
                    singleLine = true,
                    enabled = !isJoining,
                    modifier = Modifier.fillMaxWidth(),
                )
                (localError ?: errorMessage)?.let { message ->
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
                enabled = !isJoining,
                onClick = {
                    val normalized = try {
                        Invites.normalizeCode(code)
                    } catch (e: IllegalArgumentException) {
                        localError = "Enter a valid 8-character invite code."
                        null
                    }
                    if (normalized != null) onJoin(normalized)
                },
            ) {
                Text(if (isJoining) "Joining..." else "Join")
            }
        },
        dismissButton = {
            TextButton(
                enabled = !isJoining,
                onClick = onDismiss,
            ) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun RowWithRetry(
    message: String,
    onRetry: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
        TextButton(onClick = onRetry) {
            Text("Retry")
        }
    }
}

@Composable
private fun ClubCard(
    club: Club,
    onClick: () -> Unit,
) {
    MediaClubCard(onClick = onClick) {
        Text(
            text = club.name,
            style = MaterialTheme.typography.titleLarge,
        )
        MediaClubTag(
            text = if (club.privacy.equals("PUBLIC", ignoreCase = true)) {
                "Public club"
            } else {
                "Private club"
            },
        )
    }
}

@Composable
private fun CreateClubDialog(
    isCreating: Boolean,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onCreate: (String, String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var privacy by remember { mutableStateOf("PRIVATE") }
    var localError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create a club") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        localError = null
                    },
                    label = { Text("Club name") },
                    singleLine = true,
                    enabled = !isCreating,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = "Privacy",
                    style = MaterialTheme.typography.labelLarge,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MediaClubFilterPill(
                        label = "Private",
                        selected = privacy == "PRIVATE",
                        onClick = { privacy = "PRIVATE" },
                        enabled = !isCreating,
                    )
                    MediaClubFilterPill(
                        label = "Public",
                        selected = privacy == "PUBLIC",
                        onClick = { privacy = "PUBLIC" },
                        enabled = !isCreating,
                    )
                }
                Text(
                    text = if (privacy == "PUBLIC") {
                        "Anyone with a link can view this club read-only. Joining depends on the link kind and owner approval."
                    } else {
                        "Only members can see this club."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                (localError ?: errorMessage)?.let { message ->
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
                enabled = !isCreating,
                onClick = {
                    val normalized = try {
                        ClubCreation.normalizeName(name)
                    } catch (e: IllegalArgumentException) {
                        localError = e.message ?: "Invalid club name."
                        null
                    }
                    if (normalized != null) onCreate(normalized, privacy)
                },
            ) {
                Text(if (isCreating) "Creating..." else "Create")
            }
        },
        dismissButton = {
            TextButton(
                enabled = !isCreating,
                onClick = onDismiss,
            ) {
                Text("Cancel")
            }
        },
    )
}
