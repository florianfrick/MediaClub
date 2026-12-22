package com.flo.mediaclub.backend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GenresTest {
    @Test
    fun `trims entries and drops blanks`() {
        assertEquals(
            listOf("Science Fiction", "Adventure"),
            Genres.normalize(listOf("  Science Fiction ", "   ", "", "\tAdventure\n")),
        )
    }

    @Test
    fun `deduplicates case-insensitively and preserves first spelling and order`() {
        assertEquals(
            listOf("Science Fiction", "Adventure", "Drama"),
            Genres.normalize(
                listOf(
                    "Science Fiction",
                    "science fiction",
                    "  SCIENCE FICTION  ",
                    "Adventure",
                    "Adventure",
                    "Drama",
                ),
            ),
        )
    }

    @Test
    fun `caps at three genres after filtering and deduplication`() {
        val normalized = Genres.normalize(
            listOf(
                " ",
                "Fantasy",
                "fantasy",
                "Classics",
                "",
                "Literary Fiction",
                "Adventure",
                "Drama",
            ),
        )
        assertEquals(3, Genres.MAX_GENRES)
        assertEquals(listOf("Fantasy", "Classics", "Literary Fiction"), normalized)
    }

    @Test
    fun `returns empty list for missing or blank input`() {
        assertTrue(Genres.normalize(emptyList()).isEmpty())
        assertTrue(Genres.normalize(listOf("", "  ", "\t")).isEmpty())
    }
}
