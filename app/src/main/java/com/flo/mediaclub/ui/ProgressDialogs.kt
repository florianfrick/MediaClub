package com.flo.mediaclub.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.R
import com.flo.mediaclub.data.ClubBook
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import kotlin.math.roundToInt

@Composable
internal fun ItemProgressDialog(
    book: ClubBook,
    participation: Participation,
    onDismiss: () -> Unit,
    onSave: (Progress) -> Unit,
) {
    when (book.mediaType) {
        MediaType.BOOK -> ProgressDialog(book, participation, onDismiss, onSave)
        MediaType.MOVIE -> MovieProgressDialog(participation, onDismiss, onSave)
        MediaType.TV -> TvProgressDialog(book, participation, onDismiss, onSave)
    }
}

@Composable
private fun MovieProgressDialog(
    participation: Participation,
    onDismiss: () -> Unit,
    onSave: (Progress) -> Unit,
) {
    val existing = participation.progress as? Progress.Tracked
    var watched by remember { mutableStateOf(existing?.let { it.current >= 1 } ?: true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Update progress") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Movies are watched or unwatched.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MethodOption(
                        label = "Watched",
                        selected = watched,
                        onSelect = { watched = true },
                    )
                    MethodOption(
                        label = "Unwatched",
                        selected = !watched,
                        onSelect = { watched = false },
                    )
                }
                if (participation.completed && !watched) {
                    Text(
                        text = "Saving Unwatched clears this completion along with your rating, like, and answers to questions.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(
                        Progress.Tracked(
                            method = ProgressMethod.WATCHED,
                            current = if (watched) 1 else 0,
                            total = 1,
                        ),
                    )
                },
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun TvProgressDialog(
    book: ClubBook,
    participation: Participation,
    onDismiss: () -> Unit,
    onSave: (Progress) -> Unit,
) {
    val existing = participation.progress as? Progress.SeasonEpisode
    val metadataCounts = book.defaultSeasonEpisodeCounts()
    val templateCounts = existing?.seasonEpisodeCounts ?: metadataCounts
    var seasonCounts by remember { mutableStateOf(existing?.seasonEpisodeCounts ?: metadataCounts) }
    var currentSeason by remember { mutableStateOf(existing?.currentSeason ?: 0) }
    var currentEpisode by remember { mutableStateOf(existing?.currentEpisode ?: 0) }
    var showTotalEditor by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val episodeTotal = seasonCounts?.sum()?.takeIf { it > 0 }
    val sliderPosition = seasonCounts?.let { counts ->
        tvSliderPosition(counts, currentSeason, currentEpisode)
    }
    val completedEpisodes = seasonCounts?.let { counts ->
        if (currentSeason == 0) {
            0
        } else if (currentSeason in 1..counts.size) {
            counts.take(currentSeason - 1).sum() + currentEpisode
        } else {
            0
        }
    } ?: 0
    val currentLabel = if (currentSeason == 0) {
        "0 episodes"
    } else {
        val episodeUnit = if (completedEpisodes == 1) "episode" else "episodes"
        "S${currentSeason} E$currentEpisode · $completedEpisodes $episodeUnit"
    }
    val totalLabel = seasonCounts?.let { counts ->
        val seasons = counts.size
        val episodes = counts.sum()
        val seasonUnit = if (seasons == 1) "season" else "seasons"
        val episodeUnit = if (episodes == 1) "episode" else "episodes"
        "Total $seasons $seasonUnit · $episodes $episodeUnit"
    } ?: "No total"

    fun applySliderValue(nextValue: Int) {
        val counts = seasonCounts ?: return
        val next = nextValue.coerceIn(0, counts.sum())
        error = null
        if (next == 0) {
            currentSeason = 0
            currentEpisode = 0
            return
        }
        var remaining = next
        for ((index, count) in counts.withIndex()) {
            if (remaining <= count) {
                currentSeason = index + 1
                currentEpisode = remaining
                return
            }
            remaining -= count
        }
        currentSeason = counts.size
        currentEpisode = counts.last()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Update progress") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = currentLabel,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                ProgressSlider(
                    value = sliderPosition ?: 0,
                    max = episodeTotal ?: 1,
                    enabled = episodeTotal != null,
                    onChange = { applySliderValue(it) },
                )
                TotalRow(
                    totalLabel = totalLabel,
                    onEditTotal = { showTotalEditor = true },
                )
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
                    val counts = seasonCounts
                    if (counts == null || episodeTotal == null) {
                        error = "Enter a total for seasons and episodes."
                        showTotalEditor = true
                    } else {
                        val next = runCatching {
                            Progress.SeasonEpisode(currentSeason, currentEpisode, counts)
                        }.getOrNull()
                        if (next == null) {
                            error = "Enter a valid season and episode."
                        } else {
                            error = null
                            onSave(next)
                        }
                    }
                },
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )

    if (showTotalEditor) {
        TvTotalDialog(
            totalSeasons = seasonCounts?.size,
            totalEpisodes = seasonCounts?.sum(),
            templateCounts = templateCounts,
            onDismiss = { showTotalEditor = false },
            onApply = { nextCounts ->
                seasonCounts = nextCounts
                val nextSeason = when {
                    currentSeason == 0 -> 0
                    currentSeason > nextCounts.size -> nextCounts.size
                    else -> currentSeason
                }
                currentSeason = nextSeason
                currentEpisode = when {
                    nextSeason == 0 -> 0
                    currentEpisode in 1..nextCounts[nextSeason - 1] -> currentEpisode
                    else -> nextCounts[nextSeason - 1]
                }
                error = null
                showTotalEditor = false
            },
        )
    }
}

