package com.flo.mediaclub.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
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
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.R
import com.flo.mediaclub.data.DataScope
import com.flo.mediaclub.data.PersonalLibraryRepository
import com.flo.mediaclub.ui.components.AppLogo
import com.flo.mediaclub.ui.components.MediaClubCard
import com.flo.mediaclub.ui.components.MediaClubPillButton
import com.flo.mediaclub.ui.theme.MediaClubTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeSettingsScreen(
    onBack: () -> Unit,
    onSignOut: (() -> Unit)? = null,
    onOpenNotificationPreferences: (() -> Unit)? = null,
    darkMode: Boolean = isSystemInDarkTheme(),
    onDarkModeChange: ((Boolean) -> Unit)? = null,
    personalLibrary: PersonalLibraryRepository? = null,
) {
    var pendingScope by remember { mutableStateOf<DataScope?>(null) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        AppLogo(modifier = Modifier.size(28.dp))
                        Text("Settings")
                    }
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
                        SignOutIconButton(onSignOut = onSignOut)
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            MediaClubCard(
                toggleState = darkMode,
                onToggle = onDarkModeChange,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = "Dark mode",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = "Use the Carbon Forest dark theme",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = darkMode,
                        onCheckedChange = null,
                        enabled = onDarkModeChange != null,
                    )
                }
            }
            MediaClubCard(onClick = onOpenNotificationPreferences) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = ImageVector.vectorResource(R.drawable.inbox),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = "Notifications",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = "Choose which club activity notifies you",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Icon(
                        imageVector = ImageVector.vectorResource(R.drawable.arrow_forward),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            MediaClubCard {
                Text(
                    text = "Personal library data",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = "Clear your items from clubs while keeping your personal library, or permanently delete all personal library data.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val hasItems = personalLibrary?.items?.isNotEmpty() == true
                MediaClubPillButton(
                    label = "Clear from clubs",
                    centered = true,
                    fillWidth = true,
                    enabled = hasItems,
                    onClick = {
                        if (personalLibrary != null) pendingScope = DataScope.CLUB
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                MediaClubPillButton(
                    label = "Delete all",
                    centered = true,
                    fillWidth = true,
                    contentColor = MaterialTheme.colorScheme.error,
                    enabled = hasItems,
                    onClick = {
                        if (personalLibrary != null) pendingScope = DataScope.PERSONAL
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            TmdbAttribution(modifier = Modifier.fillMaxWidth())
        }
    }

    val scope = pendingScope
    if (scope != null && personalLibrary != null) {
        AlertDialog(
            onDismissRequest = { pendingScope = null },
            title = {
                Text(
                    if (scope == DataScope.CLUB) {
                        "Clear everything from clubs?"
                    } else {
                        "Delete all my data?"
                    },
                )
            },
            text = {
                Text(
                    if (scope == DataScope.CLUB) {
                        "Hide all of your items from every club. Your personal library is kept."
                    } else {
                        "Permanently delete every item, rating and completion date. This cannot be undone."
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingScope = null
                        personalLibrary.clearAll(scope)
                    },
                ) {
                    Text("Confirm")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingScope = null }) { Text("Cancel") }
            },
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun HomeSettingsPreview() {
    MediaClubTheme {
        HomeSettingsScreen(
            onBack = {},
            onOpenNotificationPreferences = {},
            darkMode = false,
            onDarkModeChange = {},
        )
    }
}
