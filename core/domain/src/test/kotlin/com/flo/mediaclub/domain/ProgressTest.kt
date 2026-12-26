package com.flo.mediaclub.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ProgressTest {
    @Test
    fun `percent is rounded to a whole number`() {
        assertEquals(85, Progress.Tracked(ProgressMethod.PAGES, 340, 400).percent)
    }

    @Test
    fun `percent rounds rather than truncating`() {
        assertEquals(33, Progress.Tracked(ProgressMethod.PAGES, 1, 3).percent)
    }

    @Test
    fun `untouched progress is zero percent`() {
        assertEquals(0, Progress.Tracked(ProgressMethod.CHAPTERS, 0, 12).percent)
    }

    @Test
    fun `finishing is one hundred percent`() {
        assertEquals(100, Progress.Tracked(ProgressMethod.CHAPTERS, 12, 12).percent)
    }

    @Test
    fun `total must be positive`() {
        assertThrows(IllegalArgumentException::class.java) {
            Progress.Tracked(ProgressMethod.PAGES, 0, 0)
        }
    }

    @Test
    fun `current must not be negative`() {
        assertThrows(IllegalArgumentException::class.java) {
            Progress.Tracked(ProgressMethod.PAGES, -1, 400)
        }
    }

    @Test
    fun `current must not exceed total`() {
        assertThrows(IllegalArgumentException::class.java) {
            Progress.Tracked(ProgressMethod.PAGES, 401, 400)
        }
    }

    @Test
    fun `only a tracked member at the last unit is full`() {
        assertTrue(Progress.Tracked(ProgressMethod.PAGES, 400, 400).isFull)
        assertFalse(Progress.Tracked(ProgressMethod.PAGES, 399, 400).isFull)
        assertFalse(Progress.Untracked.isFull)
    }

    @Test
    fun `restart keeps method and total`() {
        val restarted = Progress.Tracked(ProgressMethod.CHAPTERS, 9, 12).restarted()

        assertEquals(Progress.Tracked(ProgressMethod.CHAPTERS, 0, 12), restarted)
    }

    @Test
    fun `restart leaves untracked progress untracked`() {
        assertEquals(Progress.Untracked, Progress.Untracked.restarted())
    }

    @Test
    fun `finishing keeps method and total`() {
        val finished = Progress.Tracked(ProgressMethod.CHAPTERS, 4, 12).finished()

        assertEquals(Progress.Tracked(ProgressMethod.CHAPTERS, 12, 12), finished)
    }

    @Test
    fun `finishing leaves untracked progress untracked`() {
        assertEquals(Progress.Untracked, Progress.Untracked.finished())
    }

    @Test
    fun `watched progress is binary and normalizes to zero or one hundred`() {
        assertEquals(0, Progress.Tracked(ProgressMethod.WATCHED, 0, 1).percent)
        assertEquals(100, Progress.Tracked(ProgressMethod.WATCHED, 1, 1).percent)
        assertThrows(IllegalArgumentException::class.java) {
            Progress.Tracked(ProgressMethod.WATCHED, 1, 2)
        }
        assertThrows(IllegalArgumentException::class.java) {
            Progress.Tracked(ProgressMethod.WATCHED, 2, 1)
        }
    }

    @Test
    fun `combined season and episode progress normalizes by actual episode counts`() {
        val counts = listOf(7, 13, 13, 13, 16)
        assertEquals(
            19,
            Progress.SeasonEpisode(currentSeason = 2, currentEpisode = 5, seasonEpisodeCounts = counts)
                .percent,
        )
        assertEquals(
            0,
            Progress.SeasonEpisode(0, 0, counts).percent,
        )
        assertThrows(IllegalArgumentException::class.java) {
            Progress.SeasonEpisode(2, 14, counts)
        }
        assertThrows(IllegalArgumentException::class.java) {
            Progress.SeasonEpisode(0, 1, counts)
        }
        assertThrows(IllegalArgumentException::class.java) {
            Progress.SeasonEpisode(1, 1, emptyList())
        }
    }

    @Test
    fun `season episode counts preserve metadata template and absorb total changes`() {
        val template = listOf(7, 13, 13, 13, 16)
        assertEquals(template, Progress.SeasonEpisode.countsFor(5, 62, template))
        assertEquals(
            listOf(7, 13, 13, 13, 17),
            Progress.SeasonEpisode.countsFor(5, 63, template),
        )
        assertEquals(
            listOf(7, 13, 13, 13, 10),
            Progress.SeasonEpisode.countsFor(5, 56, template),
        )
        assertEquals(listOf(5, 5, 5), Progress.SeasonEpisode.countsFor(3, 15))
    }

    @Test
    fun `combined season episode completion and restart use totals`() {
        val progress = Progress.SeasonEpisode(
            currentSeason = 2,
            currentEpisode = 5,
            seasonEpisodeCounts = listOf(7, 13, 13, 13, 16),
        )
        val finished = progress.finished()
        assertEquals(
            Progress.SeasonEpisode(5, 16, listOf(7, 13, 13, 13, 16)),
            finished,
        )
        assertTrue(finished.isFull)
        assertEquals(100, (finished as Progress.SeasonEpisode).percent)
        assertEquals(
            Progress.SeasonEpisode(0, 0, listOf(7, 13, 13, 13, 16)),
            finished.restarted(),
        )
    }

    @Test
    fun `audio position progress normalizes in seconds`() {
        assertEquals(50, Progress.Tracked(ProgressMethod.AUDIO_POSITION, 18000, 36000).percent)
        assertEquals(100, Progress.Tracked(ProgressMethod.AUDIO_POSITION, 36000, 36000).percent)
    }

    @Test
    fun `progress converts between pages and audio by completion fraction`() {
        val pages = Progress.Tracked(ProgressMethod.PAGES, 150, 300)
        val audio = pages.convertedTo(ProgressMethod.AUDIO_POSITION, 36000)
        assertEquals(Progress.Tracked(ProgressMethod.AUDIO_POSITION, 18000, 36000), audio)

        val back = audio!!.convertedTo(ProgressMethod.PAGES, 300)
        assertEquals(Progress.Tracked(ProgressMethod.PAGES, 150, 300), back)
        assertEquals(
            Progress.Tracked(ProgressMethod.PAGES, 33, 100),
            Progress.Tracked(ProgressMethod.AUDIO_POSITION, 1, 3)
                .convertedTo(ProgressMethod.PAGES, 100),
        )
        assertEquals(
            Progress.Tracked(ProgressMethod.AUDIO_POSITION, 36000, 36000),
            Progress.Tracked(ProgressMethod.PAGES, 300, 300)
                .convertedTo(ProgressMethod.AUDIO_POSITION, 36000),
        )
    }

    @Test
    fun `conversion needs a positive target total`() {
        val pages = Progress.Tracked(ProgressMethod.PAGES, 100, 300)
        assertEquals(null, pages.convertedTo(ProgressMethod.AUDIO_POSITION, null))
        assertEquals(null, pages.convertedTo(ProgressMethod.AUDIO_POSITION, 0))
    }

    @Test
    fun `book pages and chapters convert using chapter start pages`() {
        val starts = listOf(1, 25, 60, 100)
        Progress.Tracked(ProgressMethod.PAGES, 0, 120).convertedBookPagesAndChapters(
            ProgressMethod.CHAPTERS,
            pageTotal = 120,
            chapterTotal = 4,
            chapterStartPages = starts,
        ).let { assertEquals(Progress.Tracked(ProgressMethod.CHAPTERS, 0, 4), it) }
        Progress.Tracked(ProgressMethod.PAGES, 24, 120).convertedBookPagesAndChapters(
            ProgressMethod.CHAPTERS,
            pageTotal = 120,
            chapterTotal = 4,
            chapterStartPages = starts,
        ).let { assertEquals(Progress.Tracked(ProgressMethod.CHAPTERS, 1, 4), it) }
        Progress.Tracked(ProgressMethod.PAGES, 25, 120).convertedBookPagesAndChapters(
            ProgressMethod.CHAPTERS,
            pageTotal = 120,
            chapterTotal = 4,
            chapterStartPages = starts,
        ).let { assertEquals(Progress.Tracked(ProgressMethod.CHAPTERS, 2, 4), it) }
        Progress.Tracked(ProgressMethod.PAGES, 99, 120).convertedBookPagesAndChapters(
            ProgressMethod.CHAPTERS,
            pageTotal = 120,
            chapterTotal = 4,
            chapterStartPages = starts,
        ).let { assertEquals(Progress.Tracked(ProgressMethod.CHAPTERS, 3, 4), it) }
        Progress.Tracked(ProgressMethod.PAGES, 120, 120).convertedBookPagesAndChapters(
            ProgressMethod.CHAPTERS,
            pageTotal = 120,
            chapterTotal = 4,
            chapterStartPages = starts,
        ).let { assertEquals(Progress.Tracked(ProgressMethod.CHAPTERS, 4, 4), it) }

        assertEquals(
            Progress.Tracked(ProgressMethod.PAGES, 0, 120),
            Progress.Tracked(ProgressMethod.CHAPTERS, 0, 4).convertedBookPagesAndChapters(
                ProgressMethod.PAGES,
                pageTotal = 120,
                chapterTotal = 4,
                chapterStartPages = starts,
            ),
        )
        assertEquals(
            Progress.Tracked(ProgressMethod.PAGES, 1, 120),
            Progress.Tracked(ProgressMethod.CHAPTERS, 1, 4).convertedBookPagesAndChapters(
                ProgressMethod.PAGES,
                pageTotal = 120,
                chapterTotal = 4,
                chapterStartPages = starts,
            ),
        )
        assertEquals(
            Progress.Tracked(ProgressMethod.PAGES, 25, 120),
            Progress.Tracked(ProgressMethod.CHAPTERS, 2, 4).convertedBookPagesAndChapters(
                ProgressMethod.PAGES,
                pageTotal = 120,
                chapterTotal = 4,
                chapterStartPages = starts,
            ),
        )
        assertEquals(
            Progress.Tracked(ProgressMethod.PAGES, 120, 120),
            Progress.Tracked(ProgressMethod.CHAPTERS, 4, 4).convertedBookPagesAndChapters(
                ProgressMethod.PAGES,
                pageTotal = 120,
                chapterTotal = 4,
                chapterStartPages = starts,
            ),
        )
    }

    @Test
    fun `pages before the first chapter start map to zero chapters`() {
        val starts = listOf(10, 50)
        assertEquals(
            Progress.Tracked(ProgressMethod.CHAPTERS, 0, 2),
            Progress.Tracked(ProgressMethod.PAGES, 5, 100).convertedBookPagesAndChapters(
                ProgressMethod.CHAPTERS,
                pageTotal = 100,
                chapterTotal = 2,
                chapterStartPages = starts,
            ),
        )
        assertEquals(
            Progress.Tracked(ProgressMethod.CHAPTERS, 1, 2),
            Progress.Tracked(ProgressMethod.PAGES, 10, 100).convertedBookPagesAndChapters(
                ProgressMethod.CHAPTERS,
                pageTotal = 100,
                chapterTotal = 2,
                chapterStartPages = starts,
            ),
        )
        assertEquals(
            Progress.Tracked(ProgressMethod.CHAPTERS, 2, 2),
            Progress.Tracked(ProgressMethod.PAGES, 50, 100).convertedBookPagesAndChapters(
                ProgressMethod.CHAPTERS,
                pageTotal = 100,
                chapterTotal = 2,
                chapterStartPages = starts,
            ),
        )
        assertEquals(
            Progress.Tracked(ProgressMethod.PAGES, 0, 100),
            Progress.Tracked(ProgressMethod.CHAPTERS, 0, 2).convertedBookPagesAndChapters(
                ProgressMethod.PAGES,
                pageTotal = 100,
                chapterTotal = 2,
                chapterStartPages = starts,
            ),
        )
        assertEquals(
            Progress.Tracked(ProgressMethod.PAGES, 10, 100),
            Progress.Tracked(ProgressMethod.CHAPTERS, 1, 2).convertedBookPagesAndChapters(
                ProgressMethod.PAGES,
                pageTotal = 100,
                chapterTotal = 2,
                chapterStartPages = starts,
            ),
        )
        assertEquals(
            Progress.Tracked(ProgressMethod.PAGES, 100, 100),
            Progress.Tracked(ProgressMethod.CHAPTERS, 2, 2).convertedBookPagesAndChapters(
                ProgressMethod.PAGES,
                pageTotal = 100,
                chapterTotal = 2,
                chapterStartPages = starts,
            ),
        )
    }

    @Test
    fun `book pages and chapters conversion requires a valid matching breakdown`() {
        val pages = Progress.Tracked(ProgressMethod.PAGES, 10, 100)
        assertTrue(
            pages.convertedBookPagesAndChapters(
                ProgressMethod.CHAPTERS,
                pageTotal = 100,
                chapterTotal = 3,
                chapterStartPages = listOf(1, 40, 70),
            ) != null,
        )
        assertTrue(isValidChapterStartPages(100, 3, listOf(1, 40, 70)))
        assertFalse(isValidChapterStartPages(100, 3, listOf(1, 40)))
        assertFalse(isValidChapterStartPages(100, 3, listOf(1, 40, 40)))
        assertFalse(isValidChapterStartPages(100, 3, listOf(1, 40, 101)))
        assertFalse(isValidChapterStartPages(null, 3, listOf(1, 40, 70)))
        listOf(
            listOf(1, 40),
            listOf(1, 40, 40),
            listOf(1, 40, 101),
        ).forEach { starts ->
            assertNull(
                pages.convertedBookPagesAndChapters(
                    ProgressMethod.CHAPTERS,
                    pageTotal = 100,
                    chapterTotal = 3,
                    chapterStartPages = starts,
                ),
            )
        }
        assertNull(
            pages.convertedBookPagesAndChapters(
                ProgressMethod.AUDIO_POSITION,
                pageTotal = 100,
                chapterTotal = 3,
                chapterStartPages = listOf(1, 40, 70),
            ),
        )
        assertNull(
            Progress.Tracked(ProgressMethod.CHAPTERS, 5, 5).convertedBookPagesAndChapters(
                ProgressMethod.PAGES,
                pageTotal = 100,
                chapterTotal = 3,
                chapterStartPages = listOf(1, 40, 70),
            ),
        )
    }

    @Test
    fun `progress methods are restricted by media type`() {
        assertEquals(
            setOf(ProgressMethod.PAGES, ProgressMethod.CHAPTERS, ProgressMethod.AUDIO_POSITION),
            ProgressRules.methodsFor(MediaType.BOOK),
        )
        assertEquals(setOf(ProgressMethod.WATCHED), ProgressRules.methodsFor(MediaType.MOVIE))
        assertEquals(
            setOf(ProgressMethod.SEASON_EPISODE),
            ProgressRules.methodsFor(MediaType.TV),
        )
        assertTrue(ProgressRules.allows(MediaType.BOOK, ProgressMethod.AUDIO_POSITION))
        assertTrue(ProgressRules.allows(MediaType.MOVIE, ProgressMethod.WATCHED))
        assertFalse(ProgressRules.allows(MediaType.MOVIE, ProgressMethod.PAGES))
        assertFalse(ProgressRules.allows(MediaType.MOVIE, ProgressMethod.AUDIO_POSITION))
        assertFalse(ProgressRules.allows(MediaType.BOOK, ProgressMethod.SEASON_EPISODE))
        assertFalse(ProgressRules.allows(MediaType.TV, ProgressMethod.AUDIO_POSITION))
        assertTrue(ProgressRules.allows(MediaType.TV, ProgressMethod.SEASON_EPISODE))
    }

    @Test
    fun `initial progress prefers pages then chapters then audio`() {
        assertEquals(
            Progress.Tracked(ProgressMethod.PAGES, 0, 320),
            ProgressRules.initialProgress(
                MediaType.BOOK,
                totalPages = 320,
                totalChapters = 12,
                audioSeconds = 3600,
            ),
        )
        assertEquals(
            Progress.Tracked(ProgressMethod.CHAPTERS, 0, 12),
            ProgressRules.initialProgress(
                MediaType.BOOK,
                totalPages = null,
                totalChapters = 12,
                audioSeconds = 3600,
            ),
        )
        assertEquals(
            Progress.Tracked(ProgressMethod.AUDIO_POSITION, 0, 3600),
            ProgressRules.initialProgress(
                MediaType.BOOK,
                totalChapters = 0,
                audioSeconds = 3600,
            ),
        )
        assertNull(ProgressRules.initialProgress(MediaType.BOOK))
    }

    @Test
    fun `initial progress starts movies unwatched and shows at season zero`() {
        val counts = listOf(7, 13, 13, 13, 16)
        assertEquals(
            Progress.Tracked(ProgressMethod.WATCHED, 0, 1),
            ProgressRules.initialProgress(MediaType.MOVIE),
        )
        assertEquals(
            Progress.SeasonEpisode(0, 0, counts),
            ProgressRules.initialProgress(MediaType.TV, seasonEpisodeCounts = counts),
        )
        assertEquals(
            Progress.SeasonEpisode(0, 0, listOf(10, 10, 10)),
            ProgressRules.initialProgress(
                MediaType.TV,
                totalSeasons = 3,
                totalEpisodes = 30,
            ),
        )
        assertNull(ProgressRules.initialProgress(MediaType.TV))
    }
}
