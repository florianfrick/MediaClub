package com.flo.mediaclub.data

/**
 * The signed-in user's clubs boundary: list clubs with an active membership
 * and create a new club. The app opens a club's library through
 * [ClubRepository] once a club is selected or created.
 */
interface ClubsRepository {
    val clubs: List<Club>
    val isLoading: Boolean
    val errorMessage: String?

    /** True only for the local dev-identity stub, so UI can label it as demo. */
    val isDemoSession: Boolean
        get() = false

    fun refresh()

    /**
     * Creates a club through the API and invokes [onResult] with the created
     * club, or a failure carrying a user-facing message.
     */
    fun createClub(
        name: String,
        privacy: String = "PRIVATE",
        onResult: (Result<Club>) -> Unit,
    )

    /**
     * Redeems an invite code through the API, adds the club to my clubs, and
     * invokes [onResult] with it or a failure carrying a user-facing message.
     */
    fun joinClub(code: String, onResult: (Result<Club>) -> Unit)
}
