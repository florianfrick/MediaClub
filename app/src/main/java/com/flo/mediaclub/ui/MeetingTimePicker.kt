package com.flo.mediaclub.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.ui.components.MediaClubPillButton
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

internal val MEETING_TIME_12H: DateTimeFormatter =
    DateTimeFormatter.ofPattern("h:mm a", Locale.US)

/**
 * Compact 12-hour time picker with hour, minute, and AM/PM controls sized to
 * fit inside an alert dialog without clipping the AM/PM toggle.
 */
@Composable
internal fun ItemMeetingTimePickerDialog(
    initialTime: LocalTime,
    onDismiss: () -> Unit,
    onConfirm: (LocalTime) -> Unit,
) {
    val initialHour = (initialTime.hour % 12).let { if (it == 0) 12 else it }
    var hourText by remember { mutableStateOf(initialHour.toString()) }
    var minuteText by remember {
        mutableStateOf(initialTime.minute.toString().padStart(2, '0'))
    }
    var isPm by remember { mutableStateOf(initialTime.hour >= 12) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Select time") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Hour",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedTextField(
                            value = hourText,
                            onValueChange = { input ->
                                hourText = input.filter { ch -> ch.isDigit() }.take(2)
                                error = null
                            },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(
                                textAlign = TextAlign.Center,
                            ),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.width(58.dp),
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Minute",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedTextField(
                            value = minuteText,
                            onValueChange = { input ->
                                minuteText = input.filter { ch -> ch.isDigit() }.take(2)
                                error = null
                            },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(
                                textAlign = TextAlign.Center,
                            ),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.width(58.dp),
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Period",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        MediaClubPillButton(
                            label = if (isPm) "PM" else "AM",
                            centered = true,
                            onClick = {
                                isPm = !isPm
                                error = null
                            },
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
                onClick = {
                    val hour = hourText.toIntOrNull()
                    val minute = minuteText.toIntOrNull()
                    error = when {
                        hour == null || hour !in 1..12 -> "Enter an hour from 1 to 12."
                        minute == null || minute !in 0..59 -> "Enter minutes from 0 to 59."
                        else -> null
                    }
                    if (error == null && hour != null && minute != null) {
                        val hour24 = (hour % 12) + if (isPm) 12 else 0
                        onConfirm(LocalTime.of(hour24, minute))
                    }
                },
            ) {
                Text("OK")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}
