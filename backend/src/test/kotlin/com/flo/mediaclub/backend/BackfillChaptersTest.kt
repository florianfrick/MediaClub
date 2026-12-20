package com.flo.mediaclub.backend

import com.flo.mediaclub.domain.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

class BackfillChaptersTest {
    private val start = Instant.parse("2026-03-01T18:00:00Z")

    private fun media(
        providerId: String,
        title: String = "Book $providerId",
        provider: String = MediaRecord.PROVIDER_HARDCOVER,
        mediaType: MediaType = MediaType.BOOK,
        totalChapters: Int? = null,
        chapterStartPages: List<Int> = emptyList(),
    ) = MediaRecord(
        provider = provider,
        providerId = providerId,
        title = title,
        authors = listOf("Author"),
        totalPages = 320,
        audioSeconds = null,
        coverUrl = null,
        releaseYear = 2020,
        fetchedAt = start,
        mediaType = mediaType,
        totalChapters = totalChapters,
        chapterStartPages = chapterStartPages,
    )

    @Test
    fun `backfills legacy book media and leaves missing data and movies unchanged`() {
        val store = InMemoryClubStore()
        store.putMediaIfAbsent(media("101", title = "Legacy"))
        store.putMediaIfAbsent(media("102", title = "Missing"))
        store.putMediaIfAbsent(media("550", provider = "TMDB", mediaType = MediaType.MOVIE))
        val metadata = object : BookMetadataProvider {
            override fun search(query: String): List<BookMetadata> = emptyList()
            override fun fetchBook(providerId: String): BookMetadata? = when (providerId) {
                "101" -> BookMetadata(
                    provider = MediaRecord.PROVIDER_HARDCOVER,
                    providerId = "101",
                    title = "Legacy",
                    authors = listOf("Author"),
                    totalPages = 320,
                    isbn13 = "9780000000101",
                )
                else -> null
            }
        }
        val chapters = object : ChapterMetadataProvider {
            override fun fetch(isbn13: String?, isbn10: String?, totalPages: Int?): ChapterMetadata? =
                if (isbn13 == "9780000000101") {
                    ChapterMetadata(totalChapters = 2, chapterStartPages = listOf(1, 160))
                } else {
                    null
                }
        }

        val summary = backfillChapterMetadata(store, metadata, chapters)

        assertEquals(2, summary.bookMediaScanned)
        assertEquals(1, summary.updated)
        assertEquals(1, summary.unchanged)
        val updated = store.findMedia("hardcover:101")!!
        assertEquals(2, updated.totalChapters)
        assertEquals(listOf(1, 160), updated.chapterStartPages)
        assertNull(store.findMedia("hardcover:102")!!.totalChapters)
        assertNull(store.findMedia("tmdb:550")!!.totalChapters)
    }

    @Test
    fun `backfill skips rows that already have a chapter total`() {
        val store = InMemoryClubStore()
        store.putMediaIfAbsent(
            media("101", totalChapters = 2, chapterStartPages = listOf(1, 150)),
        )
        val metadata = object : BookMetadataProvider {
            override fun search(query: String): List<BookMetadata> = emptyList()
            override fun fetchBook(providerId: String): BookMetadata? =
                error("should not fetch already complete media")
        }
        val chapters = object : ChapterMetadataProvider {
            override fun fetch(isbn13: String?, isbn10: String?, totalPages: Int?): ChapterMetadata? =
                error("should not lookup already complete media")
        }

        val summary = backfillChapterMetadata(store, metadata, chapters)

        assertEquals(1, summary.bookMediaScanned)
        assertEquals(0, summary.updated)
        assertEquals(1, summary.unchanged)
    }
}