@Composable
private fun ProgressDialog(
    book: ClubBook,
    participation: Participation,
    onDismiss: () -> Unit,
    onSave: (Progress) -> Unit,
) {
    val existing = participation.progress as? Progress.Tracked
    var draft by remember { mutableStateOf(BookProgressDraft.initial(book, existing)) }
    var methodMenuExpanded by remember { mutableStateOf(false) }
    var showTotalEditor by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val method = draft.method
    val total = draft.total

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Update progress") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = formatBookProgressValue(method, draft.current),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                ProgressSlider(
                    value = draft.current,
                    max = total ?: 1,
                    enabled = total != null,
                    onChange = {
                        draft = draft.withCurrent(it)
                        error = null
                    },
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = total?.let {
                            "Total ${formatBookProgressValue(method, it)}"
                        } ?: "No total",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Box {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(role = Role.Button) { methodMenuExpanded = true }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = methodLabel(method),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = "▾",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        DropdownMenu(
                            expanded = methodMenuExpanded,
                            onDismissRequest = { methodMenuExpanded = false },
                        ) {
                            listOf(
                                ProgressMethod.PAGES,
                                ProgressMethod.CHAPTERS,
                                ProgressMethod.AUDIO_POSITION,
                            ).forEach { option ->
                                DropdownMenuItem(
                                    text = { Text(methodLabel(option)) },
                                    onClick = {
                                        methodMenuExpanded = false
                                        showTotalEditor = false
                                        draft = draft.withMethod(option)
                                        error = null
                                    },
                                )
                            }
                        }
                    }
                    IconButton(
                        onClick = { showTotalEditor = true },
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            imageVector = ImageVector.vectorResource(R.drawable.edit),
                            contentDescription = "Edit total",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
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
                    val progress = draft.toProgress()
                    if (progress == null) {
                        error = "Enter a total for ${unitLabel(method)}."
                        showTotalEditor = true
                    } else {
                        error = null
                        onSave(progress)
                    }
                },
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )

    if (showTotalEditor) {
        when (method) {
            ProgressMethod.AUDIO_POSITION -> AudioTotalDialog(
                totalMinutes = total,
                onDismiss = { showTotalEditor = false },
                onApply = { value ->
                    draft = draft.withTotal(value)
                    error = null
                    showTotalEditor = false
                },
            )
            else -> CountTotalDialog(
                method = method,
                total = total,
                onDismiss = { showTotalEditor = false },
                onApply = { value ->
                    draft = draft.withTotal(value)
                    error = null
                    showTotalEditor = false
                },
            )
        }
    }
}

