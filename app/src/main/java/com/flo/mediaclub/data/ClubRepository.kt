package com.flo.mediaclub.data

import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.Rating

/**
 * Club data boundary used by the screens. The app uses [HttpClubRepository];
 * [InMemoryClubRepository] stays available for previews and tests.
 */
interface ClubRepository {
    val currentMemberId: String
    val members: List<Member>
    val books: List<ClubBook>
    val currentMember: Member
    val isLoading: Boolean
    val errorMessage: String?

    /** True only for the local dev-identity stub, so UI can label it as demo. */
    val isDemoSession: Boolean
        get() = false

    fun refresh()

    /** Searches Hardcover for books that can be added to the club. */
    fun searchBooks(query: String, onResult: (Result<List<BookCandidate>>) -> Unit)

    /** Adds a Hardcover search result to the club by provider id. */
    fun addBook(hardcoverId: String, totalChapters: Int?, onResult: (Result<Unit>) -> Unit)

    fun updateProgress(bookId: String, progress: Progress)

    fun markComplete(bookId: String)

    /** Sets or clears the caller's rating on a completed book. */
    fun setRating(bookId: String, rating: Rating?)

    /** Hides or unhides a book from the caller's own Ongoing view. */
    fun setHidden(bookId: String, hidden: Boolean)

    /** Marks the caller as intending to skip a book, or undoes it. */
    fun setSkipped(bookId: String, skipped: Boolean)

    /** Creates a reusable invite link for this club (active members only). */
    fun createInvite(onResult: (Result<InviteInfo>) -> Unit)

    /** Leaves this club; the member's data is retained and can be rejoined. */
    fun leaveClub(onResult: (Result<Unit>) -> Unit)
}
