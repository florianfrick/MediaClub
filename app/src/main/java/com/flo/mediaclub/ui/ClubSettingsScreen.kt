package com.flo.mediaclub.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.R
import com.flo.mediaclub.data.ClubBook
import com.flo.mediaclub.data.ClubProposal
import com.flo.mediaclub.data.ClubRepository
import com.flo.mediaclub.data.ClubSeries
import com.flo.mediaclub.data.Member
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
import com.flo.mediaclub.ui.components.MediaClubCard
import com.flo.mediaclub.ui.components.MediaClubFilterPill
import com.flo.mediaclub.ui.components.MediaClubPillButton
import com.flo.mediaclub.ui.components.MediaClubTag
import com.flo.mediaclub.ui.components.MediaTypeSegmentedButton
import java.time.LocalDate

/**
 * Club settings: members, custom questions, proposals, leaving the club, and
 * the actions to propose deleting an item, kicking a member, revoking a
 * member's data, or deleting the club. Voting/outcomes and questions follow
 * `docs/DESIGN.md` and `docs/API.md`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClubSettingsScreen(
    repository: ClubRepository,
    onBack: () -> Unit,
    onLeft: () -> Unit,
    onClubDeleted: () -> Unit,
    onSignOut: (() -> Unit)? = null,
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
    var showAddRegularMeetingDialog by remember { mutableStateOf(false) }
    var editingSeries by remember { mutableStateOf<ClubSeries?>(null) }
    var deleteSeriesTarget by remember { mutableStateOf<ClubSeries?>(null) }
    val isOwner = repository.club.ownerId == repository.currentMemberId
    val activeOthers = repository.members.filter {
        it.id != repository.currentMemberId && !it.isFormer
    }
    val seriesDeleteMode = seriesDeleteAction(
        isOwner = isOwner,
        permission = repository.club.permissions.deleteSeries,
    )
    val canRequestLink = isOwner ||
        repository.club.permissions.allowsCreatingLink(InviteKind.REQUEST)
    val canInviteLink = isOwner ||
        repository.club.permissions.allowsCreatingLink(InviteKind.INVITE)
    val startInvite: () -> Unit = {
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
    }

    LaunchedEffect(Unit) {
        repository.loadProposals()
        repository.loadMeetings()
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
                title = {
                    Text(
                        text = "Club settings",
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
                    if (onSignOut != null) {
                        SignOutIconButton(
                            onSignOut = onSignOut,
                            enabled = !busy && !leaving,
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
            item(key = "club-actions") {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (canRequestLink || canInviteLink) {
                        MediaClubPillButton(
                            label = "Invite",
                            enabled = !busy && !leaving,
                            onClick = startInvite,
                        )
                    }
                    MediaClubPillButton(
                        label = "Leave club",
                        contentColor = MaterialTheme.colorScheme.error,
                        enabled = !busy && !leaving,
                        onClick = {
                            leaveError = null
                            leaveNewOwnerId = null
                            showLeaveDialog = true
                        },
                    )
                }
            }
            item {
                MediaClubCard {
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
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = member.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f),
                                )
                                if (suffix.isNotEmpty()) {
                                    MediaClubTag(text = suffix)
                                }
                            }
                        }
                    }
                    if (isOwner) {
                        MediaClubPillButton(
                            label = "Transfer ownership",
                            centered = true,
                            fillWidth = true,
                            enabled = !busy && activeOthers.isNotEmpty(),
                            onClick = { showTransferPicker = true },
                        )
                    }
                }
            }
            if (isOwner) {
                item {
                    MediaClubCard {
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
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = request.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier.weight(1f),
                                    )
                                    MediaClubPillButton(
                                        label = "Approve",
                                        enabled = !busy,
                                        onClick = {
                                            runAction { done ->
                                                repository.approveJoinRequest(request.userId, done)
                                            }
                                        },
                                    )
                                    MediaClubPillButton(
                                        label = "Reject",
                                        contentColor = MaterialTheme.colorScheme.error,
                                        enabled = !busy,
                                        onClick = {
                                            runAction { done ->
                                                repository.rejectJoinRequest(request.userId, done)
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
            item {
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
                MediaClubCard {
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
                        MediaClubFilterPill(
                            label = "Private",
                            selected = !isPublic,
                            enabled = isOwner && !privacyChanging,
                            onClick = { changePrivacy("PRIVATE") },
                        )
                        MediaClubFilterPill(
                            label = "Public",
                            selected = isPublic,
                            enabled = isOwner && !privacyChanging,
                            onClick = { changePrivacy("PUBLIC") },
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
                    MediaClubCard {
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
                            label = "Delete a regular meeting",
                            selected = currentPermissions.deleteSeries,
                            enabled = !permissionsSaving,
                            onSelect = { savePermissions(currentPermissions.copy(deleteSeries = it)) },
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
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Text(
                            text = "Links non-owners may create",
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MediaClubFilterPill(
                                label = "None",
                                selected = currentPermissions.linkPermission == LinkPermission.NONE,
                                enabled = !permissionsSaving,
                                onClick = {
                                    savePermissions(
                                        currentPermissions.copy(linkPermission = LinkPermission.NONE),
                                    )
                                },
                            )
                            MediaClubFilterPill(
                                label = "Request",
                                selected = currentPermissions.linkPermission == LinkPermission.REQUEST,
                                enabled = !permissionsSaving,
                                onClick = {
                                    savePermissions(
                                        currentPermissions.copy(linkPermission = LinkPermission.REQUEST),
                                    )
                                },
                            )
                            MediaClubFilterPill(
                                label = "Invite",
                                selected = currentPermissions.linkPermission == LinkPermission.INVITE,
                                enabled = !permissionsSaving,
                                onClick = {
                                    savePermissions(
                                        currentPermissions.copy(linkPermission = LinkPermission.INVITE),
                                    )
                                },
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
                Column(
                    modifier = Modifier.padding(top = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "Questions",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = "Questions appear when a member completes an item. All media questions apply to every item; media-type questions apply only to that media type; item questions are added from an item.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(repository.questions, key = { it.id }) { question ->
                if (question.default) {
                    DefaultQuestionCard(
                        question = question,
                        deleteLabel = questionDeleteLabel(
                            permission = repository.club.permissions.deleteQuestion,
                            isOwner = isOwner,
                        ),
                        hasPendingDelete = hasPendingQuestionDeleteProposal(
                            repository.proposals,
                            question.id,
                        ),
                        onDelete = { questionId, onResult ->
                            repository.createProposal(
                                ProposalKind.DELETE_QUESTION,
                                questionId = questionId,
                                onResult = onResult,
                            )
                        },
                    )
                } else {
                    QuestionCard(
                        question = question,
                        bookTitle = question.bookId?.let { bookId ->
                            repository.books.firstOrNull { it.id == bookId }?.title
                        },
                        onEdit = { questionDialog = QuestionDialogState.Edit(question) },
                    )
                }
            }
            item {
                MediaClubPillButton(
                    label = "Add question",
                    iconRes = R.drawable.add,
                    primary = true,
                    centered = true,
                    fillWidth = true,
                    enabled = !busy,
                    onClick = { questionDialog = QuestionDialogState.New },
                )
            }
            item {
                Column(
                    modifier = Modifier.padding(top = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "Regular meetings",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = "Regular meetings repeat weekly or monthly with no end date and can use a picker rotation. They are edited or deleted here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item {
                MediaClubPillButton(
                    label = "Add regular meeting",
                    iconRes = R.drawable.add,
                    primary = true,
                    centered = true,
                    fillWidth = true,
                    enabled = !busy,
                    onClick = { showAddRegularMeetingDialog = true },
                )
            }
            items(repository.series, key = { "series-${it.id}" }) { series ->
                SeriesSettingsCard(
                    series = series,
                    members = repository.members,
                    deleteAction = seriesDeleteMode,
                    onEdit = { editingSeries = series },
                    onDelete = { deleteSeriesTarget = series },
                )
            }
            item {
                Column(
                    modifier = Modifier.padding(top = 4.dp),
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
                fun permissionFor(kind: ProposalKind): ActionPermission =
                    if (isOwner) ActionPermission.DIRECT
                    else repository.club.permissions.forKind(kind)
                fun actionLabel(noun: String, kind: ProposalKind): String? =
                    when (permissionFor(kind)) {
                        ActionPermission.OFF -> null
                        ActionPermission.PROPOSE -> "Propose $noun"
                        ActionPermission.DIRECT -> noun.replaceFirstChar { it.uppercase() }
                    }
                MediaClubCard {
                    Text(
                        text = if (isOwner) "Actions" else "New proposal",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    val actions = buildList {
                        actionLabel("delete an item", ProposalKind.DELETE_ITEM)?.let { label ->
                            add(Triple(label, ProposalKind.DELETE_ITEM, false))
                        }
                        actionLabel("kick a member", ProposalKind.KICK_MEMBER)?.let { label ->
                            add(Triple(label, ProposalKind.KICK_MEMBER, false))
                        }
                        actionLabel(
                            "revoke a member's data",
                            ProposalKind.REVOKE_MEMBER_DATA,
                        )?.let { label ->
                            add(Triple(label, ProposalKind.REVOKE_MEMBER_DATA, false))
                        }
                        actionLabel("delete this club", ProposalKind.DELETE_CLUB)?.let { label ->
                            add(Triple(label, ProposalKind.DELETE_CLUB, true))
                        }
                    }
                    actions.forEach { (label, kind, destructive) ->
                        MediaClubPillButton(
                            label = label,
                            centered = true,
                            fillWidth = true,
                            enabled = !busy,
                            contentColor = if (destructive) {
                                MaterialTheme.colorScheme.error
                            } else {
                                null
                            },
                            onClick = {
                                if (kind == ProposalKind.DELETE_CLUB) {
                                    showDeleteClubDialog = true
                                } else {
                                    pickerKind = kind
                                }
                            },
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
                title = "Choose an item to delete"
                emptyText = "There are no items in the club library."
                options = repository.books.map { it.id to it.title }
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
            deleteLabel = if (editing != null) {
                questionDeleteLabel(
                    permission = repository.club.permissions.deleteQuestion,
                    isOwner = isOwner,
                )
            } else {
                null
            },
            hasPendingDelete = editing?.let {
                hasPendingQuestionDeleteProposal(repository.proposals, it.id)
            } ?: false,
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
            onDelete = { questionId, onResult ->
                // Backend records APPROVED immediately (and executes) for owner/DIRECT,
                // and creates a PENDING owner-approval proposal for PROPOSE.
                repository.createProposal(
                    ProposalKind.DELETE_QUESTION,
                    questionId = questionId,
                    onResult = { result ->
                        if (result.isSuccess) questionDialog = null
                        onResult(result)
                    },
                )
            },
        )
    }

    if (showAddRegularMeetingDialog) {
        AddMeetingDialog(
            repository = repository,
            initialDate = LocalDate.now(),
            onDismiss = { showAddRegularMeetingDialog = false },
            regularMeeting = true,
        )
    }

    editingSeries?.let { series ->
        AddMeetingDialog(
            repository = repository,
            initialDate = series.startDate,
            onDismiss = { editingSeries = null },
            editingSeries = series,
        )
    }

    deleteSeriesTarget?.let { series ->
        val action = seriesDeleteAction(
            isOwner = isOwner,
            permission = repository.club.permissions.deleteSeries,
        )
        if (action != SeriesDeleteAction.HIDDEN) {
            AlertDialog(
                onDismissRequest = { if (!busy) deleteSeriesTarget = null },
                title = {
                    Text(
                        if (action == SeriesDeleteAction.PROPOSE) {
                            "Propose deleting regular meeting?"
                        } else {
                            "Delete regular meeting?"
                        },
                    )
                },
                text = {
                    Text(
                        if (action == SeriesDeleteAction.PROPOSE) {
                            "The owner must approve deleting this regular meeting and its future occurrences. Past meetings stay."
                        } else {
                            "This deletes the regular meeting and removes its future occurrences. Past meetings stay."
                        },
                    )
                },
                confirmButton = {
                    TextButton(
                        enabled = !busy,
                        onClick = {
                            if (busy) return@TextButton
                            val seriesId = series.id
                            deleteSeriesTarget = null
                            runAction { done ->
                                repository.createProposal(
                                    ProposalKind.DELETE_SERIES,
                                    targetId = seriesId,
                                    onResult = done,
                                )
                            }
                        },
                    ) {
                        Text(
                            text = if (action == SeriesDeleteAction.PROPOSE) {
                                "Propose delete"
                            } else {
                                "Delete regular meeting"
                            },
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                },
                dismissButton = {
                    TextButton(
                        enabled = !busy,
                        onClick = { deleteSeriesTarget = null },
                    ) {
                        Text("Keep")
                    }
                },
            )
        }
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
                                MediaClubFilterPill(
                                    label = member.name,
                                    selected = leaveNewOwnerId == member.id,
                                    onClick = { leaveNewOwnerId = member.id },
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
                    MediaClubPillButton(
                        label = "Request link",
                        centered = true,
                        fillWidth = true,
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
                    )
                    MediaClubPillButton(
                        label = "Auto-join invite link",
                        centered = true,
                        fillWidth = true,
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
                    )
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

/**
 * Label for deleting a question (custom or built-in default), or null when
 * deletion is unavailable (non-owner OFF). Owner and DIRECT show Delete;
 * non-owner PROPOSE shows Propose delete.
 */
