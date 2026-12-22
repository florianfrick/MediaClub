package com.flo.mediaclub.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.R

/**
 * Calendar-with-plus icon whose plus uses the leading theme accent (brick red
 * in light mode, sage green in dark mode) while the calendar matches the
 * surrounding icon color.
 */
@Composable
internal fun CalendarAddOnIcon(
    contentDescription: String?,
    modifier: Modifier = Modifier,
) {
    val accent = MaterialTheme.colorScheme.primary
    Box(modifier = modifier.size(24.dp)) {
        Icon(
            painter = painterResource(R.drawable.calendar_add_on),
            contentDescription = contentDescription,
            modifier = Modifier.matchParentSize(),
        )
        Icon(
            painter = painterResource(R.drawable.calendar_add_on_plus),
            contentDescription = null,
            tint = accent,
            modifier = Modifier.matchParentSize(),
        )
    }
}

/** Calendar-with-pencil icon with the pencil using the leading theme accent. */
@Composable
internal fun CalendarEditIcon(
    contentDescription: String?,
    modifier: Modifier = Modifier,
) {
    val accent = MaterialTheme.colorScheme.primary
    Box(modifier = modifier.size(24.dp)) {
        Icon(
            painter = painterResource(R.drawable.edit_calendar),
            contentDescription = contentDescription,
            modifier = Modifier.matchParentSize(),
        )
        Icon(
            painter = painterResource(R.drawable.edit_calendar_pencil),
            contentDescription = null,
            tint = accent,
            modifier = Modifier.matchParentSize(),
        )
    }
}
