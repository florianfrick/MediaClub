package com.flo.mediaclub.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.auth.AuthUiState
import com.flo.mediaclub.ui.components.AppLogo
import com.flo.mediaclub.ui.components.MediaClubCard
import com.flo.mediaclub.ui.components.MediaClubPillButton

@Composable
fun SignInScreen(
    state: AuthUiState,
    onSignIn: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        MediaClubCard(
            modifier = Modifier.widthIn(max = 420.dp),
            contentPadding = 20.dp,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AppLogo(modifier = Modifier.size(72.dp))
                Text(
                    text = "Media Club",
                    style = MaterialTheme.typography.headlineLarge,
                )
                Text(
                    text = "Sign in to see your club library and track your reading.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                when (state) {
                    AuthUiState.SigningIn -> {
                        CircularProgressIndicator()
                        Text(
                            text = "Waiting for sign-in in the browser...",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    is AuthUiState.Error -> {
                        Text(
                            text = state.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center,
                        )
                        MediaClubPillButton(
                            label = "Try again",
                            primary = true,
                            centered = true,
                            fillWidth = true,
                            onClick = onSignIn,
                        )
                    }
                    else -> {
                        MediaClubPillButton(
                            label = "Sign in",
                            primary = true,
                            centered = true,
                            fillWidth = true,
                            onClick = onSignIn,
                        )
                        Text(
                            text = "Use Google, Apple, or email and password in the browser.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}
