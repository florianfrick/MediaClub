package com.flo.mediaclub.ui

import com.flo.mediaclub.data.ClubBook
import com.flo.mediaclub.domain.ItemActivity
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

class BookProgressDraftTest {
    private fun book(
        totalPages: Int? = 200,
        totalChapters: Int? = null,
        audioSeconds: Int? = null,
    ) = ClubBook(
        id = "book-1",
        mediaId = "hardcover:1",
        title = "Book",
        authors = emptyList(),
        totalPages = totalPages,
        totalChapters = totalChapters,
        audioSeconds = audioSeconds,
        activity = ItemActivity(lastActivityAt = Instant.parse("2026-01-01T00:00:00Z")),
    )

    @Test
    fun `editing a known total keeps the current absolute progress`() {
        val initial = BookProgressDraft.initial(
            book(totalPages = 200),
            Progress.Tracked(ProgressMethod.PAGES, 100, 200),
        )
        assertEquals(50, initial.percent)

        val updated = initial.withTotal(300)

        assertEquals(100, updated.current)
        assertEquals(300, updated.total)
        assertEquals(33, updated.percent)
    }

    @Test
    fun `switching from pages to audio carries the percentage into a newly entered total`() {
        val initial = BookProgressDraft.initial(
            book(totalPages = 200, audioSeconds = null),
            Progress.Tracked(ProgressMethod.PAGES, 100, 200),
        )
        val audio = initial.withMethod(ProgressMethod.AUDIO_POSITION)
        assertNull(audio.total)
        assertEquals(0, audio.current)

        val withAudioTotal = audio.withTotal(120)

        assertEquals(120, withAudioTotal.total)
        assertEquals(60, withAudioTotal.current)
        assertEquals(50, withAudioTotal.percent)
        assertEquals(
            Progress.Tracked(ProgressMethod.AUDIO_POSITION, 3600, 7200),
            withAudioTotal.toProgress(),
        )
    }

    @Test
    fun `switching back restores the original exact percentage`() {
        val initial = BookProgressDraft.initial(
            book(totalPages = 341, audioSeconds = 7200),
            Progress.Tracked(ProgressMethod.PAGES, 100, 341),
        )
        val audio = initial.withMethod(ProgressMethod.AUDIO_POSITION)
        assertEquals(35, audio.current)

        val backToPages = audio.withMethod(ProgressMethod.PAGES)

        assertEquals(100, backToPages.current)
        assertEquals(341, backToPages.total)
    }

    @Test
    fun `dragging clears the carried percentage and uses the new position for method switches`() {
        val initial = BookProgressDraft.initial(
            book(totalPages = 200, audioSeconds = 7200),
            Progress.Tracked(ProgressMethod.PAGES, 100, 200),
        )
        val audio = initial.withMethod(ProgressMethod.AUDIO_POSITION).withCurrent(90)
        val chapters = audio.withMethod(ProgressMethod.CHAPTERS).withTotal(20)

        assertEquals(15, chapters.current)
        assertEquals(75, chapters.percent)
    }

    @Test
    fun `editing a known audio total keeps the current position`() {
        val initial = BookProgressDraft.initial(
            book(totalPages = 200, audioSeconds = 7200),
            Progress.Tracked(ProgressMethod.PAGES, 100, 200),
        )
        val audio = initial.withMethod(ProgressMethod.AUDIO_POSITION)
        assertEquals(60, audio.current)

        val edited = audio.withTotal(180)

        assertEquals(60, edited.current)
        assertEquals(180, edited.total)
        assertEquals(33, edited.percent)
    }

    @Test
    fun `initial state converts existing audio seconds to minutes`() {
        val initial = BookProgressDraft.initial(
            book(totalPages = 200, audioSeconds = 7200),
            Progress.Tracked(ProgressMethod.AUDIO_POSITION, 3600, 7200),
        )

        assertEquals(ProgressMethod.AUDIO_POSITION, initial.method)
        assertEquals(60, initial.current)
        assertEquals(120, initial.total)
    }
}
