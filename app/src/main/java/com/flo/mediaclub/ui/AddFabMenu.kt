package com.flo.mediaclub.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.R
import androidx.annotation.DrawableRes

/**
 * Expandable add menu shared by the club screens: the main FAB keeps the add
 * icon and reveals "Add book", optionally "Add movie/TV", and "Add meeting"
 * actions above it.
 */
@Composable
internal fun AddFabMenu(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onAddBook: () -> Unit,
    onAddMeeting: () -> Unit,
    modifier: Modifier = Modifier,
    onAddMedia: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ExtendedFloatingActionButton(
                    onClick = {
                        onExpandedChange(false)
                        onAddBook()
                    },
                    icon = {
                        Icon(
                            imageVector = ImageVector.vectorResource(R.drawable.book),
                            contentDescription = null,
                        )
                    },
                    text = { Text("Add book") },
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                if (onAddMedia != null) {
                    ExtendedFloatingActionButton(
                        onClick = {
                            onExpandedChange(false)
                            onAddMedia()
                        },
                        icon = {
                            Icon(
                                imageVector = ImageVector.vectorResource(R.drawable.movie),
                                contentDescription = null,
                            )
                        },
                        text = { Text("Add movie/TV") },
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
                ExtendedFloatingActionButton(
                    onClick = {
                        onExpandedChange(false)
                        onAddMeeting()
                    },
                    icon = {
                        Icon(
                            imageVector = ImageVector.vectorResource(R.drawable.event),
                            contentDescription = null,
                        )
                    },
                    text = { Text("Add meeting") },
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
        }
        FloatingActionButton(onClick = { onExpandedChange(!expanded) }) {
            Icon(
                imageVector = ImageVector.vectorResource(R.drawable.add),
                contentDescription = "Add",
            )
        }
    }
}

/**
 * Item detail edit menu: the main FAB shows the edit icon and reveals the
 * caller's own actions (progress, meeting, completion, mark as ongoing, skip) above it.
 */
@Composable
internal fun EditFabMenu(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onUpdateProgress: () -> Unit,
    onAddMeeting: () -> Unit,
    onMarkComplete: (() -> Unit)?,
    onMarkCompletedBeforeJoining: (() -> Unit)? = null,
    onToggleHidden: (() -> Unit)?,
    hidden: Boolean,
    onToggleSkipped: (() -> Unit)?,
    skipped: Boolean,
    modifier: Modifier = Modifier,
    @DrawableRes progressIconRes: Int = R.drawable.book,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                EditFabAction(
                    iconRes = progressIconRes,
                    label = "Update progress",
                    onClick = {
                        onExpandedChange(false)
                        onUpdateProgress()
                    },
                )
                EditFabAction(
                    iconRes = R.drawable.event,
                    label = "Add meeting",
                    onClick = {
                        onExpandedChange(false)
                        onAddMeeting()
                    },
                )
                if (onMarkComplete != null) {
                    EditFabAction(
                        iconRes = R.drawable.check,
                        label = "Mark complete",
                        onClick = {
                            onExpandedChange(false)
                            onMarkComplete()
                        },
                    )
                }
                if (onMarkCompletedBeforeJoining != null) {
                    EditFabAction(
                        iconRes = R.drawable.check,
                        label = "Completed before joining",
                        onClick = {
                            onExpandedChange(false)
                            onMarkCompletedBeforeJoining()
                        },
                    )
                }
                if (hidden && onToggleHidden != null) {
                    EditFabAction(
                        iconRes = R.drawable.visibility,
                        label = "Mark as ongoing",
                        onClick = {
                            onExpandedChange(false)
                            onToggleHidden()
                        },
                    )
                }
                if (onToggleSkipped != null) {
                    EditFabAction(
                        iconRes = R.drawable.skip_next,
                        label = if (skipped) "Undo skip" else "Intending to skip",
                        onClick = {
                            onExpandedChange(false)
                            onToggleSkipped()
                        },
                    )
                }
            }
        }
        FloatingActionButton(onClick = { onExpandedChange(!expanded) }) {
            Icon(
                imageVector = ImageVector.vectorResource(R.drawable.edit),
                contentDescription = "Edit",
            )
        }
    }
}

@Composable
private fun EditFabAction(
    @DrawableRes iconRes: Int,
    label: String,
    onClick: () -> Unit,
) {
    ExtendedFloatingActionButton(
        onClick = onClick,
        icon = {
            Icon(
                imageVector = ImageVector.vectorResource(iconRes),
                contentDescription = null,
            )
        },
        text = { Text(label) },
        containerColor = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    )
}
