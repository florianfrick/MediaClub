package com.flo.mediaclub.domain

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A member's rating of a completed item, on a 0.0-10.0 scale with at most one
 * decimal place. Stored as tenths so the value is exact rather than a floating
 * point approximation.
 */
@JvmInline
value class Rating private constructor(val tenths: Int) {
    val value: Double
        get() = tenths / 10.0

    override fun toString(): String = value.toString()

    companion object {
        const val MIN_VALUE = 0.0
        const val MAX_VALUE = 10.0
        private const val MIN_TENTHS = 0
        private const val MAX_TENTHS = 100

        /** Builds a rating from an exact number of tenths (0..100). */
        fun fromTenths(tenths: Int): Rating {
            require(tenths in MIN_TENTHS..MAX_TENTHS) {
                "Rating must be between $MIN_VALUE and $MAX_VALUE"
            }
            return Rating(tenths)
        }

        /** Validates a numeric rating: 0.0-10.0 with at most one decimal place. */
        fun of(value: Double): Rating {
            require(value.isFinite()) { "Rating must be a number" }
            require(value >= MIN_VALUE && value <= MAX_VALUE) {
                "Rating must be between $MIN_VALUE and $MAX_VALUE"
            }
            val scaled = value * 10.0
            val rounded = scaled.roundToInt()
            require(abs(scaled - rounded) < 1e-6) {
                "Rating must have at most one decimal place"
            }
            return Rating(rounded)
        }

        /** Parses user input such as `8.5` and validates it with [of]. */
        fun parse(raw: String): Rating {
            val trimmed = raw.trim()
            require(trimmed.isNotEmpty()) { "Rating is required" }
            val value = trimmed.toDoubleOrNull()
                ?: throw IllegalArgumentException("Rating must be a number")
            return of(value)
        }
    }
}

/**
 * Rating rules. Ratings belong to the member's participation and only apply to
 * completed media; lowering progress later keeps the rating for the next read.
 */
object Ratings {
    fun set(participation: Participation, rating: Rating): Participation {
        require(participation.completed) { "Only completed media can be rated" }
        return participation.copy(rating = rating)
    }

    fun clear(participation: Participation): Participation {
        require(participation.completed) { "Only completed media can be rated" }
        return participation.copy(rating = null)
    }
}
