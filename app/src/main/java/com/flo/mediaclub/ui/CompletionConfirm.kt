package com.flo.mediaclub.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.isFull

/** True when clearing the current completion would also delete rating, like, or answers. */
internal fun Participation.hasCompletionDataToClear(): Boolean =
    completed && (rating != null || liked || answers.isNotEmpty())

/** True when applying [progress] would clear an existing completion. */
internal fun Participation.wouldClearCompletion(progress: Progress): Boolean =
    completed && (progress is Progress.Untracked || !progress.isFull)

@Composable
internal fun ClearCompletionDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    title: String = "Clear completion?",
    message: String = "This also removes your rating, like, and answers to questions for this item.",
    confirmLabel: String = "Clear completion",
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}
