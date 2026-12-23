package com.flo.mediaclub.domain

import java.time.Instant

/** What a custom question applies to. */
enum class QuestionScope { ITEM, CLUB, MEDIA_TYPE }

/**
 * A club-owned custom question. The built-in default question is projected by
 * the backend unless an archived tombstone row for its id exists; stored
 * questions always have `default = false` except that tombstone.
 */
data class Question(
    val id: String,
    val prompt: String,
    val scope: QuestionScope,
    val bookId: String? = null,
    val mediaType: MediaType? = null,
    val createdBy: String = "",
    val createdAt: Instant = Instant.EPOCH,
    val updatedAt: Instant = Instant.EPOCH,
    val archivedAt: Instant? = null,
    val default: Boolean = false,
) {
    init {
        require(id.isNotBlank()) { "Question id is required" }
        when (scope) {
            QuestionScope.ITEM -> {
                require(!bookId.isNullOrBlank()) { "ITEM questions require a bookId" }
                require(mediaType == null) { "ITEM questions do not take a mediaType" }
            }
            QuestionScope.CLUB -> {
                require(bookId == null) { "CLUB questions do not take a bookId" }
                require(mediaType == null) { "CLUB questions do not take a mediaType" }
            }
            QuestionScope.MEDIA_TYPE -> {
                require(bookId == null) { "MEDIA_TYPE questions do not take a bookId" }
                require(mediaType != null) { "MEDIA_TYPE questions require a mediaType" }
            }
        }
        require(!default || (scope == QuestionScope.CLUB && bookId == null && mediaType == null)) {
            "The default question is club-wide"
        }
    }
}

/**
 * Question and answer rules. Answers live on the member's participation
 * (`Participation.answers`) keyed by question id; there are no answer rows.
 */
object Questions {
    const val MAX_PROMPT_LENGTH = 280
    const val MAX_ANSWER_LENGTH = 2000
    const val DEFAULT_QUESTION_ID = "default-one-word-review"
    const val DEFAULT_QUESTION_PROMPT = "Give a one word review"

    /** Backend-projected built-in question; stored only as an archived tombstone after deletion. */
    val defaultQuestion: Question = Question(
        id = DEFAULT_QUESTION_ID,
        prompt = DEFAULT_QUESTION_PROMPT,
        scope = QuestionScope.CLUB,
        createdBy = "system",
        default = true,
    )

    /** Trims a prompt and checks it is 1..[MAX_PROMPT_LENGTH] characters. */
    fun normalizePrompt(raw: String): String {
        val prompt = raw.trim()
        require(prompt.isNotEmpty()) { "Question prompt is required" }
        require(prompt.length <= MAX_PROMPT_LENGTH) {
            "Question prompt must be $MAX_PROMPT_LENGTH characters or fewer"
        }
        return prompt
    }

    /**
     * Trims an answer. Blank (including null) means clear and returns null.
     * Throws [IllegalArgumentException] when over [MAX_ANSWER_LENGTH].
     */
    fun normalizeAnswer(raw: String?): String? {
        val answer = raw?.trim().orEmpty()
        if (answer.isEmpty()) return null
        require(answer.length <= MAX_ANSWER_LENGTH) {
            "Answer must be $MAX_ANSWER_LENGTH characters or fewer"
        }
        return answer
    }

    /** True when [question]'s scope covers the item identified by [bookId] and [mediaType]. */
    fun appliesTo(question: Question, bookId: String, mediaType: MediaType): Boolean =
        when (question.scope) {
            QuestionScope.CLUB -> true
            QuestionScope.MEDIA_TYPE -> question.mediaType == mediaType
            QuestionScope.ITEM -> question.bookId == bookId
        }

    /**
     * Questions that apply to an item, excluding archived ones: a built-in
     * default present in [questions] first, then club-wide questions, then
     * media-type questions for [mediaType], then item questions for [bookId].
     * No default is synthesized when it is absent (for example after the
     * default question was deleted).
     */
    fun applicable(
        questions: List<Question>,
        bookId: String,
        mediaType: MediaType = MediaType.BOOK,
    ): List<Question> {
        val active = questions.filter { it.archivedAt == null }
        val default = active.firstOrNull { it.default }
        val others = active.filter { !it.default }
        val clubWide = others.filter { it.scope == QuestionScope.CLUB }
        val mediaTypeSpecific = others.filter {
            it.scope == QuestionScope.MEDIA_TYPE && it.mediaType == mediaType
        }
        val itemSpecific = others.filter {
            it.scope == QuestionScope.ITEM && it.bookId == bookId
        }
        return listOfNotNull(default) + clubWide + mediaTypeSpecific + itemSpecific
    }

    /**
     * True when the participation is completed and any of [questions] (an
     * applicable list) has a missing or blank answer.
     */
    fun needsAnswer(questions: List<Question>, participation: Participation): Boolean =
        participation.completed && questions.any { question ->
            question.archivedAt == null &&
                participation.answers[question.id].isNullOrBlank()
        }

    /** Convenience overload that resolves applicable questions for an item. */
    fun needsAnswer(
        questions: List<Question>,
        bookId: String,
        participation: Participation,
        mediaType: MediaType = MediaType.BOOK,
    ): Boolean = needsAnswer(applicable(questions, bookId, mediaType), participation)

    /**
     * Sets or clears one answer on a completed participation. A null
     * [normalizedAnswer] removes the answer key.
     */
    fun withAnswer(
        participation: Participation,
        questionId: String,
        normalizedAnswer: String?,
    ): Participation {
        require(participation.completed) { "Only completed media can be answered" }
        val answers = if (normalizedAnswer == null) {
            participation.answers - questionId
        } else {
            participation.answers + (questionId to normalizedAnswer)
        }
        return participation.copy(answers = answers)
    }
}
