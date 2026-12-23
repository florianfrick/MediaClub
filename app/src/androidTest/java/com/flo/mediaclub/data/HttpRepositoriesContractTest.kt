package com.flo.mediaclub.data

import com.flo.mediaclub.domain.ActionPermission
import com.flo.mediaclub.domain.ClubPermissions
import com.flo.mediaclub.domain.InviteKind
import com.flo.mediaclub.domain.LinkPermission
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.NotificationKind
import com.flo.mediaclub.domain.NotificationPreferences
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import com.flo.mediaclub.domain.ProposalKind
import com.flo.mediaclub.domain.QuestionScope
import com.flo.mediaclub.domain.Rating
import com.flo.mediaclub.domain.Rsvp
import com.flo.mediaclub.domain.SeriesFrequency
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class HttpRepositoriesContractTest {
    private fun clubHandler(request: RecordedRequest): TestResponse {
        val path = request.path.substringBefore("?")
        return when (request.method to path) {
            "GET" to "/clubs/club-1/library" -> TestResponse(200, ApiContractFixtures.LIBRARY_JSON)
            "GET" to "/clubs/club-1/meetings" -> TestResponse(200, ApiContractFixtures.MEETINGS_JSON)
            "GET" to "/clubs/club-1/proposals" -> TestResponse(200, ApiContractFixtures.PROPOSALS_JSON)
            "GET" to "/books/search" -> TestResponse(200, ApiContractFixtures.BOOK_SEARCH_JSON)
            "GET" to "/media/search" -> TestResponse(200, ApiContractFixtures.MEDIA_SEARCH_JSON)
            "POST" to "/clubs/club-1/books" -> TestResponse(201, ApiContractFixtures.LIBRARY_JSON)
            "POST" to "/clubs/club-1/media" -> TestResponse(201, ApiContractFixtures.LIBRARY_JSON)
            "POST" to "/clubs/club-1/books/book-hardcover-101/complete" ->
                TestResponse(200, ApiContractFixtures.LIBRARY_JSON)
            "POST" to "/clubs/club-1/books/book-hardcover-101/complete-before-joining" ->
                TestResponse(200, ApiContractFixtures.LIBRARY_JSON)
            "DELETE" to "/clubs/club-1/books/book-hardcover-101" ->
                TestResponse(200, ApiContractFixtures.LIBRARY_JSON)
            "POST" to "/clubs/club-1/questions" -> TestResponse(201, ApiContractFixtures.LIBRARY_JSON)
            "PUT" to "/clubs/club-1/questions/q-club" -> TestResponse(200, ApiContractFixtures.LIBRARY_JSON)
            "POST" to "/clubs/club-1/invites" -> TestResponse(201, ApiContractFixtures.INVITE_JSON)
            "PUT" to "/clubs/club-1/privacy" -> TestResponse(200, ApiContractFixtures.CLUB_JSON)
            "PUT" to "/clubs/club-1/permissions" -> TestResponse(200, ApiContractFixtures.CLUB_JSON)
            "PUT" to "/clubs/club-1/owner" -> TestResponse(200, ApiContractFixtures.CLUB_JSON)
            "GET" to "/clubs/club-1/join-requests" ->
                TestResponse(200, """{"requests":[{"userId":"zoe","name":"Zoe","requestedAt":"2026-03-01T18:00:00Z"}]}""")
            "POST" to "/clubs/club-1/join-requests/zoe/approve" ->
                TestResponse(200, """{"requests":[]}""")
            "POST" to "/clubs/club-1/join-requests/zoe/reject" ->
                TestResponse(200, """{"requests":[]}""")
            "POST" to "/clubs/club-1/leave" -> TestResponse(200, """{"clubId":"club-1","status":"LEFT"}""")
            "POST" to "/clubs/club-1/meetings" -> TestResponse(201, ApiContractFixtures.MEETINGS_JSON)
            "PUT" to "/clubs/club-1/meetings/meeting-1" -> TestResponse(200, ApiContractFixtures.MEETINGS_JSON)
            "POST" to "/clubs/club-1/meetings/meeting-1/cancel" ->
                TestResponse(200, ApiContractFixtures.MEETINGS_JSON)
            "PUT" to "/clubs/club-1/meetings/meeting-1/rsvp" ->
                TestResponse(200, ApiContractFixtures.MEETINGS_JSON)
            "POST" to "/clubs/club-1/series" -> TestResponse(201, ApiContractFixtures.MEETINGS_JSON)
            "PUT" to "/clubs/club-1/series/series-1" -> TestResponse(200, ApiContractFixtures.MEETINGS_JSON)
            "DELETE" to "/clubs/club-1/series/series-1" -> TestResponse(200, ApiContractFixtures.MEETINGS_JSON)
            "POST" to "/clubs/club-1/proposals" -> TestResponse(201, ApiContractFixtures.PROPOSALS_JSON)
            "POST" to "/clubs/club-1/proposals/proposal-1/approve" ->
                TestResponse(200, ApiContractFixtures.PROPOSALS_JSON)
            "POST" to "/clubs/club-1/proposals/proposal-1/reject" ->
                TestResponse(200, ApiContractFixtures.PROPOSALS_JSON)
            "POST" to "/clubs/club-1/proposals/proposal-1/cancel" ->
                TestResponse(200, ApiContractFixtures.PROPOSALS_JSON)
            else -> {
                if (request.method == "PUT" && path.startsWith("/clubs/club-1/books/")) {
                    TestResponse(200, ApiContractFixtures.LIBRARY_JSON)
                } else {
                    TestResponse(404, """{"error":"unexpected ${request.method} ${request.path}"}""")
                }
            }
        }
    }

    @Test
    fun club_library_mutations_send_documented_routes_and_bodies_and_parse_snapshots() {
        TestHttpServer(::clubHandler).use { server ->
            val repository = HttpClubRepository(server.baseUrl, "club-1", DevApiAuth("alex"))
            waitUntil("initial library and meetings load") {
                repository.books.size == 2 && repository.questions.size == 3 &&
                    repository.meetings.isNotEmpty()
            }

            assertEquals("Smoke Club", repository.club.name)
            assertEquals("PUBLIC", repository.club.privacy)
            assertEquals(listOf("alex", "maya"), repository.members.map { it.id })
            assertEquals("alex", repository.currentMemberId)
            assertEquals(MediaType.MOVIE, repository.books[1].mediaType)
            assertEquals(
                mapOf("q-club" to "Loved it", "default-one-word-review" to "Triumph"),
                repository.books[0].participation.getValue("maya").answers,
            )
            val initial = server.requests.take(2)
            assertEquals(listOf("GET", "GET"), initial.map { it.method })
            assertEquals("/clubs/club-1/library", initial[0].path)
            assertEquals("alex", initial[0].headers["x-dev-user-id"])
            assertEquals("/clubs/club-1/meetings", initial[1].path)

            val books = awaitCallback { callback -> repository.searchBooks("dune", callback) }
            assertTrue(books.isSuccess)
            val candidate = books.getOrThrow().single()
            assertEquals("101", candidate.hardcoverId)
            assertEquals("Dune", candidate.title)
            assertEquals(listOf("Frank Herbert"), candidate.authors)
            assertEquals(320, candidate.totalPages)
            assertEquals(3600, candidate.audioSeconds)
            assertEquals(1965, candidate.releaseYear)
            waitForRequest(server) { it.path == "/books/search?q=dune" }

            val media = awaitCallback { callback ->
                repository.searchMedia(MediaType.TV, "lost", callback)
            }
            assertTrue(media.isSuccess)
            val mediaCandidate = media.getOrThrow().single()
            assertEquals("1396", mediaCandidate.tmdbId)
            assertEquals(MediaType.TV, mediaCandidate.mediaType)
            assertEquals("Breaking Bad", mediaCandidate.title)
            assertEquals("A chemistry teacher.", mediaCandidate.overview)
            assertEquals(2008, mediaCandidate.releaseYear)
            waitForRequest(server) { it.path == "/media/search?mediaType=TV&q=lost" }

            assertTrue(
                awaitCallback { callback -> repository.addBook("101", 12, callback) }.isSuccess,
            )
            val addBook = waitForRequest(server) {
                it.method == "POST" && it.path == "/clubs/club-1/books"
            }.bodyJson()
            assertEquals("101", addBook.getString("hardcoverId"))
            assertEquals(12, addBook.getInt("totalChapters"))

            assertTrue(
                awaitCallback { callback -> repository.addMedia(MediaType.MOVIE, "550", callback) }.isSuccess,
            )
            val addMedia = waitForRequest(server) {
                it.method == "POST" && it.path == "/clubs/club-1/media"
            }.bodyJson()
            assertEquals("MOVIE", addMedia.getString("mediaType"))
            assertEquals("550", addMedia.getString("tmdbId"))

            repository.updateProgress(
                "book-hardcover-101",
                Progress.Tracked(ProgressMethod.PAGES, 10, 320),
            )
            val progress = waitForRequest(server) {
                it.method == "PUT" && it.path == "/clubs/club-1/books/book-hardcover-101/progress"
            }.bodyJson()
            assertEquals("PAGES", progress.getString("method"))
            assertEquals(10, progress.getInt("current"))
            assertEquals(320, progress.getInt("total"))

            repository.updateProgress(
                "tv-tmdb-1396",
                Progress.SeasonEpisode(2, 5, listOf(7, 13, 13, 13, 16)),
            )
            val tvProgress = waitForRequest(server) {
                it.method == "PUT" && it.path == "/clubs/club-1/books/tv-tmdb-1396/progress"
            }.bodyJson()
            assertEquals("SEASON_EPISODE", tvProgress.getString("method"))
            assertEquals(2, tvProgress.getInt("currentSeason"))
            assertEquals(5, tvProgress.getInt("currentEpisode"))
            assertEquals(
                listOf(7, 13, 13, 13, 16),
                tvProgress.getJSONArray("seasonEpisodeCounts").let { array ->
                    (0 until array.length()).map { array.getInt(it) }
                },
            )

            repository.markComplete("book-hardcover-101")
            waitForRequest(server) {
                it.method == "POST" && it.path == "/clubs/club-1/books/book-hardcover-101/complete"
            }.let { assertTrue(it.body.isEmpty()) }

            assertTrue(
                awaitCallback { callback ->
                    repository.markCompletedBeforeJoining("book-hardcover-101", callback)
                }.isSuccess,
            )
            waitForRequest(server) {
                it.method == "POST" &&
                    it.path == "/clubs/club-1/books/book-hardcover-101/complete-before-joining"
            }.let { assertTrue(it.body.isEmpty()) }

            assertTrue(
                awaitCallback { callback ->
                    repository.deleteUntouchedItem("book-hardcover-101", callback)
                }.isSuccess,
            )
            waitForRequest(server) {
                it.method == "DELETE" && it.path == "/clubs/club-1/books/book-hardcover-101"
            }.let { assertTrue(it.body.isEmpty()) }

            repository.setRating("book-hardcover-101", Rating.of(8.5))
            assertEquals(
                8.5,
                waitForRequest(server) {
                    it.method == "PUT" && it.path == "/clubs/club-1/books/book-hardcover-101/rating"
                }.bodyJson().getDouble("rating"),
                0.0,
            )

            repository.setLiked("book-hardcover-101", true)
            assertTrue(
                waitForRequest(server) {
                    it.method == "PUT" && it.path == "/clubs/club-1/books/book-hardcover-101/liked"
                }.bodyJson().getBoolean("liked"),
            )

            repository.setAnswer("book-hardcover-101", "q-club", "Great")
            assertEquals(
                "Great",
                waitForRequest(server) {
                    it.method == "PUT" &&
                        it.path == "/clubs/club-1/books/book-hardcover-101/answers/q-club"
                }.bodyJson().getString("answer"),
            )

            repository.setHidden("book-hardcover-101", true)
            assertTrue(
                waitForRequest(server) {
                    it.method == "PUT" && it.path == "/clubs/club-1/books/book-hardcover-101/hidden"
                }.bodyJson().getBoolean("hidden"),
            )

            repository.setSkipped("book-hardcover-101", true)
            assertTrue(
                waitForRequest(server) {
                    it.method == "PUT" && it.path == "/clubs/club-1/books/book-hardcover-101/skipped"
                }.bodyJson().getBoolean("skipped"),
            )

            assertTrue(
                awaitCallback { callback ->
                    repository.completeBook(
                        bookId = "book-hardcover-101",
                        rating = Rating.of(9.0),
                        answers = mapOf("q-club" to "Great", "q-media" to null),
                        liked = false,
                        onResult = callback,
                    )
                }.isSuccess,
            )
            assertEquals(
                9.0,
                waitForRequest(server) {
                    it.method == "PUT" && it.path == "/clubs/club-1/books/book-hardcover-101/rating" &&
                        JSONObject(it.body).getDouble("rating") == 9.0
                }.bodyJson().getDouble("rating"),
                0.0,
            )
            // The fixture's saved liked value is already false, so the matching
            // completeBook favorite does not send a redundant liked request.
            assertEquals(
                1,
                server.requests.count {
                    it.method == "PUT" && it.path == "/clubs/club-1/books/book-hardcover-101/liked"
                },
            )
            val savedAnswers = waitForRequest(server) {
                it.method == "PUT" &&
                    it.path == "/clubs/club-1/books/book-hardcover-101/answers" &&
                    JSONObject(it.body).getJSONObject("answers").let { answers ->
                        answers.getString("q-club") == "Great" && answers.isNull("q-media")
                    }
            }.bodyJson()
            assertEquals("Great", savedAnswers.getJSONObject("answers").getString("q-club"))
            assertTrue(savedAnswers.getJSONObject("answers").isNull("q-media"))

            assertTrue(
                awaitCallback { callback ->
                    repository.saveAnswers(
                        bookId = "book-hardcover-101",
                        answers = mapOf("q-club" to "Changed", "q-media" to null),
                        onResult = callback,
                    )
                }.isSuccess,
            )
            val savedAnswerEdit = waitForRequest(server) {
                it.method == "PUT" &&
                    it.path == "/clubs/club-1/books/book-hardcover-101/answers" &&
                    JSONObject(it.body).getJSONObject("answers").let { answers ->
                        answers.getString("q-club") == "Changed" && answers.isNull("q-media")
                    }
            }.bodyJson()
            assertEquals("Changed", savedAnswerEdit.getJSONObject("answers").getString("q-club"))
            assertTrue(savedAnswerEdit.getJSONObject("answers").isNull("q-media"))

            assertTrue(
                awaitCallback { callback ->
                    repository.createQuestion(
                        "Best scene?",
                        QuestionScope.ITEM,
                        "book-hardcover-101",
                        null,
                        callback,
                    )
                }.isSuccess,
            )
            val createQuestion = waitForRequest(server) {
                it.method == "POST" && it.path == "/clubs/club-1/questions"
            }.bodyJson()
            assertEquals("Best scene?", createQuestion.getString("prompt"))
            assertEquals("ITEM", createQuestion.getString("scope"))
            assertEquals("book-hardcover-101", createQuestion.getString("bookId"))
            assertFalse(createQuestion.has("mediaType"))

            assertTrue(
                awaitCallback { callback ->
                    repository.updateQuestion("q-club", "New prompt", callback)
                }.isSuccess,
            )
            assertEquals(
                "New prompt",
                waitForRequest(server) {
                    it.method == "PUT" && it.path == "/clubs/club-1/questions/q-club"
                }.bodyJson().getString("prompt"),
            )

            val invite = awaitCallback { callback -> repository.createInvite(InviteKind.REQUEST, callback) }
            assertEquals("ABC23456", invite.getOrThrow().code)
            assertEquals(InviteKind.REQUEST, invite.getOrThrow().kind)
            val inviteBody = waitForRequest(server) {
                it.method == "POST" && it.path == "/clubs/club-1/invites"
            }.bodyJson()
            assertEquals("REQUEST", inviteBody.getString("kind"))
            assertEquals("Alex", inviteBody.getString("memberName"))

            assertTrue(
                awaitCallback { callback ->
                    repository.setClubPermissions(
                        ClubPermissions(
                            deleteItem = ActionPermission.DIRECT,
                            deleteQuestion = ActionPermission.OFF,
                            deleteSeries = ActionPermission.DIRECT,
                            kickMember = ActionPermission.PROPOSE,
                            revokeMemberData = ActionPermission.PROPOSE,
                            deleteClub = ActionPermission.OFF,
                            linkPermission = LinkPermission.NONE,
                        ),
                        callback,
                    )
                }.isSuccess,
            )
            val permissionsBody = waitForRequest(server) {
                it.method == "PUT" && it.path == "/clubs/club-1/permissions"
            }.bodyJson()
            assertEquals("DIRECT", permissionsBody.getString("deleteItem"))
            assertEquals("OFF", permissionsBody.getString("deleteQuestion"))
            assertEquals("DIRECT", permissionsBody.getString("deleteSeries"))
            assertEquals("NONE", permissionsBody.getString("linkPermission"))

            assertTrue(
                awaitCallback { callback -> repository.transferOwnership("maya", callback) }.isSuccess,
            )
            assertEquals(
                "maya",
                waitForRequest(server) {
                    it.method == "PUT" && it.path == "/clubs/club-1/owner"
                }.bodyJson().getString("ownerId"),
            )

            repository.loadJoinRequests()
            waitUntil("join requests load") { repository.joinRequests.size == 1 }
            assertEquals("zoe", repository.joinRequests.single().userId)
            assertEquals("Zoe", repository.joinRequests.single().name)
            waitForRequest(server) {
                it.method == "GET" && it.path == "/clubs/club-1/join-requests"
            }

            assertTrue(
                awaitCallback { callback -> repository.approveJoinRequest("zoe", callback) }.isSuccess,
            )
            waitForRequest(server) {
                it.method == "POST" && it.path == "/clubs/club-1/join-requests/zoe/approve"
            }

            assertTrue(
                awaitCallback { callback -> repository.setClubPrivacy("PUBLIC", callback) }.isSuccess,
            )
            assertEquals(
                "PUBLIC",
                waitForRequest(server) {
                    it.method == "PUT" && it.path == "/clubs/club-1/privacy"
                }.bodyJson().getString("privacy"),
            )

            assertTrue(
                awaitCallback { callback -> repository.leaveClub("maya", callback) }.isSuccess,
            )
            assertEquals(
                "maya",
                waitForRequest(server) {
                    it.method == "POST" && it.path == "/clubs/club-1/leave"
                }.bodyJson().getString("newOwnerId"),
            )
        }
    }

    @Test
    fun club_meetings_series_and_calendar_requests_use_documented_routes_and_payloads() {
        TestHttpServer(::clubHandler).use { server ->
            val repository = HttpClubRepository(server.baseUrl, "club-1", DevApiAuth("alex"))
            waitUntil("initial load") {
                repository.books.size == 2 && repository.questions.size == 3 &&
                    repository.meetings.isNotEmpty()
            }

            assertTrue(
                awaitCallback { callback ->
                    repository.createMeeting(
                        Instant.parse("2026-04-01T18:11:00Z"),
                        "book-hardcover-101",
                        false,
                        callback,
                    )
                }.isSuccess,
            )
            val createBody = waitForRequest(server) {
                it.method == "POST" && it.path == "/clubs/club-1/meetings"
            }.bodyJson()
            assertEquals("2026-04-01T18:11:00Z", createBody.getString("startsAt"))
            assertEquals("book-hardcover-101", createBody.getString("bookId"))
            assertFalse(createBody.getBoolean("hasTime"))

            assertTrue(
                awaitCallback { callback ->
                    repository.updateMeeting(
                        "meeting-1",
                        Instant.parse("2026-04-02T18:11:00Z"),
                        null,
                        null,
                        callback,
                    )
                }.isSuccess,
            )
            val updateBody = waitForRequest(server) {
                it.method == "PUT" && it.path == "/clubs/club-1/meetings/meeting-1"
            }.bodyJson()
            assertEquals("2026-04-02T18:11:00Z", updateBody.getString("startsAt"))
            assertTrue(updateBody.isNull("bookId"))
            assertFalse(updateBody.has("hasTime"))

            repository.cancelMeeting("meeting-1")
            waitForRequest(server) {
                it.method == "POST" && it.path == "/clubs/club-1/meetings/meeting-1/cancel"
            }

            repository.setRsvp("meeting-1", Rsvp.NO)
            val rsvpBody = waitForRequest(server) {
                it.method == "PUT" && it.path == "/clubs/club-1/meetings/meeting-1/rsvp"
            }.bodyJson()
            assertEquals("NO", rsvpBody.getString("response"))

            repository.setRsvp("meeting-1", null)
            waitForRequest(server) {
                it.method == "PUT" && it.path == "/clubs/club-1/meetings/meeting-1/rsvp" &&
                    JSONObject(it.body).isNull("response")
            }

            assertTrue(
                awaitCallback { callback ->
                    repository.createSeries(
                        startDate = LocalDate.of(2026, 4, 1),
                        frequency = SeriesFrequency.WEEKLY,
                        localTime = LocalTime.of(19, 30),
                        timeZone = "America/Denver",
                        rotation = listOf("alex", "maya"),
                        hasTime = true,
                        onResult = callback,
                    )
                }.isSuccess,
            )
            val seriesBody = waitForRequest(server) {
                it.method == "POST" && it.path == "/clubs/club-1/series"
            }.bodyJson()
            assertEquals("2026-04-01", seriesBody.getString("startDate"))
            assertEquals("WEEKLY", seriesBody.getString("frequency"))
            assertEquals("19:30", seriesBody.getString("localTime"))
            assertEquals("America/Denver", seriesBody.getString("timeZone"))
            assertEquals(
                listOf("alex", "maya"),
                seriesBody.getJSONArray("rotation").toStringListValue(),
            )
            assertTrue(seriesBody.getBoolean("hasTime"))

            assertTrue(
                awaitCallback { callback ->
                    repository.updateSeries(
                        seriesId = "series-1",
                        startDate = null,
                        frequency = SeriesFrequency.MONTHLY,
                        localTime = null,
                        rotation = listOf("maya"),
                        hasTime = null,
                        onResult = callback,
                    )
                }.isSuccess,
            )
            val updateSeriesBody = waitForRequest(server) {
                it.method == "PUT" && it.path == "/clubs/club-1/series/series-1"
            }.bodyJson()
            assertEquals("MONTHLY", updateSeriesBody.getString("frequency"))
            assertEquals(
                listOf("maya"),
                updateSeriesBody.getJSONArray("rotation").toStringListValue(),
            )
            assertFalse(updateSeriesBody.has("startDate"))
            assertFalse(updateSeriesBody.has("localTime"))
            assertFalse(updateSeriesBody.has("hasTime"))

            repository.deleteSeries("series-1")
            waitForRequest(server) {
                it.method == "DELETE" && it.path == "/clubs/club-1/series/series-1"
            }

            repository.loadCalendar(
                Instant.parse("2026-04-01T00:00:00Z"),
                Instant.parse("2026-05-01T00:00:00Z"),
            )
            waitForRequest(server) {
                it.method == "GET" &&
                    it.path == "/clubs/club-1/meetings" +
                    "?from=2026-04-01T00%3A00%3A00Z&to=2026-05-01T00%3A00%3A00Z"
            }
        }
    }

    @Test
    fun club_proposal_requests_use_documented_routes_and_payloads() {
        TestHttpServer(::clubHandler).use { server ->
            val repository = HttpClubRepository(server.baseUrl, "club-1", DevApiAuth("alex"))
            waitUntil("initial load") {
                repository.books.size == 2 && repository.questions.size == 3 &&
                    repository.meetings.isNotEmpty()
            }

            repository.loadProposals()
            waitForRequest(server) {
                it.method == "GET" && it.path == "/clubs/club-1/proposals"
            }

            assertTrue(
                awaitCallback { callback ->
                    repository.createProposal(
                        ProposalKind.DELETE_QUESTION,
                        bookId = null,
                        targetId = null,
                        questionId = "q-club",
                        onResult = callback,
                    )
                }.isSuccess,
            )
            val createBody = waitForRequest(server) {
                it.method == "POST" && it.path == "/clubs/club-1/proposals"
            }.bodyJson()
            assertEquals("DELETE_QUESTION", createBody.getString("kind"))
            assertEquals("q-club", createBody.getString("questionId"))
            assertFalse(createBody.has("bookId"))
            assertFalse(createBody.has("targetId"))

            assertTrue(
                awaitCallback { callback ->
                    repository.createProposal(
                        ProposalKind.DELETE_SERIES,
                        bookId = null,
                        targetId = "series-1",
                        questionId = null,
                        onResult = callback,
                    )
                }.isSuccess,
            )
            val seriesProposalBody = waitForRequest(server) {
                it.method == "POST" && it.path == "/clubs/club-1/proposals"
            }.bodyJson()
            assertEquals("DELETE_SERIES", seriesProposalBody.getString("kind"))
            assertEquals("series-1", seriesProposalBody.getString("targetId"))
            assertFalse(seriesProposalBody.has("bookId"))
            assertFalse(seriesProposalBody.has("questionId"))

            assertTrue(
                awaitCallback { callback -> repository.approveProposal("proposal-1", callback) }.isSuccess,
            )
            waitForRequest(server) {
                it.method == "POST" && it.path == "/clubs/club-1/proposals/proposal-1/approve"
            }

            assertTrue(
                awaitCallback { callback -> repository.rejectProposal("proposal-1", callback) }.isSuccess,
            )
            waitForRequest(server) {
                it.method == "POST" && it.path == "/clubs/club-1/proposals/proposal-1/reject"
            }

            assertTrue(
                awaitCallback { callback ->
                    repository.cancelProposal("proposal-1", callback)
                }.isSuccess,
            )
            waitForRequest(server) {
                it.method == "POST" && it.path == "/clubs/club-1/proposals/proposal-1/cancel"
            }
        }
    }

    @Test
    fun my_clubs_personal_library_and_public_preview_use_documented_routes_and_parse_responses() {
        val handler: (RecordedRequest) -> TestResponse = { request ->
            val path = request.path.substringBefore("?")
            when (request.method to path) {
                "GET" to "/clubs" -> TestResponse(200, ApiContractFixtures.CLUBS_JSON)
                "POST" to "/clubs" -> TestResponse(201, ApiContractFixtures.CREATED_CLUB_JSON)
                "POST" to "/clubs/join" -> TestResponse(200, ApiContractFixtures.JOINED_CLUB_JSON)
                "GET" to "/me/library" -> TestResponse(200, ApiContractFixtures.PERSONAL_LIBRARY_JSON)
                "POST" to "/me/items/hardcover%3A101/revoke" ->
                    TestResponse(200, ApiContractFixtures.PERSONAL_LIBRARY_JSON)
                "POST" to "/me/items/hardcover%3A101/share" ->
                    TestResponse(200, ApiContractFixtures.PERSONAL_LIBRARY_JSON)
                "POST" to "/me/clear" ->
                    TestResponse(200, ApiContractFixtures.EMPTY_PERSONAL_LIBRARY_JSON)
                "GET" to "/public/invites/ABC123" ->
                    TestResponse(200, ApiContractFixtures.PUBLIC_CLUB_JSON)
                else -> TestResponse(404, """{"error":"unexpected ${request.method} ${request.path}"}""")
            }
        }
        TestHttpServer(handler).use { server ->
            val clubsRepository = HttpClubsRepository(server.baseUrl, DevApiAuth("alex"))
            waitUntil("my clubs load") { clubsRepository.clubs.size == 2 }
            assertEquals(
                listOf("club-1", "club-2"),
                clubsRepository.clubs.map { it.id },
            )
            assertEquals("PUBLIC", clubsRepository.clubs.first().privacy)
            val listRequest = waitForRequest(server) {
                it.method == "GET" && it.path == "/clubs"
            }
            assertEquals("alex", listRequest.headers["x-dev-user-id"])

            val created = awaitCallback { callback ->
                clubsRepository.createClub("My Club", "PUBLIC", callback)
            }
            assertEquals(Club("club-created", "My Club", "PUBLIC"), created.getOrThrow())
            val createBody = waitForRequest(server) {
                it.method == "POST" && it.path == "/clubs"
            }.bodyJson()
            assertEquals("My Club", createBody.getString("name"))
            assertEquals("PUBLIC", createBody.getString("privacy"))
            assertEquals("Alex", createBody.getString("memberName"))
            assertTrue(clubsRepository.clubs.any { it.id == "club-created" })

            val joined = awaitCallback { callback ->
                clubsRepository.joinClub(" ABC234 ", callback)
            }
            assertEquals(
                JoinResult(JoinStatus.JOINED, Club("club-joined", "Joined Club", "PRIVATE")),
                joined.getOrThrow(),
            )
            val joinBody = waitForRequest(server) {
                it.method == "POST" && it.path == "/clubs/join"
            }.bodyJson()
            assertEquals("ABC234", joinBody.getString("code"))
            assertEquals("Alex", joinBody.getString("memberName"))

            val personal = HttpPersonalLibraryRepository(server.baseUrl, DevApiAuth("alex"))
            waitUntil("personal library load") { personal.items.size == 1 }
            val item = personal.items.single()
            assertEquals("hardcover:101", item.mediaId)
            assertEquals("Dune", item.title)
            assertEquals(listOf("Frank Herbert"), item.authors)
            assertEquals(320, item.totalPages)
            assertEquals(12, item.totalChapters)
            assertEquals(listOf(1, 27, 54), item.chapterStartPages)
            assertEquals(listOf("Science Fiction"), item.genres)
            assertEquals(MediaType.BOOK, item.mediaType)
            assertEquals(Instant.parse("2026-03-02T12:00:00Z"), item.clubRevokedAt)
            assertEquals(
                Progress.Tracked(ProgressMethod.AUDIO_POSITION, 600, 3600),
                item.participation.progress,
            )
            assertEquals(mapOf("q-club" to "Loved it"), item.participation.answers)

            assertTrue(
                awaitCallback { callback ->
                    personal.revokeItem("hardcover:101", DataScope.CLUB, callback)
                }.isSuccess,
            )
            assertEquals(
                "CLUB",
                waitForRequest(server) {
                    it.method == "POST" && it.path == "/me/items/hardcover%3A101/revoke"
                }.bodyJson().getString("scope"),
            )

            assertTrue(
                awaitCallback { callback ->
                    personal.shareItem("hardcover:101", callback)
                }.isSuccess,
            )
            waitForRequest(server) {
                it.method == "POST" && it.path == "/me/items/hardcover%3A101/share"
            }

            assertTrue(
                awaitCallback { callback ->
                    personal.clearAll(DataScope.PERSONAL, callback)
                }.isSuccess,
            )
            assertEquals(
                "PERSONAL",
                waitForRequest(server) {
                    it.method == "POST" && it.path == "/me/clear"
                }.bodyJson().getString("scope"),
            )
            assertTrue(personal.items.isEmpty())

            val publicRepository = HttpPublicClubRepository(server.baseUrl)
            val preview = awaitCallback { callback ->
                publicRepository.loadInvite("ABC123", callback)
            }
            val club = preview.getOrThrow()
            assertEquals("club-1", club.club.id)
            assertEquals("Public Club", club.club.name)
            assertEquals("PUBLIC", club.club.privacy)
            assertEquals(listOf("alex"), club.members.map { it.id })
            assertEquals(listOf("book-hardcover-101"), club.books.map { it.id })
            assertEquals("meeting-1", club.meetings.single().id)
            assertEquals("series-1", club.series.single().id)
            val previewRequest = waitForRequest(server) {
                it.method == "GET" && it.path == "/public/invites/ABC123"
            }
            assertNull(previewRequest.headers["x-dev-user-id"])
            assertNull(previewRequest.headers["authorization"])
        }
    }

    private fun notificationHandler(request: RecordedRequest): TestResponse {
        val path = request.path.substringBefore("?")
        return when (request.method to path) {
            "GET" to "/notifications" -> TestResponse(200, ApiContractFixtures.NOTIFICATIONS_JSON)
            "PUT" to "/notifications/notification-1/read" ->
                TestResponse(200, ApiContractFixtures.READ_NOTIFICATION_JSON)
            "POST" to "/notifications/read-all" ->
                TestResponse(200, ApiContractFixtures.EMPTY_NOTIFICATIONS_JSON)
            "POST" to "/notifications/read-item" ->
                TestResponse(200, ApiContractFixtures.NOTIFICATIONS_JSON)
            "GET" to "/notifications/preferences" ->
                TestResponse(200, ApiContractFixtures.PREFERENCES_JSON)
            "PUT" to "/notifications/preferences" ->
                TestResponse(200, ApiContractFixtures.UPDATED_PREFERENCES_JSON)
            "POST" to "/notifications/device-tokens" -> TestResponse(200, """{"registered":true}""")
            "POST" to "/notifications/device-tokens/remove" ->
                TestResponse(200, """{"registered":false}""")
            else -> TestResponse(404, """{"error":"unexpected ${request.method} ${request.path}"}""")
        }
    }

    @Test
    fun notification_inbox_parses_and_marks_one_notification_read() {
        TestHttpServer(::notificationHandler).use { server ->
            val repository = HttpNotificationsRepository(server.baseUrl, DevApiAuth("alex"))
            repository.refresh()
            waitUntil("inbox load") { repository.notifications.size == 1 }
            val notification = repository.notifications.single()
            assertEquals("notification-1", notification.id)
            assertEquals("club-1", notification.clubId)
            assertEquals("Smoke Club", notification.clubName)
            assertEquals(NotificationKind.COMPLETED, notification.kind)
            assertEquals("maya", notification.actorId)
            assertEquals("Maya", notification.actorName)
            assertEquals("book-hardcover-101", notification.bookId)
            assertEquals("Dune", notification.bookTitle)
            assertEquals(Instant.parse("2026-03-01T18:00:00Z"), notification.createdAt)
            assertFalse(notification.read)
            assertEquals(1, repository.unreadCount)

            repository.markRead("notification-1")
            val readRequest = waitForRequest(server) {
                it.method == "PUT" && it.path == "/notifications/notification-1/read"
            }
            assertTrue(readRequest.body.isEmpty())
            waitUntil("notification marked read") {
                repository.notifications.single().read
            }
            assertEquals(0, repository.unreadCount)
        }
    }

    @Test
    fun mark_all_notifications_read_posts_read_all() {
        TestHttpServer(::notificationHandler).use { server ->
            val repository = HttpNotificationsRepository(server.baseUrl, DevApiAuth("alex"))
            repository.refresh()
            waitUntil("inbox load") { repository.notifications.size == 1 }
            repository.markAllRead()
            val request = waitForRequest(server) {
                it.method == "POST" && it.path == "/notifications/read-all"
            }
            assertTrue(request.body.isEmpty())
            waitUntil("notifications cleared after read-all") { repository.notifications.isEmpty() }
        }
    }

    @Test
    fun mark_item_notifications_read_posts_club_and_book_ids() {
        TestHttpServer(::notificationHandler).use { server ->
            val repository = HttpNotificationsRepository(server.baseUrl, DevApiAuth("alex"))
            repository.refresh()
            waitUntil("inbox load") { repository.notifications.size == 1 }
            repository.markItemRead("club-1", "book-hardcover-101")
            val body = waitForRequest(server) {
                it.method == "POST" && it.path == "/notifications/read-item"
            }.bodyJson()
            assertEquals("club-1", body.getString("clubId"))
            assertEquals("book-hardcover-101", body.getString("bookId"))
        }
    }

    @Test
    fun notification_preferences_and_device_tokens_use_documented_routes() {
        TestHttpServer(::notificationHandler).use { server ->
            val repository = HttpNotificationsRepository(server.baseUrl, DevApiAuth("alex"))
            repository.refreshPreferences()
            waitUntil("preferences load") {
                repository.preferences.enabledKinds ==
                    setOf(NotificationKind.COMPLETED, NotificationKind.MEETING_SCHEDULED)
            }
            repository.setNotificationKindEnabled(NotificationKind.MEMBER_JOINED, true)
            val prefsBody = waitForRequest(server) {
                it.method == "PUT" && it.path == "/notifications/preferences"
            }.bodyJson()
            val expectedKinds = NotificationKind.entries.filter {
                it in setOf(
                    NotificationKind.COMPLETED,
                    NotificationKind.MEETING_SCHEDULED,
                    NotificationKind.MEMBER_JOINED,
                )
            }.map { it.name }
            assertEquals(
                expectedKinds,
                prefsBody.getJSONArray("enabledKinds").toStringListValue(),
            )
            waitUntil("preferences saved") {
                repository.preferences.enabledKinds ==
                    setOf(
                        NotificationKind.COMPLETED,
                        NotificationKind.MEETING_SCHEDULED,
                        NotificationKind.MEMBER_JOINED,
                    )
            }
            assertEquals(
                NotificationPreferences(
                    setOf(
                        NotificationKind.COMPLETED,
                        NotificationKind.MEETING_SCHEDULED,
                        NotificationKind.MEMBER_JOINED,
                    ),
                ),
                repository.preferences,
            )

            repository.registerDeviceToken(" fcm-token ")
            val registerBody = waitForRequest(server) {
                it.method == "POST" && it.path == "/notifications/device-tokens"
            }.bodyJson()
            assertEquals("fcm-token", registerBody.getString("token"))
            assertEquals("ANDROID", registerBody.getString("platform"))

            val unregisterLatch = CountDownLatch(1)
            repository.unregisterDeviceToken("fcm-token") { unregisterLatch.countDown() }
            assertTrue(unregisterLatch.await(5, TimeUnit.SECONDS))
            assertEquals(
                "fcm-token",
                waitForRequest(server) {
                    it.method == "POST" && it.path == "/notifications/device-tokens/remove"
                }.bodyJson().getString("token"),
            )
        }
    }

    @Test
    fun api_client_sends_bearer_token_and_retries_once_after_401() {
        val auth = object : ApiAuth {
            override val devUserId: String? = null
            val tokenCalls = mutableListOf<Boolean>()
            var unauthorizedCalls = 0

            override fun displayName(): String = "Alex"
            override suspend fun accessToken(forceRefresh: Boolean): String {
                tokenCalls += forceRefresh
                return if (forceRefresh) "new-token" else "old-token"
            }
            override fun onUnauthorized() {
                unauthorizedCalls += 1
            }
        }
        val handler: (RecordedRequest) -> TestResponse = { request ->
            when (request.headers["authorization"]) {
                "Bearer old-token" -> TestResponse(401, """{"error":"expired"}""")
                "Bearer new-token" -> TestResponse(200, ApiContractFixtures.CLUBS_JSON)
                else -> TestResponse(401, """{"error":"missing token"}""")
            }
        }
        TestHttpServer(handler).use { server ->
            val repository = HttpClubsRepository(server.baseUrl, auth)
            waitUntil("clubs load after token refresh") { repository.clubs.size == 2 }
            assertNull(repository.errorMessage)
            assertEquals(listOf(false, true), auth.tokenCalls)
            assertEquals(0, auth.unauthorizedCalls)
            assertEquals(
                listOf("Bearer old-token", "Bearer new-token"),
                server.requests.map { it.headers["authorization"] },
            )
            assertNull(server.requests.first().headers["x-dev-user-id"])
        }
    }

    @Test
    fun api_client_reports_session_expiry_when_refreshed_bearer_is_rejected() {
        val auth = object : ApiAuth {
            override val devUserId: String? = null
            var unauthorizedCalls = 0
            override fun displayName(): String = "Alex"
            override suspend fun accessToken(forceRefresh: Boolean): String = "token"
            override fun onUnauthorized() {
                unauthorizedCalls += 1
            }
        }
        TestHttpServer { TestResponse(401, """{"error":"expired"}""") }.use { server ->
            val repository = HttpClubsRepository(server.baseUrl, auth)
            waitUntil("session expiry reported") {
                auth.unauthorizedCalls == 1 && repository.errorMessage != null
            }
            assertEquals(2, server.requests.size)
            assertEquals("Session expired. Please sign in again.", repository.errorMessage)
        }
    }

    @Test
    fun api_client_keeps_session_when_token_refresh_fails_transiently() {
        val auth = object : ApiAuth {
            override val devUserId: String? = null
            override val hasStoredSession: Boolean = true
            var unauthorizedCalls = 0

            override fun displayName(): String = "Alex"

            override suspend fun accessToken(forceRefresh: Boolean): String? = null

            override fun onUnauthorized() {
                unauthorizedCalls += 1
            }
        }
        TestHttpServer { TestResponse(200, ApiContractFixtures.CLUBS_JSON) }.use { server ->
            val repository = HttpClubsRepository(server.baseUrl, auth)
            waitUntil("transient refresh error surfaces") { repository.errorMessage != null }
            assertEquals(
                "Could not refresh your session. Check your connection and try again.",
                repository.errorMessage,
            )
            assertEquals(0, auth.unauthorizedCalls)
            assertTrue(server.requests.isEmpty())
        }
    }

    private fun <T> awaitCallback(
        timeoutSeconds: Long = 5,
        block: (((Result<T>) -> Unit)) -> Unit,
    ): Result<T> {
        val latch = CountDownLatch(1)
        var result: Result<T>? = null
        block { value ->
            result = value
            latch.countDown()
        }
        assertTrue("callback timed out", latch.await(timeoutSeconds, TimeUnit.SECONDS))
        return result ?: throw AssertionError("callback completed without a result")
    }

    private fun waitForRequest(
        server: TestHttpServer,
        predicate: (RecordedRequest) -> Boolean,
    ): RecordedRequest {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            val found = server.requests.lastOrNull(predicate)
            if (found != null) return found
            Thread.sleep(10)
        }
        throw AssertionError(
            "Timed out waiting for request. Recorded: " +
                server.requests.joinToString { "${it.method} ${it.path} ${it.body}" },
        )
    }

    private fun waitUntil(description: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(10)
        }
        throw AssertionError("Timed out waiting for: $description")
    }

    private fun RecordedRequest.bodyJson(): JSONObject = JSONObject(body)

    private fun JSONArray.toStringListValue(): List<String> =
        (0 until length()).map { getString(it) }
}
