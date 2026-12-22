package com.flo.mediaclub.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SearchBar
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.rememberSearchBarState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.flo.mediaclub.R
import com.flo.mediaclub.data.BookCandidate
import com.flo.mediaclub.ui.components.MediaClubCard
import com.flo.mediaclub.ui.components.MediaClubPillButton

/**
 * Full-screen add-book flow: a Material3 search bar at the top, a scrollable
 * result list, and add once a result is selected. Chapter metadata is filled
 * automatically by the server from provider metadata; an optional manual total
 * chapters override can be entered after selecting a result.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddBookDialog(
    onDismiss: () -> Unit,
    onSearch: (String, (Result<List<BookCandidate>>) -> Unit) -> Unit,
    onAdd: (BookCandidate, Int?, (Result<Unit>) -> Unit) -> Unit,
) {
    val textFieldState = rememberTextFieldState()
    val searchBarState = rememberSearchBarState()
    var results by remember { mutableStateOf<List<BookCandidate>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var hasSearched by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<BookCandidate?>(null) }
    var chapters by remember { mutableStateOf("") }
    var adding by remember { mutableStateOf(false) }
    var addError by remember { mutableStateOf<String?>(null) }
    var addedMessage by remember { mutableStateOf<String?>(null) }
    val requestGate = remember { UiRequestGate() }
    BackHandler { if (!adding) onDismiss() }
    DisposableEffect(requestGate) {
        onDispose { requestGate.close() }
    }

    LaunchedEffect(textFieldState, requestGate) {
        snapshotFlow { textFieldState.text.toString() }
            .collect {
                searchError = null
                addError = null
                addedMessage = null
                selected = null
                chapters = ""
                results = emptyList()
                hasSearched = false
                if (searching) {
                    requestGate.cancel()
                    searching = false
                }
            }
    }

    val runSearch: (String) -> Unit = { raw ->
        val trimmed = raw.trim()
        when {
            searching || adding -> Unit
            trimmed.isEmpty() -> {
                searchError = "Enter a title or author."
            }
            else -> {
                val token = requestGate.begin()
                searching = true
                hasSearched = false
                searchError = null
                addError = null
                addedMessage = null
                selected = null
                chapters = ""
                results = emptyList()
                onSearch(trimmed) { result ->
                    if (!requestGate.isCurrent(token)) return@onSearch
                    searching = false
                    hasSearched = true
                    result.onSuccess { results = it }
                        .onFailure { searchError = it.message ?: "Search failed." }
                }
            }
        }
    }

    Dialog(
        onDismissRequest = { if (!adding) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .imePadding(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 4.dp, top = 4.dp, end = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    IconButton(
                        onClick = { if (!adding) onDismiss() },
                        enabled = !adding,
                    ) {
                        Icon(
                            imageVector = ImageVector.vectorResource(R.drawable.arrow_back),
                            contentDescription = "Close",
                        )
                    }
                    Text(
                        text = "Add a book",
                        style = MaterialTheme.typography.titleLarge,
                    )
                }

                SearchBar(
                    state = searchBarState,
                    inputField = {
                        SearchBarDefaults.InputField(
                            textFieldState = textFieldState,
                            searchBarState = searchBarState,
                            onSearch = { runSearch(textFieldState.text.toString()) },
                            placeholder = { Text("Search books by title or author") },
                            leadingIcon = {
                                Icon(
                                    imageVector = ImageVector.vectorResource(R.drawable.search),
                                    contentDescription = null,
                                )
                            },
                            trailingIcon = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (textFieldState.text.isNotEmpty()) {
                                        IconButton(
                                            onClick = { runSearch(textFieldState.text.toString()) },
                                            enabled = !searching && !adding,
                                        ) {
                                            Icon(
                                                imageVector = ImageVector.vectorResource(R.drawable.search),
                                                contentDescription = "Search",
                                            )
                                        }
                                        IconButton(
                                            onClick = { textFieldState.clearText() },
                                            enabled = !adding,
                                        ) {
                                            Icon(
                                                imageVector = ImageVector.vectorResource(R.drawable.close),
                                                contentDescription = "Clear search",
                                            )
                                        }
                                    }
                                }
                            },
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                )

                if (searching) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp))
                        Text(
                            text = "Searching...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                searchError?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                if (hasSearched && !searching && searchError == null && results.isEmpty()) {
                    Text(
                        text = "No books found.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(results, key = { it.hardcoverId }) { candidate ->
                        val isSelected = selected?.hardcoverId == candidate.hardcoverId
                        MediaClubCard(
                            contentPadding = 10.dp,
                            modifier = Modifier.clickable(enabled = !adding) {
                                if (selected?.hardcoverId != candidate.hardcoverId) {
                                    selected = candidate
                                    chapters = ""
                                }
                                addError = null
                                addedMessage = null
                            },
                            containerColor = if (isSelected) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                null
                            },
                            contentColor = if (isSelected) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                null
                            },
                            borderColor = if (isSelected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                null
                            },
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                BookCover(
                                    coverUrl = candidate.coverUrl,
                                    title = candidate.title,
                                    width = 40.dp,
                                    height = 60.dp,
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = candidate.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val authors = candidate.authors.joinToString(", ")
                                    if (authors.isNotBlank()) {
                                        Text(
                                            text = authors,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    val meta = candidate.metadataLabel()
                                    if (meta.isNotBlank()) {
                                        Text(
                                            text = meta,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                selected?.let { candidate ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Selected: ${candidate.title}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        OutlinedTextField(
                            value = chapters,
                            onValueChange = { input ->
                                chapters = input.filter { ch -> ch.isDigit() }
                                addError = null
                            },
                            label = { Text("Total chapters (optional)") },
                            singleLine = true,
                            enabled = !adding,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        addError?.let { message ->
                            Text(
                                text = message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }

                addError?.takeIf { selected == null }?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }

                addedMessage?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }

                MediaClubPillButton(
                    label = if (adding) "Adding..." else "Add",
                    primary = true,
                    centered = true,
                    fillWidth = true,
                    enabled = selected != null && !adding && !searching,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    onClick = {
                        if (!adding && !searching) {
                            val candidate = selected
                            if (candidate != null) {
                                val totalChapters = chapters.toIntOrNull()
                                if (chapters.isNotEmpty() &&
                                    (totalChapters == null || totalChapters <= 0)
                                ) {
                                    addError = "Total chapters must be a positive number."
                                } else {
                                    val token = requestGate.begin()
                                    adding = true
                                    addError = null
                                    addedMessage = null
                                    onAdd(candidate, totalChapters) { result ->
                                        if (!requestGate.isCurrent(token)) return@onAdd
                                        adding = false
                                        result.onSuccess {
                                            addedMessage =
                                                "Added \"${candidate.title}\". You can add another."
                                            selected = null
                                            chapters = ""
                                            addError = null
                                        }.onFailure {
                                            addError = it.message ?: "Could not add the book."
                                        }
                                    }
                                }
                            }
                        }
                    },
                )
            }
        }
    }
}
