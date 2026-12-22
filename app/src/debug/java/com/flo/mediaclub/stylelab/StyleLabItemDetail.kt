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
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.R
import kotlin.math.roundToInt

private enum class ProgressControl(val label: String) {
    BUTTON("Card button"),
    TAP("Tap + pencil"),
}

private enum class DetailDialog {
    CONFIRM_LIKE,
    CONFIRM_RATE,
    RATING,
    PROGRESS,
    CLEAR_COMPLETION,
}

private const val ITEM_DESCRIPTION =
    "Set on the desert planet Arrakis, Dune is the story of Paul Atreides, a brilliant and gifted young man born into a great destiny beyond his understanding. He must travel to the most dangerous planet in the universe to ensure the future of his family and his people. As malevolent forces explode into conflict over the planet's exclusive supply of the most precious substance in the universe, only those who can conquer their own fear will survive."

private val ratingOptions = listOf("6.0", "7.5", "8.5", "9.0", "9.5", "10.0")

@Composable
internal fun ItemDetailLabPrototype() {
    val profile = LocalStyleProfile.current
    val scheme = MaterialTheme.colorScheme
    var progressControl by rememberSaveable { mutableStateOf(ProgressControl.BUTTON) }
    var progress by rememberSaveable { mutableFloatStateOf(0.62f) }
    var progressBeforeCompletion by rememberSaveable { mutableFloatStateOf(0.62f) }
    var completed by rememberSaveable { mutableStateOf(false) }
    var liked by rememberSaveable { mutableStateOf(false) }
    var rating by rememberSaveable { mutableStateOf<String?>(null) }
    var skipped by rememberSaveable { mutableStateOf(false) }
    var hidden by rememberSaveable { mutableStateOf(false) }
    var descriptionExpanded by rememberSaveable { mutableStateOf(false) }
    var rsvp by rememberSaveable { mutableStateOf<String?>("Yes") }
    var dialog by remember { mutableStateOf<DetailDialog?>(null) }
    var selectedRating by rememberSaveable { mutableStateOf<String?>(null) }
    var draftProgress by rememberSaveable { mutableFloatStateOf(progress) }
    var menuExpanded by remember { mutableStateOf(false) }

    fun completeItem(completeLiked: Boolean = false, completeRating: String? = rating) {
        if (!completed) progressBeforeCompletion = progress
        completed = true
        progress = 1f
        skipped = false
        if (completeLiked) liked = true
        if (completeRating != null) rating = completeRating
    }

    fun resetToInProgress() {
        completed = false
        progress = 0.62f
        liked = false
        rating = null
        skipped = false
    }

    fun revertCompletion() {
        completed = false
        progress = progressBeforeCompletion.coerceIn(0f, 0.99f)
        liked = false
        rating = null
        skipped = false
    }

    fun requestMarkInProgress() {
        if (rating != null || liked) {
            dialog = DetailDialog.CLEAR_COMPLETION
        } else {
            revertCompletion()
        }
    }

    fun openProgressDialog() {
        draftProgress = if (completed) 1f else progress
        dialog = DetailDialog.PROGRESS
    }

    fun openRatingAction() {
        if (completed) {
            dialog = DetailDialog.RATING
        } else {
            selectedRating = null
            dialog = DetailDialog.CONFIRM_RATE
        }
    }

    fun openHeartAction() {
        if (completed) {
            liked = !liked
        } else {
            dialog = DetailDialog.CONFIRM_LIKE
        }
    }

    val progressLabel = when {
        completed -> "Completed"
        skipped -> "Intending to skip"
        else -> "${(progress * 100).roundToInt()}%"
    }
    val progressDetail = when {
        completed -> "528 / 528 pages"
        skipped -> "328 / 528 pages"
        else -> "${(progress * 528).roundToInt()} / 528 pages"
    }
    val progressFraction = if (completed) 1f else progress

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(scheme.background),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            ProtoTopBar(
                title = "Dune",
                trailing = {
                    IconButton(onClick = {}) {
                        Icon(
                            imageVector = ImageVector.vectorResource(R.drawable.event),
                            contentDescription = "Add meeting",
                        )
                    }
                    Box {
                        TextButton(onClick = { menuExpanded = true }) {
                            Text("Edit")
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                        ) {
                            if (!completed) {
                                DropdownMenuItem(
                                    text = { Text("Completed before joining") },
                                    onClick = {
                                        completeItem()
                                        menuExpanded = false
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (hidden) "Mark as ongoing" else "Hide from Ongoing",
                                    )
                                },
                                onClick = {
                                    hidden = !hidden
                                    menuExpanded = false
                                },
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(if (skipped) "Undo skip" else "Intending to skip")
                                },
                                enabled = !completed,
                                onClick = {
                                    skipped = !skipped
                                    menuExpanded = false
                                },
                            )
                        }
                    }
                },
            )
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
                        text = "Item detail",
                        style = MaterialTheme.typography.headlineMedium,
                    )
                    Text(
                        text = "Progress and completion live in the progress card; Questions sit under heart and rating; Add meeting lives in the top bar.",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                    Text(
                        text = "Progress trigger",
                        style = MaterialTheme.typography.labelMedium,
                        color = scheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ProgressControl.entries.forEach { option ->
                            FilterPill(
                                label = option.label,
                                selected = progressControl == option,
                                onClick = { progressControl = option },
                            )
                        }
                    }
                    Text(
                        text = if (progressControl == ProgressControl.BUTTON) {
                            "Progress and completion live in the progress card: an explicit Update progress button plus a reversible completion toggle, so neither hides in a menu."
                        } else {
                            "Tapping the percentage opens Update progress, with a small pencil as a discoverability cue; the card keeps only the completion toggle."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Item state",
                            style = MaterialTheme.typography.labelMedium,
                            color = scheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        FilterPill(
                            label = "In progress",
                            selected = !completed,
                            onClick = { resetToInProgress() },
                        )
                        FilterPill(
                            label = "Completed",
                            selected = completed,
                            onClick = { completeItem() },
                        )
                    }
                    Text(
                        text = "Tap the progress area, heart, rating, Questions, or the completion toggle. Edit still holds Completed before joining, hide, and skip.",
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.primary,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    CoverArt(
                        title = "Dune",
                        colors = coverColors(profile, 0),
                        modifier = Modifier.size(width = 96.dp, height = 140.dp),
                        large = true,
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "Dune",
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        Text(
                            text = "Frank Herbert",
                            style = MaterialTheme.typography.bodyLarge,
                            color = scheme.onSurfaceVariant,
                        )
                        Text(
                            text = "1965 · 528 pages · 11 chapters",
                            style = MaterialTheme.typography.labelMedium,
                            color = scheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf("Sci-fi", "Classic", "Adventure").forEach { genre ->
                                GenreTag(text = genre)
                            }
                        }
                        if (completed) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(scheme.tertiary),
                                )
                                Text(
                                    text = "Questions need answers",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = scheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (hidden) {
                            Text(
                                text = "Hidden from your Ongoing view",
                                style = MaterialTheme.typography.labelSmall,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                StyleCard(contentPadding = 14.dp) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { openProgressDialog() }
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                            verticalArrangement = Arrangement.spacedBy(1.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Text(
                                    text = progressLabel,
                                    style = MaterialTheme.typography.titleLarge,
                                    color = scheme.primary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                if (progressControl == ProgressControl.TAP) {
                                    Icon(
                                        imageVector = ImageVector.vectorResource(R.drawable.edit),
                                        contentDescription = "Update progress",
                                        tint = scheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                            Text(
                                text = progressDetail,
                                style = MaterialTheme.typography.labelSmall,
                                color = scheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Column(
                            horizontalAlignment = Alignment.End,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                DetailHeartButton(
                                    liked = liked && completed,
                                    guarded = false,
                                    onClick = { openHeartAction() },
                                )
                                DetailRatingBadge(
                                    rating = if (completed) rating else null,
                                    muted = if (completed) rating == null else false,
                                    onClick = { openRatingAction() },
                                )
                            }
                            DetailActionPill(
                                label = "Questions",
                                iconRes = null,
                                onClick = {},
                            )
                        }
                    }
                    ThinProgressBar(
                        progress = progressFraction,
                        height = 5.dp,
                    )
                    val completionLabel = if (completed) "Mark in progress" else "Mark complete"
                    val completionIcon = if (completed) null else R.drawable.check
                    if (progressControl == ProgressControl.BUTTON) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            DetailActionPill(
                                label = "Update progress",
                                iconRes = R.drawable.book,
                                primary = true,
                                onClick = { openProgressDialog() },
                                modifier = Modifier.weight(1f),
                            )
                            DetailActionPill(
                                label = completionLabel,
                                iconRes = completionIcon,
                                onClick = {
                                    if (completed) requestMarkInProgress() else completeItem()
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    } else {
                        DetailActionPill(
                            label = completionLabel,
                            iconRes = completionIcon,
                            onClick = {
                                if (completed) requestMarkInProgress() else completeItem()
                            },
                            modifier = Modifier.fillMaxWidth(),
                            centered = true,
                        )
                    }
                }

                StyleCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Description",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = { descriptionExpanded = !descriptionExpanded },
                        ) {
                            Text(if (descriptionExpanded) "Show less" else "Show more")
                        }
                    }
                    Text(
                        text = ITEM_DESCRIPTION,
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant,
                        maxLines = if (descriptionExpanded) Int.MAX_VALUE else 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Members",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "4 sharing",
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                    sampleMembers.forEachIndexed { index, member ->
                        if (index == 0) {
                            LabMemberRow(
                                name = member.name,
                                status = when {
                                    completed -> "Completed"
                                    skipped -> "Intending to skip"
                                    else -> "${(progress * 528).roundToInt()} / 528 pages"
                                },
                                rating = if (completed) rating else null,
                                liked = completed && liked,
                                selected = true,
                                progress = progressFraction,
                            )
                        } else {
                            LabMemberRow(
                                name = member.name,
                                status = member.progressLabel,
                                rating = member.rating,
                                liked = member.liked,
                                selected = member.selected,
                                progress = member.progress,
                            )
                        }
                    }
                }

                StyleCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier
                                .clip(MaterialTheme.shapes.medium)
                                .background(
                                    if (profile.darkTheme) {
                                        scheme.secondaryContainer
                                    } else {
                                        scheme.primaryContainer
                                    },
                                )
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            val dateColor = if (profile.darkTheme) {
                                scheme.onSecondaryContainer
                            } else {
                                scheme.onPrimaryContainer
                            }
                            Text(
                                text = "JAN",
                                style = MaterialTheme.typography.labelSmall,
                                color = dateColor,
                            )
                            Text(
                                text = "08",
                                style = MaterialTheme.typography.titleLarge,
                                color = dateColor,
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Mid-month check-in",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = "Thu, 7:30 PM · Linked to Dune",
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Coming?",
                            style = MaterialTheme.typography.labelMedium,
                            color = scheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        listOf("Yes", "No").forEach { option ->
                            FilterPill(
                                label = option,
                                selected = rsvp == option,
                                onClick = { rsvp = if (rsvp == option) null else option },
                            )
                        }
                    }
                }

                StyleCard(contentPadding = 12.dp) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Recent activity",
                            style = MaterialTheme.typography.labelMedium,
                            color = scheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "Maya finished Dune · 2d",
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurface,
                        )
                    }
                }

                StyleCard {
                    Text(
                        text = "What this tests",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    listOf(
                        "No FAB: Add meeting sits in the top bar; progress and completion live inside the progress card.",
                        "Progress, heart, rating, and Questions reuse the Ongoing footer cluster; Questions sit under heart and rating.",
                        "Completion is reversible: Mark complete becomes Mark in progress, with confirmation before clearing rating, like, or answers.",
                        "Incomplete heart/rating use the same Confirm-first single-dialog flow.",
                        "Description is collapsed to two lines by default with Show more.",
                        "Members, linked meeting RSVP, and activity keep their existing data.",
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
        }
    }

    when (dialog) {
        DetailDialog.CONFIRM_LIKE -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Complete to like?") },
            text = {
                Text(
                    text = "Liking \"Dune\" marks it complete. It is currently at ${(progress * 100).roundToInt()}%.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        completeItem(completeLiked = true)
                        dialog = null
                    },
                ) {
                    Text("Complete & like")
                }
            },
            dismissButton = {
                TextButton(onClick = { dialog = null }) {
                    Text("Cancel")
                }
            },
        )
        DetailDialog.CONFIRM_RATE -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Complete & rate") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "\"Dune\" is at ${(progress * 100).roundToInt()}%. Choose a rating to mark it complete.",
                    )
                    ratingOptions.chunked(3).forEach { rowOptions ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            rowOptions.forEach { option ->
                                FilterPill(
                                    label = option,
                                    selected = selectedRating == option,
                                    onClick = { selectedRating = option },
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = selectedRating != null,
                    onClick = {
                        completeItem(completeRating = selectedRating)
                        dialog = null
                    },
                ) {
                    Text("Complete & rate")
                }
            },
            dismissButton = {
                TextButton(onClick = { dialog = null }) {
                    Text("Cancel")
                }
            },
        )
        DetailDialog.RATING -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Rate Dune") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Current rating: ${rating?.let { "★ $it" } ?: "none"}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant,
                    )
                    ratingOptions.chunked(3).forEach { rowOptions ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            rowOptions.forEach { option ->
                                FilterPill(
                                    label = option,
                                    selected = rating == option,
                                    onClick = { rating = option },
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
                        rating = null
                        dialog = null
                    },
                ) {
                    Text("Clear rating")
                }
            },
        )
        DetailDialog.PROGRESS -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Update progress") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Dune · ${(draftProgress.coerceIn(0f, 1f) * 528).roundToInt()} / 528 pages (${(draftProgress.coerceIn(0f, 1f) * 100).roundToInt()}%)",
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant,
                    )
                    Slider(
                        value = draftProgress.coerceIn(0f, 1f),
                        onValueChange = { draftProgress = it },
                        valueRange = 0f..1f,
                    )
                    Text(
                        text = "Saving below 100% clears completion and its rating, like, and answers in the real app.",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val next = draftProgress.coerceIn(0f, 1f)
                        if (next >= 1f) {
                            if (!completed) progressBeforeCompletion = progress
                            completed = true
                            skipped = false
                        } else {
                            completed = false
                            liked = false
                            rating = null
                        }
                        progress = next
                        dialog = null
                    },
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { dialog = null }) {
                    Text("Cancel")
                }
            },
        )
        DetailDialog.CLEAR_COMPLETION -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Clear completion?") },
            text = {
                Text(
                    text = "Marking \"Dune\" as in progress starts a new read from " +
                        "${(progressBeforeCompletion.coerceIn(0f, 0.99f) * 100).roundToInt()}% " +
                        "and clears your rating, like, and answers.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        revertCompletion()
                        dialog = null
                    },
                ) {
                    Text("Clear completion")
                }
            },
            dismissButton = {
                TextButton(onClick = { dialog = null }) {
                    Text("Cancel")
                }
            },
        )
        null -> Unit
    }
}

