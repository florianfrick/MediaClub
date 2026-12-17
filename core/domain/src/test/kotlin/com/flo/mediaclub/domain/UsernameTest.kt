package com.flo.mediaclub.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UsernameTest {
    @Test
    fun trimsAndAcceptsSimpleUsername() {
        assertEquals(UsernameResult.Valid("florian"), Usernames.validate("  florian  "))
    }

    @Test
    fun acceptsLettersNumbersAndInnerPunctuation() {
        for (name in listOf("alex_99", "a.b-c", "Maya123", "sam")) {
            assertEquals(UsernameResult.Valid(name), Usernames.validate(name))
        }
    }

    @Test
    fun acceptsMinAndMaxLength() {
        assertEquals(UsernameResult.Valid("abc"), Usernames.validate("abc"))
        val longest = "a".repeat(Usernames.MAX_LENGTH)
        assertEquals(UsernameResult.Valid(longest), Usernames.validate(longest))
    }

    @Test
    fun rejectsBlankInput() {
        assertInvalid("", "Choose a username.")
        assertInvalid("   ", "Choose a username.")
    }

    @Test
    fun rejectsTooShortAndTooLong() {
        assertInvalid("ab", "Use at least 3 characters.")
        assertInvalid("a".repeat(Usernames.MAX_LENGTH + 1), "Use at most 30 characters.")
    }

    @Test
    fun rejectsWhitespaceSymbolsAndEmailAddresses() {
        for (name in listOf("two words", "alex!", "a@b.com", "émile", "alex/sam", "alex?")) {
            val result = Usernames.validate(name)
            assertTrue("expected $name to be invalid", result is UsernameResult.Invalid)
        }
    }

    @Test
    fun rejectsLeadingOrTrailingPunctuation() {
        for (name in listOf(".alex", "alex.", "_alex", "alex_", "-alex", "alex-")) {
            val result = Usernames.validate(name)
            assertTrue("expected $name to be invalid", result is UsernameResult.Invalid)
        }
    }

    private fun assertInvalid(raw: String, expectedMessage: String) {
        assertEquals(UsernameResult.Invalid(expectedMessage), Usernames.validate(raw))
    }
}
