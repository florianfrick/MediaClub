package com.flo.mediaclub.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.auth.AuthUiState

@Composable
fun SignInScreen(
    state: AuthUiState,
    onSignIn: () -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Media Club",
                style = MaterialTheme.typography.headlineMedium,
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
                    Button(onClick = onSignIn) {
                        Text("Try again")
                    }
                }
                else -> {
                    Button(onClick = onSignIn) {
                        Text("Sign in")
                    }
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
