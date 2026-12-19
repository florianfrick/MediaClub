package com.flo.mediaclub.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class MediaTest {
    @Test
    fun `parses media types and maps providers`() {
        assertEquals(MediaType.BOOK, MediaTypes.parse("book"))
        assertEquals(MediaType.MOVIE, MediaTypes.parse(" MOVIE "))
        assertEquals(MediaType.TV, MediaTypes.parse("tv"))
        assertNull(MediaTypes.parse("podcast"))
        assertNull(MediaTypes.parse(null))

        assertEquals("HARDCOVER", MediaTypes.provider(MediaType.BOOK))
        assertEquals("TMDB_MOVIE", MediaTypes.provider(MediaType.MOVIE))
        assertEquals("TMDB_TV", MediaTypes.provider(MediaType.TV))
        assertFalse(MediaTypes.isTmdb(MediaType.BOOK))
        assertTrue(MediaTypes.isTmdb(MediaType.MOVIE))
        assertTrue(MediaTypes.isTmdb(MediaType.TV))
    }

    @Test
    fun `book identity keeps the existing hardcover forms`() {
        assertEquals("44767458", MediaTypes.normalizeProviderId(MediaType.BOOK, " 0044767458 "))
        assertEquals("hardcover:44767458", MediaTypes.mediaId(MediaType.BOOK, "44767458"))
        assertEquals("book-hardcover-44767458", MediaTypes.itemId(MediaType.BOOK, "44767458"))
        assertEquals(MediaType.BOOK, MediaTypes.typeOfItemId("book-hardcover-44767458"))
    }

    @Test
    fun `movie and tv ids stay distinct in media and item ids`() {
        assertEquals("550", MediaTypes.normalizeProviderId(MediaType.MOVIE, " 550 "))
        assertEquals("tmdb_movie:550", MediaTypes.mediaId(MediaType.MOVIE, "550"))
        assertEquals("movie-tmdb-550", MediaTypes.itemId(MediaType.MOVIE, "550"))
        assertEquals("tmdb_tv:550", MediaTypes.mediaId(MediaType.TV, "550"))
        assertEquals("tv-tmdb-550", MediaTypes.itemId(MediaType.TV, "550"))
        assertEquals(MediaType.MOVIE, MediaTypes.typeOfItemId("movie-tmdb-550"))
        assertEquals(MediaType.TV, MediaTypes.typeOfItemId("tv-tmdb-550"))
        assertNull(MediaTypes.typeOfItemId("book-1"))
    }

    @Test
    fun `tmdb ids must be positive integers`() {
        listOf("", "  ", "abc", "0", "-3", "1.5", "999999999999").forEach { raw ->
            assertThrows(IllegalArgumentException::class.java) {
                MediaTypes.normalizeProviderId(MediaType.MOVIE, raw)
            }
        }
    }

    @Test
    fun `metadata cache is stale at six months`() {
        val fetched = Instant.parse("2026-01-15T12:00:00Z")
        assertEquals(Instant.parse("2026-07-15T12:00:00Z"), MediaCache.expiresAt(fetched))
        assertFalse(MediaCache.isStale(fetched, Instant.parse("2026-07-15T11:59:59Z")))
        assertTrue(MediaCache.isStale(fetched, Instant.parse("2026-07-15T12:00:00Z")))
        assertTrue(MediaCache.isStale(fetched, Instant.parse("2026-08-01T00:00:00Z")))
    }
}
