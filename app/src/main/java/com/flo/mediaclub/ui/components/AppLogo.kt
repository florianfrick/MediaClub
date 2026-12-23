package com.flo.mediaclub.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.R

/**
 * Brand mark shown inside the app. The drawable reference stays generic
 * (`ic_app_logo`) so the mark can be swapped without changing call sites.
 */
@Composable
fun AppLogo(
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
) {
    val shape = CircleShape
    Image(
        painter = painterResource(R.drawable.ic_app_logo),
        contentDescription = contentDescription,
        modifier = modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
    )
}
