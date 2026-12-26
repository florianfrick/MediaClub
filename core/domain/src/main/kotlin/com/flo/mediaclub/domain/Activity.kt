package com.flo.mediaclub.domain

import java.time.Duration
import java.time.Instant

/**
 * One recorded reading-progress action on a member-owned item row. Only
 * progress updates/clears and completions add history entries; ratings, likes,
 * answers, hiding, skipping, meeting links, and "completed before joining" do
 * not. See `docs/DESIGN.md`.
 */
data class ReadingEvent(
    val at: Instant,
    /** Normalized progress after the action (0 for cleared/untracked). */
    val percent: Int,
    /** True when this action was a real completion. */
    val completed: Boolean,
)

/**
 * Member-owned reading activity: the latest reading timestamp plus a capped
 * embedded history for future personal analysis. History is stored on the
 * member's item row and is never copied to a club.
 */
object ReadingActivity {
    /** Maximum embedded events kept per member item row (oldest events dropped). */
    const val MAX_HISTORY_EVENTS = 2000

    fun record(
        participation: Participation,
        at: Instant,
        percent: Int,
        completed: Boolean,
    ): Participation {
        val event = ReadingEvent(
            at = at,
            percent = percent.coerceIn(0, 100),
            completed = completed,
        )
        val history = (participation.readingHistory + event)
            .takeLast(MAX_HISTORY_EVENTS)
        return participation.copy(
            lastReadingActivityAt = at,
            readingHistory = history,
        )
    }

    /** Records the participation's resulting display state at [at]. */
    fun record(participation: Participation, at: Instant): Participation = record(
        participation = participation,
        at = at,
        percent = participation.displayPercent ?: 0,
        completed = participation.completed,
    )

    /** Latest reading timestamp, tolerating legacy/hand-built rows. */
    fun latestActivity(participation: Participation?): Instant? =
        participation?.lastReadingActivityAt
            ?: participation?.readingHistory?.lastOrNull()?.at
}

/** Rolling time ranges for the Ongoing filter. */
enum class ReadingRange(val days: Long?) {
    ONE_DAY(1),
    THREE_DAYS(3),
    SEVEN_DAYS(7),
    ONE_MONTH(30),
    SIX_MONTHS(180),
    ONE_YEAR(365),
    ALL_TIME(null),
    ;

    fun cutoff(now: Instant): Instant? = days?.let { now.minus(Duration.ofDays(it)) }

    fun includes(at: Instant, now: Instant): Boolean {
        val cutoff = cutoff(now) ?: return true
        return !at.isBefore(cutoff)
    }
}
