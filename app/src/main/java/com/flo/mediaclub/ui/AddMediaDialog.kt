package com.flo.mediaclub.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSearchBarState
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
import com.flo.mediaclub.data.MediaCandidate
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.ui.components.MediaClubCard
import com.flo.mediaclub.ui.components.MediaClubFilterPill
import com.flo.mediaclub.ui.components.MediaClubPillButton

internal const val TOTAL_CHAPTERS_ERROR = "Total chapters must be a positive number."

internal fun addMediaSearchPlaceholder(mediaType: MediaType): String = when (mediaType) {
    MediaType.BOOK -> "Search books by title or author"
    MediaType.MOVIE -> "Search movies"
    MediaType.TV -> "Search TV shows"
}

internal fun addMediaBlankQueryMessage(mediaType: MediaType): String =
    if (mediaType == MediaType.BOOK) "Enter a title or author." else "Enter a title."

internal fun addMediaEmptyResultsLabel(mediaType: MediaType): String = when (mediaType) {
    MediaType.BOOK -> "No books found."
    MediaType.MOVIE -> "No movies found."
    MediaType.TV -> "No TV shows found."
}

/** Blank input means no manual override; otherwise a positive chapter count is required. */
internal fun parseTotalChaptersOverride(input: String): Result<Int?> {
    if (input.isEmpty()) return Result.success(null)
    val value = input.toIntOrNull()?.takeIf { it > 0 }
        ?: return Result.failure(IllegalArgumentException(TOTAL_CHAPTERS_ERROR))
    return Result.success(value)
}

