package com.flo.mediaclub.stylelab

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.R

private enum class OngoingCardLayout(val label: String) {
    FOOTER("Footer cluster"),
    RIGHT_RAIL("Right rail"),
}

private enum class OngoingSafety(val label: String) {
    GUARDED("Guarded"),
    CONFIRM("Confirm first"),
}

private enum class SafetyIntent { LIKE, RATING }

private data class OngoingLabItem(
    val id: String,
    val kind: String,
    val title: String,
    val creator: String,
    val meta: String,
    val progress: Float,
    val progressLabel: String,
    val progressDetail: String,
    val completed: Boolean,
    val liked: Boolean,
    val rating: String?,
    val note: String? = null,
)

private sealed interface OngoingLabDialog {
    data class Guarded(val itemId: String, val intent: SafetyIntent) : OngoingLabDialog
    data class Confirm(
        val itemId: String,
        val intent: SafetyIntent,
        val selectedRating: String? = null,
    ) : OngoingLabDialog
    data class Progress(val itemId: String) : OngoingLabDialog
    data class Rating(val itemId: String) : OngoingLabDialog
}

private val initialOngoingItems = listOf(
    OngoingLabItem(
        id = "left-hand",
        kind = "BOOK",
        title = "The Left Hand of Darkness",
        creator = "Ursula K. Le Guin",
        meta = "1969 · 328 pages",
        progress = 0.5f,
        progressLabel = "50%",
        progressDetail = "164 / 328 pages",
        completed = false,
        liked = false,
        rating = null,
        note = "Meeting linked · Thu",
    ),
    OngoingLabItem(
        id = "piranesi",
        kind = "BOOK",
        title = "Piranesi",
        creator = "Susanna Clarke",
        meta = "2020 · 272 pages",
        progress = 1f,
        progressLabel = "Completed",
        progressDetail = "272 / 272 pages",
        completed = true,
        liked = true,
        rating = "9.0",
    ),
    OngoingLabItem(
        id = "andor",
        kind = "TV",
        title = "Andor",
        creator = "Tony Gilroy",
        meta = "Season 2 · 12 episodes",
        progress = 0.33f,
        progressLabel = "S2E4",
        progressDetail = "Season 2 · episode 4",
        completed = false,
        liked = false,
        rating = null,
        note = "2 members watching",
    ),
    OngoingLabItem(
        id = "dune-two",
        kind = "MOVIE",
        title = "Dune: Part Two",
        creator = "Denis Villeneuve",
        meta = "2024 · 2h 46m",
        progress = 1f,
        progressLabel = "Watched",
        progressDetail = "Watched",
        completed = true,
        liked = true,
        rating = "9.0",
    ),
    OngoingLabItem(
        id = "arrival",
        kind = "MOVIE",
        title = "Arrival",
        creator = "Denis Villeneuve",
        meta = "2016 · 1h 56m",
        progress = 0f,
        progressLabel = "Unwatched",
        progressDetail = "Not watched yet",
        completed = false,
        liked = false,
        rating = null,
    ),
)