@Composable
private fun TotalRow(
    totalLabel: String,
    onEditTotal: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = totalLabel,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        IconButton(
            onClick = onEditTotal,
            modifier = Modifier.size(40.dp),
        ) {
            Icon(
                imageVector = ImageVector.vectorResource(R.drawable.edit),
                contentDescription = "Edit total",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun CountTotalDialog(
    method: ProgressMethod,
    total: Int?,
    onDismiss: () -> Unit,
    onApply: (Int) -> Unit,
) {
    val unit = if (method == ProgressMethod.PAGES) "pages" else "chapters"
    val singular = if (method == ProgressMethod.PAGES) "page" else "chapter"
    var text by remember { mutableStateOf(total?.toString().orEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Total $unit") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Enter the total number of $unit.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { input ->
                        text = input.filter { ch -> ch.isDigit() }
                        error = null
                    },
                    label = { Text("Total $unit") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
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
                    val value = text.toIntOrNull()
                    error = when {
                        value == null -> "Enter a total number of $unit."
                        value <= 0 -> "Total $singular count must be positive."
                        else -> null
                    }
                    if (error == null && value != null) onApply(value)
                },
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun AudioTotalDialog(
    totalMinutes: Int?,
    onDismiss: () -> Unit,
    onApply: (Int) -> Unit,
) {
    var hoursText by remember {
        mutableStateOf(totalMinutes?.let { (it / 60).toString() }.orEmpty())
    }
    var minutesText by remember {
        mutableStateOf(totalMinutes?.let { (it % 60).toString() }.orEmpty())
    }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Total audio length") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Enter the total duration of the audiobook.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                AudioHoursMinutesFields(
                    hoursText = hoursText,
                    onHoursChange = {
                        hoursText = it
                        error = null
                    },
                    minutesText = minutesText,
                    onMinutesChange = {
                        minutesText = it
                        error = null
                    },
                )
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
                    val seconds = parseAudioFields(hoursText, minutesText)
                    error = when {
                        seconds == null -> "Enter valid hours and minutes (minutes 0-59)."
                        seconds <= 0 -> "Total audio length must be positive."
                        else -> null
                    }
                    if (error == null && seconds != null) onApply(seconds / 60)
                },
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun TvTotalDialog(
    totalSeasons: Int?,
    totalEpisodes: Int?,
    templateCounts: List<Int>?,
    onDismiss: () -> Unit,
    onApply: (List<Int>) -> Unit,
) {
    var seasonsText by remember { mutableStateOf(totalSeasons?.toString().orEmpty()) }
    var episodesText by remember { mutableStateOf(totalEpisodes?.toString().orEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Total seasons & episodes") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Enter how many seasons and episodes the show has.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = seasonsText,
                    onValueChange = { input ->
                        seasonsText = input.filter { ch -> ch.isDigit() }
                        error = null
                    },
                    label = { Text("Total seasons") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = episodesText,
                    onValueChange = { input ->
                        episodesText = input.filter { ch -> ch.isDigit() }
                        error = null
                    },
                    label = { Text("Total episodes") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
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
                    val seasons = seasonsText.toIntOrNull()
                    val episodes = episodesText.toIntOrNull()
                    val counts = when {
                        seasons == null -> {
                            error = "Enter a total number of seasons."
                            null
                        }
                        seasons <= 0 -> {
                            error = "Total seasons must be positive."
                            null
                        }
                        episodes == null -> {
                            error = "Enter a total number of episodes."
                            null
                        }
                        episodes < seasons -> {
                            error = "Total episodes must be at least the number of seasons."
                            null
                        }
                        else -> {
                            error = null
                            runCatching {
                                Progress.SeasonEpisode.countsFor(seasons, episodes, templateCounts)
                            }.getOrNull().also { result ->
                                if (result == null) error = "Could not build season totals."
                            }
                        }
                    }
                    if (counts != null) onApply(counts)
                },
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProgressSlider(
    value: Int,
    max: Int,
    enabled: Boolean = true,
    onChange: (Int) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val safeMax = max.coerceAtLeast(1)
    val coerced = value.coerceIn(0, safeMax)
    val percent = (coerced.toDouble() * 100.0 / safeMax).roundToInt()
    val interactionSource = remember { MutableInteractionSource() }
    val isDragging by interactionSource.collectIsDraggedAsState()
    val colors = SliderDefaults.colors(
        thumbColor = scheme.primary,
        activeTrackColor = scheme.primary,
        inactiveTrackColor = scheme.surfaceContainerHighest,
        activeTickColor = scheme.onPrimary,
        inactiveTickColor = scheme.outlineVariant,
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
    ) {
        Slider(
            value = coerced.toFloat(),
            onValueChange = { next ->
                if (enabled) onChange(next.roundToInt().coerceIn(0, safeMax))
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = enabled,
            valueRange = 0f..safeMax.toFloat(),
            colors = colors,
            interactionSource = interactionSource,
            thumb = {
                Box(
                    modifier = Modifier.size(width = 4.dp, height = 44.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    SliderDefaults.Thumb(
                        interactionSource = interactionSource,
                        colors = colors,
                        enabled = enabled,
                    )
                    if (isDragging) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .offset(y = (-18).dp)
                                .wrapContentSize(Alignment.Center, unbounded = true),
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(scheme.inverseSurface)
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    text = "$percent%",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = scheme.inverseOnSurface,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            },
        )
    }
}

@Composable
private fun AudioHoursMinutesFields(
    hoursText: String,
    onHoursChange: (String) -> Unit,
    minutesText: String,
    onMinutesChange: (String) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = hoursText,
            onValueChange = { onHoursChange(it.filter { ch -> ch.isDigit() }) },
            label = { Text("Hours") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.weight(1f),
        )
        OutlinedTextField(
            value = minutesText,
            onValueChange = { onMinutesChange(it.filter { ch -> ch.isDigit() }) },
            label = { Text("Minutes") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.weight(1f),
        )
    }
}

private fun parseAudioFields(hoursText: String, minutesText: String): Int? {
    val hours = hoursText.toIntOrNull() ?: return null
    val minutes = minutesText.toIntOrNull() ?: return null
    if (minutes !in 0..59) return null
    return runCatching { audioSeconds(hours, minutes) }.getOrNull()
}

private fun tvSliderPosition(
    counts: List<Int>,
    currentSeason: Int,
    currentEpisode: Int,
): Int? = when {
    currentSeason == 0 -> if (currentEpisode == 0) 0 else null
    currentSeason !in 1..counts.size -> null
    currentEpisode !in 1..counts[currentSeason - 1] -> null
    else -> counts.take(currentSeason - 1).sum() + currentEpisode
}

@Composable
private fun MethodOption(
    label: String,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clickable(role = Role.RadioButton, onClick = onSelect)
            .padding(end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.RadioButton(selected = selected, onClick = null)
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
