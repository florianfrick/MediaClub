package com.flo.mediaclub.domain

/** Result of checking a member-chosen username. */
sealed interface UsernameResult {
    /** Trimmed, valid username. */
    data class Valid(val username: String) : UsernameResult

    data class Invalid(val message: String) : UsernameResult
}

/**
 * Rules for the member-chosen username stored as the Cognito
 * `preferred_username` sign-in alias. See docs/decisions/0012-username-and-email-signin.md.
 */
object Usernames {
    const val MIN_LENGTH = 3
    const val MAX_LENGTH = 30

    private val PATTERN = Regex("^[A-Za-z0-9][A-Za-z0-9._-]*[A-Za-z0-9]$")

    fun validate(raw: String): UsernameResult {
        val username = raw.trim()
        return when {
            username.isEmpty() ->
                UsernameResult.Invalid("Choose a username.")
            username.length < MIN_LENGTH ->
                UsernameResult.Invalid("Use at least $MIN_LENGTH characters.")
            username.length > MAX_LENGTH ->
                UsernameResult.Invalid("Use at most $MAX_LENGTH characters.")
            !PATTERN.matches(username) ->
                UsernameResult.Invalid(
                    "Use letters, numbers, periods, underscores, or hyphens, " +
                        "starting and ending with a letter or number.",
                )
            else -> UsernameResult.Valid(username)
        }
    }
}