@Composable
internal fun OngoingLabPrototype() {
    val scheme = MaterialTheme.colorScheme
    val profile = LocalStyleProfile.current
    var layout by rememberSaveable { mutableStateOf(OngoingCardLayout.FOOTER) }
    var safety by rememberSaveable { mutableStateOf(OngoingSafety.CONFIRM) }
    var items by remember { mutableStateOf(initialOngoingItems) }
    var dialog by remember { mutableStateOf<OngoingLabDialog?>(null) }

    fun updateItem(id: String, transform: (OngoingLabItem) -> OngoingLabItem) {
        items = items.map { item -> if (item.id == id) transform(item) else item }
    }

    fun completeItem(item: OngoingLabItem): OngoingLabItem {
        val label = if (item.kind == "MOVIE") "Watched" else "Completed"
        val detail = when (item.kind) {
            "MOVIE" -> "Watched"
            "TV" -> "All episodes watched"
            else -> "Read to the end"
        }
        return item.copy(
            completed = true,
            progress = 1f,
            progressLabel = label,
            progressDetail = detail,
        )
    }

    val dialogItem = dialog?.let { active ->
        val id = when (active) {
            is OngoingLabDialog.Guarded -> active.itemId
            is OngoingLabDialog.Confirm -> active.itemId
            is OngoingLabDialog.Progress -> active.itemId
            is OngoingLabDialog.Rating -> active.itemId
        }
        items.firstOrNull { it.id == id }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        StyleCard {
            Text(
                text = "Ongoing library",
                style = MaterialTheme.typography.headlineMedium,
            )
            Text(
                text = "${profile.direction.label} · compare card layout and how heart/rating behave on unfinished items.",
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
            )
            Text(
                text = "Card layout",
                style = MaterialTheme.typography.labelMedium,
                color = scheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OngoingCardLayout.entries.forEach { option ->
                    FilterPill(
                        label = option.label,
                        selected = layout == option,
                        onClick = { layout = option },
                    )
                }
            }
            Text(
                text = if (layout == OngoingCardLayout.FOOTER) {
                    "Cover and title on top; progress, heart, and rating grouped in a footer row above the progress bar."
                } else {
                    "Cover and title on the left; progress label, heart, and rating in a right rail; the progress bar spans the card."
                },
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
            )
            Text(
                text = "Unfinished heart / rating",
                style = MaterialTheme.typography.labelMedium,
                color = scheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OngoingSafety.entries.forEach { option ->
                    FilterPill(
                        label = option.label,
                        selected = safety == option,
                        onClick = { safety = option },
                    )
                }
            }
            Text(
                text = if (safety == OngoingSafety.GUARDED) {
                    "Muted heart/rating on unfinished items open a Finish-first dialog; nothing completes from an accidental tap."
                } else {
                    "Heart/rating stay active but ask before completing an unfinished item; rating is chosen in that same dialog."
                },
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
            )
            Text(
                text = "Try tapping heart/rating on The Left Hand of Darkness or Andor, or the eye on Arrival.",
                style = MaterialTheme.typography.labelSmall,
                color = scheme.primary,
            )
        }

        items.forEachIndexed { index, item ->
            OngoingPrototypeCard(
                item = item,
                index = index,
                layout = layout,
                safety = safety,
                onProgressClick = { dialog = OngoingLabDialog.Progress(item.id) },
                onWatchClick = {
                    updateItem(item.id) { current ->
                        if (current.completed) {
                            current.copy(
                                completed = false,
                                progress = 0f,
                                progressLabel = "Unwatched",
                                progressDetail = "Not watched yet",
                                liked = false,
                                rating = null,
                            )
                        } else {
                            completeItem(current)
                        }
                    }
                },
                onHeartClick = {
                    if (item.completed) {
                        updateItem(item.id) { current -> current.copy(liked = !current.liked) }
                    } else {
                        dialog = when (safety) {
                            OngoingSafety.GUARDED -> OngoingLabDialog.Guarded(item.id, SafetyIntent.LIKE)
                            OngoingSafety.CONFIRM -> OngoingLabDialog.Confirm(item.id, SafetyIntent.LIKE)
                        }
                    }
                },
                onRatingClick = {
                    if (item.completed) {
                        dialog = OngoingLabDialog.Rating(item.id)
                    } else {
                        dialog = when (safety) {
                            OngoingSafety.GUARDED -> OngoingLabDialog.Guarded(item.id, SafetyIntent.RATING)
                            OngoingSafety.CONFIRM -> OngoingLabDialog.Confirm(item.id, SafetyIntent.RATING)
                        }
                    }
                },
            )
        }

        StyleCard {
            Text(
                text = "What this tests",
                style = MaterialTheme.typography.titleMedium,
            )
            listOf(
                "Unfinished items never complete from a single heart or rating tap.",
                "Heart sits next to rating on movies too (eye · heart · rating).",
                "Progress stays inline with no inner progress card or outline.",
                "Guard dialog separates 'finish first' from the deliberate complete action.",
                "Confirm mode completes and applies the like after one confirmation; rating is chosen in the same confirm dialog.",
            ).forEach { note ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Box(
                        modifier = Modifier
                            .padding(top = 6.dp)
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(scheme.primary),
                    )
                    Text(
                        text = note,
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    val activeDialog = dialog
    if (activeDialog != null && dialogItem != null) {
        when (val active = activeDialog) {
            is OngoingLabDialog.Guarded -> AlertDialog(
                onDismissRequest = { dialog = null },
                title = {
                    Text(
                        text = if (active.intent == SafetyIntent.LIKE) {
                            "Finish first to like"
                        } else {
                            "Finish first to rate"
                        },
                    )
                },
                text = {
                    Text(
                        text = "\"${dialogItem.title}\" is at ${dialogItem.progressLabel}. Only finished items can be liked or rated.",
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            updateItem(dialogItem.id) { current -> completeItem(current) }
                            dialog = null
                        },
                    ) {
                        Text("Mark complete")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { dialog = null }) {
                        Text("Cancel")
                    }
                },
            )
            is OngoingLabDialog.Confirm -> AlertDialog(
                onDismissRequest = { dialog = null },
                title = {
                    Text(
                        text = if (active.intent == SafetyIntent.LIKE) {
                            "Complete to like?"
                        } else {
                            "Complete & rate"
                        },
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = if (active.intent == SafetyIntent.LIKE) {
                                "Liking \"${dialogItem.title}\" marks it complete. It is currently at ${dialogItem.progressLabel}."
                            } else {
                                "\"${dialogItem.title}\" is at ${dialogItem.progressLabel}. Choose a rating to mark it complete."
                            },
                        )
                        if (active.intent == SafetyIntent.RATING) {
                            listOf("6.0", "7.5", "8.5", "9.0", "9.5", "10.0")
                                .chunked(3)
                                .forEach { rowOptions ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        rowOptions.forEach { option ->
                                            FilterPill(
                                                label = option,
                                                selected = active.selectedRating == option,
                                                onClick = {
                                                    dialog = active.copy(selectedRating = option)
                                                },
                                            )
                                        }
                                    }
                                }
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = active.intent == SafetyIntent.LIKE ||
                            active.selectedRating != null,
                        onClick = {
                            updateItem(dialogItem.id) { current ->
                                val completed = completeItem(current)
                                if (active.intent == SafetyIntent.LIKE) {
                                    completed.copy(liked = true)
                                } else {
                                    completed.copy(rating = active.selectedRating)
                                }
                            }
                            dialog = null
                        },
                    ) {
                        Text(
                            if (active.intent == SafetyIntent.LIKE) {
                                "Complete & like"
                            } else {
                                "Complete & rate"
                            },
                        )
                    }
                },
                dismissButton = {
                    TextButton(onClick = { dialog = null }) {
                        Text("Cancel")
                    }
                },
            )
            is OngoingLabDialog.Progress -> AlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text("Update progress") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(dialogItem.title, style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = if (dialogItem.completed) {
                                "Currently complete · ${dialogItem.progressDetail}"
                            } else {
                                "Currently ${dialogItem.progressLabel} · ${dialogItem.progressDetail}"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurfaceVariant,
                        )
                        if (!dialogItem.completed) {
                            Text(
                                text = "In production, tapping progress opens the existing progress dialog; this prototype shortcuts the explicit complete path.",
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                confirmButton = {
                    if (!dialogItem.completed) {
                        TextButton(
                            onClick = {
                                updateItem(dialogItem.id) { current -> completeItem(current) }
                                dialog = null
                            },
                        ) {
                            Text("Mark complete")
                        }
                    } else {
                        TextButton(onClick = { dialog = null }) {
                            Text("Done")
                        }
                    }
                },
                dismissButton = {
                    if (!dialogItem.completed) {
                        TextButton(onClick = { dialog = null }) {
                            Text("Cancel")
                        }
                    }
                },
            )
            is OngoingLabDialog.Rating -> AlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text("Rate ${dialogItem.title}") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Current rating: ${dialogItem.rating?.let { "★ $it" } ?: "none"}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurfaceVariant,
                        )
                        listOf("6.0", "7.5", "8.5", "9.0", "9.5", "10.0")
                            .chunked(3)
                            .forEach { rowOptions ->
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    rowOptions.forEach { option ->
                                        FilterPill(
                                            label = option,
                                            selected = dialogItem.rating == option,
                                            onClick = {
                                                updateItem(dialogItem.id) { current ->
                                                    current.copy(rating = option)
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { dialog = null }) {
                        Text("Done")
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            updateItem(dialogItem.id) { current -> current.copy(rating = null) }
                            dialog = null
                        },
                    ) {
                        Text("Clear rating")
                    }
                },
            )
            else -> Unit
        }
    }
}

@Composable
private fun OngoingPrototypeCard(
    item: OngoingLabItem,
    index: Int,
    layout: OngoingCardLayout,
    safety: OngoingSafety,
    onProgressClick: () -> Unit,
    onWatchClick: () -> Unit,
    onHeartClick: () -> Unit,
    onRatingClick: () -> Unit,
) {
    val profile = LocalStyleProfile.current
    val scheme = MaterialTheme.colorScheme
    val isBook = item.kind == "BOOK"
    val isMovie = item.kind == "MOVIE"
    val guarded = !item.completed && safety == OngoingSafety.GUARDED

    StyleCard {
        when (layout) {
            OngoingCardLayout.FOOTER -> {
                OngoingItemHeader(
                    item = item,
                    coverColors = coverColors(profile, index),
                    coverWidth = if (isBook) 56.dp else 68.dp,
                    coverHeight = if (isBook) 82.dp else 68.dp,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ProgressButton(
                        item = item,
                        onClick = onProgressClick,
                        modifier = Modifier.weight(1f),
                    )
                    OngoingActionCluster(
                        item = item,
                        isMovie = isMovie,
                        guarded = guarded,
                        onWatchClick = onWatchClick,
                        onHeartClick = onHeartClick,
                        onRatingClick = onRatingClick,
                    )
                }
                ThinProgressBar(
                    progress = if (item.completed) 1f else item.progress,
                    height = 5.dp,
                )
            }
            OngoingCardLayout.RIGHT_RAIL -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    CoverArt(
                        title = item.title,
                        colors = coverColors(profile, index),
                        modifier = Modifier.size(
                            width = if (isBook) 52.dp else 64.dp,
                            height = if (isBook) 76.dp else 64.dp,
                        ),
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = item.creator,
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = item.meta,
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        item.note?.let { note ->
                            NoteRow(text = note)
                        }
                    }
                    Column(
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        ProgressButton(
                            item = item,
                            onClick = onProgressClick,
                            compact = true,
                        )
                        OngoingActionCluster(
                            item = item,
                            isMovie = isMovie,
                            guarded = guarded,
                            onWatchClick = onWatchClick,
                            onHeartClick = onHeartClick,
                            onRatingClick = onRatingClick,
                        )
                    }
                }
                ThinProgressBar(
                    progress = if (item.completed) 1f else item.progress,
                    height = 5.dp,
                )
            }
        }
    }
}

@Composable
private fun OngoingItemHeader(
    item: OngoingLabItem,
    coverColors: List<Color>,
    coverWidth: Dp,
    coverHeight: Dp,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        CoverArt(
            title = item.title,
            colors = coverColors,
            modifier = Modifier.size(width = coverWidth, height = coverHeight),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = item.creator,
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = item.meta,
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            item.note?.let { note ->
                NoteRow(text = note)
            }
        }
    }
}

@Composable
private fun NoteRow(text: String) {
    val scheme = MaterialTheme.colorScheme
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(scheme.tertiary),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = scheme.tertiary,
        )
    }
}

