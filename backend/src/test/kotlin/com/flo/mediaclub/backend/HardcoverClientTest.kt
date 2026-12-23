package com.flo.mediaclub.backend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class HardcoverClientTest {
    private class FakeTransport(
        private val respond: (body: String) -> MetadataHttpResponse,
    ) : HardcoverTransport {
        var url: String? = null
        var headers: Map<String, String> = emptyMap()
        var body: String? = null

        override fun post(url: String, headers: Map<String, String>, body: String): MetadataHttpResponse {
            this.url = url
            this.headers = headers
            this.body = body
            return respond(body)
        }
    }

    @Test
    fun `search parses scalar results JSON into candidates`() {
        val innerResults = """
            {"hits":[{"document":{
              "id":"44767458",
              "title":"Dune",
              "description":"A desert planet and a young heir.",
              "genres":["Science Fiction","Adventure"],
              "author_names":["Frank Herbert","Frank Herbert"],
              "image":{"url":"https://example.com/dune.jpg"},
              "release_year":1965,
              "pages":412,
              "audio_seconds":75600
            }}]}
        """.trimIndent()
        val escaped = innerResults.replace("\\", "\\\\").replace("\"", "\\\"")
        val transport = FakeTransport {
            MetadataHttpResponse(
                200,
                """{"data":{"search":{"results":"$escaped"}}}""",
            )
        }
        val client = HardcoverClient(
            tokenProvider = { "secret-token" },
            transport = transport,
        )

        val results = client.search("Dune")

        val hit = results.single()
        assertEquals("44767458", hit.providerId)
        assertEquals("Dune", hit.title)
        assertEquals(listOf("Frank Herbert"), hit.authors)
        assertEquals(412, hit.totalPages)
        assertEquals(75600, hit.audioSeconds)
        assertEquals("https://example.com/dune.jpg", hit.coverUrl)
        assertEquals(1965, hit.releaseYear)
        assertEquals("A desert planet and a young heir.", hit.description)
        assertEquals(listOf("Science Fiction", "Adventure"), hit.genres)
        assertEquals("Bearer secret-token", transport.headers["Authorization"])
        assertEquals(HardcoverClient.DEFAULT_ENDPOINT, transport.url)
        assertTrue(transport.body.orEmpty().contains("Dune"))
    }

    @Test
    fun `search normalizes genres and caps them at three`() {
        val innerResults = """
            {"hits":[{"document":{
              "id":"100",
              "title":"The Old Man and the Sea",
              "genres":["Classics","classics","Fiction","Adventure","Drama","  "],
              "author_names":["Ernest Hemingway"],
              "image":{"url":"https://example.com/old-man.jpg"},
              "release_year":1952
            }}]}
        """.trimIndent()
        val escaped = innerResults.replace("\\", "\\\\").replace("\"", "\\\"")
        val transport = FakeTransport {
            MetadataHttpResponse(
                200,
                """{"data":{"search":{"results":"$escaped"}}}""",
            )
        }
        val client = HardcoverClient(
            tokenProvider = { "secret-token" },
            transport = transport,
        )

        val hit = client.search("Old Man").single()

        assertEquals(listOf("Classics", "Fiction", "Adventure"), hit.genres)
    }

    @Test
    fun `fetchBook maps preferred editions and deduplicates authors`() {
        val response = """
            {"data":{"books":[{
              "id":30183,
              "title":"Project Hail Mary",
              "description":"A lone astronaut wakes up with amnesia.",
              "cached_tags":{"Genre":[{"tag":"Science Fiction"},{"tag":"Science Fiction"},{"tag":"Adventure"}]},
              "pages":null,
              "audio_seconds":null,
              "release_date":"2021-05-04",
              "rating":4.2,
              "ratings_count":321,
              "image":{"url":"https://example.com/cover.jpg"},
              "contributions":[
                {"author":{"name":"Andy Weir"}},
                {"author":{"name":"Andy Weir"}}
              ],
              "default_physical_edition":{"pages":476,"isbn_13":"9780593135204","isbn_10":"0593135202"},
              "default_audio_edition":{"audio_seconds":58253}
            }]}}
        """.trimIndent()
        val transport = FakeTransport { MetadataHttpResponse(200, response) }
        val client = HardcoverClient(tokenProvider = { "token" }, transport = transport)

        val book = client.fetchBook("30183")!!

        assertEquals("30183", book.providerId)
        assertEquals("Project Hail Mary", book.title)
        assertEquals(listOf("Andy Weir"), book.authors)
        assertEquals(476, book.totalPages)
        assertEquals(58253, book.audioSeconds)
        assertEquals("https://example.com/cover.jpg", book.coverUrl)
        assertEquals(2021, book.releaseYear)
        assertEquals("A lone astronaut wakes up with amnesia.", book.description)
        assertEquals(listOf("Science Fiction", "Adventure"), book.genres)
        assertEquals("9780593135204", book.isbn13)
        assertEquals("0593135202", book.isbn10)
        assertEquals(84, book.providerRatingTenths)
        assertEquals(321, book.providerRatingCount)
        assertTrue(transport.body.orEmpty().contains("description"))
        assertTrue(transport.body.orEmpty().contains("cached_tags"))
        assertTrue(transport.body.orEmpty().contains("isbn_13"))
        assertTrue(transport.body.orEmpty().contains("isbn_10"))
        assertTrue(transport.body.orEmpty().contains("ratings_count"))
    }

    @Test
    fun `fetchBook ignores missing or zero-count ratings`() {
        val response = """
            {"data":{"books":[{
              "id":7,
              "title":"Unrated",
              "rating":null,
              "ratings_count":0,
              "contributions":[]
            }]}}
        """.trimIndent()
        val client = HardcoverClient(
            tokenProvider = { "token" },
            transport = FakeTransport { MetadataHttpResponse(200, response) },
        )
        val book = client.fetchBook("7")!!
        assertNull(book.providerRatingTenths)
        assertNull(book.providerRatingCount)

        val zeroCount = HardcoverClient(
            tokenProvider = { "token" },
            transport = FakeTransport {
                MetadataHttpResponse(
                    200,
                    """{"data":{"books":[{"id":8,"title":"Zero","rating":4.5,"ratings_count":0,"contributions":[]}]}}""",
                )
            },
        ).fetchBook("8")!!
        assertNull(zeroCount.providerRatingTenths)
        assertNull(zeroCount.providerRatingCount)
    }

    @Test
    fun `fetchBook normalizes genres and caps them at three`() {
        val response = """
            {"data":{"books":[{
              "id":102,
              "title":"The Old Man and the Sea",
              "cached_tags":{"Genre":[
                {"tag":"Classics"},
                {"tag":" classics "},
                {"tag":"Fiction"},
                {"tag":"Adventure"},
                {"tag":"Drama"},
                {"tag":"  "}
              ]},
              "contributions":[{"author":{"name":"Ernest Hemingway"}}]
            }]}}
        """.trimIndent()
        val client = HardcoverClient(
            tokenProvider = { "token" },
            transport = FakeTransport { MetadataHttpResponse(200, response) },
        )

        val book = client.fetchBook("102")!!

        assertEquals(listOf("Classics", "Fiction", "Adventure"), book.genres)
    }

    @Test
    fun `book pages and default audio edition take precedence`() {
        val response = """
            {"data":{"books":[{
              "id":1,
              "title":"Book",
              "pages":300,
              "audio_seconds":4000,
              "release_date":null,
              "image":null,
              "contributions":[],
              "default_physical_edition":{"pages":350},
              "default_audio_edition":{"audio_seconds":5000}
            }]}}
        """.trimIndent()
        val client = HardcoverClient(
            tokenProvider = { "token" },
            transport = FakeTransport { MetadataHttpResponse(200, response) },
        )

        val book = client.fetchBook("1")!!

        assertEquals(300, book.totalPages)
        assertEquals(5000, book.audioSeconds)
        assertNull(book.coverUrl)
        assertNull(book.releaseYear)
        assertTrue(book.authors.isEmpty())
    }

    @Test
    fun `missing book returns null and non numeric id returns null without a request`() {
        val transport = FakeTransport {
            MetadataHttpResponse(200, """{"data":{"books":[]}}""")
        }
        val client = HardcoverClient(tokenProvider = { "token" }, transport = transport)

        assertNull(client.fetchBook("999"))
        assertNull(client.fetchBook("not-a-number"))
        assertEquals(1, transport.body.let { if (it == null) 0 else 1 })
    }

    @Test
    fun `upstream failures map to unavailable or upstream errors without leaking the token`() {
        val noToken = HardcoverClient(
            tokenProvider = { null },
            transport = FakeTransport { error("should not call transport") },
        )
        try {
            noToken.search("dune")
            throw AssertionError("expected failure")
        } catch (e: MetadataUnavailableException) {
            assertTrue(e.message.orEmpty().isNotBlank())
        }

        val rateLimited = HardcoverClient(
            tokenProvider = { "super-secret" },
            transport = FakeTransport { MetadataHttpResponse(429, "slow down") },
        )
        try {
            rateLimited.search("dune")
            throw AssertionError("expected failure")
        } catch (e: MetadataUnavailableException) {
            assertTrue(!e.message.orEmpty().contains("super-secret"))
        }

        val unauthorized = HardcoverClient(
            tokenProvider = { "super-secret" },
            transport = FakeTransport { MetadataHttpResponse(401, "nope") },
        )
        try {
            unauthorized.search("dune")
            throw AssertionError("expected failure")
        } catch (e: MetadataUpstreamException) {
            assertTrue(!e.message.orEmpty().contains("super-secret"))
        }

        val graphqlError = HardcoverClient(
            tokenProvider = { "token" },
            transport = FakeTransport {
                MetadataHttpResponse(200, """{"errors":[{"message":"bad"}]}""")
            },
        )
        try {
            graphqlError.search("dune")
            throw AssertionError("expected failure")
        } catch (e: MetadataUpstreamException) {
            assertTrue(e.message.orEmpty().isNotBlank())
        }
    }

    @Test
    fun `local dev env parses dotenv and prefers process environment`() {
        val dir = Files.createTempDirectory("mediaclub-env-test")
        val file = dir.resolve(".env")
        Files.writeString(
            file,
            "# comment\nHARDCOVER_API_TOKEN=\"from-file\"\nOTHER='value'\n",
        )
        try {
            val parsed = LocalDevEnv.readDotEnv(file)
            assertEquals("from-file", parsed["HARDCOVER_API_TOKEN"])
            assertEquals("value", parsed["OTHER"])
            assertEquals(
                "from-env",
                LocalDevEnv.hardcoverToken(mapOf("HARDCOVER_API_TOKEN" to "from-env"), parsed),
            )
            assertEquals("from-file", LocalDevEnv.hardcoverToken(emptyMap(), parsed))
        } finally {
            Files.deleteIfExists(file)
            Files.deleteIfExists(dir)
        }
    }

    @Test
    fun `local dev env anchors dotenv lookup at the repository root`() {
        val temp = Files.createTempDirectory("mediaclub-env-root")
        val root = temp.resolve("repo")
        val nested = root.resolve("backend").resolve("run")
        Files.createDirectories(nested)
        Files.writeString(root.resolve("settings.gradle.kts"), "")
        Files.writeString(root.resolve(".env"), "HARDCOVER_API_TOKEN=root-token\n")
        try {
            assertEquals(root, LocalDevEnv.findRepoRoot(nested))
            assertEquals(root.resolve(".env"), LocalDevEnv.defaultDotEnvPath(nested))
            assertEquals(
                "root-token",
                LocalDevEnv.readDotEnv(LocalDevEnv.defaultDotEnvPath(nested))["HARDCOVER_API_TOKEN"],
            )

            // Without a repository marker, never read an unrelated parent .env.
            val unrelated = temp.resolve("unrelated").resolve("sub")
            Files.createDirectories(unrelated)
            Files.writeString(
                temp.resolve("unrelated").resolve(".env"),
                "HARDCOVER_API_TOKEN=wrong\n",
            )
            assertEquals(unrelated.resolve(".env"), LocalDevEnv.defaultDotEnvPath(unrelated))
        } finally {
            temp.toFile().deleteRecursively()
        }
    }
}
