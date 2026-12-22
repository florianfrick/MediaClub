package com.flo.mediaclub.backend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenLibraryClientTest {
    private class FakeTransport(
        private val respond: (String) -> MetadataHttpResponse,
    ) : OpenLibraryTransport {
        val urls = mutableListOf<String>()

        override fun get(url: String): MetadataHttpResponse {
            urls += url
            return respond(url)
        }
    }

    @Test
    fun `explicit chapter entries count and keep page starts`() {
        val response = """
            {"ISBN:9780060850524":{"details":{
              "number_of_pages":281,
              "table_of_contents":[
                {"title":"Brave New World","label":"","pagenum":""},
                {"title":"- Chapter 1","label":"","pagenum":"1"},
                {"title":"- Chapter 2","label":"","pagenum":"45"},
                {"title":"P.S. Insights, Interviews & More...","label":"","pagenum":""}
              ]
            }}}
        """.trimIndent()
        val transport = FakeTransport { MetadataHttpResponse(200, response) }
        val client = OpenLibraryChapterClient(transport = transport)

        val result = client.fetch("9780060850524", null, totalPages = 281)!!

        assertEquals(2, result.totalChapters)
        assertEquals(listOf(1, 45), result.chapterStartPages)
        val url = transport.urls.single()
        assertTrue(url.contains("bibkeys=ISBN:9780060850524"))
        assertTrue(url.contains("jscmd=details"))
        assertTrue(url.startsWith(OpenLibraryChapterClient.DEFAULT_ENDPOINT))
    }

    @Test
    fun `numeric title page fallback scales starts to the book page count`() {
        val response = """
            {"ISBN:9780441172719":{"details":{
              "number_of_pages":400,
              "table_of_contents":[
                {"label":"BOOK I Dune","title":"1","pagenum":""},
                {"label":"BOOK II MUAD'DIB","title":"325","pagenum":""}
              ]
            }}}
        """.trimIndent()
        val client = OpenLibraryChapterClient(
            transport = FakeTransport { MetadataHttpResponse(200, response) },
        )

        val result = client.fetch(null, "978-0-441-17271-9", totalPages = 200)!!

        assertEquals(2, result.totalChapters)
        assertEquals(listOf(1, 163), result.chapterStartPages)
    }

    @Test
    fun `scaled starts translate proportionally to the book page count`() {
        val response = """
            {"ISBN:9780060850524":{"details":{
              "number_of_pages":200,
              "table_of_contents":[
                {"title":"- Chapter 1","pagenum":"1"},
                {"title":"- Chapter 2","pagenum":"100"},
                {"title":"- Chapter 3","pagenum":"101"}
              ]
            }}}
        """.trimIndent()
        val client = OpenLibraryChapterClient(
            transport = FakeTransport { MetadataHttpResponse(200, response) },
        )

        val result = client.fetch("9780060850524", null, totalPages = 100)!!

        assertEquals(3, result.totalChapters)
        assertEquals(listOf(1, 50, 51), result.chapterStartPages)
    }

    @Test
    fun `scaled starts are dropped when rounding collides`() {
        val response = """
            {"ISBN:9780060850524":{"details":{
              "number_of_pages":500,
              "table_of_contents":[
                {"title":"- Chapter 1","pagenum":"1"},
                {"title":"- Chapter 2","pagenum":"200"},
                {"title":"- Chapter 3","pagenum":"201"}
              ]
            }}}
        """.trimIndent()
        val client = OpenLibraryChapterClient(
            transport = FakeTransport { MetadataHttpResponse(200, response) },
        )

        val result = client.fetch("9780060850524", null, totalPages = 100)!!

        assertEquals(3, result.totalChapters)
        assertTrue(result.chapterStartPages.isEmpty())
    }

    @Test
    fun `non chapter table of contents falls back to all entries`() {
        val response = """
            {"ISBN:9780000000002":{"details":{
              "number_of_pages":100,
              "table_of_contents":[
                {"title":"Opening","label":"","pagenum":"1"},
                {"title":"Closing","label":"","pagenum":"50"}
              ]
            }}}
        """.trimIndent()
        val client = OpenLibraryChapterClient(
            transport = FakeTransport { MetadataHttpResponse(200, response) },
        )

        val result = client.fetch("9780000000002", null, totalPages = 100)!!

        assertEquals(2, result.totalChapters)
        assertEquals(listOf(1, 50), result.chapterStartPages)
    }

    @Test
    fun `count survives missing or invalid page breakdowns`() {
        val missingPages = """
            {"ISBN:9780060850524":{"details":{
              "table_of_contents":[
                {"title":"- Chapter 1","pagenum":""},
                {"title":"- Chapter 2","pagenum":""}
              ]
            }}}
        """.trimIndent()
        val missingClient = OpenLibraryChapterClient(
            transport = FakeTransport { MetadataHttpResponse(200, missingPages) },
        )
        val missing = missingClient.fetch("9780060850524", null, totalPages = 281)!!
        assertEquals(2, missing.totalChapters)
        assertTrue(missing.chapterStartPages.isEmpty())

        val outOfOrder = """
            {"ISBN:9780060850524":{"details":{
              "number_of_pages":281,
              "table_of_contents":[
                {"title":"- Chapter 1","pagenum":"50"},
                {"title":"- Chapter 2","pagenum":"10"}
              ]
            }}}
        """.trimIndent()
        val outOfOrderClient = OpenLibraryChapterClient(
            transport = FakeTransport { MetadataHttpResponse(200, outOfOrder) },
        )
        val invalid = outOfOrderClient.fetch("9780060850524", null, totalPages = 281)!!
        assertEquals(2, invalid.totalChapters)
        assertTrue(invalid.chapterStartPages.isEmpty())
    }

    @Test
    fun `lookup failures and missing data return null silently`() {
        val okWithoutToc = """
            {"ISBN:9780000000003":{"details":{"title":"No TOC"}}}
        """.trimIndent()
        val cases = listOf(
            FakeTransport { MetadataHttpResponse(500, "down") },
            FakeTransport { MetadataHttpResponse(200, "not json") },
            FakeTransport { MetadataHttpResponse(200, okWithoutToc) },
            FakeTransport { throw IllegalStateException("network") },
        )
        cases.forEach { transport ->
            val client = OpenLibraryChapterClient(transport = transport)
            assertNull(client.fetch("9780000000003", null, totalPages = 100))
        }

        val unused = FakeTransport { error("should not call transport") }
        val client = OpenLibraryChapterClient(transport = unused)
        assertNull(client.fetch("not-an-isbn", " ", totalPages = 100))
        assertTrue(unused.urls.isEmpty())
    }

    @Test
    fun `direct lookup tries isbn10 when isbn13 has no details`() {
        val response10 = """
            {"ISBN:0060850523":{"details":{
              "number_of_pages":281,
              "table_of_contents":[
                {"title":"- Chapter 1","pagenum":"1"},
                {"title":"- Chapter 2","pagenum":"45"}
              ]
            }}}
        """.trimIndent()
        val transport = FakeTransport { url ->
            if (url.contains("ISBN:9780060850524")) {
                MetadataHttpResponse(200, """{"ISBN:9780060850524":{"details":{"title":"No TOC"}}}""")
            } else {
                MetadataHttpResponse(200, response10)
            }
        }
        val client = OpenLibraryChapterClient(transport = transport)

        val result = client.fetch("9780060850524", "0-06-085052-3", totalPages = 281)!!

        assertEquals(2, result.totalChapters)
        assertEquals(listOf(1, 45), result.chapterStartPages)
        assertEquals(2, transport.urls.size)
        assertTrue(transport.urls[0].contains("ISBN:9780060850524"))
        assertTrue(transport.urls[1].contains("ISBN:0060850523"))
    }

    @Test
    fun `title author search finds another edition with chapters`() {
        val search = """
            {"docs":[{
              "title":"Brave New World",
              "edition_key":["OL61332772M"],
              "isbn":["9780060850524"]
            }]}
        """.trimIndent()
        val batchResponse = """
            {"ISBN:9780060850524":{"details":{
              "number_of_pages":200,
              "table_of_contents":[
                {"title":"- Chapter 1","pagenum":"1"},
                {"title":"- Chapter 2","pagenum":"100"}
              ]
            }}}
        """.trimIndent()
        val transport = FakeTransport { url ->
            when {
                url.startsWith(OpenLibraryChapterClient.DEFAULT_SEARCH_ENDPOINT) ->
                    MetadataHttpResponse(200, search)
                url.contains("bibkeys=OLID:OL61332772M,ISBN:9780060850524") ->
                    MetadataHttpResponse(200, batchResponse)
                url.contains("jscmd=details") ->
                    MetadataHttpResponse(
                        200,
                        """{"ISBN:9780000000000":{"details":{"title":"No TOC"}}}""",
                    )
                else -> MetadataHttpResponse(404, "")
            }
        }
        val client = OpenLibraryChapterClient(transport = transport)

        val result = client.fetch(
            isbn13 = "9780000000000",
            isbn10 = null,
            totalPages = 100,
            title = "Brave New World",
            authors = listOf("Aldous Huxley", "Other Author"),
        )!!

        assertEquals(2, result.totalChapters)
        assertEquals(listOf(1, 50), result.chapterStartPages)
        assertEquals(3, transport.urls.size)
        val searchUrl = transport.urls.first {
            it.startsWith(OpenLibraryChapterClient.DEFAULT_SEARCH_ENDPOINT)
        }
        assertTrue(searchUrl.contains("title=Brave%20New%20World"))
        assertTrue(searchUrl.contains("author=Aldous%20Huxley"))
    }

    @Test
    fun `search fallback is bounded for books with many editions`() {
        val isbns = (0 until 100).joinToString(",") { "\"97800000${10000 + it}\"" }
        val editionKeys = (0 until 100).joinToString(",") { "\"OL${1000 + it}M\"" }
        val search = """
            {"docs":[{
              "title":"Long Book",
              "isbn":[$isbns],
              "edition_key":[$editionKeys]
            }]}
        """.trimIndent()
        val transport = FakeTransport { url ->
            when {
                url.startsWith(OpenLibraryChapterClient.DEFAULT_SEARCH_ENDPOINT) ->
                    MetadataHttpResponse(200, search)
                url.contains("jscmd=details") -> MetadataHttpResponse(200, "{}")
                else -> MetadataHttpResponse(404, "")
            }
        }
        val client = OpenLibraryChapterClient(transport = transport)

        val result = client.fetch(
            isbn13 = null,
            isbn10 = null,
            totalPages = 100,
            title = "Long Book",
            authors = emptyList(),
        )

        assertNull(result)
        // One search request plus at most two batched details requests.
        assertEquals(3, transport.urls.size)
    }

    @Test
    fun `search fallback failures and mismatches return null silently`() {
        val cases = listOf(
            FakeTransport { MetadataHttpResponse(200, """{"docs":[]}""") },
            FakeTransport {
                MetadataHttpResponse(
                    200,
                    """{"docs":[{"title":"Different Book","isbn":["9780060850524"]}]}""",
                )
            },
            FakeTransport { MetadataHttpResponse(500, "down") },
            FakeTransport { MetadataHttpResponse(200, "not json") },
            FakeTransport { throw IllegalStateException("network") },
        )
        cases.forEach { transport ->
            val client = OpenLibraryChapterClient(transport = transport)
            assertNull(
                client.fetch(
                    isbn13 = null,
                    isbn10 = null,
                    totalPages = 100,
                    title = "Brave New World",
                    authors = listOf("Aldous Huxley"),
                ),
            )
        }
    }

    @Test
    fun `alternate page fields and pagination fallback provide scaling source`() {
        val response = """
            {"ISBN:9780060850524":{"details":{
              "pagination":"200 p.",
              "table_of_contents":[
                {"title":"- Chapter 1","page":"1"},
                {"title":"- Chapter 2","page":"100"}
              ]
            }}}
        """.trimIndent()
        val client = OpenLibraryChapterClient(
            transport = FakeTransport { MetadataHttpResponse(200, response) },
        )

        val result = client.fetch("9780060850524", null, totalPages = 100)!!

        assertEquals(2, result.totalChapters)
        assertEquals(listOf(1, 50), result.chapterStartPages)
    }

    @Test
    fun `combined table of contents title splits chapter list on dash separators`() {
        val response = """
            {"ISBN:9780439136365":{"details":{
              "number_of_pages":435,
              "table_of_contents":[
                {"title":"Owl post -- Aunt Marge's big mistake -- The Knight bus","pagenum":""}
              ]
            }}}
        """.trimIndent()
        val client = OpenLibraryChapterClient(
            transport = FakeTransport { MetadataHttpResponse(200, response) },
        )

        val result = client.fetch("9780439136365", null, totalPages = 435)!!

        assertEquals(3, result.totalChapters)
        assertTrue(result.chapterStartPages.isEmpty())
    }

    @Test
    fun `single table of contents entry is treated as unreliable and ignored`() {
        val response = """
            {"ISBN:9780060850524":{"details":{
              "number_of_pages":281,
              "table_of_contents":[
                {"title":"- Chapter 1","pagenum":"1"}
              ]
            }}}
        """.trimIndent()
        val client = OpenLibraryChapterClient(
            transport = FakeTransport { MetadataHttpResponse(200, response) },
        )

        assertNull(client.fetch("9780060850524", null, totalPages = 281))
    }
}
