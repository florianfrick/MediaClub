package com.flo.mediaclub.stylelab

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flo.mediaclub.R

internal data class SampleItem(
    val kind: String,
    val title: String,
    val creator: String,
    val meta: String,
    val progressLabel: String,
    val progress: Float,
    val rating: String?,
    val liked: Boolean,
    val note: String? = null,
)

internal data class SampleMember(
    val name: String,
    val progressLabel: String,
    val progress: Float,
    val liked: Boolean,
    val rating: String?,
    val selected: Boolean = false,
)

internal val sampleItems = listOf(
    SampleItem(
        kind = "BOOK",
        title = "The Left Hand of Darkness",
        creator = "Ursula K. Le Guin",
        meta = "1969 · 304 pages · 20 chapters",
        progressLabel = "50%",
        progress = 0.5f,
        rating = "8.5",
        liked = true,
        note = "Meeting linked · Thu",
    ),
    SampleItem(
        kind = "MOVIE",
        title = "Dune: Part Two",
        creator = "Denis Villeneuve",
        meta = "2024 · 2h 46m",
        progressLabel = "Watched",
        progress = 1f,
        rating = "9.0",
        liked = false,
    ),
    SampleItem(
        kind = "TV",
        title = "Andor",
        creator = "Tony Gilroy",
        meta = "Season 2 · S2 E4 of 12",
        progressLabel = "33%",
        progress = 0.33f,
        rating = null,
        liked = true,
        note = "2 members watching",
    ),
    SampleItem(
        kind = "BOOK",
        title = "Piranesi",
        creator = "Susanna Clarke",
        meta = "2020 · 272 pages · 44 chapters",
        progressLabel = "Completed",
        progress = 1f,
        rating = "9.5",
        liked = true,
    ),
)

internal val sampleMembers = listOf(
    SampleMember("You", "328 / 528 pages", 0.62f, true, "8.5", selected = true),
    SampleMember("Maya", "100%", 1f, true, "9.0"),
    SampleMember("Sam", "Intending to skip", 0f, false, null),
    SampleMember("Alex", "25%", 0.25f, false, "7.5"),
)

internal fun coverColors(profile: StyleProfile, index: Int): List<Color> {
    val palettes = if (!profile.darkTheme) {
        listOf(
            listOf(Color(0xFF3F5F53), Color(0xFF243A32)),
            listOf(Color(0xFF9E3B2C), Color(0xFF5C1F16)),
            listOf(Color(0xFF8B5E24), Color(0xFF4D3210)),
            listOf(Color(0xFF394A63), Color(0xFF1F2B3D)),
        )
    } else {
        listOf(
            listOf(Color(0xFF244F41), Color(0xFF0C241D)),
            listOf(Color(0xFF8F3326), Color(0xFF3B110B)),
            listOf(Color(0xFF5C3151), Color(0xFF1E0E1B)),
            listOf(Color(0xFF314A67), Color(0xFF111D2D)),
        )
    }
    return palettes[index % palettes.size]
}

internal fun coverMonogram(title: String): String {
    val ignored = setOf("the", "a", "an", "of", "and", "to")
    val words = title.split(" ")
        .map { word -> word.trim { !it.isLetterOrDigit() } }
        .filter { it.isNotEmpty() }
    val significant = words.filterNot { it.lowercase() in ignored }.ifEmpty { words }
    return when {
        significant.isEmpty() -> "?"
        significant.size == 1 -> significant[0].take(1).uppercase()
        else -> (significant[0].take(1) + significant[1].take(1)).uppercase()
    }
}

@Composable
internal fun CoverArt(
    title: String,
    colors: List<Color>,
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.medium,
    compact: Boolean = false,
    large: Boolean = false,
) {
    Box(
        modifier = modifier
            .clip(shape)
            .background(Brush.linearGradient(colors)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .width(if (compact) 3.dp else 6.dp)
                .background(Color.Black.copy(alpha = 0.18f)),
        )
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(if (compact) 4.dp else 7.dp)
                .size(if (compact) 8.dp else 14.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.26f)),
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(if (compact) 4.dp else 8.dp),
            verticalArrangement = Arrangement.Bottom,
        ) {
            Text(
                text = if (large) title else coverMonogram(title),
                style = when {
                    large -> MaterialTheme.typography.titleLarge
                    compact -> MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        lineHeight = 12.sp,
                    )
                    else -> MaterialTheme.typography.titleLarge
                },
                color = Color.White,
                maxLines = if (large) 3 else 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun ProtoTopBar(
    title: String,
    modifier: Modifier = Modifier,
    showBack: Boolean = true,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val scheme = MaterialTheme.colorScheme
    Surface(color = scheme.background, contentColor = scheme.onBackground, modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = if (showBack) 4.dp else 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (showBack) {
                IconButton(onClick = {}) {
                    Icon(
                        imageVector = ImageVector.vectorResource(R.drawable.arrow_back),
                        contentDescription = "Back",
                    )
                }
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            trailing()
        }
    }
}

@Composable
internal fun StyleCard(
    modifier: Modifier = Modifier,
    contentPadding: Dp = 14.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = scheme.surface,
        contentColor = scheme.onSurface,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        border = BorderStroke(1.dp, scheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content,
        )
    }
}

