package com.flo.mediaclub.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.R
import com.flo.mediaclub.data.ClubNotification
import com.flo.mediaclub.data.NotificationsRepository
import com.flo.mediaclub.ui.components.MediaClubCard
import com.flo.mediaclub.ui.components.MediaClubPillButton
import com.flo.mediaclub.ui.components.MediaClubTag

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationsScreen(
    repository: NotificationsRepository,
    onBack: () -> Unit,
    onOpenPreferences: (() -> Unit)? = null,
) {
    LaunchedEffect(Unit) {
        repository.refresh()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Notifications",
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
                    if (onOpenPreferences != null) {
                        IconButton(onClick = onOpenPreferences) {
                            Icon(
                                imageVector = ImageVector.vectorResource(R.drawable.settings),
                                contentDescription = "Notification preferences",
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
            when {
                repository.isLoading && repository.notifications.isEmpty() -> {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                }
                repository.notifications.isEmpty() -> {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = repository.errorMessage ?: "No notifications yet.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (repository.errorMessage != null) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                        if (repository.errorMessage != null) {
                            TextButton(onClick = { repository.refresh() }) {
                                Text("Retry")
                            }
                        }
                    }
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (repository.unreadCount > 0) {
                            item(key = "mark-all-read") {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                ) {
                                    MediaClubPillButton(
                                        label = "Mark all read",
                                        onClick = { repository.markAllRead() },
                                    )
                                }
                            }
                        }
                        repository.errorMessage?.let { message ->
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
                                    TextButton(onClick = { repository.refresh() }) {
                                        Text("Retry")
                                    }
                                }
                            }
                        }
                        items(repository.notifications, key = { it.id }) { notification ->
                            NotificationCard(
                                notification = notification,
                                onClick = {
                                    if (!notification.read) repository.markRead(notification.id)
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NotificationCard(
    notification: ClubNotification,
    onClick: () -> Unit,
) {
    val unread = !notification.read
    val scheme = MaterialTheme.colorScheme
    MediaClubCard(
        onClick = onClick,
        containerColor = if (unread) scheme.primaryContainer else null,
        contentColor = if (unread) scheme.onPrimaryContainer else null,
        borderColor = if (unread) scheme.primary.copy(alpha = 0.5f) else null,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (unread) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .background(scheme.primary, CircleShape),
                )
            }
            MediaClubTag(text = notificationKindLabel(notification.kind))
            Text(
                text = formatNotificationTime(notification.createdAt),
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
        }
        Text(
            text = notification.message(),
            style = MaterialTheme.typography.bodyMedium,
            color = if (unread) scheme.onPrimaryContainer else scheme.onSurface,
        )
        formatNotificationMeetingTime(notification)?.let { meetingText ->
            Text(
                text = "Meeting: $meetingText",
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
            )
        }
    }
}
