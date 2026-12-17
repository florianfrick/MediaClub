package com.flo.mediaclub.data

import com.flo.mediaclub.domain.Progress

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

    fun addBook(title: String, author: String, totalPages: Int?, totalChapters: Int?)

    fun updateProgress(bookId: String, progress: Progress)

    fun markComplete(bookId: String)

    /** Creates a reusable invite link for this club (active members only). */
    fun createInvite(onResult: (Result<InviteInfo>) -> Unit)

    /** Leaves this club; the member's data is retained and can be rejoined. */
    fun leaveClub(onResult: (Result<Unit>) -> Unit)
}