@Composable
internal fun FilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(50)
    Box(
        modifier = modifier
            .clip(shape)
            .background(if (selected) scheme.primary else scheme.surfaceContainerHigh)
            .border(
                width = 1.dp,
                color = if (selected) scheme.primary else scheme.outlineVariant,
                shape = shape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) scheme.onPrimary else scheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun HeartButton(
    liked: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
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
        liked && dark -> scheme.primary
        liked -> scheme.primary.copy(alpha = 0.5f)
        else -> scheme.outlineVariant
    }
    val iconTint = when {
        liked && dark -> scheme.onPrimary
        liked -> scheme.primary
        else -> scheme.onSurfaceVariant
    }
    Box(
        modifier = modifier
            .size(36.dp)
            .clip(shape)
            .background(background)
            .border(
                width = 1.dp,
                color = borderColor,
                shape = shape,
            )
            .clickable(onClick = onToggle),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = ImageVector.vectorResource(
                if (liked) R.drawable.favorite else R.drawable.favorite_border,
            ),
            contentDescription = if (liked) "Unlike" else "Like",
            tint = iconTint,
            modifier = Modifier.size(19.dp),
        )
    }
}

@Composable
internal fun RatingBadge(
    rating: String?,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = scheme.surfaceContainerHigh,
        contentColor = scheme.onSurface,
        border = BorderStroke(1.dp, scheme.outlineVariant),
    ) {
        Text(
            text = rating?.let { "★ $it" } ?: "★ —",
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
        )
    }
}

@Composable
internal fun ThinProgressBar(
    progress: Float,
    modifier: Modifier = Modifier,
    height: Dp = 6.dp,
    color: Color = MaterialTheme.colorScheme.primary,
) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(50))
            .background(scheme.surfaceContainerHighest),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(progress.coerceIn(0f, 1f))
                .fillMaxHeight()
                .background(color),
        )
    }
}

@Composable
internal fun ProgressActionCluster(
    progressLabel: String,
    progress: Float,
    liked: Boolean,
    onToggleLiked: () -> Unit,
    rating: String?,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = progressLabel,
                style = MaterialTheme.typography.labelLarge,
                color = scheme.primary,
                modifier = Modifier.weight(1f),
            )
            HeartButton(liked = liked, onToggle = onToggleLiked)
            RatingBadge(rating = rating)
        }
        ThinProgressBar(progress = progress, height = 5.dp)
    }
}

@Composable
internal fun MemberProgressRow(
    member: SampleMember,
    modifier: Modifier = Modifier,
) {
    val profile = LocalStyleProfile.current
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (member.selected) scheme.surfaceVariant else scheme.surfaceContainer)
            .border(
                width = if (member.selected) 1.dp else 0.5.dp,
                color = if (member.selected) scheme.primary else scheme.outlineVariant,
                shape = shape,
            ),
    ) {
        if (member.progress > 0f && !profile.darkTheme) {
            Box(
                modifier = Modifier
                    .matchParentSize(),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(member.progress.coerceIn(0f, 1f))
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
                text = member.name,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = member.progressLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSurfaceVariant,
                )
                member.rating?.let {
                    Text(
                        text = "★ $it",
                        style = MaterialTheme.typography.labelMedium,
                        color = scheme.onSurface,
                    )
                }
                if (member.liked) {
                    Icon(
                        imageVector = ImageVector.vectorResource(R.drawable.favorite),
                        contentDescription = null,
                        tint = scheme.primary,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
        if (member.progress > 0f && profile.darkTheme) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth(member.progress.coerceIn(0f, 1f))
                    .height(3.dp)
                    .background(scheme.primary),
            )
        }
    }
}
