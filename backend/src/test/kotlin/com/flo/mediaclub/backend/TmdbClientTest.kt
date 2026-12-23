package com.flo.mediaclub.backend

import com.flo.mediaclub.domain.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class TmdbClientTest {
    private class FakeTransport(
        private val respond: () -> MetadataHttpResponse,
    ) : TmdbTransport {
        var url: String? = null
        var headers: Map<String, String> = emptyMap()
        var calls = 0

        override fun get(url: String, headers: Map<String, String>): MetadataHttpResponse {
            calls += 1
            this.url = url
            this.headers = headers
            return respond()
        }
    }

    @Test
    fun `search movie maps TMDB results into candidates`() {
        val transport = FakeTransport {
            MetadataHttpResponse(
                200,
                """
                {"results":[
                  {"id":550,"title":"Fight Club","overview":"A ticking-time-bomb insomniac.",
                   "poster_path":"/pB8BM7pdSp6B6Ih7QZ4DrQ3PmJK.jpg","release_date":"1999-10-15"},
                  {"id":13,"title":"Forrest Gump","overview":"","poster_path":null,"release_date":null},
                  {"id":0,"title":"Bad Id"}
                ]}
                """.trimIndent(),
            )
        }
        val client = TmdbClient(tokenProvider = { "secret-token" }, transport = transport)

        val results = client.search("Fight Club", MediaType.MOVIE)

        assertEquals(2, results.size)
        val first = results.first()
        assertEquals("550", first.providerId)
        assertEquals(MediaTypesProvider.MOVIE, first.provider)
        assertEquals(MediaType.MOVIE, first.mediaType)
        assertEquals("Fight Club", first.title)
        assertEquals("A ticking-time-bomb insomniac.", first.overview)
        assertEquals("https://image.tmdb.org/t/p/w500/pB8BM7pdSp6B6Ih7QZ4DrQ3PmJK.jpg", first.coverUrl)
        assertEquals(1999, first.releaseYear)
        assertNull(results[1].overview)
        assertNull(results[1].coverUrl)
        assertNull(results[1].releaseYear)
        assertEquals("Bearer secret-token", transport.headers["Authorization"])
        assertTrue(transport.url.orEmpty().startsWith("https://api.themoviedb.org/3/search/movie?"))
        assertTrue(transport.url.orEmpty().contains("query=Fight%20Club"))
    }

    @Test
    fun `search tv uses name and first air date fields`() {
        val transport = FakeTransport {
            MetadataHttpResponse(
                200,
                """{"results":[{"id":1396,"name":"Breaking Bad","overview":"Chemistry teacher.",
                   "poster_path":"/ggFHVNu6YYI5L9pCfOacjizRGt.jpg","first_air_date":"2008-01-20"}]}""",
            )
        }
        val client = TmdbClient(tokenProvider = { "token" }, transport = transport)

        val show = client.search("Breaking Bad", MediaType.TV).single()

        assertEquals("1396", show.providerId)
        assertEquals(MediaTypesProvider.TV, show.provider)
        assertEquals(MediaType.TV, show.mediaType)
        assertEquals("Breaking Bad", show.title)
        assertEquals(2008, show.releaseYear)
        assertTrue(transport.url.orEmpty().contains("/search/tv?"))
    }

    @Test
    fun `search normalizes genres and caps them at three`() {
        val transport = FakeTransport {
            MetadataHttpResponse(
                200,
                """{"results":[{"id":550,"title":"Fight Club",
                   "genres":[
                     {"id":18,"name":"Drama"},
                     {"id":19,"name":"drama"},
                     {"id":53,"name":"Thriller"},
                     {"id":80,"name":"Crime"},
                     {"id":9648,"name":"Mystery"},
                     {"id":1,"name":" "}
                   ]}]}""",
            )
        }
        val client = TmdbClient(tokenProvider = { "token" }, transport = transport)

        val movie = client.search("Fight Club", MediaType.MOVIE).single()

        assertEquals(listOf("Drama", "Thriller", "Crime"), movie.genres)
    }

    @Test
    fun `fetch normalizes genres and caps them at three`() {
        val transport = FakeTransport {
            MetadataHttpResponse(
                200,
                """{"id":550,"title":"Fight Club","overview":"First rule.",
                   "genres":[
                     {"id":18,"name":"Drama"},
                     {"id":19,"name":" drama "},
                     {"id":53,"name":"Thriller"},
                     {"id":80,"name":"Crime"},
                     {"id":9648,"name":"Mystery"},
                     {"id":1,"name":" "}
                   ]}""",
            )
        }
        val client = TmdbClient(tokenProvider = { "token" }, transport = transport)

        val movie = client.fetch(MediaType.MOVIE, "550")!!

        assertEquals(listOf("Drama", "Thriller", "Crime"), movie.genres)
    }

    @Test
    fun `fetch maps details and treats 404 or invalid ids as missing`() {
        val detailsTransport = FakeTransport {
            MetadataHttpResponse(
                200,
                """{"id":550,"title":"Fight Club","overview":"First rule.",
                   "poster_path":"/poster.jpg","release_date":"1999-10-15",
                   "vote_average":8.8,"vote_count":31000,
                   "genres":[{"id":18,"name":"Drama"},{"id":53,"name":"Thriller"}]}""",
            )
        }
        val client = TmdbClient(tokenProvider = { "token" }, transport = detailsTransport)

        val movie = client.fetch(MediaType.MOVIE, " 550 ")!!
        assertEquals("Fight Club", movie.title)
        assertEquals("https://image.tmdb.org/t/p/w500/poster.jpg", movie.coverUrl)
        assertEquals(1999, movie.releaseYear)
        assertEquals(listOf("Drama", "Thriller"), movie.genres)
        assertEquals(88, movie.providerRatingTenths)
        assertEquals(31000, movie.providerRatingCount)
        assertTrue(detailsTransport.url.orEmpty().endsWith("/movie/550?language=en-US"))

        val notFound = FakeTransport { MetadataHttpResponse(404, """{"status_code":34}""") }
        val notFoundClient = TmdbClient(tokenProvider = { "token" }, transport = notFound)
        assertNull(notFoundClient.fetch(MediaType.TV, "999"))

        val noCall = FakeTransport { error("should not call transport") }
        val invalidIdClient = TmdbClient(tokenProvider = { "token" }, transport = noCall)
        assertNull(invalidIdClient.fetch(MediaType.MOVIE, "not-a-number"))
        assertEquals(0, noCall.calls)
    }

    @Test
    fun `fetch tv maps total seasons episodes and per-season counts`() {
        val transport = FakeTransport {
            MetadataHttpResponse(
                200,
                """{"id":1396,"name":"Breaking Bad","overview":"Chemistry teacher.",
                   "poster_path":"/bb.jpg","first_air_date":"2008-01-20",
                   "genres":[{"id":18,"name":"Drama"},{"id":80,"name":"Crime"}],
                   "number_of_seasons":5,"number_of_episodes":62,
                   "seasons":[
                     {"season_number":0,"episode_count":11},
                     {"season_number":3,"episode_count":13},
                     {"season_number":1,"episode_count":7},
                     {"season_number":5,"episode_count":16},
                     {"season_number":2,"episode_count":13},
                     {"season_number":4,"episode_count":13}
                   ]}""",
            )
        }
        val client = TmdbClient(tokenProvider = { "token" }, transport = transport)

        val show = client.fetch(MediaType.TV, "1396")!!

        assertEquals(5, show.totalSeasons)
        assertEquals(62, show.totalEpisodes)
        assertEquals(listOf(7, 13, 13, 13, 16), show.seasonEpisodeCounts)
        assertEquals(listOf("Drama", "Crime"), show.genres)
        assertEquals(MediaTypesProvider.TV, show.provider)
        assertTrue(transport.url.orEmpty().endsWith("/tv/1396?language=en-US"))
    }

    @Test
    fun `fetch treats zero vote counts and invalid ratings as unavailable`() {
        val zeroVotes = FakeTransport {
            MetadataHttpResponse(
                200,
                """{"id":550,"title":"Fight Club","vote_average":0,"vote_count":0}""",
            )
        }
        val movie = TmdbClient(tokenProvider = { "token" }, transport = zeroVotes)
            .fetch(MediaType.MOVIE, "550")!!
        assertNull(movie.providerRatingTenths)
        assertNull(movie.providerRatingCount)

        val outOfRange = FakeTransport {
            MetadataHttpResponse(
                200,
                """{"id":1396,"name":"Show","vote_average":11,"vote_count":5}""",
            )
        }
        val show = TmdbClient(tokenProvider = { "token" }, transport = outOfRange)
            .fetch(MediaType.TV, "1396")!!
        assertNull(show.providerRatingTenths)
        assertNull(show.providerRatingCount)
    }

    @Test
    fun `upstream failures map to unavailable or upstream errors without leaking the token`() {
        val noToken = TmdbClient(
            tokenProvider = { null },
            transport = FakeTransport { error("should not call transport") },
        )
        try {
            noToken.search("dune", MediaType.MOVIE)
            throw AssertionError("expected failure")
        } catch (e: MetadataUnavailableException) {
            assertTrue(e.message.orEmpty().isNotBlank())
        }

        val rateLimited = TmdbClient(
            tokenProvider = { "super-secret" },
            transport = FakeTransport { MetadataHttpResponse(429, "slow down") },
        )
        try {
            rateLimited.search("dune", MediaType.MOVIE)
            throw AssertionError("expected failure")
        } catch (e: MetadataUnavailableException) {
            assertTrue(!e.message.orEmpty().contains("super-secret"))
        }

        val unauthorized = TmdbClient(
            tokenProvider = { "super-secret" },
            transport = FakeTransport { MetadataHttpResponse(401, "nope") },
        )
        try {
            unauthorized.search("dune", MediaType.MOVIE)
            throw AssertionError("expected failure")
        } catch (e: MetadataUpstreamException) {
            assertTrue(!e.message.orEmpty().contains("super-secret"))
        }

        val badJson = TmdbClient(
            tokenProvider = { "token" },
            transport = FakeTransport { MetadataHttpResponse(200, "not json") },
        )
        try {
            badJson.search("dune", MediaType.MOVIE)
            throw AssertionError("expected failure")
        } catch (e: MetadataUpstreamException) {
            assertTrue(e.message.orEmpty().isNotBlank())
        }
    }

    @Test
    fun `local dev env reads TMDB token and prefers process environment`() {
        val dir = Files.createTempDirectory("mediaclub-tmdb-env")
        val file = dir.resolve(".env")
        Files.writeString(file, "TMDB_API_TOKEN=\"tmdb-file\"\n")
        try {
            val parsed = LocalDevEnv.readDotEnv(file)
            assertEquals(
                "tmdb-env",
                LocalDevEnv.tmdbToken(mapOf("TMDB_API_TOKEN" to "tmdb-env"), parsed),
            )
            assertEquals("tmdb-file", LocalDevEnv.tmdbToken(emptyMap(), parsed))
            assertFalse(LocalDevEnv.tmdbToken(emptyMap(), emptyMap()) != null)
        } finally {
            Files.deleteIfExists(file)
            Files.deleteIfExists(dir)
        }
    }

    private object MediaTypesProvider {
        const val MOVIE = "TMDB_MOVIE"
        const val TV = "TMDB_TV"
    }
}
