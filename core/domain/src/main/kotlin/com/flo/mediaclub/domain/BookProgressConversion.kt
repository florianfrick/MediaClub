package com.flo.mediaclub.domain

/**
 * True when [chapterStartPages] is a usable 1-based page-start breakdown for
 * [chapterTotal] chapters within [pageTotal] pages: one strictly increasing
 * start per chapter, each inside `1..pageTotal`.
 */
fun isValidChapterStartPages(
    pageTotal: Int?,
    chapterTotal: Int?,
    chapterStartPages: List<Int>,
): Boolean {
    if (pageTotal == null || pageTotal <= 0) return false
    if (chapterTotal == null || chapterTotal <= 0) return false
    if (chapterStartPages.size != chapterTotal) return false
    if (chapterStartPages.any { it !in 1..pageTotal }) return false
    return chapterStartPages.zipWithNext().all { (first, second) -> first < second }
}

/**
 * Converts a tracked book progress between [ProgressMethod.PAGES] and
 * [ProgressMethod.CHAPTERS] using the provider's chapter start pages.
 *
 * - Pages -> chapters: 0 pages is chapter 0; the final page is all chapters;
 *   otherwise the current chapter is the last chapter whose start page is at
 *   or before the current page, so pages before the first recorded start map
 *   to 0 chapters.
 * - Chapters -> pages: chapter 0 is page 0, the final chapter is the final
 *   page, and an earlier chapter maps to its start page.
 *
 * Returns null unless the source is pages/chapters, the target is the other,
 * and [chapterStartPages] is valid for the supplied totals (or the source
 * chapter position is outside that breakdown).
 */
fun Progress.Tracked.convertedBookPagesAndChapters(
    targetMethod: ProgressMethod,
    pageTotal: Int?,
    chapterTotal: Int?,
    chapterStartPages: List<Int>,
): Progress.Tracked? {
    if (targetMethod != ProgressMethod.PAGES && targetMethod != ProgressMethod.CHAPTERS) {
        return null
    }
    if (!isValidChapterStartPages(pageTotal, chapterTotal, chapterStartPages)) return null
    val totalPages = pageTotal!!
    val totalChapters = chapterTotal!!
    return when {
        method == ProgressMethod.PAGES && targetMethod == ProgressMethod.CHAPTERS -> {
            if (current < 0 || current > totalPages) return null
            val chapter = when {
                current == 0 -> 0
                current == totalPages -> totalChapters
                else -> chapterStartPages.count { it <= current }
            }
            Progress.Tracked(
                ProgressMethod.CHAPTERS,
                chapter.coerceIn(0, totalChapters),
                totalChapters,
            )
        }
        method == ProgressMethod.CHAPTERS && targetMethod == ProgressMethod.PAGES -> {
            val page = when {
                current == 0 -> 0
                current == totalChapters -> totalPages
                current in 1 until totalChapters -> chapterStartPages[current - 1]
                else -> return null
            }
            Progress.Tracked(ProgressMethod.PAGES, page, totalPages)
        }
        else -> null
    }
}