internal fun questionDeleteLabel(
    permission: ActionPermission,
    isOwner: Boolean,
): String? {
    val effective = if (isOwner) ActionPermission.DIRECT else permission
    return when (effective) {
        ActionPermission.OFF -> null
        ActionPermission.PROPOSE -> "Propose delete"
        ActionPermission.DIRECT -> "Delete"
    }
}

/** True when a DELETE_QUESTION proposal for [questionId] is still awaiting owner decision. */
internal fun hasPendingQuestionDeleteProposal(
    proposals: List<ClubProposal>,
    questionId: String,
): Boolean = proposals.any { proposal ->
    proposal.kind == ProposalKind.DELETE_QUESTION &&
        proposal.questionId == questionId &&
        proposal.outcome == Outcome.PENDING
}

/**
 * Maps the multi-select media type selector to a question scope: all media
 * types selected means club-wide, and exactly one selected means that media
 * type. Other subsets cannot be represented by the question API.
 */
internal fun questionScopeForMediaTypes(
    selected: Set<MediaType>,
): Pair<QuestionScope, MediaType?>? = when {
    selected == MediaType.values().toSet() -> QuestionScope.CLUB to null
    selected.size == 1 -> QuestionScope.MEDIA_TYPE to selected.single()
    else -> null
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
    MediaClubCard {
        Text(
            text = question.prompt,
            style = MaterialTheme.typography.titleSmall,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MediaClubTag(
                text = if (question.default) {
                    "Built-in · ${question.scopeLabel(bookTitle)}"
                } else {
                    question.scopeLabel(bookTitle)
                },
            )
            if (!question.default) {
                IconButton(
                    onClick = onEdit,
                ) {
                    Icon(
                        imageVector = ImageVector.vectorResource(R.drawable.edit),
                        contentDescription = "Edit question",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun QuestionEditorDialog(
    editing: Question?,
    books: List<ClubBook>,
    deleteLabel: String? = null,
    hasPendingDelete: Boolean = false,
    onDismiss: () -> Unit,
    onCreate: (String, QuestionScope, String?, MediaType?, (Result<Unit>) -> Unit) -> Unit,
    onUpdate: (String, String, (Result<Unit>) -> Unit) -> Unit,
    onDelete: (String, (Result<Unit>) -> Unit) -> Unit = { _, _ -> },
) {
    var prompt by remember { mutableStateOf(editing?.prompt.orEmpty()) }
    var selectedMediaTypes by remember { mutableStateOf(MediaType.values().toSet()) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    val busy = saving || deleting

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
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
                    enabled = !busy,
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (editing == null) {
                    Text(
                        text = "Applies to",
                        style = MaterialTheme.typography.labelLarge,
                    )
                    MediaTypeSegmentedButton(
                        selected = selectedMediaTypes,
                        onSelectionChange = {
                            selectedMediaTypes = it
                            error = null
                        },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = "All three selected applies to every item; one selected applies only to that media type.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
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
                if (editing != null && deleteLabel != null) {
                    HorizontalDivider(modifier = Modifier.padding(top = 4.dp))
                    val proposeBlocked = hasPendingDelete && deleteLabel == "Propose delete"
                    TextButton(
                        onClick = { showDeleteConfirm = true },
                        enabled = !busy && !proposeBlocked,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = if (deleting) "$deleteLabel..." else deleteLabel,
                            color = if (proposeBlocked || busy) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.error
                            },
                        )
                    }
                    if (proposeBlocked) {
                        Text(
                            text = "A deletion proposal for this question is already waiting for owner approval.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy,
                onClick = {
                    if (busy) return@TextButton
                    val normalizedPrompt = try {
                        Questions.normalizePrompt(prompt)
                    } catch (e: IllegalArgumentException) {
                        error = e.message ?: "Enter a question prompt."
                        return@TextButton
                    }
                    val newSelection = if (editing == null) {
                        questionScopeForMediaTypes(selectedMediaTypes)
                    } else {
                        null
                    }
                    if (editing == null && newSelection == null) {
                        error = "Select all media or exactly one media type."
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
                        val (scope, mediaType) = newSelection ?: return@TextButton
                        onCreate(
                            normalizedPrompt,
                            scope,
                            null,
                            mediaType,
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
            TextButton(enabled = !busy, onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )

    if (showDeleteConfirm && editing != null && deleteLabel != null) {
        QuestionDeleteConfirmDialog(
            prompt = editing.prompt,
            deleteLabel = deleteLabel,
            deleting = deleting,
            onDismiss = { if (!deleting) showDeleteConfirm = false },
            onConfirm = {
                deleting = true
                error = null
                onDelete(editing.id) { result ->
                    deleting = false
                    showDeleteConfirm = false
                    result.onFailure { failure ->
                        error = failure.message ?: "Could not delete the question."
                    }
                }
            },
        )
    }
}

@Composable
private fun DefaultQuestionCard(
    question: Question,
    deleteLabel: String?,
    hasPendingDelete: Boolean,
    onDelete: (String, (Result<Unit>) -> Unit) -> Unit,
) {
    var deleting by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val proposeBlocked = hasPendingDelete && deleteLabel == "Propose delete"
    MediaClubCard {
        Text(
            text = question.prompt,
            style = MaterialTheme.typography.titleSmall,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MediaClubTag(text = "Built-in · ${question.scopeLabel(null)}")
            if (deleteLabel != null) {
                TextButton(
                    onClick = { showDeleteConfirm = true },
                    enabled = !deleting && !proposeBlocked,
                ) {
                    Text(
                        text = if (deleting) "$deleteLabel..." else deleteLabel,
                        color = if (proposeBlocked || deleting) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                    )
                }
            }
        }
        if (proposeBlocked) {
            Text(
                text = "A deletion proposal for this question is already waiting for owner approval.",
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
    if (showDeleteConfirm && deleteLabel != null) {
        QuestionDeleteConfirmDialog(
            prompt = question.prompt,
            deleteLabel = deleteLabel,
            deleting = deleting,
            onDismiss = { if (!deleting) showDeleteConfirm = false },
            onConfirm = {
                deleting = true
                error = null
                onDelete(question.id) { result ->
                    deleting = false
                    showDeleteConfirm = false
                    result.onFailure { failure ->
                        error = failure.message ?: "Could not delete the question."
                    }
                }
            },
        )
    }
}

@Composable
private fun QuestionDeleteConfirmDialog(
    prompt: String,
    deleteLabel: String,
    deleting: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val isDirect = deleteLabel == "Delete"
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isDirect) "Delete question?" else "Propose deleting question?") },
        text = {
            Text(
                text = if (isDirect) {
                    "Delete \"$prompt\"? It will stop appearing on items and answer prompts."
                } else {
                    "Ask the club owner to approve deleting \"$prompt\"?"
                },
            )
        },
        confirmButton = {
            TextButton(enabled = !deleting, onClick = onConfirm) {
                Text(
                    text = if (deleting) "Working..." else deleteLabel,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        dismissButton = {
            TextButton(enabled = !deleting, onClick = onDismiss) {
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
    MediaClubCard {
        Text(
            text = proposalTitle(proposal, repository, memberName),
            style = MaterialTheme.typography.titleSmall,
        )
        val (statusLabel, statusColor) = when (proposal.outcome) {
            Outcome.PENDING -> "Pending owner approval" to MaterialTheme.colorScheme.onSurfaceVariant
            Outcome.APPROVED -> "Approved" to MaterialTheme.colorScheme.primary
            Outcome.REJECTED -> "Rejected" to MaterialTheme.colorScheme.error
        }
        MediaClubTag(
            text = statusLabel,
            contentColor = statusColor,
            borderColor = statusColor.copy(alpha = 0.5f),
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
                    MediaClubPillButton(
                        label = "Approve",
                        primary = true,
                        enabled = !busy,
                        onClick = onApprove,
                    )
                    MediaClubPillButton(
                        label = "Reject",
                        enabled = !busy,
                        onClick = onReject,
                    )
                }
            } else if (proposal.createdBy == repository.currentMemberId) {
                MediaClubPillButton(
                    label = "Cancel proposal",
                    contentColor = MaterialTheme.colorScheme.error,
                    enabled = !busy,
                    onClick = onCancel,
                )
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
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        MediaClubFilterPill(
            label = "Off",
            selected = selected == ActionPermission.OFF,
            enabled = enabled,
            onClick = { onSelect(ActionPermission.OFF) },
        )
        MediaClubFilterPill(
            label = "Propose",
            selected = selected == ActionPermission.PROPOSE,
            enabled = enabled,
            onClick = { onSelect(ActionPermission.PROPOSE) },
        )
        MediaClubFilterPill(
            label = "Direct",
            selected = selected == ActionPermission.DIRECT,
            enabled = enabled,
            onClick = { onSelect(ActionPermission.DIRECT) },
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
    ProposalKind.DELETE_SERIES -> {
        val series = repository.series.firstOrNull { it.id == proposal.targetId }
        deleteSeriesProposalTitle(series)
    }
}

internal enum class SeriesDeleteAction { HIDDEN, PROPOSE, DIRECT }

internal fun seriesDeleteAction(
    isOwner: Boolean,
    permission: ActionPermission,
): SeriesDeleteAction {
    val effective = if (isOwner) ActionPermission.DIRECT else permission
    return when (effective) {
        ActionPermission.OFF -> SeriesDeleteAction.HIDDEN
        ActionPermission.PROPOSE -> SeriesDeleteAction.PROPOSE
        ActionPermission.DIRECT -> SeriesDeleteAction.DIRECT
    }
}

@Composable
private fun SeriesSettingsCard(
    series: ClubSeries,
    members: List<Member>,
    deleteAction: SeriesDeleteAction,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val names = members.associate { it.id to it.name }
    val rotationLabel = if (series.rotation.isEmpty()) {
        "No picker rotation"
    } else {
        series.rotation.joinToString(" → ") { id -> names[id] ?: id }
    }
    val recurrenceText = series.recurrenceLabel()
    MediaClubCard {
        Text(
            text = if (series.hasTime) {
                "$recurrenceText at ${series.localTime.format(MEETING_TIME_FORMAT)}"
            } else {
                recurrenceText
            },
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            text = "Timezone: ${series.timeZone}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = "Picker order: $rotationLabel",
            style = MaterialTheme.typography.bodyMedium,
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onEdit) {
                CalendarEditIcon(contentDescription = "Edit regular meeting")
            }
            if (deleteAction != SeriesDeleteAction.HIDDEN) {
                MediaClubPillButton(
                    label = if (deleteAction == SeriesDeleteAction.PROPOSE) {
                        "Propose delete"
                    } else {
                        "Delete regular meeting"
                    },
                    contentColor = MaterialTheme.colorScheme.error,
                    onClick = onDelete,
                )
            }
        }
    }
}

internal fun deleteSeriesProposalTitle(series: ClubSeries?): String {
    if (series == null) return "Delete regular meeting"
    val recurrence = series.recurrenceLabel()
    val summary = if (series.hasTime) {
        "$recurrence at ${series.localTime.format(MEETING_TIME_FORMAT)}"
    } else {
        recurrence
    }
    return "Delete regular meeting ($summary)"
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