@Composable
private fun DetailActionPill(
    label: String,
    iconRes: Int?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    centered: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(50)
    Row(
        modifier = modifier
            .clip(shape)
            .background(if (primary) scheme.primary else scheme.surfaceContainerHigh)
            .border(
                width = 1.dp,
                color = if (primary) scheme.primary else scheme.outlineVariant,
                shape = shape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (centered) {
            Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)
        } else {
            Arrangement.spacedBy(6.dp)
        },
    ) {
        iconRes?.let { icon ->
            Icon(
                imageVector = ImageVector.vectorResource(icon),
                contentDescription = null,
                tint = if (primary) scheme.onPrimary else scheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (primary) scheme.onPrimary else scheme.onSurface,
        )
    }
}

@Composable
private fun GenreTag(text: String) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(50),
        color = scheme.surfaceContainerHigh,
        contentColor = scheme.onSurfaceVariant,
        border = BorderStroke(1.dp, scheme.outlineVariant),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun DetailHeartButton(
    liked: Boolean,
    guarded: Boolean,
    onClick: () -> Unit,
) {
    val dark = LocalStyleProfile.current.darkTheme
    val scheme = MaterialTheme.colorScheme
    val shape = CircleShape
    val background = when {
        liked && dark -> scheme.primary
        liked -> scheme.primaryContainer
        else -> scheme.surfaceContainerHigh
    }
    val borderColor = when {
        liked -> if (dark) scheme.primary else scheme.primary.copy(alpha = 0.5f)
        else -> scheme.outlineVariant
    }
    val iconTint = when {
        liked && dark -> scheme.onPrimary
        liked -> scheme.primary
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
                    if (liked) R.drawable.favorite else R.drawable.favorite_border,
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
private fun DetailRatingBadge(
    rating: String?,
    muted: Boolean,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(50)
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
                text = rating?.let { "★ $it" } ?: "★ —",
                style = MaterialTheme.typography.labelLarge,
                color = if (muted) {
                    scheme.onSurfaceVariant.copy(alpha = 0.6f)
                } else {
                    scheme.onSurface
                },
                maxLines = 1,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
            )
        }
    }
}

