package com.flo.mediaclub.ui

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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.R
import com.flo.mediaclub.data.NotificationsRepository
import com.flo.mediaclub.domain.NotificationKind

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationPreferencesScreen(
    repository: NotificationsRepository,
    onBack: () -> Unit,
) {
    LaunchedEffect(Unit) {
        repository.refreshPreferences()
    }
    val sections = listOf(
        "Media activity" to listOf(
            NotificationKind.ITEM_ADDED,
            NotificationKind.PROGRESS_UPDATED,
            NotificationKind.PROGRESS_CLEARED,
            NotificationKind.COMPLETED,
            NotificationKind.RATED,
            NotificationKind.RATING_CLEARED,
            NotificationKind.ANSWERED,
            NotificationKind.ANSWER_CLEARED,
            NotificationKind.LIKED,
            NotificationKind.LIKE_REMOVED,
            NotificationKind.SKIPPED,
            NotificationKind.SKIPPED_UNDONE,
        ),
        "Meetings" to listOf(
            NotificationKind.MEETING_SCHEDULED,
            NotificationKind.MEETING_CHANGED,
            NotificationKind.MEETING_CANCELLED,
        ),
        "Membership" to listOf(NotificationKind.MEMBER_JOINED),
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Notification preferences") },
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
            if (repository.isLoadingPreferences && repository.preferencesError == null) {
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
                    item(key = "prefs-header-$title") {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                    items(kinds, key = { "pref-${it.name}" }) { kind ->
                        NotificationPreferenceRow(
                            kind = kind,
                            enabled = kind in repository.preferences.enabledKinds,
                            saving = repository.isSavingPreferences,
                            onToggle = { checked ->
                                repository.setNotificationKindEnabled(kind, checked)
                            },
                        )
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
            .fillMaxWidth()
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
            onCheckedChange = onToggle,
            enabled = !saving,
        )
    }
}
