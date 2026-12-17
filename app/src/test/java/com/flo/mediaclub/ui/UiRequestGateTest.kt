package com.flo.mediaclub.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UiRequestGateTest {
    @Test
    fun `only the latest request remains current`() {
        val gate = UiRequestGate()
        val first = gate.begin()
        val second = gate.begin()

        assertFalse(gate.isCurrent(first))
        assertTrue(gate.isCurrent(second))
    }

    @Test
    fun `cancel invalidates the in-flight request and allows a new one`() {
        val gate = UiRequestGate()
        val cancelled = gate.begin()
        gate.cancel()
        assertFalse(gate.isCurrent(cancelled))

        val next = gate.begin()
        assertTrue(gate.isCurrent(next))
    }

    @Test
    fun `closed gate ignores all callbacks including later begins`() {
        val gate = UiRequestGate()
        val inFlight = gate.begin()
        gate.close()

        assertFalse(gate.isCurrent(inFlight))
        val impossible = gate.begin()
        assertFalse(gate.isCurrent(impossible))
    }
}
