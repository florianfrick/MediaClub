package com.flo.mediaclub.backend

import com.flo.mediaclub.domain.ItemActivity
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.Membership
import com.flo.mediaclub.domain.MembershipStatus
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import com.flo.mediaclub.domain.Question
import com.flo.mediaclub.domain.QuestionScope
import com.flo.mediaclub.domain.Questions
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class QuestionsApiTest {
    private class FakeClock(var now: Instant) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
        override fun instant(): Instant = now
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val start = Instant.parse("2026-03-01T18:00:00Z")
    private lateinit var clock: FakeClock
    private lateinit var store: InMemoryClubStore
    private lateinit var api: ClubApi

    @Before
    fun setUp() {
        clock = FakeClock(start)
        store = InMemoryClubStore()
        DevSeed.seed(store, start)
        api = ClubApi(store, clock)
    }

    @Test
    fun `library projects the default question first and legacy answers are empty`() {
        val library = decodeLibrary(api.send(getLibrary("alex")))

        assertEquals(1, library.questions.size)
        val default = library.questions.single()
        assertEquals("default-one-word-review", default.id)
        assertEquals("Give a one word review", default.prompt)
        assertEquals("CLUB", default.scope)
        assertNull(default.bookId)
        assertNull(default.mediaType)
        assertTrue(default.default)
        assertEquals("system", default.createdBy)
        assertTrue(library.questions.all { it.archivedAt == null })

        val alexBook1 = library.books.first { it.id == "book-1" }.participation.getValue("alex")
        assertTrue(alexBook1.answers.isEmpty())
        val alexBook2 = library.books.first { it.id == "book-2" }.participation.getValue("alex")
        assertTrue(alexBook2.answers.isEmpty())
    }

    @Test
    fun `active members can add club and item questions without refreshing item activity`() {
        clock.now = start.plus(Duration.ofHours(1))
        val clubResponse = createQuestion(
            "alex",
            """{"prompt":"  What did you think?  ","scope":"CLUB"}""",
        )
        assertEquals(201, clubResponse.status)
        val clubLibrary = decodeLibrary(clubResponse)
        assertEquals(2, clubLibrary.questions.size)
        assertEquals("default-one-word-review", clubLibrary.questions[0].id)
        val clubQuestion = clubLibrary.questions[1]
        assertTrue(clubQuestion.id.startsWith("question-"))
        assertEquals("What did you think?", clubQuestion.prompt)
        assertEquals("CLUB", clubQuestion.scope)
        assertNull(clubQuestion.bookId)
        assertEquals("alex", clubQuestion.createdBy)
        assertEquals(clock.now.toString(), clubQuestion.createdAt)
        assertEquals(clock.now.toString(), clubQuestion.updatedAt)
        assertNull(clubQuestion.archivedAt)
        assertFalse(clubQuestion.default)

        val records = store.loadClub("book-club")!!
        assertEquals(listOf(clubQuestion.id), records.questions.map { it.id })
        assertEquals(clock.now, records.members.first { it.id == "alex" }.membership.lastWriteAt)
        assertEquals(
            start.minus(Duration.ofDays(2)),
            records.books.first { it.id == "book-1" }.activity.lastActivityAt,
        )
        assertEquals(30, records.books.first { it.id == "book-1" }.activity.window.toDays().toInt())

        clock.now = start.plus(Duration.ofHours(2))
        val itemResponse = createQuestion(
            "maya",
            """{"prompt":"Favorite chapter?","scope":"ITEM","bookId":"book-1"}""",
        )
        assertEquals(201, itemResponse.status)
        val itemLibrary = decodeLibrary(itemResponse)
        val itemQuestion = itemLibrary.questions.last()
        assertEquals("ITEM", itemQuestion.scope)
        assertEquals("book-1", itemQuestion.bookId)
        assertEquals("maya", itemQuestion.createdBy)
        assertEquals(clock.now, store.loadClub("book-club")!!.members.first { it.id == "maya" }.membership.lastWriteAt)
        assertEquals(
            start.minus(Duration.ofDays(2)),
            store.loadClub("book-club")!!.books.first { it.id == "book-1" }.activity.lastActivityAt,
        )
    }

    @Test
    fun `active members can add media type questions and answer them only on matching media`() {
        clock.now = start.plus(Duration.ofHours(1))
        val created = createQuestion(
            "alex",
            """{"prompt":"  Best episode?  ","scope":"MEDIA_TYPE","mediaType":"tv"}""",
        )
        assertEquals(201, created.status)
        val question = decodeLibrary(created).questions.last()
        assertEquals("Best episode?", question.prompt)
        assertEquals("MEDIA_TYPE", question.scope)
        assertEquals("TV", question.mediaType)
        assertNull(question.bookId)
        val records = store.loadClub("book-club")!!
        assertEquals(MediaType.TV, records.questions.single { it.id == question.id }.mediaType)
        assertEquals(
            start.minus(Duration.ofDays(2)),
            records.books.first { it.id == "book-1" }.activity.lastActivityAt,
        )

        val now = clock.now
        store.putMediaIfAbsent(
            MediaRecord(
                provider = "TMDB_TV",
                providerId = "1396",
                title = "Breaking Bad",
                authors = emptyList(),
                totalPages = null,
                audioSeconds = null,
                coverUrl = null,
                releaseYear = 2008,
                fetchedAt = now,
                mediaType = MediaType.TV,
                overview = "Chemistry teacher.",
            ),
        )
        store.addBook(
            "book-club",
            BookItemRecord(
                id = "tv-1",
                mediaId = "tmdb_tv:1396",
                totalChapters = null,
                activity = ItemActivity(now),
                createdAt = now,
            ),
        )
        assertEquals(
            200,
            api.send(
                ApiRequest("POST", "/clubs/book-club/books/tv-1/complete", headers("alex")),
            ).status,
        )

        val answered = setAnswer("alex", "tv-1", question.id, """{"answer":"Ozymandias"}""")
        assertEquals(200, answered.status)
        assertEquals(
            "Ozymandias",
            decodeLibrary(answered).books.first { it.id == "tv-1" }
                .participation.getValue("alex").answers[question.id],
        )
        assertEquals(
            400,
            setAnswer("alex", "book-2", question.id, """{"answer":"Wrong type"}""").status,
        )

        val edited = updateQuestion("maya", question.id, """{"prompt":"Best episode overall?"}""")
        assertEquals(200, edited.status)
        val editedQuestion = decodeLibrary(edited).questions.first { it.id == question.id }
        assertEquals("Best episode overall?", editedQuestion.prompt)
        assertEquals("MEDIA_TYPE", editedQuestion.scope)
        assertEquals("TV", editedQuestion.mediaType)
        assertNull(editedQuestion.bookId)
    }

    @Test
    fun `creating a question validates scope prompt book and membership`() {
        val invalidBodies = listOf(
            """{"prompt":"","scope":"CLUB"}""",
            """{"prompt":"   ","scope":"CLUB"}""",
            """{"prompt":"${"a".repeat(281)}","scope":"CLUB"}""",
            """{"prompt":"Prompt","scope":"MEDIA_TYPE"}""",
            """{"prompt":"Prompt","scope":"MEDIA_TYPE","mediaType":""}""",
            """{"prompt":"Prompt","scope":"MEDIA_TYPE","mediaType":"AUDIO"}""",
            """{"prompt":"Prompt","scope":"MEDIA_TYPE","mediaType":"TV","bookId":"book-1"}""",
            """{"prompt":"Prompt","scope":"CLUB","mediaType":"TV"}""",
            """{"prompt":"Prompt","scope":"ITEM","bookId":"book-1","mediaType":"BOOK"}""",
            """{"prompt":"Prompt","scope":"UNKNOWN"}""",
            """{"prompt":"Prompt"}""",
            """{"scope":"CLUB"}""",
            """{"prompt":"Prompt","scope":"CLUB","bookId":"book-1"}""",
            """{"prompt":"Prompt","scope":"CLUB","bookId":""}""",
            """{"prompt":"Prompt","scope":"ITEM"}""",
            """{"prompt":"Prompt","scope":"ITEM","bookId":"   "}""",
            """{"prompt":"Prompt","scope":"CLUB","extra":true}""",
        )
        invalidBodies.forEach { body ->
            val response = createQuestion("alex", body)
            assertEquals("body=$body", 400, response.status)
        }

        assertEquals(404, createQuestion("alex", """{"prompt":"P","scope":"ITEM","bookId":"missing"}""").status)
        assertEquals(401, api.send(ApiRequest("POST", "/clubs/book-club/questions", body = """{"prompt":"P","scope":"CLUB"}""")).status)
        assertEquals(404, api.send(ApiRequest("POST", "/clubs/missing/questions", headers("alex"), """{"prompt":"P","scope":"CLUB"}""")).status)

        // Archived items are not active books for ITEM questions.
        store.seedClub(
            club = ClubRecord("archived-club", "Archived Club"),
            members = listOf(MemberRecord("alex", "Alex", Membership(status = MembershipStatus.ACTIVE, lastWriteAt = start))),
            books = emptyList(),
            participations = emptyList(),
        )
        val archivedApi = ClubApi(store, clock)
        assertEquals(
            404,
            archivedApi.send(
                ApiRequest(
                    "POST",
                    "/clubs/archived-club/questions",
                    headers("alex"),
                    """{"prompt":"P","scope":"ITEM","bookId":"book-1"}""",
                ),
            ).status,
        )

        // Non-active members cannot add questions.
        assertEquals(200, api.send(ApiRequest("POST", "/clubs/book-club/leave", headers("sam"))).status)
        assertEquals(403, createQuestion("sam", """{"prompt":"P","scope":"CLUB"}""").status)
    }

    @Test
    fun `editing a question changes only its prompt and rejects default or immutable fields`() {
        clock.now = start.plus(Duration.ofHours(1))
        val created = decodeLibrary(
            createQuestion("alex", """{"prompt":"Original","scope":"ITEM","bookId":"book-1"}"""),
        ).questions.last()
        val originalCreatedAt = created.createdAt

        clock.now = start.plus(Duration.ofHours(2))
        val editedResponse = updateQuestion("maya", created.id, """{"prompt":"  Updated prompt  "}""")
        assertEquals(200, editedResponse.status)
        val edited = decodeLibrary(editedResponse).questions.first { it.id == created.id }
        assertEquals("Updated prompt", edited.prompt)
        assertEquals(originalCreatedAt, edited.createdAt)
        assertEquals(clock.now.toString(), edited.updatedAt)
        assertEquals("ITEM", edited.scope)
        assertEquals("book-1", edited.bookId)
        assertEquals("alex", edited.createdBy)
        assertEquals(clock.now, store.loadClub("book-club")!!.members.first { it.id == "maya" }.membership.lastWriteAt)
        assertEquals(
            start.minus(Duration.ofDays(2)),
            store.loadClub("book-club")!!.books.first { it.id == "book-1" }.activity.lastActivityAt,
        )

        assertEquals(400, updateQuestion("alex", "default-one-word-review", """{"prompt":"Changed"}""").status)
        val badBodies = listOf(
            """{}""",
            """{"prompt":""}""",
            """{"prompt":"   "}""",
            """{"prompt":"${"a".repeat(281)}"}""",
            """{"prompt":123}""",
            """{"prompt":"P","scope":"CLUB"}""",
            """{"prompt":"P","bookId":"book-1"}""",
            """{"prompt":"P","extra":true}""",
        )
        badBodies.forEach { body ->
            assertEquals("body=$body", 400, updateQuestion("alex", created.id, body).status)
        }
        assertEquals(404, updateQuestion("alex", "question-missing", """{"prompt":"P"}""").status)

        val archived = Question(
            id = "question-archived",
            prompt = "Old",
            scope = QuestionScope.CLUB,
            createdBy = "alex",
            createdAt = start,
            updatedAt = start,
            archivedAt = start.plusSeconds(10),
        )
        store.seedClub(
            club = ClubRecord("archived-club", "Archived Club"),
            members = listOf(MemberRecord("alex", "Alex", Membership(status = MembershipStatus.ACTIVE, lastWriteAt = start))),
            books = emptyList(),
            participations = emptyList(),
            questions = listOf(archived),
        )
        val archivedApi = ClubApi(store, clock)
        assertEquals(
            404,
            archivedApi.send(
                ApiRequest(
                    "PUT",
                    "/clubs/archived-club/questions/question-archived",
                    headers("alex"),
                    """{"prompt":"New"}""",
                ),
            ).status,
        )

        assertEquals(200, api.send(ApiRequest("POST", "/clubs/book-club/leave", headers("sam"))).status)
        assertEquals(403, updateQuestion("sam", created.id, """{"prompt":"Nope"}""").status)
    }

    @Test
    fun `answering saves on participation validates completion and refreshes activity`() {
        clock.now = start.plus(Duration.ofHours(3))
        val answerResponse = setAnswer(
            "alex",
            "book-2",
            "default-one-word-review",
            """{"answer":"  Masterpiece  "}""",
        )
        assertEquals(200, answerResponse.status)
        val library = decodeLibrary(answerResponse)
        val alexBook2 = library.books.first { it.id == "book-2" }.participation.getValue("alex")
        assertEquals(mapOf("default-one-word-review" to "Masterpiece"), alexBook2.answers)
        assertTrue(alexBook2.completed)
        assertNull(alexBook2.rating)
        val records = store.loadClub("book-club")!!
        val book2 = records.books.first { it.id == "book-2" }
        assertEquals(clock.now, book2.activity.lastActivityAt)
        assertEquals(7, book2.activity.window.toDays().toInt())
        assertEquals(clock.now, records.members.first { it.id == "alex" }.membership.lastWriteAt)

        // Other club members see the answer like a rating.
        val mayaView = decodeLibrary(api.send(getLibrary("maya")))
        assertEquals(
            mapOf("default-one-word-review" to "Masterpiece"),
            mayaView.books.first { it.id == "book-2" }.participation.getValue("alex").answers,
        )

        // Clearing with blank or null removes the key and still refreshes activity.
        clock.now = start.plus(Duration.ofHours(4))
        val cleared = decodeLibrary(
            setAnswer("alex", "book-2", "default-one-word-review", """{"answer":"   "}"""),
        )
        assertTrue(
            cleared.books.first { it.id == "book-2" }.participation.getValue("alex").answers.isEmpty(),
        )
        assertEquals(clock.now, store.loadClub("book-club")!!.books.first { it.id == "book-2" }.activity.lastActivityAt)

        assertEquals(
            200,
            setAnswer("alex", "book-2", "default-one-word-review", """{"answer":"Again"}""").status,
        )
        val nullCleared = decodeLibrary(
            setAnswer("alex", "book-2", "default-one-word-review", """{"answer":null}"""),
        )
        assertTrue(
            nullCleared.books.first { it.id == "book-2" }.participation.getValue("alex").answers.isEmpty(),
        )

        // Club questions work on any completed book; ITEM questions only on their book.
        val clubQuestion = decodeLibrary(
            createQuestion("alex", """{"prompt":"Club question","scope":"CLUB"}"""),
        ).questions.first { it.prompt == "Club question" }
        assertEquals(
            200,
            setAnswer("alex", "book-2", clubQuestion.id, """{"answer":"Club answer"}""").status,
        )
        val itemQuestion = decodeLibrary(
            createQuestion("alex", """{"prompt":"Book 2 question","scope":"ITEM","bookId":"book-2"}"""),
        ).questions.first { it.prompt == "Book 2 question" }
        assertEquals(
            200,
            setAnswer("alex", "book-2", itemQuestion.id, """{"answer":"Book 2 answer"}""").status,
        )
        val otherBookItem = decodeLibrary(
            createQuestion("alex", """{"prompt":"Book 1 question","scope":"ITEM","bookId":"book-1"}"""),
        ).questions.first { it.prompt == "Book 1 question" }
        assertEquals(
            400,
            setAnswer("alex", "book-2", otherBookItem.id, """{"answer":"Wrong book"}""").status,
        )

        // A book must be completed before answering.
        assertEquals(
            409,
            setAnswer("alex", "book-1", "default-one-word-review", """{"answer":"Not done"}""").status,
        )
        assertEquals(
            404,
            setAnswer("alex", "book-missing", "default-one-word-review", """{"answer":"X"}""").status,
        )
        assertEquals(
            404,
            setAnswer("alex", "book-2", "question-missing", """{"answer":"X"}""").status,
        )

        val badBodies = listOf(
            """{}""",
            """{"answer":123}""",
            """{"answer":true}""",
            """{"answer":[]}""",
            """{"answer":"X","extra":true}""",
            """{"answer":"${"c".repeat(2001)}"}""",
        )
        badBodies.forEach { body ->
            assertEquals(
                "body=$body",
                400,
                setAnswer("alex", "book-2", "default-one-word-review", body).status,
            )
        }
        assertEquals(403, setAnswer("zoe", "book-2", "default-one-word-review", """{"answer":"X"}""").status)
        assertEquals(401, api.send(ApiRequest("PUT", "/clubs/book-club/books/book-2/answers/default-one-word-review", body = """{"answer":"X"}""")).status)

        // Non-active members cannot answer.
        assertEquals(200, api.send(ApiRequest("POST", "/clubs/book-club/leave", headers("sam"))).status)
        assertEquals(
            403,
            setAnswer("sam", "book-2", "default-one-word-review", """{"answer":"X"}""").status,
        )
    }

    @Test
    fun `batch answers endpoint saves multiple answers atomically and validates payloads`() {
        val saved = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/book-2/answers",
                headers("alex"),
                """{"answers":{"default-one-word-review":"  Masterpiece  "}}""",
            ),
        )
        assertEquals(200, saved.status)
        assertEquals(
            "Masterpiece",
            decodeLibrary(saved).books.first { it.id == "book-2" }
                .participation.getValue("alex").answers["default-one-word-review"],
        )
        val cleared = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/book-2/answers",
                headers("alex"),
                """{"answers":{"default-one-word-review":null}}""",
            ),
        )
        assertEquals(200, cleared.status)
        assertTrue(
            decodeLibrary(cleared).books.first { it.id == "book-2" }
                .participation.getValue("alex").answers.isEmpty(),
        )

        val badBodies = listOf(
            """{}""",
            """{"answers":[]}""",
            """{"answers":{"default-one-word-review":123}}""",
            """{"answers":{"default-one-word-review":"X"},"extra":true}""",
            """{"answers":{"default-one-word-review":"${"c".repeat(2001)}"}}""",
        )
        badBodies.forEach { body ->
            assertEquals(
                "body=$body",
                400,
                api.send(
                    ApiRequest(
                        "PUT",
                        "/clubs/book-club/books/book-2/answers",
                        headers("alex"),
                        body,
                    ),
                ).status,
            )
        }
        assertEquals(
            404,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/books/book-2/answers",
                    headers("alex"),
                    """{"answers":{"question-missing":"X"}}""",
                ),
            ).status,
        )
        assertEquals(
            409,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/books/book-1/answers",
                    headers("alex"),
                    """{"answers":{"default-one-word-review":"X"}}""",
                ),
            ).status,
        )
        assertEquals(403, api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/book-2/answers",
                headers("zoe"),
                """{"answers":{"default-one-word-review":"X"}}""",
            ),
        ).status)
    }

    @Test
    fun `clearing completion clears answers and archived questions cannot be answered`() {
        assertEquals(
            200,
            setAnswer("alex", "book-2", "default-one-word-review", """{"answer":"Keep me"}""").status,
        )
        val reread = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/book-2/progress",
                headers("alex"),
                """{"method":"PAGES","current":100,"total":272}""",
            ),
        )
        assertEquals(200, reread.status)
        val afterReread = decodeLibrary(api.send(getLibrary("alex")))
        val alexBook2 = afterReread.books.first { it.id == "book-2" }.participation.getValue("alex")
        assertFalse(alexBook2.completed)
        assertNull(alexBook2.completedAt)
        assertNull(alexBook2.rating)
        assertFalse(alexBook2.liked)
        assertTrue(alexBook2.answers.isEmpty())

        // Re-complete without restoring old answers; then archive a question.
        assertEquals(200, api.send(ApiRequest("POST", "/clubs/book-club/books/book-2/complete", headers("alex"))).status)
        val afterRecomplete = decodeLibrary(api.send(getLibrary("alex")))
            .books.first { it.id == "book-2" }.participation.getValue("alex")
        assertTrue(afterRecomplete.completed)
        assertTrue(afterRecomplete.answers.isEmpty())
        val archived = Question(
            id = "question-archived",
            prompt = "Old",
            scope = QuestionScope.CLUB,
            createdBy = "alex",
            createdAt = start,
            updatedAt = start,
            archivedAt = start.plusSeconds(10),
        )
        store.seedClub(
            club = ClubRecord("archived-club", "Archived Club"),
            members = listOf(
                MemberRecord("alex", "Alex", Membership(status = MembershipStatus.ACTIVE, lastWriteAt = start)),
            ),
            books = listOf(
                BookRecord(
                    id = "book-1",
                    mediaId = "hardcover:seed-1",
                    title = "Book",
                    authors = listOf("Author"),
                    activity = ItemActivity(lastActivityAt = start),
                    createdAt = start,
                ),
            ),
            participations = listOf(
                ParticipationRecord(
                    bookId = "book-1",
                    memberId = "alex",
                    participation = Participation(
                        progress = Progress.Tracked(ProgressMethod.PAGES, 100, 100),
                        completed = true,
                    ),
                    version = 1,
                ),
            ),
            questions = listOf(archived),
        )
        val archivedApi = ClubApi(store, clock)
        val archivedLibrary = decodeLibrary(
            archivedApi.send(ApiRequest("GET", "/clubs/archived-club/library", headers("alex"))),
        )
        assertEquals(listOf("default-one-word-review"), archivedLibrary.questions.map { it.id })
        assertEquals(
            404,
            archivedApi.send(
                ApiRequest(
                    "PUT",
                    "/clubs/archived-club/books/book-1/answers/question-archived",
                    headers("alex"),
                    """{"answer":"X"}""",
                ),
            ).status,
        )
    }

    @Test
    fun `answers follow the same visibility as rating when club access is revoked`() {
        store.seedClub(
            club = ClubRecord("private-club", "Private Club"),
            members = listOf(
                MemberRecord("alex", "Alex", Membership(status = MembershipStatus.ACTIVE, lastWriteAt = start)),
                MemberRecord("maya", "Maya", Membership(status = MembershipStatus.ACTIVE, lastWriteAt = start)),
            ),
            books = listOf(
                BookRecord(
                    id = "book-1",
                    mediaId = "hardcover:seed-1",
                    title = "Book",
                    authors = listOf("Author"),
                    activity = ItemActivity(lastActivityAt = start),
                    createdAt = start,
                ),
            ),
            participations = listOf(
                ParticipationRecord(
                    bookId = "book-1",
                    memberId = "alex",
                    participation = Participation(
                        progress = Progress.Tracked(ProgressMethod.PAGES, 100, 100),
                        completed = true,
                        answers = mapOf("default-one-word-review" to "Hidden from club"),
                    ),
                    version = 1,
                ),
            ),
        )
        val hiddenAt = start.minus(Duration.ofDays(1))
        store.joinClub(
            "private-club",
            MemberRecord(
                "alex",
                "Alex",
                Membership(
                    status = MembershipStatus.ACTIVE,
                    lastWriteAt = start,
                    clubDataHiddenAt = hiddenAt,
                ),
            ),
            isNewMember = false,
        )

        val mayaView = decodeLibrary(api.send(getLibrary("maya", clubId = "private-club")))
        assertNull(mayaView.books.single().participation["alex"])

        val alexView = decodeLibrary(api.send(getLibrary("alex", clubId = "private-club")))
        assertEquals(
            mapOf("default-one-word-review" to "Hidden from club"),
            alexView.books.single().participation.getValue("alex").answers,
        )
    }

    @Test
    fun `delete question proposals validate the question id, custom, and default question`() {
        val created = decodeLibrary(
            createQuestion("alex", """{"prompt":"Custom","scope":"CLUB"}"""),
        ).questions.last()
        val createProposal: (String) -> ApiResponse = { body ->
            api.send(
                ApiRequest(
                    "POST",
                    "/clubs/book-club/proposals",
                    headers("alex"),
                    body,
                ),
            )
        }
        assertEquals(400, createProposal("""{"kind":"DELETE_QUESTION"}""").status)
        assertEquals(400, createProposal("""{"kind":"DELETE_QUESTION","questionId":" "}""").status)
        assertEquals(
            404,
            createProposal("""{"kind":"DELETE_QUESTION","questionId":"question-missing"}""").status,
        )
        assertEquals(
            201,
            createProposal("""{"kind":"DELETE_QUESTION","questionId":"${created.id}"}""").status,
        )
        assertEquals(
            201,
            createProposal("""{"kind":"DELETE_QUESTION","questionId":"default-one-word-review"}""").status,
        )
        val records = store.loadClub("book-club")!!
        val tombstone = records.questions.single { it.id == Questions.DEFAULT_QUESTION_ID }
        assertTrue(tombstone.default)
        assertEquals(clock.now, tombstone.archivedAt)
        val library = decodeLibrary(api.send(getLibrary("alex")))
        assertTrue(library.questions.isEmpty())
    }

    @Test
    fun `deleted default question is hidden from previews and rejects new answers while keeping old ones`() {
        // Keep an old answer on the member-owned participation row before deleting the default.
        assertEquals(
            200,
            setAnswer("alex", "book-2", "default-one-word-review", """{"answer":"Old answer"}""").status,
        )
        val questionId = Questions.DEFAULT_QUESTION_ID
        val permissions = { deleteQuestion: String ->
            """{"deleteItem":"PROPOSE","deleteQuestion":"$deleteQuestion","deleteSeries":"PROPOSE",""" +
                """"kickMember":"PROPOSE","revokeMemberData":"PROPOSE","deleteClub":"PROPOSE","linkPermission":"REQUEST"}"""
        }
        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/permissions",
                    headers("alex"),
                    permissions("OFF"),
                ),
            ).status,
        )
        assertEquals(
            403,
            api.send(
                ApiRequest(
                    "POST",
                    "/clubs/book-club/proposals",
                    headers("sam"),
                    """{"kind":"DELETE_QUESTION","questionId":"$questionId"}""",
                ),
            ).status,
        )
        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/permissions",
                    headers("alex"),
                    permissions("PROPOSE"),
                ),
            ).status,
        )
        val created = api.send(
            ApiRequest(
                "POST",
                "/clubs/book-club/proposals",
                headers("sam"),
                """{"kind":"DELETE_QUESTION","questionId":"$questionId"}""",
            ),
        )
        assertEquals(201, created.status)
        val pending = decodeProposals(created).proposals.last {
            it.kind == "DELETE_QUESTION" && it.questionId == questionId && it.outcome == "PENDING"
        }
        assertTrue(
            "default question stays until owner approval",
            decodeLibrary(api.send(getLibrary("alex"))).questions.any { it.id == questionId },
        )
        assertEquals(
            409,
            api.send(
                ApiRequest(
                    "POST",
                    "/clubs/book-club/proposals",
                    headers("maya"),
                    """{"kind":"DELETE_QUESTION","questionId":"$questionId"}""",
                ),
            ).status,
        )
        val approved = api.send(
            ApiRequest(
                "POST",
                "/clubs/book-club/proposals/${pending.id}/approve",
                headers("alex"),
            ),
        )
        assertEquals(200, approved.status)

        val library = decodeLibrary(api.send(getLibrary("alex")))
        assertTrue(library.questions.none { it.id == questionId })
        val book2 = library.books.first { it.id == "book-2" }
        val alexBook2 = book2.participation.getValue("alex")
        assertTrue(alexBook2.answers.isEmpty())
        val storedAnswers = store.loadMemberItems("alex")
            .first { it.media.mediaId == "hardcover:seed-2" }
            .participation.answers
        assertEquals("Old answer", storedAnswers[questionId])

        assertEquals(
            404,
            setAnswer("alex", "book-2", questionId, """{"answer":"Again"}""").status,
        )
        assertEquals(
            404,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/books/book-2/answers",
                    headers("alex"),
                    """{"answers":{"$questionId":"Again"}}""",
                ),
            ).status,
        )

        // Public read-only previews omit the deleted default too.
        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/privacy",
                    headers("alex"),
                    """{"privacy":"PUBLIC"}""",
                ),
            ).status,
        )
        val invite = json.decodeFromString(
            InviteResponse.serializer(),
            api.send(
                ApiRequest(
                    "POST",
                    "/clubs/book-club/invites",
                    headers("alex"),
                    """{"kind":"INVITE"}""",
                ),
            ).body,
        )
        val preview = api.send(ApiRequest("GET", "/public/invites/${invite.code}"))
        assertEquals(200, preview.status)
        val publicClub = json.decodeFromString(PublicClubResponse.serializer(), preview.body)
        assertTrue(publicClub.questions.isEmpty())
    }

    private fun createQuestion(userId: String, body: String): ApiResponse = api.send(
        ApiRequest(
            method = "POST",
            path = "/clubs/book-club/questions",
            headers = headers(userId),
            body = body,
        ),
    )

    private fun updateQuestion(userId: String, questionId: String, body: String): ApiResponse = api.send(
        ApiRequest(
            method = "PUT",
            path = "/clubs/book-club/questions/$questionId",
            headers = headers(userId),
            body = body,
        ),
    )

    private fun setAnswer(
        userId: String,
        bookId: String,
        questionId: String,
        body: String,
    ): ApiResponse = api.send(
        ApiRequest(
            method = "PUT",
            path = "/clubs/book-club/books/$bookId/answers/$questionId",
            headers = headers(userId),
            body = body,
        ),
    )

    private fun ClubApi.send(request: ApiRequest): ApiResponse =
        handle(request.copy(authenticatedUserId = DevIdentity.fromHeaders(request.headers)))

    private fun getLibrary(
        userId: String,
        clubId: String = "book-club",
    ): ApiRequest = ApiRequest(
        method = "GET",
        path = "/clubs/$clubId/library",
        headers = headers(userId),
    )

    private fun headers(userId: String): Map<String, String> = mapOf(
        DevIdentity.HEADER_USER_ID to userId,
    )

    private fun decodeLibrary(response: ApiResponse): LibraryResponse =
        json.decodeFromString(LibraryResponse.serializer(), response.body)

    private fun decodeProposals(response: ApiResponse): ProposalsResponse =
        json.decodeFromString(ProposalsResponse.serializer(), response.body)
}
