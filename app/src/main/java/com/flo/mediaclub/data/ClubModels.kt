package com.flo.mediaclub.data

import com.flo.mediaclub.domain.ItemActivity
import com.flo.mediaclub.domain.Participation
import com.flo.mediaclub.domain.ProgressMethod

data class Member(
    val id: String,
    val name: String,
)

/** A club the current user belongs to, as returned by `GET /clubs` and `POST /clubs`. */
data class Club(
    val id: String,
    val name: String,
    val privacy: String = "PRIVATE",
)

/** A freshly created invite code and deep link for a club. */
data class InviteInfo(
    val code: String,
    val link: String,
    val expiresAt: String,
)

/**
 * One book in the club library. The book and its activity window are
 * club-owned; [participation] is member-owned and keyed by member id. A missing
 * entry means that member has not tracked the book.
 */
data class ClubBook(
    val id: String,
    val title: String,
    val author: String,
    val totalPages: Int?,
    val totalChapters: Int?,
    val activity: ItemActivity,
    val participation: Map<String, Participation> = emptyMap(),
) {
    fun participationOf(memberId: String): Participation =
        participation[memberId] ?: Participation()

    /** The book's own total for [method], used as a default in the UI. */
    fun defaultTotal(method: ProgressMethod): Int? = when (method) {
        ProgressMethod.PAGES -> totalPages
        ProgressMethod.CHAPTERS -> totalChapters
    }
}
