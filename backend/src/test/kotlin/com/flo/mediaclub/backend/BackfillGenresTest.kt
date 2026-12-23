package com.flo.mediaclub.backend

import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.MediaTypes
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class BackfillGenresTest {
    private val start = Instant.parse("2026-03-01T18:00:00Z")

    private fun media(
        provider: String,
        providerId: String,
        mediaType: MediaType,
        genres: List<String> = emptyList(),
    ) = MediaRecord(
        provider = provider,
        providerId = providerId,
        title = "Title $providerId",
        authors = emptyList(),
        totalPages = null,
        audioSeconds = null,
        coverUrl = null,
        releaseYear = null,
        fetchedAt = start,
        mediaType = mediaType,
        genres = genres,
    )

    private fun book(
        providerId: String,
        genres: List<String> = emptyList(),
    ) = media(MediaRecord.PROVIDER_HARDCOVER, providerId, MediaType.BOOK, genres)

    private fun movie(
        providerId: String,
        genres: List<String> = emptyList(),
    ) = media(MediaTypes.provider(MediaType.MOVIE), providerId, MediaType.MOVIE, genres)

    private fun show(
        providerId: String,
        genres: List<String> = emptyList(),
    ) = media(MediaTypes.provider(MediaType.TV), providerId, MediaType.TV, genres)

    @Test
    fun `backfills missing genres from Hardcover and TMDB`() {
        val store = InMemoryClubStore()
        store.putMediaIfAbsent(book("101"))
        store.putMediaIfAbsent(movie("550"))
        store.putMediaIfAbsent(show("83867"))
        val bookRequests = mutableListOf<String>()
        val bookProvider = object : BookMetadataProvider {
            override fun search(query: String): List<BookMetadata> = emptyList()

            override fun fetchBook(providerId: String): BookMetadata? {
                bookRequests += providerId
                return BookMetadata(
                    provider = MediaRecord.PROVIDER_HARDCOVER,
                    providerId = providerId,
                    title = "Book",
                    authors = emptyList(),
                    genres = listOf("Classics", "classics", "Fiction", "Adventure", "Drama"),
                )
            }
        }
        val movieTvRequests = mutableListOf<Pair<MediaType, String>>()
        val movieTvProvider = object : MovieTvMetadataProvider {
            override fun search(query: String, mediaType: MediaType): List<MovieTvMetadata> =
                emptyList()

            override fun fetch(mediaType: MediaType, providerId: String): MovieTvMetadata? {
                movieTvRequests += mediaType to providerId
                return MovieTvMetadata(
                    provider = MediaTypes.provider(mediaType),
                    providerId = providerId,
                    mediaType = mediaType,
                    title = "Title",
                    genres = listOf("  Drama ", "Drama", "Thriller"),
                )
            }
        }

        val summary = backfillGenres(store, bookProvider, movieTvProvider)

        assertEquals(3, summary.mediaScanned)
        assertEquals(3, summary.updated)
        assertEquals(0, summary.unchanged)
        assertEquals(listOf("101"), bookRequests)
        assertEquals(
            listOf(MediaType.MOVIE to "550", MediaType.TV to "83867"),
            movieTvRequests,
        )
        assertEquals(
            listOf("Classics", "Fiction", "Adventure"),
            store.findMedia("hardcover:101")!!.genres,
        )
        assertEquals(listOf("Drama", "Thriller"), store.findMedia("tmdb_movie:550")!!.genres)
        assertEquals(listOf("Drama", "Thriller"), store.findMedia("tmdb_tv:83867")!!.genres)
    }

    @Test
    fun `normalizes existing over-cap genres without calling providers`() {
        val store = InMemoryClubStore()
        store.putMediaIfAbsent(book("101", listOf("Classics", "Classics", "Fiction", "Adventure", "Drama")))
        store.putMediaIfAbsent(book("102", listOf("Fantasy", "Magic")))
        val bookProvider = object : BookMetadataProvider {
            override fun search(query: String): List<BookMetadata> = emptyList()

            override fun fetchBook(providerId: String): BookMetadata? =
                error("should not fetch books that already have genres")
        }
        val movieTvProvider = object : MovieTvMetadataProvider {
            override fun search(query: String, mediaType: MediaType): List<MovieTvMetadata> =
                emptyList()

            override fun fetch(mediaType: MediaType, providerId: String): MovieTvMetadata? =
                error("should not fetch media that already have genres")
        }

        val summary = backfillGenres(store, bookProvider, movieTvProvider)

        assertEquals(2, summary.mediaScanned)
        assertEquals(1, summary.updated)
        assertEquals(1, summary.unchanged)
        assertEquals(
            listOf("Classics", "Fiction", "Adventure"),
            store.findMedia("hardcover:101")!!.genres,
        )
        assertEquals(listOf("Fantasy", "Magic"), store.findMedia("hardcover:102")!!.genres)
    }

    @Test
    fun `provider failures and empty results leave rows unchanged`() {
        val store = InMemoryClubStore()
        store.putMediaIfAbsent(book("101"))
        store.putMediaIfAbsent(book("102"))
        store.putMediaIfAbsent(movie("550"))
        val bookProvider = object : BookMetadataProvider {
            override fun search(query: String): List<BookMetadata> = emptyList()

            override fun fetchBook(providerId: String): BookMetadata? = when (providerId) {
                "101" -> throw IllegalStateException("provider down")
                else -> BookMetadata(
                    provider = MediaRecord.PROVIDER_HARDCOVER,
                    providerId = providerId,
                    title = "Book",
                    authors = emptyList(),
                    genres = emptyList(),
                )
            }
        }
        val movieTvProvider = object : MovieTvMetadataProvider {
            override fun search(query: String, mediaType: MediaType): List<MovieTvMetadata> =
                emptyList()

            override fun fetch(mediaType: MediaType, providerId: String): MovieTvMetadata? =
                throw IllegalStateException("provider down")
        }

        val summary = backfillGenres(store, bookProvider, movieTvProvider)

        assertEquals(3, summary.mediaScanned)
        assertEquals(0, summary.updated)
        assertEquals(3, summary.unchanged)
        assertEquals(emptyList<String>(), store.findMedia("hardcover:101")!!.genres)
        assertEquals(emptyList<String>(), store.findMedia("hardcover:102")!!.genres)
        assertEquals(emptyList<String>(), store.findMedia("tmdb_movie:550")!!.genres)
    }

    @Test
    fun `skips unsupported providers without calling either metadata provider`() {
        val store = InMemoryClubStore()
        store.putMediaIfAbsent(media("OTHER", "123", MediaType.BOOK))
        val bookProvider = object : BookMetadataProvider {
            override fun search(query: String): List<BookMetadata> = emptyList()

            override fun fetchBook(providerId: String): BookMetadata? =
                error("should not fetch unsupported providers")
        }
        val movieTvProvider = object : MovieTvMetadataProvider {
            override fun search(query: String, mediaType: MediaType): List<MovieTvMetadata> =
                emptyList()

            override fun fetch(mediaType: MediaType, providerId: String): MovieTvMetadata? =
                error("should not fetch unsupported providers")
        }

        val summary = backfillGenres(store, bookProvider, movieTvProvider)

        assertEquals(1, summary.mediaScanned)
        assertEquals(0, summary.updated)
        assertEquals(1, summary.unchanged)
    }
}
