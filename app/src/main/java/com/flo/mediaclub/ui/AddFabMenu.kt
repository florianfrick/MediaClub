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


