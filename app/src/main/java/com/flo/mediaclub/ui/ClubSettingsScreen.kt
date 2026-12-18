package com.flo.mediaclub.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.R
import com.flo.mediaclub.data.ClubProposal
import com.flo.mediaclub.data.ClubRepository
import com.flo.mediaclub.domain.Outcome
import com.flo.mediaclub.domain.ProposalKind
import com.flo.mediaclub.domain.Vote

/**
 * Club settings: members, proposals, and the actions to propose deleting a
 * book, kicking a member, revoking a member's data, or deleting the club.
 * Voting and outcomes follow `docs/decisions/0001-voting-lifecycle.md` and
 * `docs/decisions/0019-remaining-proposals-and-club-settings.md`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClubSettingsScreen(
    repository: ClubRepository,
    onBack: () -> Unit,
    onClubDeleted: () -> Unit,
) {
    var busy by remember { mutableStateOf(false) }
    var actionError by remember { mutableStateOf<String?>(null) }
    var pickerKind by remember { mutableStateOf<ProposalKind?>(null) }
    var showDeleteClubDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        repository.loadProposals()
    }
    LaunchedEffect(repository.clubDeleted) {
        if (repository.clubDeleted) onClubDeleted()
    }

    val memberName: (String) -> String = { id ->
        repository.members.firstOrNull { it.id == id }?.name ?: id
    }

    fun runAction(block: ((Result<Unit>) -> Unit) -> Unit) {
        if (busy) return
        busy = true
        actionError = null
        block { result ->
            busy = false
            result.onFailure { error ->
                actionError = error.message ?: "The action could not be completed."
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Club settings") },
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
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Members",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    if (repository.members.isEmpty()) {
                        Text(
                            text = "No members yet.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        repository.members.forEach { member ->
                            Text(
                                text = if (member.id == repository.currentMemberId) {
                                    "${member.name} (you)"
                                } else {
                                    member.name
                                },
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
            }
            item {
                HorizontalDivider()
                Column(
                    modifier = Modifier.padding(top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "Proposals",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = "A proposal passes when every eligible member votes yes. A member who has not voted yes can cancel it.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (repository.isLoading && repository.proposals.isEmpty()) {
                item {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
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
                        TextButton(onClick = { repository.loadProposals() }) {
                            Text("Retry")
                        }
                    }
                }
            }
            if (repository.proposals.isEmpty() && !repository.isLoading) {
                item {
                    Text(
                        text = "No proposals yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(repository.proposals, key = { it.id }) { proposal ->
                ProposalCard(
                    proposal = proposal,
                    repository = repository,
                    memberName = memberName,
                    busy = busy,
                    onVote = { vote ->
                        runAction { done ->
                            repository.setVote(proposal.id, vote, done)
                        }
                    },
                    onCancel = {
                        runAction { done ->
                            repository.cancelProposal(proposal.id, done)
                        }
                    },
                )
            }
            item {
                HorizontalDivider()
                Column(
                    modifier = Modifier.padding(top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "New proposal",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    OutlinedButton(
                        onClick = { pickerKind = ProposalKind.DELETE_ITEM },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Delete a book")
                    }
                    OutlinedButton(
                        onClick = { pickerKind = ProposalKind.KICK_MEMBER },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Kick a member")
                    }
                    OutlinedButton(
                        onClick = { pickerKind = ProposalKind.REVOKE_MEMBER_DATA },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Revoke a member's data")
                    }
                    OutlinedButton(
                        onClick = { showDeleteClubDialog = true },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Delete this club",
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }

    pickerKind?.let { kind ->
        val title: String
        val emptyText: String
        val options: List<Pair<String, String>>
        when (kind) {
            ProposalKind.DELETE_ITEM -> {
                title = "Choose a book to delete"
                emptyText = "There are no books in the club library."
                options = repository.books.map { it.id to it.title }
            }
            ProposalKind.KICK_MEMBER -> {
                title = "Choose a member to kick"
                emptyText = "There are no other members."
                options = repository.members
                    .filter { it.id != repository.currentMemberId }
                    .map { it.id to it.name }
            }
            ProposalKind.REVOKE_MEMBER_DATA -> {
                title = "Whose data should be revoked?"
                emptyText = "There are no members."
                options = repository.members.map { it.id to it.name }
            }
            else -> {
                title = ""
                emptyText = ""
                options = emptyList()
            }
        }
        ProposalPickerDialog(
            title = title,
            emptyText = emptyText,
            options = options,
            onDismiss = { pickerKind = null },
            onSelect = { id ->
                pickerKind = null
                runAction { done ->
                    when (kind) {
                        ProposalKind.DELETE_ITEM ->
                            repository.createProposal(kind, bookId = id, onResult = done)
                        else ->
                            repository.createProposal(kind, targetId = id, onResult = done)
                    }
                }
            },
        )
    }

    if (showDeleteClubDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteClubDialog = false },
            title = { Text("Delete this club?") },
            text = {
                Text(
                    "If every eligible member votes yes, the club library, meetings, series, proposals, and invites are permanently deleted. Members keep their own progress and ratings, and the shared book catalogue stays.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteClubDialog = false
                        runAction { done ->
                            repository.createProposal(ProposalKind.DELETE_CLUB, onResult = done)
                        }
                    },
                ) {
                    Text("Delete club", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteClubDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }

    actionError?.let { message ->
        AlertDialog(
            onDismissRequest = { actionError = null },
            title = { Text("Action failed") },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = { actionError = null }) {
                    Text("OK")
                }
            },
        )
    }
}

@Composable
private fun ProposalCard(
    proposal: ClubProposal,
    repository: ClubRepository,
    memberName: (String) -> String,
    busy: Boolean,
    onVote: (Vote?) -> Unit,
    onCancel: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = proposalTitle(proposal, repository, memberName),
                style = MaterialTheme.typography.titleSmall,
            )
            val (statusLabel, statusColor) = when (proposal.outcome) {
                Outcome.PENDING -> "Pending" to MaterialTheme.colorScheme.onSurfaceVariant
                Outcome.APPROVED -> "Approved" to MaterialTheme.colorScheme.primary
                Outcome.REJECTED -> "Rejected" to MaterialTheme.colorScheme.error
            }
            Text(
                text = statusLabel,
                style = MaterialTheme.typography.labelLarge,
                color = statusColor,
            )
            proposal.cancelledBy?.let { cancelledBy ->
                Text(
                    text = "Cancelled by ${memberName(cancelledBy)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (proposal.createdBy.isNotBlank()) {
                Text(
                    text = "Proposed by ${memberName(proposal.createdBy)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (proposal.eligibleVoterIds.isNotEmpty()) {
                val voteSummary = proposal.eligibleVoterIds.joinToString(" · ") { memberId ->
                    val voteLabel = when (proposal.voteOf(memberId)) {
                        Vote.YES -> "Yes"
                        Vote.NO -> "No"
                        null -> "Not voted"
                    }
                    "${memberName(memberId)}: $voteLabel"
                }
                Text(
                    text = voteSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    text = "No eligible voters yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (proposal.outcome == Outcome.PENDING && proposal.isEligible(repository.currentMemberId)) {
                val myVote = proposal.voteOf(repository.currentMemberId)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (myVote != Vote.YES) {
                        Button(onClick = { onVote(Vote.YES) }, enabled = !busy) {
                            Text("Yes")
                        }
                    }
                    if (myVote != Vote.NO) {
                        OutlinedButton(onClick = { onVote(Vote.NO) }, enabled = !busy) {
                            Text("No")
                        }
                    }
                    if (myVote != null) {
                        TextButton(onClick = { onVote(null) }, enabled = !busy) {
                            Text("Withdraw")
                        }
                    }
                }
                if (proposal.isBlocking(repository.currentMemberId)) {
                    TextButton(onClick = onCancel, enabled = !busy) {
                        Text(
                            text = "Cancel proposal",
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }
}

private fun proposalTitle(
    proposal: ClubProposal,
    repository: ClubRepository,
    memberName: (String) -> String,
): String = when (proposal.kind) {
    ProposalKind.DELETE_ITEM -> {
        val bookTitle = repository.books.firstOrNull { it.id == proposal.bookId }?.title
            ?: proposal.bookId
            ?: "book"
        "Delete $bookTitle"
    }
    ProposalKind.KICK_MEMBER -> "Kick ${memberName(proposal.targetId.orEmpty())}"
    ProposalKind.REVOKE_MEMBER_DATA ->
        "Revoke ${memberName(proposal.targetId.orEmpty())}'s data"
    ProposalKind.DELETE_CLUB -> "Delete this club"
    ProposalKind.DELETE_QUESTION -> "Delete question"
}

@Composable
private fun ProposalPickerDialog(
    title: String,
    emptyText: String,
    options: List<Pair<String, String>>,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            if (options.isEmpty()) {
                Text(emptyText)
            } else {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    options.forEach { (id, label) ->
                        TextButton(
                            onClick = { onSelect(id) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = label,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        },
    )
}