/**
 * Full-screen unified add flow: pick Book, Movie, or TV show with type pills,
 * search the matching provider (Hardcover for books, TMDB for movies/TV), select
 * a result, and add it to the club library. Books offer an optional total
 * chapters override after selection; TMDB attribution shows for movie/TV
 * searches. A successful add keeps the flow open so another can be added.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddMediaDialog(
    onDismiss: () -> Unit,
    onSearchBooks: (String, (Result<List<BookCandidate>>) -> Unit) -> Unit,
    onAddBook: (BookCandidate, Int?, (Result<Unit>) -> Unit) -> Unit,
    onSearchMedia: (MediaType, String, (Result<List<MediaCandidate>>) -> Unit) -> Unit,
    onAddMedia: (MediaType, String, (Result<Unit>) -> Unit) -> Unit,
) {
    val textFieldState = rememberTextFieldState()
    val searchBarState = rememberSearchBarState()
    var mediaType by remember { mutableStateOf(MediaType.BOOK) }
    var bookResults by remember { mutableStateOf<List<BookCandidate>>(emptyList()) }
    var mediaResults by remember { mutableStateOf<List<MediaCandidate>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var hasSearched by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf<String?>(null) }
    var selectedBook by remember { mutableStateOf<BookCandidate?>(null) }
    var selectedMedia by remember { mutableStateOf<MediaCandidate?>(null) }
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
                selectedBook = null
                selectedMedia = null
                chapters = ""
                bookResults = emptyList()
                mediaResults = emptyList()
                hasSearched = false
                if (searching) {
                    requestGate.cancel()
                    searching = false
                }
            }
    }

    val selectType: (MediaType) -> Unit = { next ->
        if (next != mediaType && !adding) {
            if (searching) {
                requestGate.cancel()
                searching = false
            }
            mediaType = next
            hasSearched = false
            searchError = null
            addError = null
            addedMessage = null
            bookResults = emptyList()
            mediaResults = emptyList()
            selectedBook = null
            selectedMedia = null
            chapters = ""
        }
    }

    val runSearch: (String) -> Unit = { raw ->
        val trimmed = raw.trim()
        when {
            searching || adding -> Unit
            trimmed.isEmpty() -> {
                searchError = addMediaBlankQueryMessage(mediaType)
            }
            else -> {
                val token = requestGate.begin()
                val type = mediaType
                searching = true
                hasSearched = false
                searchError = null
                addError = null
                addedMessage = null
                selectedBook = null
                selectedMedia = null
                chapters = ""
                bookResults = emptyList()
                mediaResults = emptyList()
                if (type == MediaType.BOOK) {
                    onSearchBooks(trimmed) { result ->
                        if (!requestGate.isCurrent(token)) return@onSearchBooks
                        searching = false
                        hasSearched = true
                        result.onSuccess { bookResults = it }
                            .onFailure { searchError = it.message ?: "Search failed." }
                    }
                } else {
                    onSearchMedia(type, trimmed) { result ->
                        if (!requestGate.isCurrent(token)) return@onSearchMedia
                        searching = false
                        hasSearched = true
                        result.onSuccess { mediaResults = it }
                            .onFailure { searchError = it.message ?: "Search failed." }
                    }
                }
            }
        }
    }

    val hasSelection = if (mediaType == MediaType.BOOK) selectedBook != null else selectedMedia != null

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
                        text = "Add media",
                        style = MaterialTheme.typography.titleLarge,
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MediaType.entries.forEach { type ->
                        MediaClubFilterPill(
                            label = mediaTypeLabel(type),
                            selected = mediaType == type,
                            enabled = !adding,
                            onClick = { selectType(type) },
                        )
                    }
                }

                SearchBar(
                    state = searchBarState,
                    inputField = {
                        SearchBarDefaults.InputField(
                            textFieldState = textFieldState,
                            searchBarState = searchBarState,
                            onSearch = { runSearch(textFieldState.text.toString()) },
                            placeholder = { Text(addMediaSearchPlaceholder(mediaType)) },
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
                if (hasSearched && !searching && searchError == null &&
                    bookResults.isEmpty() && mediaResults.isEmpty()
                ) {
                    Text(
                        text = addMediaEmptyResultsLabel(mediaType),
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
                    if (mediaType == MediaType.BOOK) {
                        items(bookResults, key = { it.hardcoverId }) { candidate ->
                            BookCandidateResultCard(
                                candidate = candidate,
                                isSelected = selectedBook?.hardcoverId == candidate.hardcoverId,
                                enabled = !adding,
                                onClick = {
                                    selectedBook = candidate
                                    chapters = ""
                                    addError = null
                                    addedMessage = null
                                },
                            )
                        }
                    } else {
                        items(
                            mediaResults,
                            key = { "${it.mediaType.name}-${it.tmdbId}" },
                        ) { candidate ->
                            MediaCandidateResultCard(
                                candidate = candidate,
                                isSelected = selectedMedia?.let {
                                    it.mediaType == candidate.mediaType &&
                                        it.tmdbId == candidate.tmdbId
                                } == true,
                                enabled = !adding,
                                onClick = {
                                    selectedMedia = candidate
                                    addError = null
                                    addedMessage = null
                                },
                            )
                        }
                    }
                }

                val activeBook = selectedBook.takeIf { mediaType == MediaType.BOOK }
                val activeMedia = selectedMedia.takeIf { mediaType != MediaType.BOOK }
                if (activeBook != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, bottom = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Selected: ${activeBook.title}",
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
                    }
                } else if (activeMedia != null) {
                    Text(
                        text = "Selected: ${activeMedia.title} (${mediaTypeLabel(activeMedia.mediaType)})",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }

                addError?.let { message ->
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
                    enabled = hasSelection && !adding && !searching,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    onClick = {
                        if (adding || searching) return@MediaClubPillButton
                        when (mediaType) {
                            MediaType.BOOK -> {
                                val candidate = selectedBook ?: return@MediaClubPillButton
                                val chapterResult = parseTotalChaptersOverride(chapters)
                                val totalChapters = chapterResult.getOrElse {
                                    addError = it.message ?: TOTAL_CHAPTERS_ERROR
                                    return@MediaClubPillButton
                                }
                                val token = requestGate.begin()
                                adding = true
                                addError = null
                                addedMessage = null
                                onAddBook(candidate, totalChapters) { result ->
                                    if (!requestGate.isCurrent(token)) return@onAddBook
                                    adding = false
                                    result.onSuccess {
                                        addedMessage =
                                            "Added \"${candidate.title}\". You can add another."
                                        selectedBook = null
                                        chapters = ""
                                        addError = null
                                    }.onFailure {
                                        addError = it.message ?: "Could not add the book."
                                    }
                                }
                            }
                            else -> {
                                val candidate = selectedMedia ?: return@MediaClubPillButton
                                val token = requestGate.begin()
                                adding = true
                                addError = null
                                addedMessage = null
                                onAddMedia(candidate.mediaType, candidate.tmdbId) { result ->
                                    if (!requestGate.isCurrent(token)) return@onAddMedia
                                    adding = false
                                    result.onSuccess {
                                        addedMessage =
                                            "Added \"${candidate.title}\". You can add another."
                                        selectedMedia = null
                                        addError = null
                                    }.onFailure {
                                        addError = it.message ?: "Could not add the title."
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

@Composable
private fun BookCandidateResultCard(
    candidate: BookCandidate,
    isSelected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    CandidateCardShell(
        isSelected = isSelected,
        enabled = enabled,
        onClick = onClick,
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
            generalRatingLabel(
                mediaType = MediaType.BOOK,
                value = candidate.providerRating,
                count = candidate.providerRatingCount,
            )?.let { rating ->
                Text(
                    text = rating,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun MediaCandidateResultCard(
    candidate: MediaCandidate,
    isSelected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    CandidateCardShell(
        isSelected = isSelected,
        enabled = enabled,
        onClick = onClick,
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
            val meta = candidate.metadataLabel()
            if (meta.isNotBlank()) {
                Text(
                    text = meta,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            generalRatingLabel(
                mediaType = candidate.mediaType,
                value = candidate.providerRating,
                count = candidate.providerRatingCount,
            )?.let { rating ->
                Text(
                    text = rating,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            candidate.overview?.takeIf { it.isNotBlank() }?.let { overview ->
                Text(
                    text = overview,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun CandidateCardShell(
    isSelected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    content: @Composable RowScope.() -> Unit,
) {
    MediaClubCard(
        contentPadding = 10.dp,
        modifier = Modifier.clickable(enabled = enabled, onClick = onClick),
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
            content()
        }
    }
}
