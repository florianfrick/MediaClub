package com.flo.mediaclub.ui

import com.flo.mediaclub.data.ClubBook
import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import kotlin.math.roundToInt

private val BOOK_PROGRESS_METHODS = listOf(
    ProgressMethod.PAGES,
    ProgressMethod.CHAPTERS,
    ProgressMethod.AUDIO_POSITION,
)

/**
 * Editable book progress in UI units: pages, chapters, or audio minutes.
 * Swapping methods carries the remembered percentage to the next method; editing
 * a total within the same method keeps the current position unless the total
 * was previously unknown.
 */
internal data class BookProgressDraft(
    val method: ProgressMethod,
    val totals: Map<ProgressMethod, Int>,
    val current: Int,
    val carriedFraction: Double? = null,
) {
    val total: Int? get() = totals[method]?.takeIf { it > 0 }

    val fraction: Double?
        get() = total?.let { value ->
            current.coerceIn(0, value).toDouble() / value.toDouble()
        }

    val percent: Int
        get() = fraction?.let { (it * 100.0).roundToInt() } ?: 0

    fun withMethod(target: ProgressMethod): BookProgressDraft {
        if (target == method || target !in BOOK_PROGRESS_METHODS) return this
        val remembered = carriedFraction ?: fraction ?: 0.0
        val targetTotal = totals[target]?.takeIf { it > 0 }
        return if (targetTotal != null) {
            copy(
                method = target,
                current = scale(remembered, targetTotal),
                carriedFraction = remembered,
            )
        } else {
            copy(
                method = target,
                current = 0,
                carriedFraction = remembered,
            )
        }
    }

    fun withCurrent(next: Int): BookProgressDraft {
        val max = total ?: return this
        return copy(
            current = next.coerceIn(0, max),
            carriedFraction = null,
        )
    }

    fun withTotal(newTotal: Int): BookProgressDraft {
        require(newTotal > 0) { "Total must be positive" }
        val previousTotal = total
        val nextCurrent = if (previousTotal == null && carriedFraction != null) {
            scale(carriedFraction, newTotal)
        } else {
            current.coerceIn(0, newTotal)
        }
        return copy(
            totals = totals + (method to newTotal),
            current = nextCurrent,
            carriedFraction = null,
        )
    }

    fun toProgress(): Progress.Tracked? {
        val valueTotal = total ?: return null
        val valueCurrent = current.coerceIn(0, valueTotal)
        return when (method) {
            ProgressMethod.PAGES,
            ProgressMethod.CHAPTERS -> Progress.Tracked(method, valueCurrent, valueTotal)
            ProgressMethod.AUDIO_POSITION -> runCatching {
                Progress.Tracked(method, valueCurrent * 60, valueTotal * 60)
            }.getOrNull()
            else -> null
        }
    }

    companion object {
        fun initial(book: ClubBook, existing: Progress.Tracked?): BookProgressDraft {
            val initialMethod = existing?.method?.takeIf { it in BOOK_PROGRESS_METHODS }
                ?: ProgressMethod.PAGES
            val pagesTotal = existing?.takeIf { it.method == ProgressMethod.PAGES }?.total
                ?: book.totalPages
            val chaptersTotal = existing?.takeIf { it.method == ProgressMethod.CHAPTERS }?.total
                ?: book.totalChapters
            val audioTotalSeconds =
                existing?.takeIf { it.method == ProgressMethod.AUDIO_POSITION }?.total
                    ?: book.audioSeconds
            val totals = buildMap {
                pagesTotal?.takeIf { it > 0 }?.let { put(ProgressMethod.PAGES, it) }
                chaptersTotal?.takeIf { it > 0 }?.let { put(ProgressMethod.CHAPTERS, it) }
                audioTotalSeconds?.let { seconds ->
                    (seconds / 60).takeIf { it > 0 }?.let {
                        put(ProgressMethod.AUDIO_POSITION, it)
                    }
                }
            }
            val initialCurrent = if (existing != null && existing.method == initialMethod) {
                if (initialMethod == ProgressMethod.AUDIO_POSITION) {
                    existing.current / 60
                } else {
                    existing.current
                }
            } else {
                0
            }
            val initialTotal = totals[initialMethod] ?: 0
            return BookProgressDraft(
                method = initialMethod,
                totals = totals,
                current = initialCurrent.coerceIn(0, initialTotal),
            )
        }

        private fun scale(fraction: Double, total: Int): Int =
            (fraction.coerceIn(0.0, 1.0) * total).roundToInt().coerceIn(0, total)
    }
}

internal fun formatBookProgressValue(method: ProgressMethod, value: Int): String = when (method) {
    ProgressMethod.PAGES -> "$value ${if (value == 1) "page" else "pages"}"
    ProgressMethod.CHAPTERS -> "$value ${if (value == 1) "chapter" else "chapters"}"
    ProgressMethod.AUDIO_POSITION -> formatAudioDuration(value * 60)
    else -> value.toString()
}