@Composable
private fun ProgressButton(
    item: OngoingLabItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        Text(
            text = item.progressLabel,
            style = if (compact) {
                MaterialTheme.typography.titleMedium
            } else {
                MaterialTheme.typography.titleLarge
            },
            color = scheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (!compact) {
            Text(
                text = item.progressDetail,
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun OngoingActionCluster(
    item: OngoingLabItem,
    isMovie: Boolean,
    guarded: Boolean,
    onWatchClick: () -> Unit,
    onHeartClick: () -> Unit,
    onRatingClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (isMovie) {
            WatchToggleButton(
                watched = item.completed,
                onClick = onWatchClick,
            )
        }
        PrototypeHeartButton(
            liked = item.liked,
            guarded = guarded,
            onClick = onHeartClick,
        )
        PrototypeRatingBadge(
            rating = item.rating,
            guarded = guarded,
            onClick = onRatingClick,
        )
    }
}

@Composable
private fun WatchToggleButton(
    watched: Boolean,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = CircleShape
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(shape)
                .background(scheme.surfaceContainerHigh)
                .border(1.dp, scheme.outlineVariant, shape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = ImageVector.vectorResource(
                    if (watched) R.drawable.visibility else R.drawable.visibility_off,
                ),
                contentDescription = if (watched) "Watched" else "Unwatched",
                tint = if (watched) scheme.primary else scheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun PrototypeHeartButton(
    liked: Boolean,
    guarded: Boolean,
    onClick: () -> Unit,
) {
    val dark = LocalStyleProfile.current.darkTheme
    val scheme = MaterialTheme.colorScheme
    val shape = CircleShape
    val effectiveLiked = liked && !guarded
    val background = when {
        effectiveLiked && dark -> scheme.primary
        effectiveLiked -> scheme.primaryContainer
        else -> scheme.surfaceContainerHigh
    }
    val borderColor = when {
        effectiveLiked -> if (dark) scheme.primary else scheme.primary.copy(alpha = 0.5f)
        else -> scheme.outlineVariant
    }
    val iconTint = when {
        effectiveLiked && dark -> scheme.onPrimary
        effectiveLiked -> scheme.primary
        guarded -> scheme.onSurfaceVariant.copy(alpha = 0.42f)
        else -> scheme.onSurfaceVariant
    }
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(shape)
                .background(background)
                .border(1.dp, borderColor, shape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = ImageVector.vectorResource(
                    if (effectiveLiked) R.drawable.favorite else R.drawable.favorite_border,
                ),
                contentDescription = when {
                    guarded -> "Like (finish first)"
                    liked -> "Liked"
                    else -> "Not liked"
                },
                tint = iconTint,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun PrototypeRatingBadge(
    rating: String?,
    guarded: Boolean,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(50)
    val text = rating?.let { "★ $it" } ?: "★ —"
    val contentAlpha = if (guarded) 0.42f else 1f
    Box(
        modifier = Modifier
            .height(44.dp)
            .clip(shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = shape,
            color = scheme.surfaceContainerHigh,
            contentColor = scheme.onSurface,
            border = BorderStroke(1.dp, scheme.outlineVariant),
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                color = if (guarded) {
                    scheme.onSurfaceVariant.copy(alpha = contentAlpha)
                } else {
                    scheme.onSurface
                },
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
            )
        }
    }
}
