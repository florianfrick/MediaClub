package com.flo.mediaclub.ui

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.flo.mediaclub.NotificationPermission
import com.flo.mediaclub.R
import com.flo.mediaclub.data.NotificationsRepository
import com.flo.mediaclub.domain.NotificationKind
import com.flo.mediaclub.ui.components.MediaClubCard
import com.flo.mediaclub.ui.components.MediaClubPillButton

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationPreferencesScreen(
    repository: NotificationsRepository,
    onBack: () -> Unit,
) {
    LaunchedEffect(Unit) {
        repository.refreshPreferences()
    }
    val context = LocalContext.current
    var deviceNotificationsAllowed by remember(context) {
        mutableStateOf(NotificationPermission.isGranted(context))
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                deviceNotificationsAllowed = NotificationPermission.isGranted(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val sections = listOf(
        "Media activity" to listOf(
            NotificationKind.ITEM_ADDED,
            NotificationKind.PROGRESS_UPDATED,
            NotificationKind.PROGRESS_CLEARED,
            NotificationKind.COMPLETED,
            NotificationKind.RATED,
            NotificationKind.RATING_CLEARED,
            NotificationKind.ANSWERS_UPDATED,
            NotificationKind.LIKED,
            NotificationKind.LIKE_REMOVED,
            NotificationKind.SKIPPED,
            NotificationKind.SKIPPED_UNDONE,
            NotificationKind.COMPLETION_FOLLOW_UP,
        ),
        "Meetings" to listOf(
            NotificationKind.MEETING_SCHEDULED,
            NotificationKind.MEETING_CHANGED,
            NotificationKind.MEETING_CANCELLED,
            NotificationKind.MEETING_REMINDER,
            NotificationKind.YOUR_TURN_TO_PICK,
        ),
        "Membership" to listOf(
            NotificationKind.MEMBER_JOINED,
            NotificationKind.JOIN_REQUESTED,
            NotificationKind.JOIN_REQUEST_APPROVED,
            NotificationKind.JOIN_REQUEST_REJECTED,
        ),
        "Governance" to listOf(NotificationKind.PROPOSAL_SUBMITTED),
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Notification preferences",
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
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (!repository.preferencesLoaded && repository.preferencesError == null) {
                CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    Text(
                        text = "Choose which club activity creates notifications for you. Changes apply to future notifications; existing notifications stay in your inbox.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    item(key = "device-notification-permission") {
                        MediaClubCard {
                            Text(
                                text = "Device notifications",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = if (deviceNotificationsAllowed) {
                                    "Push notifications are allowed on this device. You can change this in Android settings."
                                } else {
                                    "Push notifications are blocked in Android settings. Club notifications still appear in your inbox, but device alerts stay off until you allow them."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (deviceNotificationsAllowed) {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.error
                                },
                            )
                            MediaClubPillButton(
                                label = if (deviceNotificationsAllowed) {
                                    "Manage in Android settings"
                                } else {
                                    "Allow in Android settings"
                                },
                                onClick = { NotificationPermission.openSettings(context) },
                            )
                        }
                    }
                }
                repository.preferencesError?.let { message ->
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { repository.refreshPreferences() }) {
                                Text("Retry")
                            }
                        }
                    }
                }
                repository.preferencesError?.let {
                    if (it.isNotBlank()) {
                        item {
                            Text(
                                text = "Your current selections are shown below.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
                sections.forEach { (title, kinds) ->
                    item(key = "prefs-section-$title") {
                        MediaClubCard {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleMedium,
                            )
                            kinds.forEachIndexed { index, kind ->
                                if (index > 0) {
                                    HorizontalDivider(
                                        color = MaterialTheme.colorScheme.outlineVariant,
                                    )
                                }
                                NotificationPreferenceRow(
                                    kind = kind,
                                    enabled = kind in repository.preferences.enabledKinds,
                                    saving = !repository.preferencesLoaded ||
                                        repository.isLoadingPreferences ||
                                        repository.isSavingPreferences,
                                    onToggle = { checked ->
                                        if (repository.preferencesLoaded &&
                                            !repository.isLoadingPreferences
                                        ) {
                                            repository.setNotificationKindEnabled(kind, checked)
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NotificationPreferenceRow(
    kind: NotificationKind,
    enabled: Boolean,
    saving: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .toggleable(
                value = enabled,
                enabled = !saving,
                role = Role.Switch,
                onValueChange = onToggle,
            )
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = notificationKindLabel(kind),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
        Switch(
            checked = enabled,
            onCheckedChange = null,
            enabled = !saving,
        )
    }
}
