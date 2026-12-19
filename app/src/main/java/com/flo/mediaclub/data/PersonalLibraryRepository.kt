package com.flo.mediaclub.data

/**
 * How far a member-data action reaches. `CLUB` keeps the data in the personal
 * library but hides it from clubs; `PERSONAL` deletes the member's item row.
 */
enum class DataScope { CLUB, PERSONAL }

/**
 * The caller's member-owned data outside any club, served by the member-scoped
 * API routes.
 * This boundary is user-scoped, unlike [ClubRepository] which is club-scoped.
 */
interface PersonalLibraryRepository {
    val items: List<PersonalItem>
    val isLoading: Boolean
    val errorMessage: String?

    /** True only for the local dev-identity stub, so UI can label it as demo. */
    val isDemoSession: Boolean
        get() = false

    fun refresh()

    fun revokeItem(
        mediaId: String,
        scope: DataScope,
        onResult: (Result<Unit>) -> Unit = {},
    )

    /** Deliberately re-shares an item after a club-view revocation. */
    fun shareItem(mediaId: String, onResult: (Result<Unit>) -> Unit = {})

    fun clearAll(scope: DataScope, onResult: (Result<Unit>) -> Unit = {})
}
