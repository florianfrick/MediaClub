package com.flo.mediaclub.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import com.flo.mediaclub.R

/** Top-bar sign-out icon that asks the member to confirm before signing out. */
@Composable
internal fun SignOutIconButton(
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    var showConfirmation by remember { mutableStateOf(false) }
    IconButton(
        onClick = { showConfirmation = true },
        enabled = enabled,
        modifier = modifier,
    ) {
        Icon(
            imageVector = ImageVector.vectorResource(R.drawable.logout),
            contentDescription = "Sign out",
        )
    }
    if (showConfirmation) {
        AlertDialog(
            onDismissRequest = { showConfirmation = false },
            title = { Text("Sign out?") },
            text = { Text("You will need to sign in again to access your clubs.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showConfirmation = false
                        onSignOut()
                    },
                ) {
                    Text("Sign out", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmation = false }) {
                    Text("Cancel")
                }
            },
        )
    }
}
