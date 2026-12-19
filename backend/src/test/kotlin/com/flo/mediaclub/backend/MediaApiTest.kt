package com.flo.mediaclub.backend

import com.flo.mediaclub.domain.MediaType
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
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
                ),
                (MediaType.TV to "1396") to MovieTvMetadata(
                    provider = "TMDB_TV",
                    providerId = "1396",
                    mediaType = MediaType.TV,
                    title = "Breaking Bad",
                    overview = "Chemistry teacher.",
                    coverUrl = "https://image.tmdb.org/t/p/w500/bb.jpg",
                    releaseYear = 2008,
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
        assertEquals(30, added.activity.windowDays)
        assertEquals(start.toString(), added.activity.lastActivityAt)
        assertTrue(added.participation.isEmpty())

        val books = library.books.filter { it.mediaType == "BOOK" }
        assertEquals(3, books.size)
        assertNull(books.first().overview)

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
