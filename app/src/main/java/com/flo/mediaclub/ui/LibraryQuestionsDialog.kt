package com.flo.mediaclub.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.domain.Question
import com.flo.mediaclub.domain.Questions

/**
 * Questions popup for an item card: the built-in default question first plus
 * applicable custom questions only, with no rating or like fields.
 */
@Composable
internal fun LibraryQuestionsDialog(
    questions: List<Question>,
    existingAnswers: Map<String, String>,
    onDismiss: () -> Unit,
    onSave: (Map<String, String?>, (Result<Unit>) -> Unit) -> Unit,
) {
    var answerTexts by remember {
        mutableStateOf(
            questions.associate { question ->
                question.id to existingAnswers[question.id].orEmpty()
            },
        )
    }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("Questions") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Questions are optional; answers can be changed or cleared at any time.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                questions.forEach { question ->
                    Column(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = question.prompt,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        OutlinedTextField(
                            value = answerTexts[question.id].orEmpty(),
                            onValueChange = { input ->
                                answerTexts = answerTexts + (question.id to input)
                                error = null
                            },
                            label = { Text("Answer (optional)") },
                            enabled = !saving,
                            minLines = 2,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                error?.let { message ->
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
                enabled = !saving,
                onClick = {
                    if (saving) return@TextButton
                    val (changed, message) = libraryChangedAnswers(
                        questions = questions,
                        answerTexts = answerTexts,
                        existingAnswers = existingAnswers,
                    )
                    if (message != null || changed == null) {
                        error = message ?: "Answers are invalid."
                        return@TextButton
                    }
                    saving = true
                    error = null
                    onSave(changed) { result ->
                        saving = false
                        result.onFailure { failure ->
                            error = failure.message ?: "Could not save answers."
                        }
                    }
                },
            ) {
                Text(if (saving) "Saving..." else "Save")
            }
        },
        dismissButton = {
            TextButton(enabled = !saving, onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

/** Returns only answers whose trimmed value differs from the saved answer. */
private fun libraryChangedAnswers(
    questions: List<Question>,
    answerTexts: Map<String, String>,
    existingAnswers: Map<String, String>,
): Pair<Map<String, String?>?, String?> {
    val changed = mutableMapOf<String, String?>()
    for (question in questions) {
        val normalized = try {
            Questions.normalizeAnswer(answerTexts[question.id].orEmpty())
        } catch (e: IllegalArgumentException) {
            return null to (e.message ?: "Answer is too long.")
        }
        val existing = existingAnswers[question.id]?.trim()?.takeIf { it.isNotEmpty() }
        if (normalized != existing) changed[question.id] = normalized
    }
    return changed to null
}
