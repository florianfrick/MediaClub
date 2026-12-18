package com.flo.mediaclub.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.flo.mediaclub.R
import com.flo.mediaclub.data.ClubBook
import com.flo.mediaclub.data.ClubMeeting
import com.flo.mediaclub.data.ClubRepository
import com.flo.mediaclub.data.Member
import com.flo.mediaclub.domain.MeetingStatus
import com.flo.mediaclub.domain.OngoingView
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import com.flo.mediaclub.domain.Question
import com.flo.mediaclub.domain.Questions
import com.flo.mediaclub.domain.Rating
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ItemDetailScreen(
    repository: ClubRepository,
    bookId: String,
    onBack: () -> Unit,
) {
    val book = repository.books.firstOrNull { it.id == bookId }
    if (book == null) {
        DetailUnavailable(repository = repository, onBack = onBack)
        return
    }
    var selectedMemberId by rememberSaveable(bookId) {
        mutableStateOf(repository.currentMemberId)
    }
    var showProgressDialog by remember { mutableStateOf(false) }
    var showRatingDialog by remember { mutableStateOf(false) }
    var showCompleteDialog by remember { mutableStateOf(false) }
    var showAnswersDialog by remember { mutableStateOf(false) }
    val now = Instant.now()
    val currentParticipation = book.participationOf(repository.currentMemberId)
    val questions = repository.questions
    val applicableQuestions = repository.applicableQuestions(book.id)

    LaunchedEffect(bookId) {
        repository.loadMeetings()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = book.title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = ImageVector.vectorResource(R.drawable.arrow_back),
                            contentDescription = "Back",
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                BookCover(
                    coverUrl = book.coverUrl,
                    title = book.title,
                    width = 88.dp,
                    height = 132.dp,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = book.title,
                        style = MaterialTheme.typography.headlineSmall,
                    )
                    if (book.needsAnswer(questions, repository.currentMemberId)) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MissingAnswerDot()
                            Text(
                                text = "Questions need answers",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Text(
                        text = book.authorsLabel(),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val details = listOfNotNull(
                            book.releaseYear?.toString(),
                            book.totalsLabel().takeIf { it.isNotEmpty() },
                        ).joinToString(" · ")
                        if (details.isNotEmpty()) {
                            Text(
                                text = details,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (book.activity.isOngoing(now)) {
                            OngoingBadge()
                        }
                    }
                    if (currentParticipation.hidden) {
                        Text(
                            text = "Hidden from your Ongoing view",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            HorizontalDivider()

            BookMeetingsSection(
                book = book,
                repository = repository,
            )

            HorizontalDivider()

            Text(
                text = "Members",
                style = MaterialTheme.typography.titleMedium,
            )
            repository.members.forEach { member ->
                MemberRow(
                    member = member,
                    isCurrentMember = member.id == repository.currentMemberId,
                    participation = book.participationOf(member.id),
                    needsAnswer = book.needsAnswer(questions, member.id),
                    selected = member.id == selectedMemberId,
                    onClick = { selectedMemberId = member.id },
                )
            }

            HorizontalDivider()

            repository.errorMessage?.let { message ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { repository.refresh() }) {
                        Text("Retry")
                    }
                }
            }

            val selectedMember = repository.members.firstOrNull { it.id == selectedMemberId }
                ?: repository.members.first()
            SelectedMemberDetails(
                member = selectedMember,
                isCurrentMember = selectedMember.id == repository.currentMemberId,
                participation = book.participationOf(selectedMember.id),
                questions = applicableQuestions,
                onEditProgress = { showProgressDialog = true },
                onMarkComplete = { showCompleteDialog = true },
                onRate = { showRatingDialog = true },
                onClearRating = { repository.setRating(book.id, null) },
                onEditAnswers = { showAnswersDialog = true },
                onToggleHidden = {
                    repository.setHidden(book.id, !currentParticipation.hidden)
                },
                onToggleSkipped = {
                    repository.setSkipped(book.id, !currentParticipation.skipped)
                },
            )
        }
    }

    if (showProgressDialog) {
        ProgressDialog(
            book = book,
            participation = book.participationOf(repository.currentMemberId),
            onDismiss = { showProgressDialog = false },
            onSave = { progress ->
                repository.updateProgress(book.id, progress)
                showProgressDialog = false
            },
        )
    }

    if (showRatingDialog) {
        RatingDialog(
            existing = currentParticipation.rating,
            onDismiss = { showRatingDialog = false },
            onSave = { rating ->
                repository.setRating(book.id, rating)
                showRatingDialog = false
            },
        )
    }

    if (showCompleteDialog) {
        CompleteBookDialog(
            questions = applicableQuestions,
            existingRating = currentParticipation.rating,
            existingAnswers = currentParticipation.answers,
            onDismiss = { showCompleteDialog = false },
            onSave = { rating, answers, onResult ->
                repository.completeBook(book.id, rating, answers) { result ->
                    if (result.isSuccess) showCompleteDialog = false
                    onResult(result)
                }
            },
        )
    }

    if (showAnswersDialog) {
        AnswersDialog(
            questions = applicableQuestions,
            existingAnswers = currentParticipation.answers,
            onDismiss = { showAnswersDialog = false },
            onSave = { answers, onResult ->
                repository.saveAnswers(book.id, answers) { result ->
                    if (result.isSuccess) showAnswersDialog = false
                    onResult(result)
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetailUnavailable(
    repository: ClubRepository,
    onBack: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Book") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = ImageVector.vectorResource(R.drawable.arrow_back),
                            contentDescription = "Back",
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (repository.isLoading) {
                CircularProgressIndicator()
            } else {
                Text(
                    text = repository.errorMessage ?: "Book not found.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                TextButton(onClick = { repository.refresh() }) {
                    Text("Retry")
                }
            }
        }
    }
}

@Composable
private fun MemberRow(
    member: Member,
    isCurrentMember: Boolean,
    participation: Participation,
    needsAnswer: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val trailing = when {
        OngoingView.showsIntendingToSkip(participation) -> "Intending to skip"
        else -> listOfNotNull(
            participation.displayPercent?.let { "$it%" },
            participation.rating?.let { "★ ${formatRating(it)}" },
        ).joinToString(" · ")
    }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            },
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (isCurrentMember) "${member.name} (you)" else member.name,
                    style = MaterialTheme.typography.bodyLarge,
                )
                if (needsAnswer) {
                    MissingAnswerDot()
                }
            }
            if (trailing.isNotEmpty()) {
                Text(
                    text = trailing,
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
    }
}

@Composable
private fun SelectedMemberDetails(
    member: Member,
    isCurrentMember: Boolean,
    participation: Participation,
    questions: List<Question>,
    onEditProgress: () -> Unit,
    onMarkComplete: () -> Unit,
    onRate: () -> Unit,
    onClearRating: () -> Unit,
    onEditAnswers: () -> Unit,
    onToggleHidden: () -> Unit,
    onToggleSkipped: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (isCurrentMember) "${member.name} (you)" else member.name,
                style = MaterialTheme.typography.titleMedium,
            )
            if (Questions.needsAnswer(questions, participation)) {
                MissingAnswerDot()
            }
        }

        if (OngoingView.showsIntendingToSkip(participation)) {
            Text(
                text = "Intending to skip",
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = "Shown to the club instead of progress",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            when (val progress = participation.progress) {
                Progress.Untracked -> {
                    Text(
                        text = "No progress tracked",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Text(
                        text = "Method: none",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                is Progress.Tracked -> {
                    Text(
                        text = "${progress.current} / ${progress.total} ${unitLabel(progress.method)}",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Text(
                        text = "Method: ${methodLabel(progress.method)}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            participation.displayPercent?.let { percent ->
                Text(
                    text = "Shown to the club as $percent%",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (participation.completed) {
                val lastCompletion = participation.completionDates.lastOrNull()
                Text(
                    text = if (lastCompletion != null) {
                        "Completed ${formatDate(lastCompletion)}"
                    } else {
                        "Completed"
                    },
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }

        participation.rating?.let { rating ->
            Text(
                text = "Rating: ${formatRating(rating)} / 10",
                style = MaterialTheme.typography.bodyLarge,
            )
        }

        if (participation.completed || participation.answers.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Questions",
                    style = MaterialTheme.typography.titleSmall,
                )
                questions.forEach { question ->
                    val answer = participation.answers[question.id]
                        ?.trim()
                        ?.takeIf { it.isNotEmpty() }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = question.prompt,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = answer ?: "Not answered",
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (answer == null) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                    }
                }
            }
        }

        if (isCurrentMember) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(onClick = onEditProgress) {
                    Text(
                        if (participation.progress is Progress.Untracked && !participation.completed) {
                            "Track progress"
                        } else {
                            "Update progress"
                        },
                    )
                }
                if (!participation.completed) {
                    FilledTonalButton(onClick = onMarkComplete) {
                        Text("Mark complete")
                    }
                }
            }
            if (participation.completed) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(onClick = onRate) {
                        Text(if (participation.rating == null) "Rate" else "Change rating")
                    }
                    OutlinedButton(onClick = onEditAnswers) {
                        Text("Add/Change answers")
                    }
                    if (participation.rating != null) {
                        TextButton(onClick = onClearRating) {
                            Text("Clear rating")
                        }
                    }
                }
                Text(
                    text = "Editing progress below 100% starts a new read and keeps your rating and read history.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(onClick = onToggleHidden) {
                    Text(
                        if (participation.hidden) {
                            "Unhide from Ongoing"
                        } else {
                            "Hide from Ongoing"
                        },
                    )
                }
                OutlinedButton(onClick = onToggleSkipped) {
                    Text(
                        if (participation.skipped) {
                            "Undo skip"
                        } else {
                            "Intending to skip"
                        },
                    )
                }
            }
            if (participation.hidden) {
                Text(
                    text = "Hidden from your Ongoing view only; the club can still see this item in the Club Library.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ProgressDialog(
    book: ClubBook,
    participation: Participation,
    onDismiss: () -> Unit,
    onSave: (Progress) -> Unit,
) {
    val existing = participation.progress as? Progress.Tracked
    var method by remember { mutableStateOf(existing?.method ?: ProgressMethod.PAGES) }
    var currentText by remember { mutableStateOf(existing?.current?.toString() ?: "0") }
    var totalText by remember {
        mutableStateOf(
            existing?.total?.toString() ?: book.defaultTotal(method)?.toString().orEmpty(),
        )
    }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Update progress") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Method",
                    style = MaterialTheme.typography.labelLarge,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MethodOption(
                        label = "Pages",
                        selected = method == ProgressMethod.PAGES,
                        onSelect = {
                            if (method != ProgressMethod.PAGES) {
                                method = ProgressMethod.PAGES
                                totalText = book.defaultTotal(ProgressMethod.PAGES)?.toString().orEmpty()
                            }
                        },
                    )
                    MethodOption(
                        label = "Chapters",
                        selected = method == ProgressMethod.CHAPTERS,
                        onSelect = {
                            if (method != ProgressMethod.CHAPTERS) {
                                method = ProgressMethod.CHAPTERS
                                totalText = book.defaultTotal(ProgressMethod.CHAPTERS)?.toString().orEmpty()
                            }
                        },
                    )
                }
                OutlinedTextField(
                    value = currentText,
                    onValueChange = { currentText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Current ${unitLabel(method)}") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = totalText,
                    onValueChange = { totalText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Total ${unitLabel(method)}") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (participation.completed) {
                    Text(
                        text = "Saving below 100% starts a new read. Your rating and read history stay.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                error?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val current = currentText.toIntOrNull()
                    val total = totalText.toIntOrNull()
                    error = when {
                        current == null -> "Enter your current ${unitLabel(method)}."
                        total == null || total <= 0 -> "Total must be a positive number."
                        current > total -> "Current cannot exceed total."
                        else -> null
                    }
                    if (error == null && current != null && total != null) {
                        onSave(Progress.Tracked(method, current, total))
                    }
                },
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun RatingDialog(
    existing: Rating?,
    onDismiss: () -> Unit,
    onSave: (Rating) -> Unit,
) {
    var ratingText by remember { mutableStateOf(existing?.let(::formatRating).orEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rate this book") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Rate from 0.0 to 10.0, with one decimal place.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = ratingText,
                    onValueChange = { input ->
                        ratingText = input.filter { it.isDigit() || it == '.' }
                    },
                    label = { Text("Rating (0.0–10.0)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val parsed = runCatching { Rating.parse(ratingText) }
                    parsed.onSuccess { rating ->
                        error = null
                        onSave(rating)
                    }.onFailure { failure ->
                        error = failure.message ?: "Enter a rating from 0.0 to 10.0."
                    }
                },
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun CompleteBookDialog(
    questions: List<Question>,
    existingRating: Rating?,
    existingAnswers: Map<String, String>,
    onDismiss: () -> Unit,
    onSave: (Rating?, Map<String, String?>, (Result<Unit>) -> Unit) -> Unit,
) {
    var ratingText by remember { mutableStateOf(existingRating?.let(::formatRating).orEmpty()) }
    var answerTexts by remember {
        mutableStateOf(
            questions.associate { question ->
                question.id to existingAnswers[question.id].orEmpty()
            },
        )
    }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("Mark complete") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Rate from 0.0 to 10.0, with one decimal place. Answers are optional and can be changed later.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = ratingText,
                    onValueChange = { input ->
                        ratingText = input.filter { it.isDigit() || it == '.' }
                        error = null
                    },
                    label = { Text("Rating (0.0–10.0, optional)") },
                    singleLine = true,
                    enabled = !saving,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (questions.isNotEmpty()) {
                    Text(
                        text = "Questions",
                        style = MaterialTheme.typography.labelLarge,
                    )
                    questions.forEach { question ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = question.prompt,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            OutlinedTextField(
                                value = answerTexts[question.id].orEmpty(),
                                onValueChange = { input ->
                                    answerTexts = answerTexts + (question.id to input)
                                    error = null
                                },
                                label = { Text("Answer (optional)") },
                                enabled = !saving,
                                minLines = 2,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
                error?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !saving,
                onClick = {
                    if (saving) return@TextButton
                    val rating = if (ratingText.isBlank()) {
                        null
                    } else {
                        val parsed = runCatching { Rating.parse(ratingText) }
                        val failure = parsed.exceptionOrNull()
                        if (failure != null) {
                            error = failure.message ?: "Enter a rating from 0.0 to 10.0."
                            return@TextButton
                        }
                        parsed.getOrNull()
                    }
                    val (changed, message) = changedAnswers(
                        questions = questions,
                        answerTexts = answerTexts,
                        existingAnswers = existingAnswers,
                    )
                    if (message != null || changed == null) {
                        error = message ?: "Answers are invalid."
                        return@TextButton
                    }
                    saving = true
                    error = null
                    onSave(rating, changed) { result ->
                        saving = false
                        result.onFailure { failure ->
                            error = failure.message ?: "Could not mark the book complete."
                        }
                    }
                },
            ) {
                Text(if (saving) "Saving..." else "Mark complete")
            }
        },
        dismissButton = {
            TextButton(enabled = !saving, onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun AnswersDialog(
    questions: List<Question>,
    existingAnswers: Map<String, String>,
    onDismiss: () -> Unit,
    onSave: (Map<String, String?>, (Result<Unit>) -> Unit) -> Unit,
) {
    var answerTexts by remember {
        mutableStateOf(
            questions.associate { question ->
                question.id to existingAnswers[question.id].orEmpty()
            },
        )
    }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("Answers") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Answers are optional and can be changed or cleared at any time.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                questions.forEach { question ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = question.prompt,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        OutlinedTextField(
                            value = answerTexts[question.id].orEmpty(),
                            onValueChange = { input ->
                                answerTexts = answerTexts + (question.id to input)
                                error = null
                            },
                            label = { Text("Answer (optional)") },
                            enabled = !saving,
                            minLines = 2,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                error?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !saving,
                onClick = {
                    if (saving) return@TextButton
                    val (changed, message) = changedAnswers(
                        questions = questions,
                        answerTexts = answerTexts,
                        existingAnswers = existingAnswers,
                    )
                    if (message != null || changed == null) {
                        error = message ?: "Answers are invalid."
                        return@TextButton
                    }
                    saving = true
                    error = null
                    onSave(changed) { result ->
                        saving = false
                        result.onFailure { failure ->
                            error = failure.message ?: "Could not save answers."
                        }
                    }
                },
            ) {
                Text(if (saving) "Saving..." else "Save")
            }
        },
        dismissButton = {
            TextButton(enabled = !saving, onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

/** Returns only answers whose trimmed value differs from the saved answer. */
private fun changedAnswers(
    questions: List<Question>,
    answerTexts: Map<String, String>,
    existingAnswers: Map<String, String>,
): Pair<Map<String, String?>?, String?> {
    val changed = mutableMapOf<String, String?>()
    for (question in questions) {
        val normalized = try {
            Questions.normalizeAnswer(answerTexts[question.id].orEmpty())
        } catch (e: IllegalArgumentException) {
            return null to (e.message ?: "Answer is too long.")
        }
        val existing = existingAnswers[question.id]?.trim()?.takeIf { it.isNotEmpty() }
        if (normalized != existing) changed[question.id] = normalized
    }
    return changed to null
}

@Composable
private fun MethodOption(
    label: String,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    Row(
        modifier = Modifier
            .selectable(selected = selected, onClick = onSelect, role = Role.RadioButton)
            .padding(end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun BookMeetingsSection(
    book: ClubBook,
    repository: ClubRepository,
) {
    val zone = remember { ZoneId.systemDefault() }
    val today = LocalDate.now(zone)
    val linkedMeetings = repository.meetings
        .filter { it.bookId == book.id && it.status == MeetingStatus.ACTIVE }
        .filter { !it.displayDate(repository.series, zone).isBefore(today) }
        .sortedWith(
            compareBy(
                { it.displayDate(repository.series, zone) },
                { it.startsAt },
                { it.id },
            ),
        )
    val targetMeeting = linkedMeetings.lastOrNull()
    var showPicker by remember { mutableStateOf(false) }
    var editingMeeting by remember { mutableStateOf<ClubMeeting?>(null) }
    var actionError by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Meetings & target date",
                style = MaterialTheme.typography.titleMedium,
            )
            TextButton(
                onClick = {
                    actionError = null
                    editingMeeting = null
                    showPicker = true
                },
            ) {
                Text("Add meeting")
            }
        }
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
            ),
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Target date",
                    style = MaterialTheme.typography.labelLarge,
                )
                Text(
                    text = targetMeeting?.let {
                        formatMeetingDate(it, repository.series, zone)
                    } ?: "Not set",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                HorizontalDivider()
                Text(
                    text = "Linked meetings",
                    style = MaterialTheme.typography.labelLarge,
                )
                if (linkedMeetings.isEmpty()) {
                    Text(
                        text = "No upcoming linked meetings.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    linkedMeetings.forEach { meeting ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = formatMeetingDate(meeting, repository.series, zone),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            Row {
                                TextButton(
                                    onClick = {
                                        actionError = null
                                        editingMeeting = meeting
                                        showPicker = true
                                    },
                                ) {
                                    Text("Edit")
                                }
                                TextButton(
                                    onClick = {
                                        actionError = null
                                        repository.updateMeeting(
                                            meetingId = meeting.id,
                                            startsAt = meeting.startsAt,
                                            bookId = null,
                                            hasTime = meeting.hasTime,
                                        ) { result ->
                                            actionError = result.exceptionOrNull()?.message
                                        }
                                    },
                                ) {
                                    Text("Unlink")
                                }
                            }
                        }
                    }
                }
                actionError?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }

    if (showPicker) {
        MeetingPickerDialog(
            book = book,
            editingMeeting = editingMeeting,
            repository = repository,
            onDismiss = {
                showPicker = false
                editingMeeting = null
            },
        )
    }
}

@Composable
private fun MeetingPickerDialog(
    book: ClubBook,
    editingMeeting: ClubMeeting?,
    repository: ClubRepository,
    onDismiss: () -> Unit,
) {
    val zone = remember { ZoneId.systemDefault() }
    val series = repository.series
    val initialDate = remember(editingMeeting?.id) {
        editingMeeting?.displayDate(series, zone) ?: LocalDate.now(zone)
    }
    var currentMonth by remember { mutableStateOf(YearMonth.from(initialDate)) }
    var selectedDate by remember { mutableStateOf(initialDate) }
    var hasTime by remember(editingMeeting?.id) { mutableStateOf(editingMeeting?.hasTime ?: true) }
    var timeText by remember(editingMeeting?.id) {
        mutableStateOf(
            if (editingMeeting?.hasTime == true) {
                editingMeeting.startsAt.atZone(zone).toLocalTime().format(MEETING_TIME_FORMAT)
            } else {
                "19:30"
            },
        )
    }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val meetingsByDate = remember(repository.meetings, repository.series, zone) {
        repository.meetings
            .filter { it.status == MeetingStatus.ACTIVE }
            .groupBy { it.displayDate(repository.series, zone) }
    }
    val dayMeetings = meetingsByDate[selectedDate].orEmpty()
        .sortedWith(compareBy({ it.startsAt }, { it.id }))

    fun submit(action: ((Result<Unit>) -> Unit) -> Unit) {
        if (saving) return
        saving = true
        error = null
        action { result ->
            saving = false
            result.onSuccess { onDismiss() }
                .onFailure { error = it.message ?: "Could not save the meeting." }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(if (editingMeeting == null) "Add meeting" else "Edit meeting") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        enabled = !saving,
                        onClick = { currentMonth = currentMonth.minusMonths(1) },
                    ) { Text("<") }
                    Text(
                        text = currentMonth.format(ITEM_MONTH_FORMAT),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    TextButton(
                        enabled = !saving,
                        onClick = { currentMonth = currentMonth.plusMonths(1) },
                    ) { Text(">") }
                }

                val firstOfMonth = currentMonth.atDay(1)
                val gridStart = firstOfMonth.minusDays(
                    ((firstOfMonth.dayOfWeek.value - DayOfWeek.MONDAY.value + 7) % 7).toLong(),
                )
                val lastOfMonth = currentMonth.atEndOfMonth()
                val gridEnd = lastOfMonth.plusDays(
                    ((DayOfWeek.SUNDAY.value - lastOfMonth.dayOfWeek.value + 7) % 7).toLong(),
                )
                val days = generateSequence(gridStart) { it.plusDays(1) }
                    .takeWhile { !it.isAfter(gridEnd) }
                    .toList()

                Row(modifier = Modifier.fillMaxWidth()) {
                    listOf("M", "T", "W", "T", "F", "S", "S").forEach { label ->
                        Text(
                            text = label,
                            modifier = Modifier.weight(1f),
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                days.chunked(7).forEach { week ->
                    Row(modifier = Modifier.fillMaxWidth()) {
                        week.forEach { day ->
                            val isSelected = day == selectedDate
                            val inMonth = YearMonth.from(day) == currentMonth
                            val hasMeeting = meetingsByDate.containsKey(day)
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(CircleShape)
                                    .background(
                                        if (isSelected) MaterialTheme.colorScheme.primaryContainer
                                        else androidx.compose.ui.graphics.Color.Transparent,
                                    )
                                    .clickable(enabled = !saving) { selectedDate = day }
                                    .padding(vertical = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    text = day.dayOfMonth.toString(),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (inMonth) {
                                        MaterialTheme.colorScheme.onSurface
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                                    },
                                )
                                if (hasMeeting) {
                                    Box(
                                        modifier = Modifier
                                            .size(5.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.primary),
                                    )
                                }
                            }
                        }
                    }
                }

                HorizontalDivider()
                Text(
                    text = selectedDate.format(ITEM_DAY_FORMAT),
                    style = MaterialTheme.typography.labelLarge,
                )

                if (editingMeeting == null) {
                    if (dayMeetings.isNotEmpty()) {
                        Text(
                            text = "Existing meetings on this day:",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        dayMeetings.forEach { existing ->
                            val linkedHere = existing.bookId == book.id
                            val linkedElsewhere = existing.bookId != null && !linkedHere
                            val timeLabel = if (existing.hasTime) {
                                existing.startsAt.atZone(zone).toLocalTime().format(MEETING_TIME_FORMAT)
                            } else {
                                "No time"
                            }
                            val kindLabel = if (existing.seriesId != null) "Regular" else "One-off"
                            Card(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "$kindLabel · $timeLabel",
                                            style = MaterialTheme.typography.bodyMedium,
                                        )
                                        when {
                                            linkedHere -> Text(
                                                text = "Already linked to this item",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                            linkedElsewhere -> {
                                                val otherTitle = repository.books
                                                    .firstOrNull { it.id == existing.bookId }
                                                    ?.title ?: "another item"
                                                Text(
                                                    text = "Linked to $otherTitle",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    }
                                    if (!linkedHere && !linkedElsewhere) {
                                        TextButton(
                                            enabled = !saving,
                                            onClick = {
                                                submit { cb ->
                                                    repository.updateMeeting(
                                                        meetingId = existing.id,
                                                        startsAt = existing.startsAt,
                                                        bookId = book.id,
                                                        hasTime = existing.hasTime,
                                                        onResult = cb,
                                                    )
                                                }
                                            },
                                        ) {
                                            Text("Link")
                                        }
                                    }
                                }
                            }
                        }
                        HorizontalDivider()
                    }
                    Text(
                        text = "Or create a new meeting on this day:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Include time", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = hasTime,
                        onCheckedChange = {
                            hasTime = it
                            error = null
                        },
                        enabled = !saving,
                    )
                }
                if (hasTime) {
                    OutlinedTextField(
                        value = timeText,
                        onValueChange = {
                            timeText = it
                            error = null
                        },
                        label = { Text("Time (24h HH:mm)") },
                        singleLine = true,
                        enabled = !saving,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                error?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !saving,
                onClick = {
                    if (saving) return@TextButton
                    val parsedTime = if (hasTime) {
                        try {
                            LocalTime.parse(timeText.trim(), MEETING_TIME_FORMAT)
                        } catch (e: DateTimeParseException) {
                            error = "Use 24h HH:mm for the time."
                            null
                        }
                    } else {
                        null
                    }
                    if (!hasTime || parsedTime != null) {
                        val startsAt = meetingStartsAt(
                            date = selectedDate,
                            time = parsedTime,
                            deviceZone = zone,
                            dateOnlyZone = editingMeeting?.dateOnlyZone(series) ?: ZoneOffset.UTC,
                        )
                        val editing = editingMeeting
                        submit { cb ->
                            if (editing == null) {
                                repository.createMeeting(
                                    startsAt = startsAt,
                                    bookId = book.id,
                                    hasTime = hasTime,
                                    onResult = cb,
                                )
                            } else {
                                repository.updateMeeting(
                                    meetingId = editing.id,
                                    startsAt = startsAt,
                                    bookId = book.id,
                                    hasTime = hasTime,
                                    onResult = cb,
                                )
                            }
                        }
                    }
                },
            ) {
                Text(
                    when {
                        saving -> "Saving..."
                        editingMeeting == null -> "Create new"
                        else -> "Save"
                    },
                )
            }
        },
        dismissButton = {
            TextButton(enabled = !saving, onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

private val ITEM_MONTH_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault())

private val ITEM_DAY_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.getDefault())
