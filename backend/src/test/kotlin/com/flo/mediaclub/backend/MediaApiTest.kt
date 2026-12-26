package com.flo.mediaclub.backend

import com.flo.mediaclub.domain.MediaType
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

class MediaApiTest {
    private class FakeClock(var now: Instant) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
        override fun instant(): Instant = now
    }

    private class FakeTmdbProvider : MovieTvMetadataProvider {
        var searchResults: List<MovieTvMetadata> = emptyList()
        var items: Map<Pair<MediaType, String>, MovieTvMetadata> = emptyMap()
        var failure: RuntimeException? = null
        var searchCalls = 0
        var fetchCalls = 0

        override fun search(query: String, mediaType: MediaType): List<MovieTvMetadata> {
            searchCalls += 1
            failure?.let { throw it }
            return searchResults
        }

        override fun fetch(mediaType: MediaType, providerId: String): MovieTvMetadata? {
            fetchCalls += 1
            failure?.let { throw it }
            return items[mediaType to providerId]
        }
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val start = Instant.parse("2026-03-01T18:00:00Z")
    private lateinit var clock: FakeClock
    private lateinit var store: InMemoryClubStore
    private lateinit var tmdb: FakeTmdbProvider
    private lateinit var api: ClubApi

    @Before
    fun setUp() {
        clock = FakeClock(start)
        store = InMemoryClubStore()
        DevSeed.seed(store, start)
        tmdb = FakeTmdbProvider().apply {
            items = mapOf(
                (MediaType.MOVIE to "550") to MovieTvMetadata(
                    provider = "TMDB_MOVIE",
                    providerId = "550",
                    mediaType = MediaType.MOVIE,
                    title = "Fight Club",
                    overview = "A ticking-time-bomb insomniac.",
                    coverUrl = "https://image.tmdb.org/t/p/w500/fight.jpg",
                    releaseYear = 1999,
                    genres = listOf("Drama", "Thriller"),
                    providerRatingTenths = 88,
                    providerRatingCount = 31000,
                ),
                (MediaType.TV to "1396") to MovieTvMetadata(
                    provider = "TMDB_TV",
                    providerId = "1396",
                    mediaType = MediaType.TV,
                    title = "Breaking Bad",
                    overview = "Chemistry teacher.",
                    coverUrl = "https://image.tmdb.org/t/p/w500/bb.jpg",
                    releaseYear = 2008,
                    genres = listOf("Drama", "Crime"),
                    totalSeasons = 5,
                    totalEpisodes = 62,
                    seasonEpisodeCounts = listOf(7, 13, 13, 13, 16),
                ),
            )
            searchResults = listOf(
                MovieTvMetadata(
                    provider = "TMDB_MOVIE",
                    providerId = "550",
                    mediaType = MediaType.MOVIE,
                    title = "Fight Club",
                    overview = "A ticking-time-bomb insomniac.",
                    coverUrl = "https://image.tmdb.org/t/p/w500/fight.jpg",
                    releaseYear = 1999,
                ),
            )
        }
        api = ClubApi(store, clock, tmdbMetadataProvider = tmdb)
    }

    @Test
    fun `search media validates identity query and type`() {
        val unauth = api.handle(ApiRequest("GET", "/media/search", rawQuery = "mediaType=MOVIE&q=dune"))
        assertEquals(401, unauth.status)

        val badType = api.send(getSearch("alex", "mediaType=BOOK&q=dune"))
        assertEquals(400, badType.status)
        val missingType = api.send(getSearch("alex", "q=dune"))
        assertEquals(400, missingType.status)
        val blankQuery = api.send(getSearch("alex", "mediaType=MOVIE&q=%20"))
        assertEquals(400, blankQuery.status)
        assertEquals(0, tmdb.searchCalls)

        val response = api.send(getSearch("alex", "mediaType=MOVIE&q=Fight%20Club"))
        assertEquals(200, response.status)
        val results = json.decodeFromString(
            MediaSearchResponse.serializer(),
            response.body,
        ).results
        val candidate = results.single()
        assertEquals("550", candidate.tmdbId)
        assertEquals("MOVIE", candidate.mediaType)
        assertEquals("Fight Club", candidate.title)
        assertEquals("A ticking-time-bomb insomniac.", candidate.overview)
        assertEquals("https://image.tmdb.org/t/p/w500/fight.jpg", candidate.coverUrl)
        assertEquals(1999, candidate.releaseYear)
    }

    @Test
    fun `search media maps provider errors to 503 and 502`() {
        tmdb.failure = MetadataUnavailableException("TMDB is busy; try again")
        assertEquals(503, api.send(getSearch("alex", "mediaType=TV&q=bad")).status)

        tmdb.failure = MetadataUpstreamException("TMDB returned an invalid response")
        assertEquals(502, api.send(getSearch("alex", "mediaType=TV&q=bad")).status)
    }

    @Test
    fun `adding a movie stores metadata and is idempotent per club`() {
        val first = api.send(addMedia("alex", """{"mediaType":"MOVIE","tmdbId":"550"}"""))
        assertEquals(201, first.status)
        val library = decodeLibrary(first)
        val added = library.books.single { it.id == "movie-tmdb-550" }
        assertEquals("Fight Club", added.title)
        assertEquals("MOVIE", added.mediaType)
        assertEquals("A ticking-time-bomb insomniac.", added.overview)
        assertEquals("https://image.tmdb.org/t/p/w500/fight.jpg", added.coverUrl)
        assertEquals(1999, added.releaseYear)
        assertEquals(listOf("Drama", "Thriller"), added.genres)
        assertEquals(8.8, added.providerRating!!, 0.0)
        assertEquals(31000, added.providerRatingCount)
        val starter = added.participation.getValue("alex")
        assertEquals(ProgressDto("WATCHED", 0, 1), starter.progress)
        assertFalse(starter.completed)
        assertEquals(start.toString(), starter.lastReadingActivityAt)

        val books = library.books.filter { it.mediaType == "BOOK" }
        assertEquals(3, books.size)
        assertEquals("An envoy journeys to an icy world.", books.first().overview)

        val callsAfterFirst = tmdb.fetchCalls
        val duplicate = api.send(addMedia("alex", """{"mediaType":"MOVIE","tmdbId":" 0550 "}"""))
        assertEquals(200, duplicate.status)
        assertEquals(callsAfterFirst, tmdb.fetchCalls)
        assertEquals(1, decodeLibrary(duplicate).books.count { it.id == "movie-tmdb-550" })
    }

    @Test
    fun `adding a tv show keeps its own identity from movies`() {
        val response = api.send(addMedia("maya", """{"mediaType":"TV","tmdbId":"1396"}"""))
        assertEquals(201, response.status)
        val show = decodeLibrary(response).books.single { it.id == "tv-tmdb-1396" }
        assertEquals("Breaking Bad", show.title)
        assertEquals("TV", show.mediaType)
        assertEquals("Chemistry teacher.", show.overview)
        assertEquals(2008, show.releaseYear)
        assertEquals(listOf("Drama", "Crime"), show.genres)
        assertEquals(5, show.totalSeasons)
        assertEquals(62, show.totalEpisodes)
        assertEquals(listOf(7, 13, 13, 13, 16), show.seasonEpisodeCounts)
        val starter = show.participation.getValue("maya")
        assertEquals(start.toString(), starter.lastReadingActivityAt)
        assertEquals(
            ProgressDto(
                method = "SEASON_EPISODE",
                currentSeason = 0,
                currentEpisode = 0,
                totalSeasons = 5,
                totalEpisodes = 62,
                seasonEpisodeCounts = listOf(7, 13, 13, 13, 16),
            ),
            starter.progress,
        )
        assertNull(show.participation["alex"])
        val media = store.loadClub("book-club")!!.books.single { it.id == "tv-tmdb-1396" }
        assertEquals("tmdb_tv:1396", media.mediaId)
        assertEquals(MediaType.TV, media.mediaType)
    }

    @Test
    fun `add media validates input before contacting TMDB`() {
        tmdb.failure = MetadataUnavailableException("should not be called")
        val badBodies = listOf(
            null,
            "",
            "not json",
            """{}""",
            """{"mediaType":"BOOK","tmdbId":"550"}""",
            """{"mediaType":"MOVIE"}""",
            """{"mediaType":"MOVIE","tmdbId":"abc"}""",
            """{"mediaType":"TV","tmdbId":"0"}""",
        )
        badBodies.forEach { body ->
            val response = api.send(addMedia("alex", body))
            assertEquals("body=$body", 400, response.status)
        }
        assertEquals(0, tmdb.fetchCalls)

        tmdb.failure = null
        val unknown = api.send(addMedia("alex", """{"mediaType":"MOVIE","tmdbId":"999"}"""))
        assertEquals(404, unknown.status)
        val stranger = api.send(addMedia("zoe", """{"mediaType":"MOVIE","tmdbId":"550"}"""))
        assertEquals(403, stranger.status)
    }

    @Test
    fun `provider failures map to 503 and 502 on add`() {
        tmdb.failure = MetadataUnavailableException("TMDB is not configured")
        assertEquals(
            503,
            api.send(addMedia("alex", """{"mediaType":"MOVIE","tmdbId":"550"}""")).status,
        )
        tmdb.failure = MetadataUpstreamException("TMDB rejected the API credentials")
        assertEquals(
            502,
            api.send(addMedia("alex", """{"mediaType":"MOVIE","tmdbId":"550"}""")).status,
        )
    }

    @Test
    fun `stale shared tmdb metadata is refreshed when adding to a club`() {
        store.putMediaIfAbsent(
            MediaRecord(
                provider = "TMDB_MOVIE",
                providerId = "550",
                title = "Old Title",
                authors = emptyList(),
                totalPages = null,
                audioSeconds = null,
                coverUrl = null,
                releaseYear = 1999,
                fetchedAt = start.minus(Duration.ofDays(200)),
                mediaType = MediaType.MOVIE,
                overview = "Old overview",
            ),
        )

        val response = api.send(addMedia("alex", """{"mediaType":"MOVIE","tmdbId":"550"}"""))

        assertEquals(201, response.status)
        val added = decodeLibrary(response).books.single { it.id == "movie-tmdb-550" }
        assertEquals("Fight Club", added.title)
        assertEquals("A ticking-time-bomb insomniac.", added.overview)
        val stored = store.loadClub("book-club")!!.books.single { it.id == "movie-tmdb-550" }
        assertEquals("Fight Club", stored.title)
    }

    @Test
    fun `fresh shared tmdb metadata is reused without contacting tmdb`() {
        store.putMediaIfAbsent(
            MediaRecord(
                provider = "TMDB_MOVIE",
                providerId = "550",
                title = "Cached Title",
                authors = emptyList(),
                totalPages = null,
                audioSeconds = null,
                coverUrl = null,
                releaseYear = 1999,
                fetchedAt = start,
                mediaType = MediaType.MOVIE,
                overview = "Cached overview",
                genres = listOf("Drama"),
            ),
        )
        tmdb.failure = MetadataUnavailableException("TMDB should not be called for fresh cache")

        val response = api.send(addMedia("alex", """{"mediaType":"MOVIE","tmdbId":"550"}"""))

        assertEquals(201, response.status)
        assertEquals(0, tmdb.fetchCalls)
        val added = decodeLibrary(response).books.single { it.id == "movie-tmdb-550" }
        assertEquals("Cached Title", added.title)
        assertEquals("Cached overview", added.overview)
    }

    @Test
    fun `tv shows can be skipped but movies are rejected`() {
        api.send(addMedia("alex", """{"mediaType":"MOVIE","tmdbId":"550"}"""))
        api.send(addMedia("alex", """{"mediaType":"TV","tmdbId":"1396"}"""))
        val before = store.loadClub("book-club")!!.books.single { it.id == "tv-tmdb-1396" }

        val skipped = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/tv-tmdb-1396/skipped",
                headers("alex"),
                """{"skipped":true}""",
            ),
        )
        assertEquals(200, skipped.status)
        val show = decodeLibrary(skipped).books.single { it.id == "tv-tmdb-1396" }
        assertTrue(show.participation.getValue("alex").skipped)

        val movieSkipped = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/movie-tmdb-550/skipped",
                headers("alex"),
                """{"skipped":true}""",
            ),
        )
        assertEquals(400, movieSkipped.status)
        val movieStored = store.loadClub("book-club")!!.participations
            .firstOrNull { it.bookId == "movie-tmdb-550" && it.memberId == "alex" }
        assertTrue(movieStored == null || !movieStored.participation.skipped)

        val undone = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/tv-tmdb-1396/skipped",
                headers("alex"),
                """{"skipped":false}""",
            ),
        )
        assertEquals(200, undone.status)
        assertFalse(
            decodeLibrary(undone).books.single { it.id == "tv-tmdb-1396" }
                .participation.getValue("alex").skipped,
        )
    }

    @Test
    fun `movie progress is watched or unwatched and refreshes the activity window`() {
        api.send(addMedia("alex", """{"mediaType":"MOVIE","tmdbId":"550"}"""))
        clock.now = start.plus(Duration.ofDays(20))

        val watched = api.send(
            putProgress("alex", "movie-tmdb-550", """{"method":"WATCHED","current":1,"total":1}"""),
        )
        assertEquals(200, watched.status)
        val library = decodeLibrary(watched)
        val movie = library.books.single { it.id == "movie-tmdb-550" }
        assertEquals(
            clock.now,
            store.loadClub("book-club")!!.members.first { it.id == "alex" }.membership.lastWriteAt,
        )
        val alex = movie.participation.getValue("alex")
        assertEquals(ProgressDto("WATCHED", 1, 1), alex.progress)
        assertFalse(alex.completed)
        assertNull(alex.completedAt)

        val unwatched = api.send(
            putProgress("alex", "movie-tmdb-550", """{"method":"WATCHED","current":0,"total":1}"""),
        )
        assertEquals(200, unwatched.status)
        assertEquals(
            ProgressDto("WATCHED", 0, 1),
            decodeLibrary(unwatched).books.single { it.id == "movie-tmdb-550" }
                .participation.getValue("alex").progress,
        )

        val persisted = store.loadClub("book-club")!!
            .participations.single { it.bookId == "movie-tmdb-550" && it.memberId == "alex" }
        assertEquals(
            com.flo.mediaclub.domain.Progress.Tracked(
                com.flo.mediaclub.domain.ProgressMethod.WATCHED,
                0,
                1,
            ),
            persisted.participation.progress,
        )
    }

    @Test
    fun `movie and show progress reject methods from another media type`() {
        api.send(addMedia("alex", """{"mediaType":"MOVIE","tmdbId":"550"}"""))
        api.send(addMedia("alex", """{"mediaType":"TV","tmdbId":"1396"}"""))

        val badBodies = listOf(
            "movie-tmdb-550" to """{"method":"PAGES","current":10,"total":100}""",
            "movie-tmdb-550" to """{"method":"AUDIO_POSITION","current":10,"total":100}""",
            "movie-tmdb-550" to """{"method":"WATCHED","current":1,"total":2}""",
            "movie-tmdb-550" to """{"method":"SEASON_EPISODE","currentSeason":1,"currentEpisode":1,"seasonEpisodeCounts":[7]}""",
            "tv-tmdb-1396" to """{"method":"WATCHED","current":1,"total":1}""",
            "tv-tmdb-1396" to """{"method":"AUDIO_POSITION","current":10,"total":100}""",
            "tv-tmdb-1396" to """{"method":"SEASON_EPISODE","currentSeason":6,"currentEpisode":1,"seasonEpisodeCounts":[7,13,13,13,16]}""",
            "tv-tmdb-1396" to """{"method":"SEASON_EPISODE","currentSeason":1,"currentEpisode":8,"seasonEpisodeCounts":[7,13,13,13,16]}""",
            "tv-tmdb-1396" to """{"method":"SEASONS","current":1,"total":5}""",
            "book-1" to """{"method":"WATCHED","current":1,"total":1}""",
            "movie-tmdb-550" to """{"progress":null,"memberId":"maya"}""",
        )
        badBodies.forEach { (itemId, body) ->
            val response = api.send(putProgress("alex", itemId, body))
            assertEquals("item=$itemId body=$body", 400, response.status)
        }
    }

    @Test
    fun `movie completion and clear follow the existing completion rules`() {
        api.send(addMedia("alex", """{"mediaType":"MOVIE","tmdbId":"550"}"""))
        api.send(
            putProgress("alex", "movie-tmdb-550", """{"method":"WATCHED","current":0,"total":1}"""),
        )
        clock.now = start.plus(Duration.ofDays(1))

        val completed = api.send(
            ApiRequest(
                "POST",
                "/clubs/book-club/books/movie-tmdb-550/complete",
                headers("alex"),
            ),
        )
        assertEquals(200, completed.status)
        val completedMovie = decodeLibrary(completed).books.single { it.id == "movie-tmdb-550" }
        val afterComplete = completedMovie.participation.getValue("alex")
        assertEquals(ProgressDto("WATCHED", 1, 1), afterComplete.progress)
        assertTrue(afterComplete.completed)
        assertEquals(clock.now.toString(), afterComplete.completedAt)
        assertEquals(
            clock.now,
            store.loadClub("book-club")!!.members.first { it.id == "alex" }.membership.lastWriteAt,
        )

        val rated = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/movie-tmdb-550/rating",
                headers("alex"),
                """{"rating":8.0}""",
            ),
        )
        assertEquals(200, rated.status)

        val clearAt = clock.now.plus(Duration.ofDays(1))
        clock.now = clearAt
        val cleared = api.send(
            putProgress("alex", "movie-tmdb-550", """{"progress":null}"""),
        )
        assertEquals(200, cleared.status)
        val movie = decodeLibrary(cleared).books.single { it.id == "movie-tmdb-550" }
        val afterClear = movie.participation.getValue("alex")
        assertNull(afterClear.progress)
        assertFalse(afterClear.completed)
        assertNull(afterClear.completedAt)
        assertNull(afterClear.rating)
        assertFalse(afterClear.liked)
        assertTrue(afterClear.answers.isEmpty())
        assertEquals(
            clearAt,
            store.loadClub("book-club")!!.members.first { it.id == "alex" }.membership.lastWriteAt,
        )
    }

    @Test
    fun `adding a title to another club keeps existing member progress unchanged`() {
        val first = api.send(addMedia("alex", """{"mediaType":"MOVIE","tmdbId":"550"}"""))
        assertEquals(201, first.status)
        assertEquals(
            ProgressDto("WATCHED", 0, 1),
            decodeLibrary(first).books.single { it.id == "movie-tmdb-550" }
                .participation.getValue("alex").progress,
        )
        assertEquals(
            200,
            api.send(
                ApiRequest(
                    "POST",
                    "/clubs/book-club/books/movie-tmdb-550/complete",
                    headers("alex"),
                ),
            ).status,
        )

        val clubResponse = api.send(
            ApiRequest("POST", "/clubs", headers("alex"), """{"name":"Second Club"}"""),
        )
        assertEquals(201, clubResponse.status)
        val secondClub = json.decodeFromString(ClubDto.serializer(), clubResponse.body)
        val addedAgain = api.send(
            ApiRequest(
                "POST",
                "/clubs/${secondClub.id}/media",
                headers("alex"),
                """{"mediaType":"MOVIE","tmdbId":"550"}""",
            ),
        )
        assertEquals(201, addedAgain.status)
        val alex = decodeLibrary(addedAgain).books.single { it.id == "movie-tmdb-550" }
            .participation.getValue("alex")
        assertEquals(ProgressDto("WATCHED", 1, 1), alex.progress)
        assertTrue(alex.completed)
        assertEquals(clock.now.toString(), alex.completedAt)
        assertEquals(1, store.loadMemberItems("alex").count { it.media.mediaId == "tmdb_movie:550" })
    }

    @Test
    fun `completing an untracked movie keeps progress untracked`() {
        api.send(addMedia("alex", """{"mediaType":"MOVIE","tmdbId":"550"}"""))

        val completed = api.send(
            ApiRequest(
                "POST",
                "/clubs/book-club/books/movie-tmdb-550/complete",
                headers("maya"),
            ),
        )

        assertEquals(200, completed.status)
        val maya = decodeLibrary(completed).books.single { it.id == "movie-tmdb-550" }
            .participation.getValue("maya")
        assertNull(maya.progress)
        assertTrue(maya.completed)
        assertEquals(clock.now.toString(), maya.completedAt)
    }

    @Test
    fun `tv show tracks combined season and episode progress and clears progress`() {
        val added = api.send(addMedia("alex", """{"mediaType":"TV","tmdbId":"1396"}"""))
        val addedShow = decodeLibrary(added).books.single { it.id == "tv-tmdb-1396" }
        assertEquals(5, addedShow.totalSeasons)
        assertEquals(62, addedShow.totalEpisodes)
        assertEquals(listOf(7, 13, 13, 13, 16), addedShow.seasonEpisodeCounts)

        val watched = api.send(
            putProgress(
                "alex",
                "tv-tmdb-1396",
                """{"method":"SEASON_EPISODE","currentSeason":2,"currentEpisode":5,"seasonEpisodeCounts":[7,13,13,13,16]}""",
            ),
        )
        assertEquals(200, watched.status)
        val expected = ProgressDto(
            method = "SEASON_EPISODE",
            currentSeason = 2,
            currentEpisode = 5,
            totalSeasons = 5,
            totalEpisodes = 62,
            seasonEpisodeCounts = listOf(7, 13, 13, 13, 16),
        )
        assertEquals(
            expected,
            decodeLibrary(watched).books.single { it.id == "tv-tmdb-1396" }
                .participation.getValue("alex").progress,
        )

        val metadataDefaults = api.send(
            putProgress(
                "alex",
                "tv-tmdb-1396",
                """{"method":"SEASON_EPISODE","currentSeason":0,"currentEpisode":0}""",
            ),
        )
        assertEquals(200, metadataDefaults.status)
        assertEquals(
            "0 / 62 episodes",
            (store.loadClub("book-club")!!.participations.single {
                it.bookId == "tv-tmdb-1396" && it.memberId == "alex"
            }.participation.progress as com.flo.mediaclub.domain.Progress.SeasonEpisode)
                .let { "0 / ${it.totalEpisodes} episodes" },
        )

        val totalOverrides = api.send(
            putProgress(
                "alex",
                "tv-tmdb-1396",
                """{"method":"SEASON_EPISODE","currentSeason":1,"currentEpisode":1,"totalSeasons":2,"totalEpisodes":5}""",
            ),
        )
        assertEquals(200, totalOverrides.status)
        assertEquals(
            listOf(3, 2),
            (store.loadClub("book-club")!!.participations.single {
                it.bookId == "tv-tmdb-1396" && it.memberId == "alex"
            }.participation.progress as com.flo.mediaclub.domain.Progress.SeasonEpisode)
                .seasonEpisodeCounts,
        )

        val completed = api.send(
            ApiRequest("POST", "/clubs/book-club/books/tv-tmdb-1396/complete", headers("alex")),
        )
        assertEquals(200, completed.status)
        val complete = decodeLibrary(completed).books.single { it.id == "tv-tmdb-1396" }
            .participation.getValue("alex")
        assertEquals(2, complete.progress?.currentSeason)
        assertEquals(2, complete.progress?.currentEpisode)
        assertTrue(complete.completed)

        val cleared = api.send(
            putProgress("alex", "tv-tmdb-1396", """{"progress":null}"""),
        )
        assertEquals(200, cleared.status)
        val afterClear = decodeLibrary(cleared).books.single { it.id == "tv-tmdb-1396" }
            .participation.getValue("alex")
        assertNull(afterClear.progress)
        assertFalse(afterClear.completed)
        assertNull(afterClear.completedAt)
    }

    @Test
    fun `movie and tv completion supports rating questions and likes`() {
        api.send(addMedia("alex", """{"mediaType":"MOVIE","tmdbId":"550"}"""))
        api.send(addMedia("alex", """{"mediaType":"TV","tmdbId":"1396"}"""))
        val question = api.send(
            ApiRequest(
                "POST",
                "/clubs/book-club/questions",
                headers("alex"),
                """{"prompt":"Best scene?","scope":"ITEM","bookId":"movie-tmdb-550"}""",
            ),
        )
        assertEquals(201, question.status)
        val itemQuestion = decodeLibrary(question).questions.single { it.prompt == "Best scene?" }

        val completed = api.send(
            ApiRequest("POST", "/clubs/book-club/books/movie-tmdb-550/complete", headers("alex")),
        )
        assertEquals(200, completed.status)
        val rated = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/movie-tmdb-550/rating",
                headers("alex"),
                """{"rating":7.5}""",
            ),
        )
        assertEquals(200, rated.status)
        val liked = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/movie-tmdb-550/liked",
                headers("alex"),
                """{"liked":true}""",
            ),
        )
        assertEquals(200, liked.status)
        val answered = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/movie-tmdb-550/answers/${itemQuestion.id}",
                headers("alex"),
                """{"answer":"The soap"}""",
            ),
        )
        assertEquals(200, answered.status)
        val movie = decodeLibrary(answered).books.single { it.id == "movie-tmdb-550" }
            .participation.getValue("alex")
        assertTrue(movie.completed)
        assertEquals(7.5, movie.rating!!, 0.0)
        assertTrue(movie.liked)
        assertEquals("The soap", movie.answers[itemQuestion.id])

        api.send(
            putProgress(
                "alex",
                "tv-tmdb-1396",
                """{"method":"SEASON_EPISODE","currentSeason":5,"currentEpisode":16,"seasonEpisodeCounts":[7,13,13,13,16]}""",
            ),
        )
        val showCompleted = api.send(
            ApiRequest("POST", "/clubs/book-club/books/tv-tmdb-1396/complete", headers("alex")),
        )
        assertEquals(200, showCompleted.status)
        val showLiked = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/tv-tmdb-1396/liked",
                headers("alex"),
                """{"liked":true}""",
            ),
        )
        assertEquals(200, showLiked.status)
        val showAnswered = api.send(
            ApiRequest(
                "PUT",
                "/clubs/book-club/books/tv-tmdb-1396/answers/${Questions.DEFAULT_QUESTION_ID}",
                headers("alex"),
                """{"answer":"Intense"}""",
            ),
        )
        assertEquals(200, showAnswered.status)
        val show = decodeLibrary(showAnswered).books.single { it.id == "tv-tmdb-1396" }
            .participation.getValue("alex")
        assertTrue(show.completed)
        assertTrue(show.liked)
        assertEquals("Intense", show.answers[Questions.DEFAULT_QUESTION_ID])
    }

    private fun putProgress(userId: String, itemId: String, body: String?): ApiRequest = ApiRequest(
        method = "PUT",
        path = "/clubs/book-club/books/$itemId/progress",
        headers = headers(userId),
        body = body,
    )

    private fun getSearch(userId: String, query: String): ApiRequest = ApiRequest(
        method = "GET",
        path = "/media/search",
        headers = headers(userId),
        rawQuery = query,
    )

    private fun addMedia(userId: String, body: String?): ApiRequest = ApiRequest(
        method = "POST",
        path = "/clubs/book-club/media",
        headers = headers(userId),
        body = body,
    )

    private fun ClubApi.send(request: ApiRequest): ApiResponse =
        handle(request.copy(authenticatedUserId = DevIdentity.fromHeaders(request.headers)))

    private fun headers(userId: String): Map<String, String> = mapOf(
        DevIdentity.HEADER_USER_ID to userId,
    )

    private fun decodeLibrary(response: ApiResponse): LibraryResponse =
        json.decodeFromString(LibraryResponse.serializer(), response.body)
}
