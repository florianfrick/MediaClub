package com.flo.mediaclub.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class QuestionsTest {
    private val now = Instant.parse("2026-03-01T18:00:00Z")

    @Test
    fun `prompt normalization trims and enforces one to 280 characters`() {
        assertEquals("Who was your favorite?", Questions.normalizePrompt("  Who was your favorite?  "))
        assertEquals("a".repeat(280), Questions.normalizePrompt("a".repeat(280)))

        assertThrows(IllegalArgumentException::class.java) {
            Questions.normalizePrompt("   ")
        }
        assertThrows(IllegalArgumentException::class.java) {
            Questions.normalizePrompt("a".repeat(281))
        }
    }

    @Test
    fun `answer normalization trims allows 2000 characters and treats blank as clear`() {
        assertEquals("Loved it", Questions.normalizeAnswer("  Loved it  "))
        assertEquals("b".repeat(2000), Questions.normalizeAnswer("b".repeat(2000)))
        assertNull(Questions.normalizeAnswer(null))
        assertNull(Questions.normalizeAnswer(""))
        assertNull(Questions.normalizeAnswer("   \n\t "))

        assertThrows(IllegalArgumentException::class.java) {
            Questions.normalizeAnswer("b".repeat(2001))
        }
    }

    @Test
    fun `question model requires item book and forbids club book`() {
        val item = Question(
            id = "question-1",
            prompt = "Favorite chapter?",
            scope = QuestionScope.ITEM,
            bookId = "book-1",
            createdBy = "alex",
            createdAt = now,
            updatedAt = now,
        )
        assertEquals("book-1", item.bookId)
        assertNull(item.mediaType)
        assertFalse(item.default)

        val mediaTypeQuestion = Question(
            id = "question-2",
            prompt = "Best episode?",
            scope = QuestionScope.MEDIA_TYPE,
            mediaType = MediaType.TV,
            createdBy = "alex",
        )
        assertEquals(MediaType.TV, mediaTypeQuestion.mediaType)
        assertNull(mediaTypeQuestion.bookId)

        assertThrows(IllegalArgumentException::class.java) {
            Question(id = "q", prompt = "P", scope = QuestionScope.ITEM)
        }
        assertThrows(IllegalArgumentException::class.java) {
            Question(
                id = "q",
                prompt = "P",
                scope = QuestionScope.ITEM,
                bookId = "book-1",
                mediaType = MediaType.BOOK,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            Question(id = "q", prompt = "P", scope = QuestionScope.CLUB, bookId = "book-1")
        }
        assertThrows(IllegalArgumentException::class.java) {
            Question(
                id = "q",
                prompt = "P",
                scope = QuestionScope.CLUB,
                mediaType = MediaType.BOOK,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            Question(id = "q", prompt = "P", scope = QuestionScope.MEDIA_TYPE)
        }
        assertThrows(IllegalArgumentException::class.java) {
            Question(
                id = "q",
                prompt = "P",
                scope = QuestionScope.MEDIA_TYPE,
                mediaType = MediaType.TV,
                bookId = "book-1",
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            Question(
                id = "q",
                prompt = "P",
                scope = QuestionScope.ITEM,
                bookId = "book-1",
                default = true,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            Question(
                id = "q",
                prompt = "P",
                scope = QuestionScope.MEDIA_TYPE,
                mediaType = MediaType.TV,
                default = true,
            )
        }
    }

    @Test
    fun `default question is club wide and projected`() {
        val default = Questions.defaultQuestion
        assertEquals("default-one-word-review", default.id)
        assertEquals("Give a one word review", default.prompt)
        assertEquals(QuestionScope.CLUB, default.scope)
        assertTrue(default.default)
        assertNull(default.bookId)
    }

    @Test
    fun `applicable orders default then club then item for that book and excludes archived`() {
        val club1 = Question(
            id = "club-1",
            prompt = "Club one",
            scope = QuestionScope.CLUB,
            createdBy = "alex",
            createdAt = now,
        )
        val itemOther = Question(
            id = "item-other",
            prompt = "Other book",
            scope = QuestionScope.ITEM,
            bookId = "book-2",
            createdBy = "alex",
            createdAt = now,
        )
        val itemThis = Question(
            id = "item-1",
            prompt = "This book",
            scope = QuestionScope.ITEM,
            bookId = "book-1",
            createdBy = "alex",
            createdAt = now,
        )
        val archived = Question(
            id = "club-archived",
            prompt = "Archived",
            scope = QuestionScope.CLUB,
            createdBy = "alex",
            createdAt = now,
            archivedAt = now,
        )
        val archivedItem = itemThis.copy(id = "item-archived", archivedAt = now)

        val result = Questions.applicable(
            listOf(Questions.defaultQuestion, itemOther, archived, club1, archivedItem, itemThis),
            bookId = "book-1",
        )

        assertEquals(
            listOf(
                Questions.DEFAULT_QUESTION_ID,
                "club-1",
                "item-1",
            ),
            result.map { it.id },
        )
    }

    @Test
    fun `applicable orders media-type questions between club and item scopes`() {
        val club = Question(
            id = "club-1",
            prompt = "Club",
            scope = QuestionScope.CLUB,
            createdBy = "alex",
        )
        val tvQuestion = Question(
            id = "media-tv",
            prompt = "Best episode?",
            scope = QuestionScope.MEDIA_TYPE,
            mediaType = MediaType.TV,
            createdBy = "alex",
        )
        val movieQuestion = Question(
            id = "media-movie",
            prompt = "Best scene?",
            scope = QuestionScope.MEDIA_TYPE,
            mediaType = MediaType.MOVIE,
            createdBy = "alex",
        )
        val itemThis = Question(
            id = "item-tv",
            prompt = "This show",
            scope = QuestionScope.ITEM,
            bookId = "tv-1",
            createdBy = "alex",
        )
        val archived = tvQuestion.copy(id = "media-archived", archivedAt = now)

        val result = Questions.applicable(
            listOf(Questions.defaultQuestion, itemThis, movieQuestion, archived, tvQuestion, club),
            bookId = "tv-1",
            mediaType = MediaType.TV,
        )

        assertEquals(
            listOf(Questions.DEFAULT_QUESTION_ID, "club-1", "media-tv", "item-tv"),
            result.map { it.id },
        )
        assertTrue(Questions.appliesTo(tvQuestion, "book-1", MediaType.TV))
        assertFalse(Questions.appliesTo(tvQuestion, "book-1", MediaType.MOVIE))
        assertTrue(Questions.appliesTo(club, "book-1", MediaType.BOOK))
        assertTrue(Questions.appliesTo(itemThis, "tv-1", MediaType.TV))
        assertFalse(Questions.appliesTo(itemThis, "tv-2", MediaType.TV))
    }

    @Test
    fun `applicable uses the supplied default first when present`() {
        val default = Questions.defaultQuestion
        val club = Question(
            id = "club-1",
            prompt = "Club one",
            scope = QuestionScope.CLUB,
            createdBy = "alex",
        )
        val result = Questions.applicable(listOf(club, default), "book-1")
        assertEquals(listOf(default.id, club.id), result.map { it.id })
        assertEquals(1, result.count { it.default })
    }

    @Test
    fun `applicable does not synthesize a deleted default question`() {
        val club = Question(
            id = "club-1",
            prompt = "Club one",
            scope = QuestionScope.CLUB,
            createdBy = "alex",
        )
        val archivedDefault = Questions.defaultQuestion.copy(archivedAt = now)
        val result = Questions.applicable(listOf(club, archivedDefault), "book-1")
        assertEquals(listOf("club-1"), result.map { it.id })
        assertTrue(result.none { it.default })
        assertFalse(
            Questions.needsAnswer(
                listOf(club),
                Participation(
                    completed = true,
                    answers = mapOf("club-1" to "Answered"),
                ),
            ),
        )
        assertTrue(
            Questions.needsAnswer(
                listOf(club),
                Participation(
                    completed = true,
                    answers = mapOf(Questions.DEFAULT_QUESTION_ID to "Old answer"),
                ),
            ),
        )
    }

    @Test
    fun `needsAnswer is completed and any applicable answer missing or blank`() {
        val questions = listOf(
            Questions.defaultQuestion,
            Question(
                id = "q1",
                prompt = "Prompt",
                scope = QuestionScope.CLUB,
                createdBy = "alex",
            ),
        )
        val notCompleted = Participation(completed = false)
        assertFalse(Questions.needsAnswer(questions, notCompleted))

        val completedNoAnswers = Participation(completed = true)
        assertTrue(Questions.needsAnswer(questions, completedNoAnswers))

        val partial = Participation(
            completed = true,
            answers = mapOf(Questions.DEFAULT_QUESTION_ID to "great"),
        )
        assertTrue(Questions.needsAnswer(questions, partial))

        val blank = Participation(
            completed = true,
            answers = mapOf(
                Questions.DEFAULT_QUESTION_ID to "great",
                "q1" to "   ",
            ),
        )
        assertTrue(Questions.needsAnswer(questions, blank))

        val complete = Participation(
            completed = true,
            answers = mapOf(
                Questions.DEFAULT_QUESTION_ID to "great",
                "q1" to "answer",
            ),
        )
        assertFalse(Questions.needsAnswer(questions, complete))

        // Book-aware overload only counts questions applicable to that book.
        val itemOther = Question(
            id = "q-other",
            prompt = "Other",
            scope = QuestionScope.ITEM,
            bookId = "book-2",
            createdBy = "alex",
        )
        val all = questions + itemOther
        val answeredForBook1 = Participation(
            completed = true,
            answers = mapOf(
                Questions.DEFAULT_QUESTION_ID to "great",
                "q1" to "answer",
            ),
        )
        assertFalse(Questions.needsAnswer(all, "book-1", answeredForBook1))
        assertTrue(Questions.needsAnswer(all, "book-2", answeredForBook1))

        val mediaQuestion = Question(
            id = "q-tv",
            prompt = "Best episode?",
            scope = QuestionScope.MEDIA_TYPE,
            mediaType = MediaType.TV,
            createdBy = "alex",
        )
        val mediaAll = questions + mediaQuestion
        assertFalse(Questions.needsAnswer(mediaAll, "book-1", answeredForBook1, MediaType.BOOK))
        assertTrue(Questions.needsAnswer(mediaAll, "book-1", answeredForBook1, MediaType.TV))
    }

    @Test
    fun `withAnswer sets trims and clears only on completed participation`() {
        val completed = Participation(completed = true)
        val answered = Questions.withAnswer(completed, "q1", "  Hello  ".trim())
        assertEquals(mapOf("q1" to "Hello"), answered.answers)
        assertTrue(answered.completed)

        val cleared = Questions.withAnswer(answered, "q1", null)
        assertTrue(cleared.answers.isEmpty())

        assertThrows(IllegalArgumentException::class.java) {
            Questions.withAnswer(Participation(completed = false), "q1", "Answer")
        }
    }
}
