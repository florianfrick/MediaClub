package com.flo.mediaclub.backend

import com.flo.mediaclub.domain.ItemShare
import com.flo.mediaclub.domain.Membership
import com.flo.mediaclub.domain.MembershipStatus
import com.flo.mediaclub.domain.NotificationKind
import com.flo.mediaclub.domain.Participation
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class ClubApiTest {
    private class FakeClock(var now: Instant) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
        override fun instant(): Instant = now
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val start = Instant.parse("2026-03-01T18:00:00Z")
    private lateinit var clock: FakeClock
    private lateinit var store: InMemoryClubStore
    private lateinit var metadata: FakeMetadataProvider
    private lateinit var chapterMetadata: FakeChapterMetadataProvider
    private lateinit var api: ClubApi

    private class FakeChapterMetadataProvider : ChapterMetadataProvider {
        var result: ChapterMetadata? = null
        var failure: RuntimeException? = null
        val calls = mutableListOf<Triple<String?, String?, Int?>>()

        override fun fetch(isbn13: String?, isbn10: String?, totalPages: Int?): ChapterMetadata? {
            calls += Triple(isbn13, isbn10, totalPages)
            failure?.let { throw it }
            return result
        }
    }

    private class FakeMetadataProvider : BookMetadataProvider {
        var searchResults: List<BookMetadata> = emptyList()
        var books: Map<String, BookMetadata> = emptyMap()
        var failure: RuntimeException? = null
        var searchCalls = 0
        var fetchCalls = 0

        override fun search(query: String): List<BookMetadata> {
            searchCalls += 1
            failure?.let { throw it }
            return searchResults
        }

        override fun fetchBook(providerId: String): BookMetadata? {
            fetchCalls += 1
            failure?.let { throw it }
            return books[providerId]
        }
    }

    @Before
    fun setUp() {
        clock = FakeClock(start)
        store = InMemoryClubStore()
        DevSeed.seed(store, start)
        metadata = FakeMetadataProvider().apply {
            books = mapOf(
                "101" to BookMetadata(
                    providerId = "101",
                    title = "New Book",
                    authors = listOf("Some Author", "Second Author"),
                    totalPages = 320,
                    audioSeconds = 3600,
                    coverUrl = "https://example.com/cover.jpg",
                    releaseYear = 2024,
                    isbn13 = "9780000000101",
                    isbn10 = "0000000101",
                ),
                "102" to BookMetadata(
                    providerId = "102",
                    title = "Dune",
                    authors = listOf("Frank Herbert"),
                ),
            )
        }
        chapterMetadata = FakeChapterMetadataProvider()
        api = ClubApi(store, clock, metadata, chapterMetadataProvider = chapterMetadata)
    }

    @Test
    fun `library returns club members current member and seeded books`() {
        val response = api.send(getLibrary("alex"))

        assertEquals(200, response.status)
        val library = decodeLibrary(response)
        assertEquals("book-club", library.club.id)
        assertEquals("Book Club", library.club.name)
        assertEquals("PRIVATE", library.club.privacy)
        assertEquals(listOf("alex", "maya", "sam"), library.members.map { it.id })
        assertEquals("alex", library.currentMemberId)
        assertEquals(listOf("book-1", "book-2", "book-3"), library.books.map { it.id })

        val first = library.books[0]
        assertEquals("The Left Hand of Darkness", first.title)
        assertEquals(listOf("Ursula K. Le Guin"), first.authors)
        assertEquals(304, first.totalPages)
        assertEquals(20, first.totalChapters)
        assertEquals(8.4, first.providerRating!!, 0.0)
        assertEquals(4821, first.providerRatingCount)
        val alexFirst = first.participation.getValue("alex")
        assertEquals(ProgressDto("PAGES", 152, 304), alexFirst.progress)
        assertFalse(alexFirst.completed)
        assertNull(alexFirst.completedAt)
        assertEquals(ProgressDto("CHAPTERS", 5, 20), first.participation.getValue("maya").progress)
        assertNull(first.participation["sam"])

        val second = library.books[1]
        val alexSecond = second.participation.getValue("alex")
        assertEquals(ProgressDto("PAGES", 272, 272), alexSecond.progress)
        assertTrue(alexSecond.completed)
        assertEquals(start.minus(Duration.ofDays(12)).toString(), alexSecond.completedAt)
        assertEquals(ProgressDto("PAGES", 204, 272), second.participation.getValue("maya").progress)
        assertEquals(
            ProgressDto("CHAPTERS", 40, 44),
            second.participation.getValue("sam").progress,
        )

        val third = library.books[2]
        assertEquals(
            ProgressDto("PAGES", 100, 496),
            third.participation.getValue("sam").progress,
        )
        assertFalse(third.participation.containsKey("alex"))
    }

    @Test
    fun `adding a book auto-starts the adder at zero percent reading activity`() {
        val response = api.send(
            ApiRequest(
                method = "POST",
                path = "/clubs/book-club/books",
                headers = headers("alex"),
                body = """{"hardcoverId":"101","totalChapters":12}""",
            ),
        )

        assertEquals(201, response.status)
        val library = decodeLibrary(response)
        assertEquals(4, library.books.size)
        val added = library.books.last()
        assertEquals("book-hardcover-101", added.id)
        assertEquals("New Book", added.title)
        assertEquals(listOf("Some Author", "Second Author"), added.authors)
        assertEquals(320, added.totalPages)
        assertEquals(12, added.totalChapters)
        assertEquals(3600, added.audioSeconds)
        assertEquals("https://example.com/cover.jpg", added.coverUrl)
        assertEquals(2024, added.releaseYear)
        val starter = added.participation.getValue("alex")
        assertEquals(ProgressDto("PAGES", 0, 320), starter.progress)
        assertFalse(starter.completed)
        assertNull(starter.completedAt)
        assertEquals(start.toString(), starter.lastReadingActivityAt)

        val fetched = decodeLibrary(api.send(getLibrary("alex")))
        assertEquals(4, fetched.books.size)
        assertNotNull(fetched.books.firstOrNull { it.id == added.id })

        val duplicateStore = InMemoryClubStore()
        DevSeed.seed(duplicateStore, start)
        val duplicateApi = ClubApi(duplicateStore, clock, metadata)
        val first = duplicateApi.send(
            ApiRequest(
                method = "POST",
                path = "/clubs/book-club/books",
                headers = headers("alex"),
                body = """{"hardcoverId":"101","totalChapters":12}""",
            ),
        )
        val second = duplicateApi.send(
            ApiRequest(
                method = "POST",
                path = "/clubs/book-club/books",
                headers = headers("alex"),
                body = """{"hardcoverId":"101","totalChapters":12}""",
            ),
        )
        assertEquals(201, first.status)
        assertEquals(200, second.status)
        assertEquals(1, decodeLibrary(second).books.count { it.id == "book-hardcover-101" })
    }

    @Test
    fun `item write routes require active membership and adding a book records last write`() {
        val writeAt = start.plus(Duration.ofDays(30))
        clock.now = writeAt
        val added = api.send(
            ApiRequest(
                method = "POST",
                path = "/clubs/book-club/books",
                headers = headers("maya"),
                body = """{"hardcoverId":"101"}""",
            ),
        )
        assertEquals(201, added.status)
        assertEquals(
            writeAt,
            store.loadClub("book-club")!!.members.first { it.id == "maya" }.membership.lastWriteAt,
        )

        assertEquals(
            200,
            api.send(
                ApiRequest(
                    method = "POST",
                    path = "/clubs/book-club/leave",
                    headers = headers("maya"),
                ),
            ).status,
        )
        assertEquals(
            403,
            api.send(
                ApiRequest(
                    method = "POST",
                    path = "/clubs/book-club/books",
                    headers = headers("maya"),
                    body = """{"hardcoverId":"102"}""",
                ),
            ).status,
        )
        assertEquals(
            403,
            api.send(
                ApiRequest(
                    method = "PUT",
                    path = "/clubs/book-club/books/book-1/progress",
                    headers = headers("maya"),
                    body = """{"method":"PAGES","current":10,"total":100}""",
                ),
            ).status,
        )
    }

    @Test
    fun `adding a book without metadata totals records untracked reading activity`() {
        val response = api.send(
            ApiRequest(
                method = "POST",
                path = "/clubs/book-club/books",
                headers = headers("alex"),
                body = """{"hardcoverId":"102"}""",
            ),
        )

        assertEquals(201, response.status)
        val starter = decodeLibrary(response).books.single { it.id == "book-hardcover-102" }
            .participation.getValue("alex")
        assertNull(starter.progress)
        assertFalse(starter.completed)
        assertEquals(start.toString(), starter.lastReadingActivityAt)
    }

    @Test
    fun `adding a book fills chapter metadata automatically and manual totals override it`() {
        chapterMetadata.result = ChapterMetadata(
            totalChapters = 2,
            chapterStartPages = listOf(1, 160),
        )
        val response = api.send(
            ApiRequest(
                method = "POST",
                path = "/clubs/book-club/books",
                headers = headers("alex"),
                body = """{"hardcoverId":"101"}""",
            ),
        )

        assertEquals(201, response.status)
        val added = decodeLibrary(response).books.first { it.id == "book-hardcover-101" }
        assertEquals(2, added.totalChapters)
        assertEquals(listOf(1, 160), added.chapterStartPages)
        assertEquals(
            listOf(Triple("9780000000101", "0000000101", 320)),
            chapterMetadata.calls,
        )

        val manualStore = InMemoryClubStore()
        DevSeed.seed(manualStore, start)
        val manualApi = ClubApi(
            manualStore,
            clock,
            metadata,
            chapterMetadataProvider = chapterMetadata,
        )
        val manualResponse = manualApi.send(
            ApiRequest(
                method = "POST",
                path = "/clubs/book-club/books",
                headers = headers("alex"),
                body = """{"hardcoverId":"101","totalChapters":12}""",
            ),
        )
        assertEquals(201, manualResponse.status)
        val manualAdded = decodeLibrary(manualResponse)
            .books
            .first { it.id == "book-hardcover-101" }
        assertEquals(12, manualAdded.totalChapters)
        assertTrue(manualAdded.chapterStartPages.isEmpty())
    }

    @Test
    fun `adding a book already in the shared catalogue skips external lookups`() {
        val cachedStore = InMemoryClubStore()
        DevSeed.seed(cachedStore, start)
        cachedStore.putMediaIfAbsent(
            MediaRecord(
                provider = MediaRecord.PROVIDER_HARDCOVER,
                providerId = "101",
                title = "Cached Book",
                authors = listOf("Cached Author"),
                totalPages = 320,
                audioSeconds = null,
                coverUrl = null,
                releaseYear = 2024,
                fetchedAt = start,
                totalChapters = 2,
                chapterStartPages = listOf(1, 160),
            ),
        )
        val cachedMetadata = FakeMetadataProvider().apply {
            failure = IllegalStateException("should not call Hardcover for cached media")
        }
        val cachedChapters = FakeChapterMetadataProvider().apply {
            failure = IllegalStateException("should not call Open Library for cached media")
        }
        val cachedApi = ClubApi(
            cachedStore,
            clock,
            cachedMetadata,
            chapterMetadataProvider = cachedChapters,
        )

        val response = cachedApi.send(
            ApiRequest(
                method = "POST",
                path = "/clubs/book-club/books",
                headers = headers("alex"),
                body = """{"hardcoverId":"101"}""",
            ),
        )

        assertEquals(201, response.status)
        val added = decodeLibrary(response).books.first { it.id == "book-hardcover-101" }
        assertEquals("Cached Book", added.title)
        assertEquals(2, added.totalChapters)
        assertEquals(listOf(1, 160), added.chapterStartPages)
        assertEquals(0, cachedMetadata.fetchCalls)
        assertTrue(cachedChapters.calls.isEmpty())
    }

    @Test
    fun `chapter metadata lookup failure does not block adding a book`() {
        chapterMetadata.failure = IllegalStateException("Open Library down")
        val response = api.send(
            ApiRequest(
                method = "POST",
                path = "/clubs/book-club/books",
                headers = headers("alex"),
                body = """{"hardcoverId":"101"}""",
            ),
        )

        assertEquals(201, response.status)
        val added = decodeLibrary(response).books.first { it.id == "book-hardcover-101" }
        assertNull(added.totalChapters)
        assertTrue(added.chapterStartPages.isEmpty())
    }

    @Test
    fun `adding an existing book returns the snapshot without calling Hardcover`() {
        val first = api.send(
            ApiRequest(
                method = "POST",
                path = "/clubs/book-club/books",
                headers = headers("alex"),
                body = """{"hardcoverId":"101","totalChapters":12}""",
            ),
        )
        assertEquals(201, first.status)
        val callsAfterFirst = metadata.fetchCalls
        assertEquals(1, callsAfterFirst)
        assertEquals(1, chapterMetadata.calls.size)

        metadata.failure = MetadataUnavailableException("Hardcover is down")
        val duplicateWhileUnavailable = api.send(
            ApiRequest(
                method = "POST",
                path = "/clubs/book-club/books",
                headers = headers("alex"),
                body = """{"hardcoverId":" 00101 ","totalChapters":99}""",
            ),
        )
        assertEquals(200, duplicateWhileUnavailable.status)
        assertEquals(callsAfterFirst, metadata.fetchCalls)
        val library = decodeLibrary(duplicateWhileUnavailable)
        assertEquals(1, library.books.count { it.id == "book-hardcover-101" })
        assertEquals(
            12,
            library.books.single { it.id == "book-hardcover-101" }.totalChapters,
        )

        metadata.failure = MetadataUpstreamException("Hardcover rejected the response")
        val duplicateWhileUpstreamFails = api.send(
            ApiRequest(
                method = "POST",
                path = "/clubs/book-club/books",
                headers = headers("alex"),
                body = """{"hardcoverId":"101"}""",
            ),
        )
        assertEquals(200, duplicateWhileUpstreamFails.status)
        assertEquals(callsAfterFirst, metadata.fetchCalls)
    }

    @Test
    fun `add book validates input before contacting Hardcover`() {
        metadata.failure = MetadataUnavailableException("should not be called")
        val badBodies = listOf(
            null,
            "",
            "not json",
            """{}""",
            """{"hardcoverId":"   "}""",
            """{"hardcoverId":"101","totalChapters":0}""",
            """{"hardcoverId":"101","totalChapters":-3}""",
        )
        badBodies.forEach { body ->
            val response = api.send(
                ApiRequest(
                    method = "POST",
                    path = "/clubs/book-club/books",
                    headers = headers("alex"),
                    body = body,
                ),
            )
            assertEquals("body=$body", 400, response.status)
        }
        assertEquals(0, metadata.fetchCalls)
    }

    @Test
    fun `searching books maps provider results and errors`() {
        metadata.searchResults = listOf(
            BookMetadata(
                providerId = "202",
                title = "Found Book",
                authors = listOf("Author"),
                totalPages = 200,
                coverUrl = "https://example.com/found.jpg",
                releaseYear = 2001,
            ),
        )
        val response = api.send(
            ApiRequest(
                method = "GET",
                path = "/books/search",
                headers = headers("alex"),
                rawQuery = "q=Project%20Hail%20Mary",
            ),
        )
        assertEquals(200, response.status)
        val parsed = json.decodeFromString(BookSearchResponse.serializer(), response.body)
        assertEquals(
            BookSearchResultDto(
                hardcoverId = "202",
                title = "Found Book",
                authors = listOf("Author"),
                totalPages = 200,
                coverUrl = "https://example.com/found.jpg",
                releaseYear = 2001,
            ),
            parsed.results.single(),
        )

        assertEquals(
            400,
            api.send(ApiRequest("GET", "/books/search", headers("alex"), rawQuery = "q=%20")).status,
        )
        assertEquals(
            401,
            api.send(ApiRequest("GET", "/books/search", rawQuery = "q=dune")).status,
        )

        metadata.failure = MetadataUnavailableException("busy")
        assertEquals(
            503,
            api.send(ApiRequest("GET", "/books/search", headers("alex"), rawQuery = "q=dune")).status,
        )
        metadata.failure = MetadataUpstreamException("bad response")
        assertEquals(
            502,
            api.send(ApiRequest("GET", "/books/search", headers("alex"), rawQuery = "q=dune")).status,
        )

        metadata.failure = null
        assertEquals(
            404,
            api.send(
                ApiRequest(
                    "POST",
                    "/clubs/book-club/books",
                    headers("alex"),
                    """{"hardcoverId":"missing"}""",
                ),
            ).status,
        )
        metadata.failure = MetadataUnavailableException("busy")
        assertEquals(
            503,
            api.send(
                ApiRequest(
                    "POST",
                    "/clubs/book-club/books",
                    headers("alex"),
                    """{"hardcoverId":"101"}""",
                ),
            ).status,
        )
        metadata.failure = MetadataUpstreamException("bad")
        assertEquals(
            502,
            api.send(
                ApiRequest(
                    "POST",
                    "/clubs/book-club/books",
                    headers("alex"),
                    """{"hardcoverId":"101"}""",
                ),
            ).status,
        )
    }

    @Test
    fun `reading activity timestamps record progress and completion only`() {
        fun alexBook1(memberId: String = "alex") =
            decodeLibrary(api.send(getLibrary(memberId))).books.first { it.id == "book-1" }

        val initial = alexBook1("sam")
        assertNull(initial.participation["sam"])

        clock.now = start.plus(Duration.ofDays(1))
        val beforeJoining = api.send(
            ApiRequest(
                method = "POST",
                path = "/clubs/book-club/books/book-1/complete-before-joining",
                headers = headers("sam"),
            ),
        )
        assertEquals(200, beforeJoining.status)
        assertFalse(beforeJoining.body.contains("readingHistory"))
        assertFalse(beforeJoining.body.contains("\"activity\""))
        val beforeJoiningSam = decodeLibrary(beforeJoining).books.first { it.id == "book-1" }
            .participation.getValue("sam")
        assertTrue(beforeJoiningSam.completed)
        assertNull(beforeJoiningSam.lastReadingActivityAt)
        val freshRow = store.loadClub("book-club")!!.participations.first {
            it.bookId == "book-1" && it.memberId == "sam"
        }.participation
        assertNull(freshRow.lastReadingActivityAt)
        assertTrue(freshRow.readingHistory.isEmpty())

        // Use a fresh member/item combination for a complete activity lifecycle.
        clock.now = start.plus(Duration.ofDays(2))
        val progressAt = clock.now
        val progress = api.send(
            ApiRequest(
                method = "PUT",
                path = "/clubs/book-club/books/book-3/progress",
                headers = headers("maya"),
                body = """{"method":"PAGES","current":100,"total":496}""",
            ),
        )
        assertEquals(200, progress.status)
        val afterProgress = decodeLibrary(progress).books.first { it.id == "book-3" }
            .participation.getValue("maya")
        assertEquals(progressAt.toString(), afterProgress.lastReadingActivityAt)

        val completeAt = clock.now.plus(Duration.ofHours(1))
        clock.now = completeAt
        val completed = api.send(
            ApiRequest(
                method = "POST",
                path = "/clubs/book-club/books/book-3/complete",
                headers = headers("maya"),
            ),
        )
        assertEquals(200, completed.status)
        assertEquals(
            completeAt.toString(),
            decodeLibrary(completed).books.first { it.id == "book-3" }
                .participation.getValue("maya").lastReadingActivityAt,
        )

        val ratingAt = completeAt.plus(Duration.ofHours(1))
        clock.now = ratingAt
        assertEquals(
            200,
            api.send(
                ApiRequest(
                    method = "PUT",
                    path = "/clubs/book-club/books/book-3/rating",
                    headers = headers("maya"),
                    body = """{"rating":8.0}""",
                ),
            ).status,
        )
        clock.now = ratingAt.plus(Duration.ofHours(1))
        assertEquals(
            200,
            api.send(
                ApiRequest(
                    method = "PUT",
                    path = "/clubs/book-club/books/book-3/liked",
                    headers = headers("maya"),
                    body = """{"liked":true}""",
                ),
            ).status,
        )
        clock.now = ratingAt.plus(Duration.ofHours(2))
        assertEquals(
            200,
            api.send(
                ApiRequest(
                    method = "PUT",
                    path = "/clubs/book-club/books/book-3/answers",
                    headers = headers("maya"),
                    body = """{"answers":{"default-one-word-review":"Good"}}""",
                ),
            ).status,
        )
        clock.now = ratingAt.plus(Duration.ofHours(3))
        assertEquals(
            200,
            api.send(
                ApiRequest(
                    method = "PUT",
                    path = "/clubs/book-club/books/book-3/hidden",
                    headers = headers("maya"),
                    body = """{"hidden":true}""",
                ),
            ).status,
        )
        val storedAfterNonReading = store.loadClub("book-club")!!.participations.first {
            it.bookId == "book-3" && it.memberId == "maya"
        }.participation
        assertEquals(completeAt, storedAfterNonReading.lastReadingActivityAt)
        assertEquals(2, storedAfterNonReading.readingHistory.size)
        assertEquals(100, storedAfterNonReading.readingHistory.last().percent)
        assertTrue(storedAfterNonReading.readingHistory.last().completed)

        val editAt = ratingAt.plus(Duration.ofHours(4))
        clock.now = editAt
        val edited = api.send(
            ApiRequest(
                method = "PUT",
                path = "/clubs/book-club/books/book-3/progress",
                headers = headers("maya"),
                body = """{"method":"PAGES","current":50,"total":496}""",
            ),
        )
        assertEquals(200, edited.status)
        val storedAfterEdit = store.loadClub("book-club")!!.participations.first {
            it.bookId == "book-3" && it.memberId == "maya"
        }.participation
        assertEquals(editAt, storedAfterEdit.lastReadingActivityAt)
        assertEquals(3, storedAfterEdit.readingHistory.size)
        assertEquals(10, storedAfterEdit.readingHistory.last().percent)
        assertFalse(storedAfterEdit.readingHistory.last().completed)

        val clearAt = editAt.plus(Duration.ofHours(1))
        clock.now = clearAt
        val cleared = api.send(
            ApiRequest(
                method = "PUT",
                path = "/clubs/book-club/books/book-3/progress",
                headers = headers("maya"),
                body = """{"progress":null}""",
            ),
        )
        assertEquals(200, cleared.status)
        val storedAfterClear = store.loadClub("book-club")!!.participations.first {
            it.bookId == "book-3" && it.memberId == "maya"
        }.participation
        assertEquals(clearAt, storedAfterClear.lastReadingActivityAt)
        assertEquals(4, storedAfterClear.readingHistory.size)
        assertEquals(0, storedAfterClear.readingHistory.last().percent)
        assertFalse(storedAfterClear.readingHistory.last().completed)
        assertEquals(
            clearAt.toString(),
            decodeLibrary(cleared).books.first { it.id == "book-3" }
                .participation.getValue("maya").lastReadingActivityAt,
        )
    }

    @Test
    fun `editing progress refreshes the activity window to seven days`() {
        clock.now = start.plus(Duration.ofDays(20))
        val response = api.send(
            ApiRequest(
                method = "PUT",
                path = "/clubs/book-club/books/book-1/progress",
                headers = headers("alex"),
                body = """{"method":"PAGES","current":200,"total":304}""",
            ),
        )

        assertEquals(200, response.status)
        val library = decodeLibrary(response)
        val book = library.books.first { it.id == "book-1" }
        val alex = book.participation.getValue("alex")
        assertEquals(ProgressDto("PAGES", 200, 304), alex.progress)
        assertFalse(alex.completed)
        assertNull(alex.completedAt)
        assertEquals(ProgressDto("CHAPTERS", 5, 20), book.participation.getValue("maya").progress)
    }

    @Test
    fun `book audio position stores seconds and refreshes the activity window`() {
        clock.now = start.plus(Duration.ofDays(20))
        val response = api.send(
            ApiRequest(
                method = "PUT",
                path = "/clubs/book-club/books/book-1/progress",
                headers = headers("alex"),
                body = """{"method":"AUDIO_POSITION","current":18000,"total":58253}""",
            ),
        )

        assertEquals(200, response.status)
        val book = decodeLibrary(response).books.first { it.id == "book-1" }
        val alex = book.participation.getValue("alex")
        assertEquals(ProgressDto("AUDIO_POSITION", 18000, 58253), alex.progress)
    }

    @Test
    fun `progress completion rating hide and skip record member activity`() {
        fun lastWrite(memberId: String): Instant? =
            store.loadClub("book-club")!!.members.first { it.id == memberId }.membership.lastWriteAt

        clock.now = start.plus(Duration.ofMinutes(1))
        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/books/book-1/progress",
                    headers("alex"),
                    """{"method":"PAGES","current":200,"total":304}""",
                ),
            ).status,
        )
        assertEquals(clock.now, lastWrite("alex"))

        clock.now = start.plus(Duration.ofMinutes(2))
        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "POST",
                    "/clubs/book-club/books/book-1/complete",
                    headers("alex"),
                ),
            ).status,
        )
        assertEquals(clock.now, lastWrite("alex"))

        clock.now = start.plus(Duration.ofMinutes(3))
        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/books/book-1/rating",
                    headers("alex"),
                    """{"rating":8.0}""",
                ),
            ).status,
        )
        assertEquals(clock.now, lastWrite("alex"))

        clock.now = start.plus(Duration.ofMinutes(4))
        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/books/book-1/hidden",
                    headers("alex"),
                    """{"hidden":true}""",
                ),
            ).status,
        )
        assertEquals(clock.now, lastWrite("alex"))

        clock.now = start.plus(Duration.ofMinutes(5))
        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/books/book-3/skipped",
                    headers("alex"),
                    """{"skipped":true}""",
                ),
            ).status,
        )
        assertEquals(clock.now, lastWrite("alex"))
    }

    @Test
    fun `completed items cannot be marked as intending to skip`() {
        val response = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/book-2/skipped",
                headers("alex"),
                """{"skipped":true}""",
            ),
        )
        assertEquals(409, response.status)
        val alex = decodeLibrary(api.send(getLibrary("alex"))).books.first { it.id == "book-2" }
            .participation.getValue("alex")
        assertFalse(alex.skipped)
        assertTrue(alex.completed)
    }

    @Test
    fun `marking complete fills progress sets the completion date and clears skip intent`() {
        clock.now = start.plus(Duration.ofDays(5))
        api.send(
            ApiRequest(
                method = "PUT",
                path = "/clubs/book-club/books/book-1/skipped",
                headers = headers("alex"),
                body = """{"skipped":true}""",
            ),
        )
        val response = api.send(
            ApiRequest(
                method = "POST",
                path = "/clubs/book-club/books/book-1/complete",
                headers = headers("alex"),
            ),
        )

        assertEquals(200, response.status)
        val library = decodeLibrary(response)
        val book = library.books.first { it.id == "book-1" }
        val alex = book.participation.getValue("alex")
        assertEquals(ProgressDto("PAGES", 304, 304), alex.progress)
        assertTrue(alex.completed)
        assertEquals(clock.now.toString(), alex.completedAt)
        assertFalse(alex.skipped)

        val persisted = store.loadClub("book-club")!!
        val record = persisted.participations.first {
            it.bookId == "book-1" && it.memberId == "alex"
        }
        assertEquals(clock.now, record.participation.completedAt)
        assertEquals(3, record.version)
    }

    @Test
    fun `editing below one hundred percent clears completion rating like and answers`() {
        val completedAt = start.plus(Duration.ofDays(1))
        clock.now = completedAt
        api.send(
            ApiRequest(
                method = "POST",
                path = "/clubs/book-club/books/book-1/complete",
                headers = headers("alex"),
            ),
        )
        assertEquals(
            200,
            api.send(
                ApiRequest(
                    method = "PUT",
                    path = "/clubs/book-club/books/book-1/rating",
                    headers = headers("alex"),
                    body = """{"rating":8.0}""",
                ),
            ).status,
        )
        assertEquals(
            200,
            api.send(
                ApiRequest(
                    method = "PUT",
                    path = "/clubs/book-club/books/book-1/liked",
                    headers = headers("alex"),
                    body = """{"liked":true}""",
                ),
            ).status,
        )
        assertEquals(
            200,
            api.send(
                ApiRequest(
                    method = "PUT",
                    path = "/clubs/book-club/books/book-1/answers",
                    headers = headers("alex"),
                    body = """{"answers":{"default-one-word-review":"Great"}}""",
                ),
            ).status,
        )

        val editAt = completedAt.plus(Duration.ofDays(1))
        clock.now = editAt
        val response = api.send(
            ApiRequest(
                method = "PUT",
                path = "/clubs/book-club/books/book-1/progress",
                headers = headers("alex"),
                body = """{"method":"PAGES","current":100,"total":304}""",
            ),
        )

        assertEquals(200, response.status)
        val library = decodeLibrary(response)
        val book = library.books.first { it.id == "book-1" }
        val alex = book.participation.getValue("alex")
        assertEquals(ProgressDto("PAGES", 100, 304), alex.progress)
        assertFalse(alex.completed)
        assertNull(alex.completedAt)
        assertNull(alex.rating)
        assertFalse(alex.liked)
        assertTrue(alex.answers.isEmpty())
    }

    @Test
    fun `editing to full after completion keeps it complete`() {
        val completedAt = start.plus(Duration.ofDays(1))
        clock.now = completedAt
        api.send(
            ApiRequest(
                method = "POST",
                path = "/clubs/book-club/books/book-1/complete",
                headers = headers("alex"),
            ),
        )

        val response = api.send(
            ApiRequest(
                method = "PUT",
                path = "/clubs/book-club/books/book-1/progress",
                headers = headers("alex"),
                body = """{"method":"PAGES","current":304,"total":304}""",
            ),
        )

        assertEquals(200, response.status)
        val alex = decodeLibrary(response).books.first { it.id == "book-1" }
            .participation.getValue("alex")
        assertTrue(alex.completed)
        assertEquals(ProgressDto("PAGES", 304, 304), alex.progress)
        assertEquals(completedAt.toString(), alex.completedAt)
    }

    @Test
    fun `marking an already completed book again is a conflict`() {
        clock.now = start.plus(Duration.ofDays(1))
        val path = "/clubs/book-club/books/book-1/complete"
        val first = api.send(ApiRequest("POST", path, headers("alex")))
        assertEquals(200, first.status)

        val second = api.send(ApiRequest("POST", path, headers("alex")))

        assertEquals(409, second.status)
        assertTrue(decodeError(second).isNotBlank())
    }

    @Test
    fun `marking complete before joining sets flags without appending a completion date`() {
        clock.now = start.plus(Duration.ofDays(5))
        val path = "/clubs/book-club/books/book-1/complete-before-joining"
        val response = api.send(ApiRequest("POST", path, headers("alex")))

        assertEquals(200, response.status)
        val book = decodeLibrary(response).books.first { it.id == "book-1" }
        val alex = book.participation.getValue("alex")
        assertEquals(ProgressDto("PAGES", 304, 304), alex.progress)
        assertTrue(alex.completed)
        assertNull(alex.completedAt)
        val record = store.loadClub("book-club")!!.participations.first {
            it.bookId == "book-1" && it.memberId == "alex"
        }
        assertNull(record.participation.completedAt)
        assertEquals(clock.now, store.loadClub("book-club")!!.members.first { it.id == "alex" }.membership.lastWriteAt)

        assertEquals(409, api.send(ApiRequest("POST", path, headers("alex"))).status)
        assertEquals(
            404,
            api.send(
                ApiRequest("POST", "/clubs/book-club/books/nope/complete-before-joining", headers("alex")),
            ).status,
        )
        assertEquals(
            200,
            api.send(ApiRequest("POST", "/clubs/book-club/leave", headers("maya"))).status,
        )
        assertEquals(403, api.send(ApiRequest("POST", path, headers("maya"))).status)
    }

    @Test
    fun `removed completion history route is no longer available`() {
        val response = api.send(
            ApiRequest(
                "DELETE",
                "/clubs/book-club/books/book-1/completions",
                headers("alex"),
                """{"completedAt":"2026-03-01T18:00:00Z"}""",
            ),
        )
        assertEquals(404, response.status)
    }

    @Test
    fun `rating a completed book stores the rating and refreshes the activity window`() {
        clock.now = start.plus(Duration.ofDays(20))
        val rated = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/book-2/rating",
                headers("alex"),
                """{"rating":8.5}""",
            ),
        )

        assertEquals(200, rated.status)
        val book = decodeLibrary(rated).books.first { it.id == "book-2" }
        val alex = book.participation.getValue("alex")
        assertEquals(8.5, alex.rating!!, 0.0)
        assertTrue(alex.completed)
        assertEquals(start.minus(Duration.ofDays(12)).toString(), alex.completedAt)
        assertNull(book.participation.getValue("maya").rating)
        val stored = store.loadClub("book-club")!!.participations.first {
            it.bookId == "book-2" && it.memberId == "alex"
        }
        assertEquals(com.flo.mediaclub.domain.Rating.of(8.5), stored.participation.rating)

        val clearedAt = clock.now.plus(Duration.ofDays(1))
        clock.now = clearedAt
        val cleared = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/book-2/rating",
                headers("alex"),
                """{"rating":null}""",
            ),
        )
        assertEquals(200, cleared.status)
        val afterClear = decodeLibrary(cleared).books.first { it.id == "book-2" }
        assertNull(afterClear.participation.getValue("alex").rating)
    }

    @Test
    fun `rating requires completion and rejects invalid values`() {
        val unfinished = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/book-1/rating",
                headers("alex"),
                """{"rating":8.5}""",
            ),
        )
        assertEquals(409, unfinished.status)

        val badBodies = listOf(
            null,
            "",
            "not json",
            """{}""",
            """{"rating":11}""",
            """{"rating":-0.1}""",
            """{"rating":8.55}""",
            """{"rating":"8.5"}""",
            """{"rating":8.5,"memberId":"maya"}""",
        )
        badBodies.forEach { body ->
            val response = api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/books/book-2/rating",
                    headers("alex"),
                    body,
                ),
            )
            assertEquals("body=$body", 400, response.status)
            assertTrue(decodeError(response).isNotBlank())
        }

        val unknown = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/nope/rating",
                headers("alex"),
                """{"rating":8.5}""",
            ),
        )
        assertEquals(404, unknown.status)
        val stranger = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/book-2/rating",
                headers("zoe"),
                """{"rating":8.5}""",
            ),
        )
        assertEquals(403, stranger.status)
    }

    @Test
    fun `liking a completed item is binary member-owned and refreshes activity`() {
        clock.now = start.plus(Duration.ofDays(20))
        val before = decodeLibrary(api.send(getLibrary("alex"))).books.first { it.id == "book-2" }
        assertFalse(before.participation.getValue("alex").liked)
        assertFalse(before.participation.getValue("maya").liked)

        val liked = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/book-2/liked",
                headers("alex"),
                """{"liked":true}""",
            ),
        )
        assertEquals(200, liked.status)
        val book = decodeLibrary(liked).books.first { it.id == "book-2" }
        assertTrue(book.participation.getValue("alex").liked)
        assertFalse(book.participation.getValue("maya").liked)
        assertNull(book.participation.getValue("alex").rating)
        assertEquals(
            clock.now,
            store.loadClub("book-club")!!.members.first { it.id == "alex" }.membership.lastWriteAt,
        )
        val stored = store.loadClub("book-club")!!.participations.first {
            it.bookId == "book-2" && it.memberId == "alex"
        }
        assertTrue(stored.participation.liked)

        val mayaView = decodeLibrary(api.send(getLibrary("maya"))).books.first { it.id == "book-2" }
        assertTrue(mayaView.participation.getValue("alex").liked)

        val neutralAt = clock.now.plus(Duration.ofDays(1))
        clock.now = neutralAt
        val neutral = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/book-2/liked",
                headers("alex"),
                """{"liked":false}""",
            ),
        )
        assertEquals(200, neutral.status)
        val neutralBook = decodeLibrary(neutral).books.first { it.id == "book-2" }
        assertFalse(neutralBook.participation.getValue("alex").liked)

        val likedAgain = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/book-2/liked",
                headers("alex"),
                """{"liked":true}""",
            ),
        )
        assertEquals(200, likedAgain.status)

        listOf(
            null,
            "",
            "not json",
            """{}""",
            """{"liked":null}""",
            """{"liked":1}""",
            """{"liked":"true"}""",
            """{"liked":true,"memberId":"maya"}""",
        ).forEach { body ->
            val response = api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/books/book-2/liked",
                    headers("alex"),
                    body,
                ),
            )
            assertEquals("body=$body", 400, response.status)
        }

        val cleared = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/book-2/progress",
                headers("alex"),
                """{"progress":null}""",
            ),
        )
        assertEquals(200, cleared.status)
        val afterClear = decodeLibrary(cleared).books.first { it.id == "book-2" }
            .participation.getValue("alex")
        assertFalse(afterClear.completed)
        assertNull(afterClear.completedAt)
        assertFalse(afterClear.liked)
        assertNull(afterClear.rating)
        assertTrue(afterClear.answers.isEmpty())

        val unfinished = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/book-1/liked",
                headers("alex"),
                """{"liked":true}""",
            ),
        )
        assertEquals(409, unfinished.status)

        assertEquals(
            404,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/books/nope/liked",
                    headers("alex"),
                    """{"liked":true}""",
                ),
            ).status,
        )
        assertEquals(
            403,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/books/book-2/liked",
                    headers("zoe"),
                    """{"liked":true}""",
                ),
            ).status,
        )
    }

    @Test
    fun `hide is private and does not refresh the activity window`() {
        clock.now = start.plus(Duration.ofDays(20))
        val hidden = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/book-1/hidden",
                headers("alex"),
                """{"hidden":true}""",
            ),
        )

        assertEquals(200, hidden.status)
        val alexBook = decodeLibrary(hidden).books.first { it.id == "book-1" }
        assertEquals(true, alexBook.participation.getValue("alex").hidden)

        val mayaView = api.send(getLibrary("maya"))
        val mayaBook = decodeLibrary(mayaView).books.first { it.id == "book-1" }
        assertNull(mayaBook.participation.getValue("alex").hidden)
        assertEquals(false, mayaBook.participation.getValue("maya").hidden)
        assertFalse(mayaView.body.contains("\"hidden\":true"))

        val stored = store.loadClub("book-club")!!.participations.first {
            it.bookId == "book-1" && it.memberId == "alex"
        }
        assertTrue(stored.participation.hidden)

        val unhidden = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/book-1/hidden",
                headers("alex"),
                """{"hidden":false}""",
            ),
        )
        assertEquals(200, unhidden.status)
        val restored = decodeLibrary(unhidden).books.first { it.id == "book-1" }
        assertEquals(false, restored.participation.getValue("alex").hidden)

        // Hiding works even when the member has no participation row yet.
        val samHidden = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/book-1/hidden",
                headers("sam"),
                """{"hidden":true}""",
            ),
        )
        assertEquals(200, samHidden.status)
        val sam = decodeLibrary(samHidden).books.first { it.id == "book-1" }
            .participation.getValue("sam")
        assertEquals(true, sam.hidden)
        assertNull(sam.progress)

        listOf("""{}""", """{"hidden":null}""", """{"hidden":"yes"}""", "not json").forEach { body ->
            val response = api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/books/book-1/hidden",
                    headers("alex"),
                    body,
                ),
            )
            assertEquals("body=$body", 400, response.status)
        }
        assertEquals(
            404,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/books/nope/hidden",
                    headers("alex"),
                    """{"hidden":true}""",
                ),
            ).status,
        )
        assertEquals(
            403,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/books/book-1/hidden",
                    headers("zoe"),
                    """{"hidden":true}""",
                ),
            ).status,
        )
    }

    @Test
    fun `skip is visible to the club keeps progress and does not refresh activity`() {
        clock.now = start.plus(Duration.ofDays(20))
        val skipped = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/book-1/skipped",
                headers("alex"),
                """{"skipped":true}""",
            ),
        )

        assertEquals(200, skipped.status)
        val alexBook = decodeLibrary(skipped).books.first { it.id == "book-1" }
        val alex = alexBook.participation.getValue("alex")
        assertTrue(alex.skipped)
        assertEquals(ProgressDto("PAGES", 152, 304), alex.progress)

        val mayaBook = decodeLibrary(api.send(getLibrary("maya"))).books.first { it.id == "book-1" }
        assertTrue(mayaBook.participation.getValue("alex").skipped)
        assertNull(mayaBook.participation.getValue("alex").hidden)
        assertFalse(mayaBook.participation.getValue("maya").skipped)

        val stored = store.loadClub("book-club")!!.participations.first {
            it.bookId == "book-1" && it.memberId == "alex"
        }
        assertTrue(stored.participation.skipped)
        assertEquals(152, (stored.participation.progress as com.flo.mediaclub.domain.Progress.Tracked).current)

        val undone = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/book-1/skipped",
                headers("alex"),
                """{"skipped":false}""",
            ),
        )
        assertEquals(200, undone.status)
        val restored = decodeLibrary(undone).books.first { it.id == "book-1" }
        assertFalse(restored.participation.getValue("alex").skipped)

        listOf("""{}""", """{"skipped":null}""", """{"skipped":1}""", "not json").forEach { body ->
            val response = api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/books/book-1/skipped",
                    headers("alex"),
                    body,
                ),
            )
            assertEquals("body=$body", 400, response.status)
        }
        assertEquals(
            404,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/books/nope/skipped",
                    headers("alex"),
                    """{"skipped":true}""",
                ),
            ).status,
        )
        assertEquals(
            403,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/books/book-1/skipped",
                    headers("zoe"),
                    """{"skipped":true}""",
                ),
            ).status,
        )
    }

    @Test
    fun `invalid input returns bad request`() {
        val badBooks = listOf(
            """{"totalChapters":12}""",
            """{"hardcoverId":"   "}""",
            """{"hardcoverId":"101","totalChapters":0}""",
            """{"hardcoverId":"101","totalChapters":-2}""",
            """{"hardcoverId":""",
        )
        badBooks.forEach { body ->
            val response = api.send(
                ApiRequest("POST", "/clubs/book-club/books", headers("alex"), body),
            )
            assertEquals("body=$body", 400, response.status)
            assertTrue(decodeError(response).isNotBlank())
        }

        val badProgress = listOf(
            """{"method":"PAGES","current":305,"total":304}""",
            """{"method":"PAGES","current":-1,"total":304}""",
            """{"method":"PAGES","current":10,"total":0}""",
            """{"method":"AUDIO","current":10,"total":100}""",
            """{"method":"PERCENT","current":10,"total":100}""",
            """{"method":"PAGES","current":10}""",
            """not json""",
        )
        badProgress.forEach { body ->
            val response = api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/books/book-1/progress",
                    headers("alex"),
                    body,
                ),
            )
            assertEquals("body=$body", 400, response.status)
            assertTrue(decodeError(response).isNotBlank())
        }

        val missingBody = api.send(
            ApiRequest("POST", "/clubs/book-club/books", headers("alex"), null),
        )
        assertEquals(400, missingBody.status)

        val missingProgressBody = api.send(
            ApiRequest("PUT", "/clubs/book-club/books/book-1/progress", headers("alex"), null),
        )
        assertEquals(400, missingProgressBody.status)
    }

    @Test
    fun `my clubs lists only clubs where the caller has an active membership`() {
        val seeded = decodeClubs(api.send(ApiRequest("GET", "/clubs", headers("alex"))))
        assertEquals(listOf("book-club"), seeded.clubs.map { it.id })
        assertEquals("Book Club", seeded.clubs.single().name)
        assertEquals("PRIVATE", seeded.clubs.single().privacy)

        val maya = decodeClubs(api.send(ApiRequest("GET", "/clubs", headers("maya"))))
        assertEquals(listOf("book-club"), maya.clubs.map { it.id })

        val stranger = api.send(ApiRequest("GET", "/clubs", headers("zoe")))
        assertEquals(200, stranger.status)
        assertTrue(decodeClubs(stranger).clubs.isEmpty())

        store.seedClub(
            club = ClubRecord("left-club", "Left Club"),
            members = listOf(
                MemberRecord("alex", "Alex", Membership(status = MembershipStatus.LEFT)),
            ),
            books = emptyList(),
            participations = emptyList(),
        )
        val afterLeft = decodeClubs(api.send(ApiRequest("GET", "/clubs", headers("alex"))))
        assertEquals(listOf("book-club"), afterLeft.clubs.map { it.id })
    }

    @Test
    fun `creating a club writes the club and creator membership and opens an empty library`() {
        val response = api.send(
            ApiRequest(
                method = "POST",
                path = "/clubs",
                headers = headers("zoe"),
                body = """{"name":"  Sci-Fi Circle  "}""",
            ),
        )

        assertEquals(201, response.status)
        val created = json.decodeFromString(ClubDto.serializer(), response.body)
        assertTrue(created.id.startsWith("club-"))
        assertEquals("Sci-Fi Circle", created.name)
        assertEquals("PRIVATE", created.privacy)

        val records = store.loadClub(created.id)!!
        assertEquals("Sci-Fi Circle", records.club.name)
        assertEquals("PRIVATE", records.club.privacy.name)
        val creator = records.members.single()
        assertEquals("zoe", creator.id)
        assertEquals(MembershipStatus.ACTIVE, creator.membership.status)
        assertEquals(start, creator.membership.lastWriteAt)
        assertNull(creator.membership.clubDataHiddenAt)
        assertNull(creator.membership.memberDeletedAt)
        assertTrue(records.books.isEmpty())

        val myClubs = decodeClubs(api.send(ApiRequest("GET", "/clubs", headers("zoe"))))
        assertEquals(listOf(created.id), myClubs.clubs.map { it.id })
        assertEquals("Sci-Fi Circle", myClubs.clubs.single().name)

        val library = decodeLibrary(api.send(getLibrary("zoe", clubId = created.id)))
        assertEquals(created.id, library.club.id)
        assertEquals("Sci-Fi Circle", library.club.name)
        assertEquals("PRIVATE", library.club.privacy)
        assertEquals(listOf("zoe"), library.members.map { it.id })
        assertEquals("zoe", library.currentMemberId)
        assertTrue(library.books.isEmpty())

        val added = api.send(
            ApiRequest(
                method = "POST",
                path = "/clubs/${created.id}/books",
                headers = headers("zoe"),
                body = """{"hardcoverId":"102"}""",
            ),
        )
        assertEquals(201, added.status)
        assertEquals(listOf("Dune"), decodeLibrary(added).books.map { it.title })

        // Another user cannot see or join the new club through the member routes.
        assertEquals(403, api.send(getLibrary("alex", clubId = created.id)).status)
        assertTrue(decodeClubs(api.send(ApiRequest("GET", "/clubs", headers("alex")))).clubs.none {
            it.id == created.id
        })
    }

    @Test
    fun `my clubs are ordered by name then id`() {
        val first = api.send(
            ApiRequest("POST", "/clubs", headers("zoe"), """{"name":"Zeta Club"}"""),
        )
        val second = api.send(
            ApiRequest("POST", "/clubs", headers("zoe"), """{"name":"Alpha Club"}"""),
        )
        assertEquals(201, first.status)
        assertEquals(201, second.status)

        val clubs = decodeClubs(api.send(ApiRequest("GET", "/clubs", headers("zoe")))).clubs
        assertEquals(listOf("Alpha Club", "Zeta Club"), clubs.map { it.name })
    }

    @Test
    fun `invalid club creation payloads are rejected`() {
        val badBodies = listOf(
            null,
            "",
            "not json",
            """{}""",
            """{"name":""}""",
            """{"name":"   "}""",
            """{"name":"${"a".repeat(81)}"}""",
            """{"name":"Club","privacy":"SECRET"}""",
        )
        badBodies.forEach { body ->
            val response = api.send(ApiRequest("POST", "/clubs", headers("zoe"), body))
            assertEquals("body=$body", 400, response.status)
            assertTrue(decodeError(response).isNotBlank())
        }
        assertTrue(store.listActiveClubs("zoe").isEmpty())

        val maxName = "a".repeat(80)
        val accepted = api.send(
            ApiRequest("POST", "/clubs", headers("zoe"), """{"name":"$maxName"}"""),
        )
        assertEquals(201, accepted.status)
        assertEquals(maxName, json.decodeFromString(ClubDto.serializer(), accepted.body).name)
    }

    @Test
    fun `club routes require an authenticated identity`() {
        assertEquals(401, api.handle(ApiRequest("GET", "/clubs")).status)
        assertEquals(
            401,
            api.handle(ApiRequest("POST", "/clubs", headers("zoe"), """{"name":"Club"}""")).status,
        )
    }

    @Test
    fun `club creation conflict returns conflict`() {
        val conflicting = object : ClubStore by store {
            override fun createClub(club: ClubRecord, creator: MemberRecord) {
                throw ClubConflictException("already exists")
            }
        }
        val conflictingApi = ClubApi(conflicting, clock)

        val response = conflictingApi.send(
            ApiRequest("POST", "/clubs", headers("zoe"), """{"name":"Club"}"""),
        )

        assertEquals(409, response.status)
        assertTrue(decodeError(response).isNotBlank())
    }

    @Test
    fun `missing header unknown club unknown book and unknown member are rejected`() {
        assertEquals(401, api.send(getLibrary("alex", withHeader = false)).status)
        assertEquals(401, api.send(getLibrary("   ")).status)
        assertEquals(404, api.send(getLibrary("alex", clubId = "missing-club")).status)
        assertEquals(403, api.send(getLibrary("zoe")).status)

        val unknownBookProgress = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/nope/progress",
                headers("alex"),
                """{"method":"PAGES","current":10,"total":100}""",
            ),
        )
        assertEquals(404, unknownBookProgress.status)

        val unknownBookComplete = api.send(
            ApiRequest("POST", "/clubs/book-club/books/nope/complete", headers("alex")),
        )
        assertEquals(404, unknownBookComplete.status)

        assertEquals(
            404,
            api.send(ApiRequest("GET", "/clubs/book-club/unknown", headers("alex"))).status,
        )
    }

    @Test
    fun `only the owning member writes their participation`() {
        val response = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/book-1/progress",
                headers("maya"),
                """{"method":"PAGES","current":250,"total":304}""",
            ),
        )

        assertEquals(200, response.status)
        val book = decodeLibrary(response).books.first { it.id == "book-1" }
        assertEquals("maya", decodeLibrary(response).currentMemberId)
        assertEquals(ProgressDto("PAGES", 250, 304), book.participation.getValue("maya").progress)
        assertEquals(ProgressDto("PAGES", 152, 304), book.participation.getValue("alex").progress)

        val spoofed = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/book-1/progress",
                headers("maya"),
                """{"method":"PAGES","current":300,"total":304,"memberId":"alex"}""",
            ),
        )
        assertEquals(400, spoofed.status)
        val after = store.loadClub("book-club")!!
        val alex = after.participations.first { it.bookId == "book-1" && it.memberId == "alex" }
        assertEquals(152, (alex.participation.progress as com.flo.mediaclub.domain.Progress.Tracked).current)
    }

    @Test
    fun `local dev header resolves identity through the local transport only`() {
        val request = getLibrary("alex")
        val response = api.send(request)
        assertEquals(200, response.status)
        assertEquals("alex", decodeLibrary(response).currentMemberId)

        val headerOnly = api.handle(request)
        assertEquals(401, headerOnly.status)
        assertTrue(decodeError(headerOnly).contains("Authentication"))
    }

    @Test
    fun `deployed mode rejects dev header and trusts only resolved identity`() {
        val devHeader = headers("alex")
        val rejected = api.handle(
            ApiRequest(
                method = "GET",
                path = "/clubs/book-club/library",
                headers = devHeader,
            ),
        )
        assertEquals(401, rejected.status)

        val resolved = api.handle(
            ApiRequest(
                method = "GET",
                path = "/clubs/book-club/library",
                headers = devHeader,
                authenticatedUserId = "maya",
            ),
        )
        assertEquals(200, resolved.status)
        assertEquals("maya", decodeLibrary(resolved).currentMemberId)

        val blankIdentity = api.handle(
            ApiRequest(
                method = "GET",
                path = "/clubs/book-club/library",
                authenticatedUserId = "   ",
            ),
        )
        assertEquals(401, blankIdentity.status)
    }

    @Test
    fun `version conflict returns conflict`() {
        val racing = object : ClubStore by store {
            override fun updateParticipation(
                clubId: String,
                bookId: String,
                mediaId: String,
                memberId: String,
                expectedVersion: Int,
                participation: Participation,
                share: ItemShare,
                recordWriteAt: Instant?,
                notificationWrites: NotificationWrites,
            ) {
                val current = store.loadClub(clubId)!!
                    .participations.first { it.bookId == bookId && it.memberId == memberId }
                // Simulate another writer bumping the version between our read and write.
                store.updateParticipation(
                    clubId = clubId,
                    bookId = bookId,
                    mediaId = mediaId,
                    memberId = memberId,
                    expectedVersion = current.version,
                    participation = current.participation,
                    share = current.share,
                    recordWriteAt = recordWriteAt,
                )
                store.updateParticipation(
                    clubId = clubId,
                    bookId = bookId,
                    mediaId = mediaId,
                    memberId = memberId,
                    expectedVersion = expectedVersion,
                    participation = participation,
                    share = share,
                    recordWriteAt = recordWriteAt,
                    notificationWrites = notificationWrites,
                )
            }
        }
        val racingApi = ClubApi(racing, clock)

        val response = racingApi.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/book-1/progress",
                headers("alex"),
                """{"method":"PAGES","current":200,"total":304}""",
            ),
        )

        assertEquals(409, response.status)
        assertTrue(decodeError(response).contains("concurrently"))
    }

    @Test
    fun `creating a club accepts a display name and rejects blank or long names`() {
        val created = api.send(
            ApiRequest(
                method = "POST",
                path = "/clubs",
                headers = headers("zoe"),
                body = """{"name":"Named Club","memberName":"  Zoe Z  "}""",
            ),
        )
        assertEquals(201, created.status)
        val club = json.decodeFromString(ClubDto.serializer(), created.body)
        assertEquals("Zoe Z", store.loadClub(club.id)!!.members.single().name)

        val badNames = listOf("", "   ", "a".repeat(81))
        badNames.forEach { name ->
            val response = api.send(
                ApiRequest(
                    method = "POST",
                    path = "/clubs",
                    headers = headers("zoe"),
                    body = """{"name":"Club","memberName":"$name"}""",
                ),
            )
            assertEquals("name=$name", 400, response.status)
            assertTrue(decodeError(response).isNotBlank())
        }
    }

    @Test
    fun `active members create reusable expiring invite codes`() {
        clock.now = start.plus(Duration.ofHours(2))
        val response = api.send(
            ApiRequest(
                method = "POST",
                path = "/clubs/book-club/invites",
                headers = headers("alex"),
                body = """{"memberName":"Alex"}""",
            ),
        )

        assertEquals(201, response.status)
        val invite = json.decodeFromString(InviteResponse.serializer(), response.body)
        assertEquals(8, invite.code.length)
        assertTrue(invite.code.all { it in "ABCDEFGHJKLMNPQRSTUVWXYZ23456789" })
        assertEquals("com.flo.mediaclub://join?code=${invite.code}", invite.link)
        assertEquals(clock.now.plus(Duration.ofHours(72)).toString(), invite.expiresAt)
        val stored = store.findInvite(invite.code)
        assertNotNull(stored)
        assertEquals("book-club", stored!!.clubId)
        assertEquals("alex", stored.createdBy)
        val alex = store.loadClub("book-club")!!.members.first { it.id == "alex" }
        assertEquals(clock.now, alex.membership.lastWriteAt)

        val stranger = api.send(
            ApiRequest("POST", "/clubs/book-club/invites", headers("zoe")),
        )
        assertEquals(403, stranger.status)

        assertEquals(
            200,
            api.send(ApiRequest("POST", "/clubs/book-club/leave", headers("maya"))).status,
        )
        val left = api.send(
            ApiRequest("POST", "/clubs/book-club/invites", headers("maya")),
        )
        assertEquals(403, left.status)

        val badBody = api.send(
            ApiRequest("POST", "/clubs/book-club/invites", headers("alex"), """{"memberName":"   "}"""),
        )
        assertEquals(400, badBody.status)
    }

    @Test
    fun `invite creation refreshes the caller's stored display name`() {
        store.seedClub(
            club = ClubRecord("raw-name-club", "Raw Name Club", ownerId = "sub-zoe"),
            members = listOf(
                MemberRecord(
                    "sub-zoe",
                    "sub-zoe",
                    Membership(status = MembershipStatus.ACTIVE, lastWriteAt = start),
                ),
            ),
            books = emptyList(),
            participations = emptyList(),
        )
        clock.now = start.plus(Duration.ofHours(1))

        val response = api.send(
            ApiRequest(
                "POST",
                "/clubs/raw-name-club/invites",
                headers("sub-zoe"),
                """{"memberName":"Zoe Z"}""",
            ),
        )

        assertEquals(201, response.status)
        val member = store.loadClub("raw-name-club")!!.members.single()
        assertEquals("Zoe Z", member.name)
        assertEquals(clock.now, member.membership.lastWriteAt)
    }

    @Test
    fun `joining with a code creates a membership and my-clubs index with the display name`() {
        val created = api.send(
            ApiRequest(
                "POST",
                "/clubs",
                headers("zoe"),
                """{"name":"Shared Club","memberName":"Zoe"}""",
            ),
        )
        assertEquals(201, created.status)
        val club = json.decodeFromString(ClubDto.serializer(), created.body)
        val invite = json.decodeFromString(
            InviteResponse.serializer(),
            api.send(ApiRequest("POST", "/clubs/${club.id}/invites", headers("zoe"), """{"kind":"INVITE"}""")).body,
        )

        val joined = api.send(
            ApiRequest(
                "POST",
                "/clubs/join",
                headers("newbie"),
                """{"code":"${invite.code.lowercase()}","memberName":"  New B  "}""",
            ),
        )

        assertEquals(201, joined.status)
        val joinedClub = json.decodeFromString(JoinClubResponse.serializer(), joined.body)
        assertEquals(club.id, joinedClub.club?.id)
        val records = store.loadClub(club.id)!!
        assertEquals(listOf("newbie", "zoe"), records.members.map { it.id })
        val newbie = records.members.first { it.id == "newbie" }
        assertEquals("New B", newbie.name)
        assertEquals(MembershipStatus.ACTIVE, newbie.membership.status)
        assertEquals(start, newbie.membership.lastWriteAt)
        assertNull(newbie.membership.clubDataHiddenAt)
        assertNull(newbie.membership.memberDeletedAt)

        val myClubs = decodeClubs(api.send(ApiRequest("GET", "/clubs", headers("newbie"))))
        assertEquals(listOf(club.id), myClubs.clubs.map { it.id })
        val library = decodeLibrary(api.send(getLibrary("newbie", clubId = club.id)))
        assertEquals(listOf("New B", "Zoe"), library.members.map { it.name })
        assertEquals("newbie", library.currentMemberId)
    }

    @Test
    fun `joining a club the caller already belongs to is idempotent`() {
        val invite = json.decodeFromString(
            InviteResponse.serializer(),
            api.send(ApiRequest("POST", "/clubs/book-club/invites", headers("alex"), """{"kind":"INVITE"}""")).body,
        )

        val first = api.send(
            ApiRequest(
                "POST",
                "/clubs/join",
                headers("maya"),
                """{"code":"${invite.code}","memberName":"Maya"}""",
            ),
        )
        val second = api.send(
            ApiRequest(
                "POST",
                "/clubs/join",
                headers("maya"),
                """{"code":"${invite.code}","memberName":"Maya"}""",
            ),
        )

        assertEquals(200, first.status)
        assertEquals(200, second.status)
        val members = store.loadClub("book-club")!!.members
        assertEquals(listOf("alex", "maya", "sam"), members.map { it.id })
        assertEquals("Maya", members.first { it.id == "maya" }.name)
        assertEquals(start, members.first { it.id == "maya" }.membership.lastWriteAt)
    }

    @Test
    fun `rejoining after leaving reactivates the existing row and preserves revocation flags`() {
        val hiddenAt = start.minus(Duration.ofDays(5))
        val deletedAt = start.minus(Duration.ofDays(4))
        store.seedClub(
            club = ClubRecord("rejoin-club", "Rejoin Club", ownerId = "zoe"),
            members = listOf(
                MemberRecord("zoe", "Zoe", Membership(status = MembershipStatus.ACTIVE, lastWriteAt = start)),
                MemberRecord(
                    "maya",
                    "Old Maya",
                    Membership(
                        status = MembershipStatus.LEFT,
                        lastWriteAt = start.minus(Duration.ofDays(10)),
                        clubDataHiddenAt = hiddenAt,
                        memberDeletedAt = deletedAt,
                    ),
                ),
            ),
            books = listOf(
                BookRecord(
                    id = "book-1",
                    mediaId = "hardcover:retained-1",
                    title = "Retained",
                    authors = listOf("Author"),
                    totalPages = null,
                    totalChapters = null,
                    createdAt = start,
                ),
            ),
            participations = listOf(
                ParticipationRecord(
                    bookId = "book-1",
                    memberId = "maya",
                    participation = Participation(
                        progress = com.flo.mediaclub.domain.Progress.Tracked(
                            com.flo.mediaclub.domain.ProgressMethod.PAGES,
                            10,
                            100,
                        ),
                    ),
                    version = 1,
                ),
            ),
        )
        val invite = json.decodeFromString(
            InviteResponse.serializer(),
            api.send(ApiRequest("POST", "/clubs/rejoin-club/invites", headers("zoe"), """{"kind":"INVITE"}""")).body,
        )
        clock.now = start.plus(Duration.ofDays(1))

        val rejoined = api.send(
            ApiRequest(
                "POST",
                "/clubs/join",
                headers("maya"),
                """{"code":"${invite.code}","memberName":"New Maya"}""",
            ),
        )

        assertEquals(200, rejoined.status)
        val records = store.loadClub("rejoin-club")!!
        val mayaRows = records.members.filter { it.id == "maya" }
        assertEquals(1, mayaRows.size)
        val maya = mayaRows.single()
        assertEquals("New Maya", maya.name)
        assertEquals(MembershipStatus.ACTIVE, maya.membership.status)
        assertEquals(clock.now, maya.membership.lastWriteAt)
        assertEquals(hiddenAt, maya.membership.clubDataHiddenAt)
        assertEquals(deletedAt, maya.membership.memberDeletedAt)
        assertTrue(records.participations.any { it.bookId == "book-1" && it.memberId == "maya" })
        assertTrue(
            decodeClubs(api.send(ApiRequest("GET", "/clubs", headers("maya"))))
                .clubs.any { it.id == "rejoin-club" },
        )
    }

    @Test
    fun `joining rejects malformed unknown and expired invite codes`() {
        val badBodies = listOf(
            null,
            "",
            "not json",
            """{}""",
            """{"code":""}""",
            """{"code":"SHORT"}""",
            """{"code":"ABCD23IO"}""",
        )
        badBodies.forEach { body ->
            val response = api.send(ApiRequest("POST", "/clubs/join", headers("zoe"), body))
            assertEquals("body=$body", 400, response.status)
            assertTrue(decodeError(response).isNotBlank())
        }

        val unknown = api.send(
            ApiRequest("POST", "/clubs/join", headers("zoe"), """{"code":"ABCD2345"}"""),
        )
        assertEquals(404, unknown.status)

        val invite = json.decodeFromString(
            InviteResponse.serializer(),
            api.send(ApiRequest("POST", "/clubs/book-club/invites", headers("alex"), """{"kind":"INVITE"}""")).body,
        )
        clock.now = start.plus(Duration.ofDays(14))
        val expired = api.send(
            ApiRequest("POST", "/clubs/join", headers("zoe"), """{"code":"${invite.code}"}"""),
        )
        assertEquals(410, expired.status)
        assertTrue(decodeError(expired).contains("expired"))
        assertTrue(store.listActiveClubs("zoe").isEmpty())

        val badName = api.send(
            ApiRequest(
                "POST",
                "/clubs/join",
                headers("zoe"),
                """{"code":"${invite.code}","memberName":"   "}""",
            ),
        )
        assertEquals(400, badName.status)
    }

    @Test
    fun `leaving marks the membership left updates the index and retains member data`() {
        clock.now = start.plus(Duration.ofDays(3))
        val response = api.send(
            ApiRequest("POST", "/clubs/book-club/leave", headers("maya")),
        )

        assertEquals(200, response.status)
        val leave = json.decodeFromString(LeaveResponse.serializer(), response.body)
        assertEquals("book-club", leave.clubId)
        assertEquals("LEFT", leave.status)

        val records = store.loadClub("book-club")!!
        val maya = records.members.first { it.id == "maya" }
        assertEquals(MembershipStatus.LEFT, maya.membership.status)
        assertEquals(clock.now, maya.membership.lastWriteAt)
        assertEquals("Maya", maya.name)
        assertTrue(records.participations.any { it.memberId == "maya" })
        assertTrue(
            decodeClubs(api.send(ApiRequest("GET", "/clubs", headers("maya")))).clubs.isEmpty(),
        )
        assertEquals(200, api.send(getLibrary("maya")).status)

        val again = api.send(ApiRequest("POST", "/clubs/book-club/leave", headers("maya")))
        assertEquals(200, again.status)
        assertEquals(1, store.loadClub("book-club")!!.members.count { it.id == "maya" })

        val stranger = api.send(ApiRequest("POST", "/clubs/book-club/leave", headers("zoe")))
        assertEquals(403, stranger.status)
    }

    @Test
    fun `a kicked member cannot self-leave`() {
        store.seedClub(
            club = ClubRecord("kicked-club", "Kicked Club"),
            members = listOf(
                MemberRecord(
                    "alex",
                    "Alex",
                    Membership(status = MembershipStatus.KICKED, lastWriteAt = start),
                ),
            ),
            books = emptyList(),
            participations = emptyList(),
        )

        val response = api.send(ApiRequest("POST", "/clubs/kicked-club/leave", headers("alex")))

        assertEquals(409, response.status)
        assertEquals(
            MembershipStatus.KICKED,
            store.loadClub("kicked-club")!!.members.single().membership.status,
        )
    }

    @Test
    fun `club privacy can be set on create and changed by any active member`() {
        val created = api.send(
            ApiRequest(
                "POST",
                "/clubs",
                headers("zoe"),
                """{"name":"Public Club","memberName":"Zoe","privacy":"PUBLIC"}""",
            ),
        )
        assertEquals(201, created.status)
        val club = json.decodeFromString(ClubDto.serializer(), created.body)
        assertEquals("PUBLIC", club.privacy)

        val invalid = api.send(
            ApiRequest(
                "POST",
                "/clubs",
                headers("zoe"),
                """{"name":"Bad Privacy","privacy":"SECRET"}""",
            ),
        )
        assertEquals(400, invalid.status)

        val outsider = api.send(
            ApiRequest(
                "PUT",
                "/clubs/${club.id}/privacy",
                headers("alex"),
                """{"privacy":"PRIVATE"}""",
            ),
        )
        assertEquals(403, outsider.status)

        clock.now = start.plus(Duration.ofDays(1))
        val updated = api.send(
            ApiRequest(
                "PUT",
                "/clubs/${club.id}/privacy",
                headers("zoe"),
                """{"privacy":"PRIVATE"}""",
            ),
        )
        assertEquals(200, updated.status)
        assertEquals("PRIVATE", json.decodeFromString(ClubDto.serializer(), updated.body).privacy)
        val records = store.loadClub(club.id)!!
        assertEquals("PRIVATE", records.club.privacy.name)
        assertEquals(clock.now, records.members.single().membership.lastWriteAt)
    }

    @Test
    fun `public invite preview returns full club snapshot without auth`() {
        val privacy = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/privacy",
                headers("alex"),
                """{"privacy":"PUBLIC"}""",
            ),
        )
        assertEquals(200, privacy.status)
        val meeting = api.send(
            ApiRequest(
                "POST",
                "/clubs/book-club/meetings",
                headers("alex"),
                """{"startsAt":"${start.plus(Duration.ofDays(2))}","hasTime":true}""",
            ),
        )
        assertEquals(201, meeting.status)
        val code = json.decodeFromString(
            InviteResponse.serializer(),
            api.send(ApiRequest("POST", "/clubs/book-club/invites", headers("alex"), """{"kind":"INVITE"}""")).body,
        ).code

        val preview = api.send(ApiRequest("GET", "/public/invites/$code"))

        assertEquals(200, preview.status)
        val decoded = json.decodeFromString(PublicClubResponse.serializer(), preview.body)
        assertEquals("book-club", decoded.club.id)
        assertEquals("PUBLIC", decoded.club.privacy)
        assertEquals(listOf("alex", "maya", "sam"), decoded.members.map { it.id })
        assertTrue(decoded.books.isNotEmpty())
        assertTrue(decoded.questions.any { it.default })
        assertTrue(decoded.meetings.isNotEmpty())
        assertTrue(decoded.books.flatMap { it.participation.values }.all { it.hidden == null })
    }

    @Test
    fun `public invite preview excludes member data revoked from clubs`() {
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
        val library = decodeLibrary(api.send(getLibrary("alex")))
        val book = library.books.first { "maya" in it.participation }
        val revoke = api.send(
            ApiRequest(
                "POST",
                "/me/items/${book.mediaId}/revoke",
                headers("maya"),
                """{"scope":"CLUB"}""",
            ),
        )
        assertEquals(200, revoke.status)
        val code = json.decodeFromString(
            InviteResponse.serializer(),
            api.send(ApiRequest("POST", "/clubs/book-club/invites", headers("alex"), """{"kind":"INVITE"}""")).body,
        ).code

        val preview = api.send(ApiRequest("GET", "/public/invites/$code"))

        assertEquals(200, preview.status)
        val decoded = json.decodeFromString(PublicClubResponse.serializer(), preview.body)
        val publicBook = decoded.books.first { it.mediaId == book.mediaId }
        assertFalse("maya" in publicBook.participation)
        assertTrue("alex" in publicBook.participation)
    }

    @Test
    fun `public invite preview rejects private expired unknown and malformed invites`() {
        val privateInvite = json.decodeFromString(
            InviteResponse.serializer(),
            api.send(ApiRequest("POST", "/clubs/book-club/invites", headers("alex"), """{"kind":"INVITE"}""")).body,
        )
        val privatePreview = api.send(ApiRequest("GET", "/public/invites/${privateInvite.code}"))
        assertEquals(403, privatePreview.status)
        assertFalse(privatePreview.body.contains("Book Club"))

        api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/privacy",
                headers("alex"),
                """{"privacy":"PUBLIC"}""",
            ),
        )
        clock.now = start.plus(Duration.ofDays(15))
        val expired = api.send(ApiRequest("GET", "/public/invites/${privateInvite.code}"))
        assertEquals(410, expired.status)
        assertEquals(404, api.send(ApiRequest("GET", "/public/invites/ABCD2345")).status)
        assertEquals(400, api.send(ApiRequest("GET", "/public/invites/nope")).status)
    }

    @Test
    fun `default notification preferences filter noisy item actions but allow completion and skip`() {
        assertTrue(decodeNotifications(api.send(ApiRequest("GET", "/notifications", headers("alex")))).notifications.isEmpty())

        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/books/book-1/progress",
                    headers("alex"),
                    """{"method":"PAGES","current":10,"total":304}""",
                ),
            ).status,
        )
        assertTrue(
            decodeNotifications(api.send(ApiRequest("GET", "/notifications", headers("maya"))))
                .notifications.isEmpty(),
        )

        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/books/book-1/skipped",
                    headers("alex"),
                    """{"skipped":true}""",
                ),
            ).status,
        )
        val skipped = decodeNotifications(api.send(ApiRequest("GET", "/notifications", headers("maya"))))
        assertEquals(1, skipped.notifications.size)
        val skipNotification = skipped.notifications.single()
        assertEquals(NotificationKind.SKIPPED.name, skipNotification.kind)
        assertEquals("alex", skipNotification.actorId)
        assertEquals("Alex", skipNotification.actorName)
        assertEquals("book-1", skipNotification.bookId)
        assertEquals("The Left Hand of Darkness", skipNotification.bookTitle)
        assertEquals("Book Club", skipNotification.clubName)
        assertFalse(skipNotification.read)
        assertEquals(1, skipped.unreadCount)
        assertTrue(decodeNotifications(api.send(ApiRequest("GET", "/notifications", headers("alex")))).notifications.isEmpty())

        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/books/book-1/hidden",
                    headers("alex"),
                    """{"hidden":true}""",
                ),
            ).status,
        )
        assertEquals(
            1,
            decodeNotifications(api.send(ApiRequest("GET", "/notifications", headers("maya")))).notifications.size,
        )
    }

    @Test
    fun `notification preferences persist validate and apply only to future events`() {
        val defaults = decodePreferences(api.send(ApiRequest("GET", "/notifications/preferences", headers("maya"))))
        assertEquals(
            listOf(
                "COMPLETED",
                "SKIPPED",
                "MEETING_SCHEDULED",
                "MEETING_CHANGED",
                "MEETING_CANCELLED",
                "MEETING_REMINDER",
                "YOUR_TURN_TO_PICK",
                "JOIN_REQUESTED",
                "JOIN_REQUEST_APPROVED",
                "JOIN_REQUEST_REJECTED",
                "PROPOSAL_SUBMITTED",
            ),
            defaults.enabledKinds,
        )

        val updated = api.send(
            ApiRequest(
                "PUT",
                "/notifications/preferences",
                headers("maya"),
                """{"enabledKinds":["PROGRESS_UPDATED","COMPLETED"]}""",
            ),
        )
        assertEquals(200, updated.status)
        assertEquals(listOf("PROGRESS_UPDATED", "COMPLETED"), decodePreferences(updated).enabledKinds)
        assertEquals(
            listOf("PROGRESS_UPDATED", "COMPLETED"),
            decodePreferences(api.send(ApiRequest("GET", "/notifications/preferences", headers("maya"))))
                .enabledKinds,
        )

        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/books/book-1/progress",
                    headers("alex"),
                    """{"method":"PAGES","current":20,"total":304}""",
                ),
            ).status,
        )
        assertEquals(
            1,
            decodeNotifications(api.send(ApiRequest("GET", "/notifications", headers("maya")))).notifications.size,
        )

        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "PUT",
                    "/notifications/preferences",
                    headers("maya"),
                    """{"enabledKinds":["COMPLETED"]}""",
                ),
            ).status,
        )
        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/books/book-1/progress",
                    headers("alex"),
                    """{"method":"PAGES","current":30,"total":304}""",
                ),
            ).status,
        )
        assertEquals(
            1,
            decodeNotifications(api.send(ApiRequest("GET", "/notifications", headers("maya")))).notifications.size,
        )

        assertEquals(
            400,
            api.send(
                ApiRequest(
                    "PUT",
                    "/notifications/preferences",
                    headers("maya"),
                    """{"enabledKinds":["NOPE"]}""",
                ),
            ).status,
        )
        assertEquals(
            400,
            api.send(ApiRequest("PUT", "/notifications/preferences", headers("maya"), "{}")).status,
        )
    }

    @Test
    fun `notifications cover item actions meetings joins and read state`() {
        enableAllNotifications("zoe")
        enableAllNotifications("newbie")
        val created = api.send(
            ApiRequest(
                "POST",
                "/clubs",
                headers("zoe"),
                """{"name":"Notify Club","memberName":"Zoe"}""",
            ),
        )
        assertEquals(201, created.status)
        val clubId = json.decodeFromString(ClubDto.serializer(), created.body).id
        val invite = json.decodeFromString(
            InviteResponse.serializer(),
            api.send(ApiRequest("POST", "/clubs/$clubId/invites", headers("zoe"), """{"kind":"INVITE"}""")).body,
        )
        assertEquals(
            201,
            api.send(
                ApiRequest(
                    "POST",
                    "/clubs/join",
                    headers("newbie"),
                    """{"code":"${invite.code}","memberName":"Newbie"}""",
                ),
            ).status,
        )
        val joined = decodeNotifications(api.send(ApiRequest("GET", "/notifications", headers("zoe"))))
        assertEquals(NotificationKind.MEMBER_JOINED.name, joined.notifications.single().kind)
        assertEquals("newbie", joined.notifications.single().actorId)
        assertEquals("Newbie", joined.notifications.single().actorName)

        metadata.books = metadata.books + (
            "202" to BookMetadata(
                providerId = "202",
                title = "Notified Book",
                authors = listOf("Author"),
                totalPages = 100,
            )
        )
        val added = api.send(
            ApiRequest(
                "POST",
                "/clubs/$clubId/books",
                headers("zoe"),
                """{"hardcoverId":"202"}""",
            ),
        )
        assertEquals(201, added.status)
        val bookId = decodeLibrary(added).books.single().id
        val afterAdd = decodeNotifications(api.send(ApiRequest("GET", "/notifications", headers("newbie"))))
        assertTrue(afterAdd.notifications.any { it.kind == NotificationKind.ITEM_ADDED.name })

        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "POST",
                    "/clubs/$clubId/books/$bookId/complete",
                    headers("zoe"),
                ),
            ).status,
        )
        assertTrue(
            decodeNotifications(api.send(ApiRequest("GET", "/notifications", headers("newbie"))))
                .notifications.any { it.kind == NotificationKind.COMPLETED.name },
        )
        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/$clubId/books/$bookId/rating",
                    headers("zoe"),
                    """{"rating":8.5}""",
                ),
            ).status,
        )
        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/$clubId/books/$bookId/liked",
                    headers("zoe"),
                    """{"liked":true}""",
                ),
            ).status,
        )
        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/$clubId/books/$bookId/answers/default-one-word-review",
                    headers("zoe"),
                    """{"answer":"Great"}""",
                ),
            ).status,
        )
        val kinds = decodeNotifications(api.send(ApiRequest("GET", "/notifications", headers("newbie"))))
            .notifications.map { it.kind }.toSet()
        assertTrue(NotificationKind.RATED.name in kinds)
        assertTrue(NotificationKind.LIKED.name in kinds)
        assertTrue(NotificationKind.ANSWERS_UPDATED.name in kinds)

        val meeting = api.send(
            ApiRequest(
                "POST",
                "/clubs/$clubId/meetings",
                headers("zoe"),
                """{"startsAt":"${start.plus(Duration.ofDays(2))}","bookId":"$bookId"}""",
            ),
        )
        assertEquals(201, meeting.status)
        val meetingId = json.decodeFromString(MeetingsResponse.serializer(), meeting.body).meetings.single().id
        val scheduled = decodeNotifications(api.send(ApiRequest("GET", "/notifications", headers("newbie"))))
            .notifications.first { it.kind == NotificationKind.MEETING_SCHEDULED.name }
        assertEquals(meetingId, scheduled.meetingId)
        assertEquals(start.plus(Duration.ofDays(2)).toString(), scheduled.meetingStartsAt)

        val updatedTime = start.plus(Duration.ofDays(3))
        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/$clubId/meetings/$meetingId",
                    headers("zoe"),
                    """{"startsAt":"$updatedTime","bookId":"$bookId"}""",
                ),
            ).status,
        )
        assertTrue(
            decodeNotifications(api.send(ApiRequest("GET", "/notifications", headers("newbie"))))
                .notifications.any { it.kind == NotificationKind.MEETING_CHANGED.name },
        )
        assertEquals(
            200,
            api.send(
                ApiRequest("POST", "/clubs/$clubId/meetings/$meetingId/cancel", headers("zoe")),
            ).status,
        )
        val afterCancel = decodeNotifications(api.send(ApiRequest("GET", "/notifications", headers("newbie"))))
        assertTrue(afterCancel.notifications.any { it.kind == NotificationKind.MEETING_CANCELLED.name })

        val target = afterCancel.notifications.first { !it.read }
        val markedOne = decodeNotifications(
            api.send(ApiRequest("PUT", "/notifications/${target.id}/read", headers("newbie"))),
        )
        assertTrue(markedOne.notifications.first { it.id == target.id }.read)
        assertEquals(404, api.send(ApiRequest("PUT", "/notifications/missing/read", headers("newbie"))).status)

        val itemRead = decodeNotifications(
            api.send(
                ApiRequest(
                    "POST",
                    "/notifications/read-item",
                    headers("newbie"),
                    """{"clubId":"$clubId","bookId":"$bookId"}""",
                ),
            ),
        )
        assertTrue(itemRead.notifications.filter { it.bookId == bookId }.all { it.read })
        val allRead = decodeNotifications(
            api.send(ApiRequest("POST", "/notifications/read-all", headers("newbie"))),
        )
        assertEquals(0, allRead.unreadCount)
        assertEquals(400, api.send(ApiRequest("POST", "/notifications/read-item", headers("newbie"), "{}")).status)
    }

    @Test
    fun `device registration endpoints register and remove FIDs`() {
        val registered = api.send(
            ApiRequest(
                "POST",
                "/notifications/device-tokens",
                headers("alex"),
                """{"fid":"  fid-a  ","platform":"ANDROID"}""",
            ),
        )
        assertEquals(200, registered.status)
        assertEquals(
            listOf("fid-a"),
            store.loadDeviceTokens("alex").map { it.token },
        )

        assertEquals(
            400,
            api.send(
                ApiRequest("POST", "/notifications/device-tokens", headers("alex"), """{"fid":""}"""),
            ).status,
        )
        assertEquals(
            400,
            api.send(
                ApiRequest(
                    "POST",
                    "/notifications/device-tokens",
                    headers("alex"),
                    """{"fid":"fid-a","platform":"IOS"}""",
                ),
            ).status,
        )
        assertEquals(
            400,
            api.send(
                ApiRequest(
                    "POST",
                    "/notifications/device-tokens",
                    headers("alex"),
                    """{"token":"fid-a","platform":"ANDROID"}""",
                ),
            ).status,
        )

        val removed = api.send(
            ApiRequest(
                "POST",
                "/notifications/device-tokens/remove",
                headers("alex"),
                """{"fid":"fid-a"}""",
            ),
        )
        assertEquals(200, removed.status)
        assertTrue(store.loadDeviceTokens("alex").isEmpty())
    }

    @Test
    fun `clearing or undoing member actions uses distinct notification kinds`() {
        enableAllNotifications("maya")
        fun kindsForMaya(): Set<String> =
            decodeNotifications(api.send(ApiRequest("GET", "/notifications", headers("maya"))))
                .notifications.map { it.kind }.toSet()

        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/books/book-1/progress",
                    headers("alex"),
                    """{"progress":null}""",
                ),
            ).status,
        )
        assertTrue(NotificationKind.PROGRESS_CLEARED.name in kindsForMaya())

        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/books/book-2/rating",
                    headers("alex"),
                    """{"rating":9.0}""",
                ),
            ).status,
        )
        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/books/book-2/rating",
                    headers("alex"),
                    """{"rating":null}""",
                ),
            ).status,
        )
        assertTrue(NotificationKind.RATING_CLEARED.name in kindsForMaya())

        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/books/book-2/liked",
                    headers("alex"),
                    """{"liked":true}""",
                ),
            ).status,
        )
        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/books/book-2/liked",
                    headers("alex"),
                    """{"liked":false}""",
                ),
            ).status,
        )
        assertTrue(NotificationKind.LIKE_REMOVED.name in kindsForMaya())

        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/books/book-2/answers/default-one-word-review",
                    headers("alex"),
                    """{"answer":"Great"}""",
                ),
            ).status,
        )
        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/books/book-2/answers/default-one-word-review",
                    headers("alex"),
                    """{"answer":null}""",
                ),
            ).status,
        )
        assertTrue(NotificationKind.ANSWERS_UPDATED.name in kindsForMaya())

        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/books/book-1/skipped",
                    headers("alex"),
                    """{"skipped":true}""",
                ),
            ).status,
        )
        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/books/book-1/skipped",
                    headers("alex"),
                    """{"skipped":false}""",
                ),
            ).status,
        )
        assertTrue(NotificationKind.SKIPPED_UNDONE.name in kindsForMaya())
    }

    @Test
    fun `saving multiple answers emits one item notification and unchanged answers emit none`() {
        enableAllNotifications("maya")
        val created = api.send(
            ApiRequest(
                "POST",
                "/clubs/book-club/questions",
                headers("alex"),
                """{"prompt":"Second question","scope":"CLUB"}""",
            ),
        )
        assertEquals(201, created.status)
        val second = decodeLibrary(created).questions.first { it.prompt == "Second question" }
        var body = """{"answers":{"default-one-word-review":"Masterpiece","${second.id}":"Second"}}"""
        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/books/book-2/answers",
                    headers("alex"),
                    body,
                ),
            ).status,
        )
        fun answerNotifications() = decodeNotifications(
            api.send(ApiRequest("GET", "/notifications", headers("maya"))),
        ).notifications.filter { it.kind == NotificationKind.ANSWERS_UPDATED.name }
        val first = answerNotifications()
        assertEquals(1, first.size)
        assertEquals("book-2", first.single().bookId)

        // Re-saving the same answers does not create another notification.
        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/books/book-2/answers",
                    headers("alex"),
                    body,
                ),
            ).status,
        )
        assertEquals(1, answerNotifications().size)

        // Clearing one answer while changing another still creates one notification.
        body = """{"answers":{"default-one-word-review":null,"${second.id}":"Changed"}}"""
        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "PUT",
                    "/clubs/book-club/books/book-2/answers",
                    headers("alex"),
                    body,
                ),
            ).status,
        )
        assertEquals(2, answerNotifications().size)
    }

    /** Mimics the local HTTP transport: resolves the dev-only identity header. */
    private fun ClubApi.send(request: ApiRequest): ApiResponse =
        handle(request.copy(authenticatedUserId = DevIdentity.fromHeaders(request.headers)))

    private fun getLibrary(
        userId: String,
        clubId: String = "book-club",
        withHeader: Boolean = true,
    ): ApiRequest = ApiRequest(
        method = "GET",
        path = "/clubs/$clubId/library",
        headers = if (withHeader) headers(userId) else emptyMap(),
    )

    private fun headers(userId: String): Map<String, String> = mapOf(
        DevIdentity.HEADER_USER_ID to userId,
    )

    private fun decodeLibrary(response: ApiResponse): LibraryResponse =
        json.decodeFromString(LibraryResponse.serializer(), response.body)

    private fun decodeClubs(response: ApiResponse): ClubsResponse =
        json.decodeFromString(ClubsResponse.serializer(), response.body)

    private fun decodeNotifications(response: ApiResponse): NotificationsResponse =
        json.decodeFromString(NotificationsResponse.serializer(), response.body)

    private fun decodePreferences(response: ApiResponse): NotificationPreferencesDto =
        json.decodeFromString(NotificationPreferencesDto.serializer(), response.body)

    private fun enableAllNotifications(userId: String) {
        val kinds = NotificationKind.entries.joinToString(",") { "\"${it.name}\"" }
        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "PUT",
                    "/notifications/preferences",
                    headers(userId),
                    """{"enabledKinds":[$kinds]}""",
                ),
            ).status,
        )
    }

    private fun decodeError(response: ApiResponse): String =
        json.decodeFromString(ErrorResponse.serializer(), response.body).error
}
