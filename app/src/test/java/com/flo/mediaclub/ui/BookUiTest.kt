package com.flo.mediaclub.ui

import com.flo.mediaclub.domain.Progress
import com.flo.mediaclub.domain.ProgressMethod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class BookUiTest {
    @Test
    fun `audio duration formats and splits into whole hours and minutes`() {
        assertEquals("16h 10m", formatAudioDuration(58253))
        assertEquals(16 to 10, audioHoursMinutes(58253))
        assertEquals(0 to 45, audioHoursMinutes(45 * 60 + 59))
        assertEquals("0m", formatAudioDuration(59))
    }

    @Test
    fun `audio hours and minutes convert to seconds`() {
        assertEquals(37800, audioSeconds(10, 30))
        assertEquals(3600, audioSeconds(1, 0))
    }

    @Test
    fun `audio hours and minutes reject durations beyond Int range`() {
        assertThrows(IllegalArgumentException::class.java) {
            audioSeconds(Int.MAX_VALUE, 0)
        }
    }

    @Test
    fun `raw audio progress label uses hours and minutes`() {
        val progress: Progress = Progress.Tracked(ProgressMethod.AUDIO_POSITION, 37800, 58253)
        assertEquals("10h 30m / 16h 10m audio", progress.rawLabel())
    }
}
