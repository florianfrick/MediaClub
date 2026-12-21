package com.flo.mediaclub.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationPreferencesTest {
    @Test
    fun `default preferences enable important media and all meeting events`() {
        val defaults = NotificationPreferences()

        assertTrue(defaults.allows(NotificationKind.COMPLETED))
        assertTrue(defaults.allows(NotificationKind.SKIPPED))
        assertTrue(defaults.allows(NotificationKind.MEETING_SCHEDULED))
        assertTrue(defaults.allows(NotificationKind.MEETING_CHANGED))
        assertTrue(defaults.allows(NotificationKind.MEETING_CANCELLED))
        assertTrue(defaults.allows(NotificationKind.MEETING_REMINDER))
        assertTrue(defaults.allows(NotificationKind.YOUR_TURN_TO_PICK))

        assertFalse(defaults.allows(NotificationKind.ITEM_ADDED))
        assertFalse(defaults.allows(NotificationKind.PROGRESS_UPDATED))
        assertFalse(defaults.allows(NotificationKind.RATED))
        assertFalse(defaults.allows(NotificationKind.ANSWERS_UPDATED))
        assertFalse(defaults.allows(NotificationKind.LIKED))
        assertFalse(defaults.allows(NotificationKind.SKIPPED_UNDONE))
        assertFalse(defaults.allows(NotificationKind.MEMBER_JOINED))
        assertFalse(defaults.allows(NotificationKind.COMPLETION_FOLLOW_UP))
    }

    @Test
    fun `custom preferences allow only their enabled kinds`() {
        val preferences = NotificationPreferences(setOf(NotificationKind.ITEM_ADDED))

        assertTrue(preferences.allows(NotificationKind.ITEM_ADDED))
        assertFalse(preferences.allows(NotificationKind.COMPLETED))
        assertFalse(NotificationPreferences(emptySet()).allows(NotificationKind.SKIPPED))
    }
}
