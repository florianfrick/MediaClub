package com.flo.mediaclub.stylelab

import android.app.Activity
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

internal enum class LabScreen(val label: String) {
    ONGOING("Club Activity"),
    LIBRARY("Library"),
    ITEM("Item detail"),
    MEETINGS("Meetings"),
    FOUNDATIONS("Foundations"),
}

/**
 * Debug-only visual direction lab. Launch explicitly:
 *
 * `adb shell am start -W -n com.flo.mediaclub/.stylelab.StyleLabActivity`
 *
 * Optional extras for screenshots:
 * `-e direction FOREST -e screen ITEM -e dark true`.
 * `direction` accepts `FOREST` / `BRICK` (and `CARBON` for `FOREST`).
 */
class StyleLabActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val initialDirection = parseDirection(intent.getStringExtra("direction"))
            ?: StyleDirection.EDITORIAL_FOREST
        val initialScreen = intent.getStringExtra("screen")
            ?.let { raw -> LabScreen.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } }
            ?: LabScreen.ONGOING
        val initialDark = intent.getBooleanExtra("dark", false) ||
            intent.getStringExtra("dark")?.equals("true", ignoreCase = true) == true
        setContent {
            StyleLab(initialDirection, initialScreen, initialDark)
        }
    }
}

private fun parseDirection(raw: String?): StyleDirection? {
    val normalized = raw?.trim()?.replace('-', '_')?.uppercase() ?: return null
    return when (normalized) {
        "FOREST", "GREEN", "CARBON", "CARBON_FOREST", "A" -> StyleDirection.EDITORIAL_FOREST
        "BRICK", "RED", "CARBON_BRICK", "B" -> StyleDirection.EDITORIAL_BRICK
        else -> StyleDirection.entries.firstOrNull { it.name == normalized }
    }
}

@Composable
internal fun StyleLab(
    initialDirection: StyleDirection,
    initialScreen: LabScreen,
    initialDark: Boolean,
) {
    var direction by rememberSaveable { mutableStateOf(initialDirection) }
    var screen by rememberSaveable { mutableStateOf(initialScreen) }
    var darkTheme by rememberSaveable { mutableStateOf(initialDark) }
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    StyleLabTheme(direction = direction, darkTheme = darkTheme) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                LabHeader(
                    direction = direction,
                    onDirectionChange = { direction = it },
                    screen = screen,
                    onScreenChange = { screen = it },
                    darkTheme = darkTheme,
                    onToggleDarkTheme = { darkTheme = !darkTheme },
                )
                Box(modifier = Modifier.weight(1f)) {
                    when (screen) {
                        LabScreen.ONGOING -> OngoingLabPrototype()
                        LabScreen.LIBRARY -> LibraryPrototype()
                        LabScreen.ITEM -> ItemDetailLabPrototype()
                        LabScreen.MEETINGS -> MeetingsPrototype()
                        LabScreen.FOUNDATIONS -> FoundationsPrototype()
                    }
                }
            }
        }
    }
}

@Composable
private fun LabHeader(
    direction: StyleDirection,
    onDirectionChange: (StyleDirection) -> Unit,
    screen: LabScreen,
    onScreenChange: (LabScreen) -> Unit,
    darkTheme: Boolean,
    onToggleDarkTheme: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(color = scheme.surfaceContainer, contentColor = scheme.onSurface) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, top = 10.dp, end = 16.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Style Lab",
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Text(
                        text = direction.tagline,
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                TextButton(onClick = onToggleDarkTheme) {
                    Text(if (darkTheme) "Light" else "Dark")
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StyleDirection.entries.forEach { candidate ->
                    LabChip(
                        label = candidate.label,
                        selected = candidate == direction,
                        onClick = { onDirectionChange(candidate) },
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LabScreen.entries.forEach { candidate ->
                    LabChip(
                        label = candidate.label,
                        selected = candidate == screen,
                        onClick = { onScreenChange(candidate) },
                    )
                }
            }
        }
    }
    HorizontalDivider(color = scheme.outlineVariant)
}

@Composable
private fun LabChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(50)
    Box(
        modifier = Modifier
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
