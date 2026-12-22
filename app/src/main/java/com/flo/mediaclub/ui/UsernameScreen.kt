package com.flo.mediaclub.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.R
import com.flo.mediaclub.domain.UsernameResult
import com.flo.mediaclub.domain.Usernames
import com.flo.mediaclub.ui.components.MediaClubCard
import com.flo.mediaclub.ui.components.MediaClubPillButton
import kotlinx.coroutines.launch

/**
 * Shown after the first sign-in (Google, Apple, or email) until the member
 * picks a username, which is saved as the Cognito `preferred_username` alias.
 */
@Composable
fun UsernameScreen(
    onSubmit: suspend (String) -> Result<Unit>,
    onSignOut: (() -> Unit)? = null,
) {
    var input by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp)
            .imePadding(),
        contentAlignment = Alignment.Center,
    ) {
        if (onSignOut != null) {
            IconButton(
                onClick = onSignOut,
                enabled = !saving,
                modifier = Modifier.align(Alignment.TopEnd),
            ) {
                Icon(
                    imageVector = ImageVector.vectorResource(R.drawable.logout),
                    contentDescription = "Sign out",
                )
            }
        }
        MediaClubCard(
            modifier = Modifier.widthIn(max = 420.dp),
            contentPadding = 20.dp,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Choose a username",
                    style = MaterialTheme.typography.headlineMedium,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = "Club members will see this name. If you use email and password, " +
                        "you can sign in with it next time.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                OutlinedTextField(
                    value = input,
                    onValueChange = {
                        input = it
                        error = null
                    },
                    label = { Text("Username") },
                    singleLine = true,
                    enabled = !saving,
                    isError = error != null,
                    supportingText = error?.let { message -> { Text(message) } },
                    modifier = Modifier.fillMaxWidth(),
                )
                MediaClubPillButton(
                    label = if (saving) "Saving..." else "Continue",
                    primary = true,
                    centered = true,
                    fillWidth = true,
                    enabled = !saving && input.isNotBlank(),
                    onClick = {
                        when (val validation = Usernames.validate(input)) {
                            is UsernameResult.Invalid -> error = validation.message
                            is UsernameResult.Valid -> {
                                saving = true
                                error = null
                                scope.launch {
                                    onSubmit(validation.username).onFailure { failure ->
                                        error = failure.message
                                            ?: "Could not save your username. Try again."
                                    }
                                    saving = false
                                }
                            }
                        }
                    },
                )
            }
        }
    }
}
