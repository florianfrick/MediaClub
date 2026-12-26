package com.flo.mediaclub.ui

import com.flo.mediaclub.domain.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AddMediaDialogTest {
    @Test
    fun `search placeholder matches each media type`() {
        assertEquals("Search books by title or author", addMediaSearchPlaceholder(MediaType.BOOK))
        assertEquals("Search movies", addMediaSearchPlaceholder(MediaType.MOVIE))
        assertEquals("Search TV shows", addMediaSearchPlaceholder(MediaType.TV))
    }

    @Test
    fun `blank query message and empty label match provider type`() {
        assertEquals("Enter a title or author.", addMediaBlankQueryMessage(MediaType.BOOK))
        assertEquals("Enter a title.", addMediaBlankQueryMessage(MediaType.MOVIE))
        assertEquals("Enter a title.", addMediaBlankQueryMessage(MediaType.TV))
        assertEquals("No books found.", addMediaEmptyResultsLabel(MediaType.BOOK))
        assertEquals("No movies found.", addMediaEmptyResultsLabel(MediaType.MOVIE))
        assertEquals("No TV shows found.", addMediaEmptyResultsLabel(MediaType.TV))
    }

    @Test
    fun `blank chapters input means no override`() {
        val result = parseTotalChaptersOverride("")
        assertTrue(result.isSuccess)
        assertNull(result.getOrThrow())
    }

    @Test
    fun `positive chapters input returns override count`() {
        assertEquals(12, parseTotalChaptersOverride("12").getOrThrow())
    }

    @Test
    fun `zero negative and oversized chapters input fail validation`() {
        listOf("0", "-3", "99999999999999999999").forEach { input ->
            val result = parseTotalChaptersOverride(input)
            assertTrue(input, result.isFailure)
            assertEquals(TOTAL_CHAPTERS_ERROR, result.exceptionOrNull()?.message)
        }
    }

    @Test
    fun `provider general rating label includes source count and hides missing ratings`() {
        assertEquals(
            "General rating: 8.4 · 4,821 Hardcover ratings",
            generalRatingLabel(MediaType.BOOK, 8.4, 4821),
        )
        assertEquals(
            "General rating: 7.9 · 5,432 TMDB votes",
            generalRatingLabel(MediaType.MOVIE, 7.9, 5432),
        )
        assertNull(generalRatingLabel(MediaType.TV, null, 100))
        assertNull(generalRatingLabel(MediaType.BOOK, 11.0, 100))
    }
}
