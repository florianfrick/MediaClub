package com.flo.mediaclub.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip

import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.R
import com.flo.mediaclub.data.ClubBook
import com.flo.mediaclub.data.ClubProposal
import com.flo.mediaclub.data.ClubRepository
import com.flo.mediaclub.data.InviteInfo
import com.flo.mediaclub.domain.ActionPermission
import com.flo.mediaclub.domain.ClubPermissions
import com.flo.mediaclub.domain.InviteKind
import com.flo.mediaclub.domain.ItemSharing
import com.flo.mediaclub.domain.LinkPermission
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.Outcome
import com.flo.mediaclub.domain.ProposalKind
import com.flo.mediaclub.domain.Question
import com.flo.mediaclub.domain.QuestionScope
import com.flo.mediaclub.domain.Questions

/**
 * Club settings: members, custom questions, proposals, leaving the club, and
 * the actions to propose deleting a book or question, kicking a member,
 * revoking a member's data, or deleting the club. Voting/outcomes and
 * questions follow `docs/DESIGN.md` and `docs/API.md`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClubSettingsScreen(
    repository: ClubRepository,
    onBack: () -> Unit,
    onLeft: () -> Unit,
    onClubDeleted: () -> Unit,
) {
    var busy by remember { mutableStateOf(false) }
    var actionError by remember { mutableStateOf<String?>(null) }
    var pickerKind by remember { mutableStateOf<ProposalKind?>(null) }
    var showDeleteClubDialog by remember { mutableStateOf(false) }
    var questionDialog by remember { mutableStateOf<QuestionDialogState?>(null) }
    var showLeaveDialog by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    var leaveError by remember { mutableStateOf<String?>(null) }
    var leaveNewOwnerId by remember { mutableStateOf<String?>(null) }
    var showInviteDialog by remember { mutableStateOf(false) }
    var showInviteKindDialog by remember { mutableStateOf(false) }
    var inviteLoading by remember { mutableStateOf(false) }
    var inviteInfo by remember { mutableStateOf<InviteInfo?>(null) }
    var inviteError by remember { mutableStateOf<String?>(null) }
    var privacyChanging by remember { mutableStateOf(false) }
    var privacyError by remember { mutableStateOf<String?>(null) }
    var permissionsSaving by remember { mutableStateOf(false) }
    var permissionsError by remember { mutableStateOf<String?>(null) }
    var showTransferPicker by remember { mutableStateOf(false) }
    val isOwner = repository.club.ownerId == repository.currentMemberId
    val activeOthers = repository.members.filter {
        it.id != repository.currentMemberId && !it.isFormer
    }

    LaunchedEffect(Unit) {
        repository.loadProposals()
        if (repository.club.ownerId == repository.currentMemberId) {
            repository.loadJoinRequests()
        }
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
                actions = {
                    val canRequestLink = isOwner ||
                        repository.club.permissions.allowsCreatingLink(InviteKind.REQUEST)
                    val canInviteLink = isOwner ||
                        repository.club.permissions.allowsCreatingLink(InviteKind.INVITE)
                    if (canRequestLink || canInviteLink) {
                        TextButton(
                            onClick = {
                                if (canRequestLink && canInviteLink) {
                                    showInviteKindDialog = true
                                } else {
                                    val kind = if (canInviteLink) InviteKind.INVITE else InviteKind.REQUEST
                                    inviteInfo = null
                                    inviteError = null
                                    inviteLoading = true
                                    showInviteDialog = true
                                    repository.createInvite(kind) { result ->
                                        inviteLoading = false
                                        result.onSuccess { inviteInfo = it }
                                            .onFailure {
                                                inviteError = it.message ?: "Could not create a link."
                                            }
                                    }
                                }
                            },
                            enabled = !busy && !leaving,
                        ) {
                            Text("Invite")
                        }
                    }
                    TextButton(
                        onClick = {
                            leaveError = null
                            leaveNewOwnerId = null
                            showLeaveDialog = true
                        },
                        enabled = !busy && !leaving,
                    ) {
                        Text(
                            text = "Leave club",
                            color = MaterialTheme.colorScheme.error,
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
                            val suffix = buildList {
                                if (member.id == repository.club.ownerId) add("owner")
                                if (member.id == repository.currentMemberId) add("you")
                            }.joinToString(", ")
                            Text(
                                text = if (suffix.isNotEmpty()) "${member.name} ($suffix)" else member.name,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                    if (isOwner) {
                        OutlinedButton(
                            onClick = { showTransferPicker = true },
                            enabled = !busy && activeOthers.isNotEmpty(),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Transfer ownership")
                        }
                    }
                }
            }
            if (isOwner) {
                item {
                    HorizontalDivider()
                    Column(
                        modifier = Modifier.padding(top = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Join requests",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = "Only you can see and decide join requests. One request is kept per user and club; rejected requesters can try again after 7 days.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (repository.joinRequests.isEmpty()) {
                            Text(
                                text = "No pending join requests.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            repository.joinRequests.forEach { request ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = request.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(
                                        onClick = {
                                            runAction { done ->
                                                repository.approveJoinRequest(request.userId, done)
                                            }
                                        },
                                        enabled = !busy,
                                    ) {
                                        Text("Approve")
                                    }
                                    TextButton(
                                        onClick = {
                                            runAction { done ->
                                                repository.rejectJoinRequest(request.userId, done)
                                            }
                                        },
                                        enabled = !busy,
                                    ) {
                                        Text(
                                            text = "Reject",
                                            color = MaterialTheme.colorScheme.error,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            item {
                HorizontalDivider()
                val isPublic = repository.club.privacy.equals("PUBLIC", ignoreCase = true)
                fun changePrivacy(target: String) {
                    if (privacyChanging || target == repository.club.privacy) return
                    privacyChanging = true
                    privacyError = null
                    repository.setClubPrivacy(target) { result ->
                        privacyChanging = false
                        result.onFailure { error ->
                            privacyError = error.message ?: "Could not update privacy."
                        }
                    }
                }
                Column(
                    modifier = Modifier.padding(top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "Privacy",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = if (isPublic) {
                            "Public links show a read-only preview and allow signed-in viewers to request or join depending on the link. Only the owner can change privacy."
                        } else {
                            "Private links expose no club data before approval; they only allow signed-in users to request to join (or join with an auto-join invite link). Only the owner can change privacy."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = !isPublic,
                            onClick = { changePrivacy("PRIVATE") },
                            label = { Text("Private") },
                            enabled = isOwner && !privacyChanging,
                        )
                        FilterChip(
                            selected = isPublic,
                            onClick = { changePrivacy("PUBLIC") },
                            label = { Text("Public") },
                            enabled = isOwner && !privacyChanging,
                        )
                    }
                    privacyError?.let { message ->
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
            if (isOwner) {
                item {
                    HorizontalDivider()
                    val currentPermissions = repository.club.permissions
                    fun savePermissions(next: ClubPermissions) {
                        if (permissionsSaving || next == currentPermissions) return
                        permissionsSaving = true
                        permissionsError = null
                        repository.setClubPermissions(next) { result ->
                            permissionsSaving = false
                            result.onFailure {
                                permissionsError = it.message ?: "Could not update permissions."
                            }
                        }
                    }
                    Column(
                        modifier = Modifier.padding(top = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Member permissions",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = "Owners always act directly and can create both link kinds. For non-owner active members, choose whether they cannot act, can submit a proposal only you see for approval, or can act directly.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        PermissionRow(
                            label = "Delete an item",
                            selected = currentPermissions.deleteItem,
                            enabled = !permissionsSaving,
                            onSelect = { savePermissions(currentPermissions.copy(deleteItem = it)) },
                        )
                        PermissionRow(
                            label = "Delete a question",
                            selected = currentPermissions.deleteQuestion,
                            enabled = !permissionsSaving,
                            onSelect = { savePermissions(currentPermissions.copy(deleteQuestion = it)) },
                        )
                        PermissionRow(
                            label = "Kick a member",
                            selected = currentPermissions.kickMember,
                            enabled = !permissionsSaving,
                            onSelect = { savePermissions(currentPermissions.copy(kickMember = it)) },
                        )
                        PermissionRow(
                            label = "Revoke member data",
                            selected = currentPermissions.revokeMemberData,
                            enabled = !permissionsSaving,
                            onSelect = { savePermissions(currentPermissions.copy(revokeMemberData = it)) },
                        )
                        PermissionRow(
                            label = "Delete the club",
                            selected = currentPermissions.deleteClub,
                            enabled = !permissionsSaving,
                            onSelect = { savePermissions(currentPermissions.copy(deleteClub = it)) },
                        )
                        Text(
                            text = "Links non-owners may create",
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = currentPermissions.linkPermission == LinkPermission.NONE,
                                onClick = { savePermissions(currentPermissions.copy(linkPermission = LinkPermission.NONE)) },
                                label = { Text("None") },
                                enabled = !permissionsSaving,
                            )
                            FilterChip(
                                selected = currentPermissions.linkPermission == LinkPermission.REQUEST,
                                onClick = { savePermissions(currentPermissions.copy(linkPermission = LinkPermission.REQUEST)) },
                                label = { Text("Request") },
                                enabled = !permissionsSaving,
                            )
                            FilterChip(
                                selected = currentPermissions.linkPermission == LinkPermission.INVITE,
                                onClick = { savePermissions(currentPermissions.copy(linkPermission = LinkPermission.INVITE)) },
                                label = { Text("Invite") },
                                enabled = !permissionsSaving,
                            )
                        }
                        permissionsError?.let { message ->
                            Text(
                                text = message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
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
                        text = "Questions",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = "Questions appear when a member completes an item. Club-wide questions apply to every item; media-type questions apply to one media type; item questions apply only to that item.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(repository.questions, key = { it.id }) { question ->
                QuestionCard(
                    question = question,
                    bookTitle = question.bookId?.let { bookId ->
                        repository.books.firstOrNull { it.id == bookId }?.title
                    },
                    onEdit = { questionDialog = QuestionDialogState.Edit(question) },
                )
            }
            item {
                OutlinedButton(
                    onClick = { questionDialog = QuestionDialogState.New },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Add question")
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
                        text = if (isOwner) {
                            "Only you can see and decide proposals submitted by members. Approve or reject pending proposals here."
                        } else {
                            "You can submit proposals where permitted. Only you and the owner can see your proposals."
                        },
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
                    isOwner = isOwner,
                    busy = busy,
                    onApprove = {
                        runAction { done ->
                            repository.approveProposal(proposal.id, done)
                        }
                    },
                    onReject = {
                        runAction { done ->
                            repository.rejectProposal(proposal.id, done)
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
                fun permissionFor(kind: ProposalKind): ActionPermission =
                    if (isOwner) ActionPermission.DIRECT
                    else repository.club.permissions.forKind(kind)
                fun actionLabel(noun: String, kind: ProposalKind): String? =
                    when (permissionFor(kind)) {
                        ActionPermission.OFF -> null
                        ActionPermission.PROPOSE -> "Propose $noun"
                        ActionPermission.DIRECT -> noun.replaceFirstChar { it.uppercase() }
                    }
                Column(
                    modifier = Modifier.padding(top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = if (isOwner) "Actions" else "New proposal",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    actionLabel("delete an item", ProposalKind.DELETE_ITEM)?.let { label ->
                        OutlinedButton(
                            onClick = { pickerKind = ProposalKind.DELETE_ITEM },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(label)
                        }
                    }
                    actionLabel("delete a question", ProposalKind.DELETE_QUESTION)?.let { label ->
                        OutlinedButton(
                            onClick = { pickerKind = ProposalKind.DELETE_QUESTION },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(label)
                        }
                    }
                    actionLabel("kick a member", ProposalKind.KICK_MEMBER)?.let { label ->
                        OutlinedButton(
                            onClick = { pickerKind = ProposalKind.KICK_MEMBER },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(label)
                        }
                    }
                    actionLabel("revoke a member's data", ProposalKind.REVOKE_MEMBER_DATA)?.let { label ->
                        OutlinedButton(
                            onClick = { pickerKind = ProposalKind.REVOKE_MEMBER_DATA },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(label)
                        }
                    }
                    actionLabel("delete this club", ProposalKind.DELETE_CLUB)?.let { label ->
                        OutlinedButton(
                            onClick = { showDeleteClubDialog = true },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = label,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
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
                title = "Choose an item to delete"
                emptyText = "There are no items in the club library."
                options = repository.books.map { it.id to it.title }
            }
            ProposalKind.DELETE_QUESTION -> {
                title = "Choose a question to delete"
                emptyText = "There are no custom questions to delete."
                options = repository.questions
                    .filter { !it.default }
                    .map { it.id to it.prompt }
            }
            ProposalKind.KICK_MEMBER -> {
                title = "Choose a member to kick"
                emptyText = "There are no other active members."
                options = repository.members
                    .filter {
                        it.id != repository.currentMemberId &&
                            it.id != repository.club.ownerId &&
                            !it.isFormer
                    }
                    .map { it.id to it.name }
            }
            ProposalKind.REVOKE_MEMBER_DATA -> {
                title = "Whose data should be revoked?"
                emptyText = "There are no eligible members."
                options = repository.members
                    .filter { it.id != repository.club.ownerId }
                    .map { it.id to it.name }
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
                val untouchedBook = kind == ProposalKind.DELETE_ITEM &&
                    repository.books.firstOrNull { it.id == id }?.let { book ->
                        book.participation.values.none { ItemSharing.hasSharedData(it) }
                    } == true
                val directDelete = untouchedBook &&
                    (isOwner ||
                        repository.club.permissions.deleteItem == ActionPermission.DIRECT)
                if (directDelete) {
                    runAction { done ->
                        repository.deleteUntouchedItem(id, onResult = done)
                    }
                } else {
                    runAction { done ->
                        when (kind) {
                            ProposalKind.DELETE_ITEM ->
                                repository.createProposal(kind, bookId = id, onResult = done)
                            ProposalKind.DELETE_QUESTION ->
                                repository.createProposal(kind, questionId = id, onResult = done)
                            else ->
                                repository.createProposal(kind, targetId = id, onResult = done)
                        }
                    }
                }
            },
        )
    }

    questionDialog?.let { dialog ->
        val editing = (dialog as? QuestionDialogState.Edit)?.question
        QuestionEditorDialog(
            editing = editing,
            books = repository.books,
            onDismiss = { questionDialog = null },
            onCreate = { prompt, scope, bookId, mediaType, onResult ->
                repository.createQuestion(prompt, scope, bookId, mediaType) { result ->
                    if (result.isSuccess) questionDialog = null
                    onResult(result)
                }
            },
            onUpdate = { questionId, prompt, onResult ->
                repository.updateQuestion(questionId, prompt) { result ->
                    if (result.isSuccess) questionDialog = null
                    onResult(result)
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
                    if (isOwner || repository.club.permissions.deleteClub == ActionPermission.DIRECT) {
                        "The club library, meetings, regular meetings, proposals, join requests, and links are permanently deleted immediately. Members keep their own progress, ratings, and likes, and the shared catalogue stays."
                    } else {
                        "The owner must approve this proposal before the club library, meetings, regular meetings, proposals, join requests, and links are permanently deleted. Members keep their own progress, ratings, and likes, and the shared catalogue stays."
                    },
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
                    Text(
                        if (isOwner || repository.club.permissions.deleteClub == ActionPermission.DIRECT) {
                            "Delete club"
                        } else {
                            "Submit proposal"
                        },
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteClubDialog = false }) {
                    Text("Cancel")
                }
            },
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
                        "Your progress and data stay in the club archive, and you can request to rejoin later with a link.",
                    )
                    if (isOwner) {
                        Text(
                            "As the owner, choose an active member to take over the club when you leave.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (activeOthers.isEmpty()) {
                            Text(
                                "You are the only active member. Add another member or delete the club instead.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        } else {
                            activeOthers.forEach { member ->
                                FilterChip(
                                    selected = leaveNewOwnerId == member.id,
                                    onClick = { leaveNewOwnerId = member.id },
                                    label = { Text(member.name) },
                                    enabled = !leaving,
                                )
                            }
                        }
                    }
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
                    enabled = !leaving && (!isOwner || leaveNewOwnerId != null),
                    onClick = {
                        leaving = true
                        leaveError = null
                        repository.leaveClub(leaveNewOwnerId) { result ->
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

    if (showInviteKindDialog) {
        AlertDialog(
            onDismissRequest = { showInviteKindDialog = false },
            title = { Text("Choose a link kind") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Links expire after 72 hours.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(
                        onClick = {
                            showInviteKindDialog = false
                            inviteInfo = null
                            inviteError = null
                            inviteLoading = true
                            showInviteDialog = true
                            repository.createInvite(InviteKind.REQUEST) { result ->
                                inviteLoading = false
                                result.onSuccess { inviteInfo = it }
                                    .onFailure { inviteError = it.message ?: "Could not create a link." }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Request link")
                    }
                    OutlinedButton(
                        onClick = {
                            showInviteKindDialog = false
                            inviteInfo = null
                            inviteError = null
                            inviteLoading = true
                            showInviteDialog = true
                            repository.createInvite(InviteKind.INVITE) { result ->
                                inviteLoading = false
                                result.onSuccess { inviteInfo = it }
                                    .onFailure { inviteError = it.message ?: "Could not create a link." }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Auto-join invite link")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showInviteKindDialog = false }) {
                    Text("Cancel")
                }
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

    if (showTransferPicker) {
        ProposalPickerDialog(
            title = "Transfer ownership to",
            emptyText = "There are no other active members.",
            options = activeOthers.map { it.id to it.name },
            onDismiss = { showTransferPicker = false },
            onSelect = { memberId ->
                showTransferPicker = false
                runAction { done ->
                    repository.transferOwnership(memberId, done)
                }
            },
        )
    }
}

private sealed interface QuestionDialogState {
    data object New : QuestionDialogState
    data class Edit(val question: Question) : QuestionDialogState
}

@Composable
private fun QuestionCard(
    question: Question,
    bookTitle: String?,
    onEdit: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = question.prompt,
                style = MaterialTheme.typography.titleSmall,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (question.default) {
                        "Built-in · ${question.scopeLabel(bookTitle)}"
                    } else {
                        question.scopeLabel(bookTitle)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!question.default) {
                    TextButton(onClick = onEdit) {
                        Text("Edit")
                    }
                }
            }
        }
    }
}

@Composable
private fun QuestionEditorDialog(
    editing: Question?,
    books: List<ClubBook>,
    onDismiss: () -> Unit,
    onCreate: (String, QuestionScope, String?, MediaType?, (Result<Unit>) -> Unit) -> Unit,
    onUpdate: (String, String, (Result<Unit>) -> Unit) -> Unit,
) {
    var prompt by remember { mutableStateOf(editing?.prompt.orEmpty()) }
    var scope by remember { mutableStateOf(editing?.scope ?: QuestionScope.CLUB) }
    var selectedBookId by remember { mutableStateOf(editing?.bookId.orEmpty()) }
    var selectedMediaType by remember { mutableStateOf(editing?.mediaType ?: MediaType.BOOK) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(if (editing == null) "Add question" else "Edit question") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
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
                if (editing == null) {
                    Text(
                        text = "Applies to",
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = scope == QuestionScope.CLUB,
                            onClick = {
                                scope = QuestionScope.CLUB
                                error = null
                            },
                            label = { Text("Club-wide") },
                            enabled = !saving,
                        )
                        FilterChip(
                            selected = scope == QuestionScope.MEDIA_TYPE,
                            onClick = {
                                scope = QuestionScope.MEDIA_TYPE
                                error = null
                            },
                            label = { Text("Media type") },
                            enabled = !saving,
                        )
                        FilterChip(
                            selected = scope == QuestionScope.ITEM,
                            onClick = {
                                scope = QuestionScope.ITEM
                                error = null
                            },
                            label = { Text("One item") },
                            enabled = !saving,
                        )
                    }
                    if (scope == QuestionScope.MEDIA_TYPE) {
                        Text(
                            text = "Media type",
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MediaType.values().forEach { mediaType ->
                                FilterChip(
                                    selected = selectedMediaType == mediaType,
                                    onClick = {
                                        selectedMediaType = mediaType
                                        error = null
                                    },
                                    label = { Text(mediaTypePluralLabel(mediaType)) },
                                    enabled = !saving,
                                )
                            }
                        }
                    }
                    if (scope == QuestionScope.ITEM) {
                        if (books.isEmpty()) {
                            Text(
                                text = "There are no items in the club library.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            Text(
                                text = "Item",
                                style = MaterialTheme.typography.labelLarge,
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                books.forEach { book ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .selectable(
                                                selected = selectedBookId == book.id,
                                                enabled = !saving,
                                                role = Role.RadioButton,
                                                onClick = {
                                                    selectedBookId = book.id
                                                    error = null
                                                },
                                            )
                                            .padding(vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        RadioButton(
                                            selected = selectedBookId == book.id,
                                            onClick = null,
                                            enabled = !saving,
                                        )
                                        Text(
                                            text = book.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    val bookTitle = editing.bookId?.let { id ->
                        books.firstOrNull { it.id == id }?.title ?: id
                    }
                    Text(
                        text = "Applies to: ${editing.scopeLabel(bookTitle)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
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
                    val normalizedPrompt = try {
                        Questions.normalizePrompt(prompt)
                    } catch (e: IllegalArgumentException) {
                        error = e.message ?: "Enter a question prompt."
                        return@TextButton
                    }
                    if (editing == null && scope == QuestionScope.ITEM && selectedBookId.isBlank()) {
                        error = "Choose an item."
                        return@TextButton
                    }
                    saving = true
                    error = null
                    val onResult: (Result<Unit>) -> Unit = { result ->
                        saving = false
                        result.onFailure { failure ->
                            error = failure.message ?: "Could not save the question."
                        }
                    }
                    if (editing == null) {
                        onCreate(
                            normalizedPrompt,
                            scope,
                            selectedBookId.takeIf { scope == QuestionScope.ITEM },
                            selectedMediaType.takeIf { scope == QuestionScope.MEDIA_TYPE },
                            onResult,
                        )
                    } else {
                        onUpdate(editing.id, normalizedPrompt, onResult)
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
private fun ProposalCard(
    proposal: ClubProposal,
    repository: ClubRepository,
    memberName: (String) -> String,
    isOwner: Boolean,
    busy: Boolean,
    onApprove: () -> Unit,
    onReject: () -> Unit,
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
                Outcome.PENDING -> "Pending owner approval" to MaterialTheme.colorScheme.onSurfaceVariant
                Outcome.APPROVED -> "Approved" to MaterialTheme.colorScheme.primary
                Outcome.REJECTED -> "Rejected" to MaterialTheme.colorScheme.error
            }
            Text(
                text = statusLabel,
                style = MaterialTheme.typography.labelLarge,
                color = statusColor,
            )
            proposal.decidedBy?.let { decidedBy ->
                Text(
                    text = "Decided by ${memberName(decidedBy)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (proposal.createdBy.isNotBlank()) {
                Text(
                    text = "Proposed by ${memberName(proposal.createdBy)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (proposal.outcome == Outcome.PENDING) {
                if (isOwner) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(onClick = onApprove, enabled = !busy) {
                            Text("Approve")
                        }
                        OutlinedButton(onClick = onReject, enabled = !busy) {
                            Text("Reject")
                        }
                    }
                } else if (proposal.createdBy == repository.currentMemberId) {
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

@Composable
private fun PermissionRow(
    label: String,
    selected: ActionPermission,
    enabled: Boolean,
    onSelect: (ActionPermission) -> Unit,
) {
    Text(
        text = label,
        style = MaterialTheme.typography.labelLarge,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            selected = selected == ActionPermission.OFF,
            onClick = { onSelect(ActionPermission.OFF) },
            label = { Text("Off") },
            enabled = enabled,
        )
        FilterChip(
            selected = selected == ActionPermission.PROPOSE,
            onClick = { onSelect(ActionPermission.PROPOSE) },
            label = { Text("Propose") },
            enabled = enabled,
        )
        FilterChip(
            selected = selected == ActionPermission.DIRECT,
            onClick = { onSelect(ActionPermission.DIRECT) },
            label = { Text("Direct") },
            enabled = enabled,
        )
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
            ?: "item"
        "Delete $bookTitle"
    }
    ProposalKind.KICK_MEMBER -> "Kick ${memberName(proposal.targetId.orEmpty())}"
    ProposalKind.REVOKE_MEMBER_DATA ->
        "Revoke ${memberName(proposal.targetId.orEmpty())}'s data"
    ProposalKind.DELETE_CLUB -> "Delete this club"
    ProposalKind.DELETE_QUESTION -> {
        val prompt = repository.questions.firstOrNull { it.id == proposal.questionId }?.prompt
        if (prompt != null) "Delete question \"$prompt\"" else "Delete question"
    }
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