@Composable
private fun LabMemberRow(
    name: String,
    status: String,
    rating: String?,
    liked: Boolean,
    selected: Boolean,
    progress: Float,
) {
    val profile = LocalStyleProfile.current
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) scheme.surfaceVariant else scheme.surfaceContainer)
            .border(
                width = if (selected) 1.dp else 0.5.dp,
                color = if (selected) scheme.primary else scheme.outlineVariant,
                shape = shape,
            ),
    ) {
        if (progress > 0f && !profile.darkTheme) {
            Box(
                modifier = Modifier
                    .matchParentSize(),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress.coerceIn(0f, 1f))
                        .fillMaxHeight()
                        .background(scheme.primary.copy(alpha = 0.22f)),
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = name,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = status,
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSurfaceVariant,
                )
                rating?.let {
                    Text(
                        text = "★ $it",
                        style = MaterialTheme.typography.labelMedium,
                        color = scheme.onSurface,
                    )
                }
                if (liked) {
                    Icon(
                        imageVector = ImageVector.vectorResource(R.drawable.favorite),
                        contentDescription = null,
                        tint = scheme.primary,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
        if (progress > 0f && profile.darkTheme) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth(progress.coerceIn(0f, 1f))
                    .height(3.dp)
                    .background(scheme.primary),
            )
        }
    }
}
