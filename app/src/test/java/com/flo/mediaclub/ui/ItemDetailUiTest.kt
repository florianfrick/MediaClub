package com.flo.mediaclub.ui

import com.flo.mediaclub.data.ClubBook
import com.flo.mediaclub.domain.ItemActivity
import com.flo.mediaclub.domain.MediaType
import com.flo.mediaclub.domain.QuestionScope
import com.flo.mediaclub.domain.Rating
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Test

class ItemDetailUiTest {
    @Test
    fun `half star steps map ten point ratings to half stars`() {
        assertEquals(0, ratingHalfSteps(""))
        assertEquals(0, ratingHalfSteps("0.0"))
        assertEquals(0, ratingHalfSteps("not a number"))
        assertEquals(1, ratingHalfSteps("1.0"))
        assertEquals(1, ratingHalfSteps("1.4"))
        assertEquals(2, ratingHalfSteps("1.5"))
        assertEquals(9, ratingHalfSteps("8.9"))
        assertEquals(10, ratingHalfSteps("9.5"))
        assertEquals(10, ratingHalfSteps("10.0"))
    }

    @Test
    fun `star taps map left half to half star and right half to full star`() {
        assertEquals(Rating.fromTenths(10), ratingForStarTap(0, 10f, 100f))
        assertEquals(Rating.fromTenths(20), ratingForStarTap(0, 50f, 100f))
        assertEquals(Rating.fromTenths(70), ratingForStarTap(3, 49f, 100f))
        assertEquals(Rating.fromTenths(80), ratingForStarTap(3, 50f, 100f))
        assertEquals(Rating.fromTenths(100), ratingForStarTap(4, 99f, 100f))
    }

    @Test
    fun `linked media filter applies search, type, and ongoing filters`() {
        val now = java.time.Instant.now()
        val activity = ItemActivity(lastActivityAt = now)
        val book = ClubBook(
            id = "book-1",
            title = "Harry Potter",
            authors = listOf("J.K. Rowling"),
            totalPages = 300,
            totalChapters = null,
            activity = activity,
        )
        val movie = ClubBook(
            id = "movie-1",
            title = "Fight Club",
            authors = emptyList(),
            totalPages = null,
            totalChapters = null,
            activity = activity,
            mediaType = MediaType.MOVIE,
        )
        val books = listOf(book, movie)
        val allTypes = MediaType.values().toSet()

        assertEquals(
            listOf(book),
            filterMeetingLinkedMedia(books, "rowling", allTypes, setOf("book-1")),
        )
        assertEquals(
            emptyList<ClubBook>(),
            filterMeetingLinkedMedia(books, "", setOf(MediaType.MOVIE), setOf("book-1")),
        )
        assertEquals(
            listOf(movie),
            filterMeetingLinkedMedia(books, "fight", setOf(MediaType.MOVIE), null),
        )
        assertEquals(
            emptyList<ClubBook>(),
            filterMeetingLinkedMedia(books, "", emptySet(), null),
        )
    }

    @Test
    fun `question scope maps all media types to club-wide and one type to media type`() {
        val allTypes = MediaType.values().toSet()
        assertEquals(
            QuestionScope.CLUB to null,
            questionScopeForMediaTypes(allTypes),
        )
        assertEquals(
            QuestionScope.MEDIA_TYPE to MediaType.MOVIE,
            questionScopeForMediaTypes(setOf(MediaType.MOVIE)),
        )
        assertEquals(null, questionScopeForMediaTypes(emptySet()))
        assertEquals(
            null,
            questionScopeForMediaTypes(setOf(MediaType.BOOK, MediaType.MOVIE)),
        )
    }

    @Test
    fun `item meeting date label formats the selected date`() {
        assertEquals("Dec 22, 2026", formatMeetingDialogDate(LocalDate.of(2026, 12, 22)))
        assertEquals("Jan 5, 2027", formatMeetingDialogDate(LocalDate.of(2027, 1, 5)))
    }

    @Test
    fun `item meeting time formats as a 12 hour clock`() {
        assertEquals("7:30 PM", LocalTime.of(19, 30).format(MEETING_TIME_12H))
        assertEquals("12:05 AM", LocalTime.of(0, 5).format(MEETING_TIME_12H))
        assertEquals("12:05 PM", LocalTime.of(12, 5).format(MEETING_TIME_12H))
    }
}
