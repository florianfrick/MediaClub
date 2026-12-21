package com.flo.mediaclub.domain

/**
 * Binary like (heart) flag rules. Liked vs. the default neutral state on a
 * completed participation, following the same completion rule as rating.
 * See `docs/DESIGN.md`.
 */
object Likes {
    fun set(participation: Participation, liked: Boolean): Participation {
        require(participation.completed) { "Only completed media can be liked" }
        return participation.copy(liked = liked)
    }
}
