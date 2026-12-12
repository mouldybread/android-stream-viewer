package com.tpn.streamviewer.launch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DebugExtrasTest {
    @Test
    fun acceptsWholeNumbersSentAsNumbersOrText() {
        val expected = DebugExtras.BurnInTimings(15, 5)
        assertEquals(expected, DebugExtras.parseBurnInTimings(15, 5))
        assertEquals(expected, DebugExtras.parseBurnInTimings("15", "5"))
        assertEquals(expected, DebugExtras.parseBurnInTimings(15L, " 5 "))
    }

    @Test
    fun needsBothValuesAndOnlyNumbers() {
        assertNull(DebugExtras.parseBurnInTimings(null, 5))
        assertNull(DebugExtras.parseBurnInTimings(15, null))
        assertNull(DebugExtras.parseBurnInTimings("abc", 5))
        assertNull(DebugExtras.parseBurnInTimings(15, ""))
        assertNull(DebugExtras.parseBurnInTimings(15.5, 5))
    }

    @Test
    fun refusesValuesOutsideTheLimits() {
        assertNull(DebugExtras.parseBurnInTimings(4, 2))
        assertNull(DebugExtras.parseBurnInTimings(3601, 5))
        assertNull(DebugExtras.parseBurnInTimings(15, 0))
        assertNull(DebugExtras.parseBurnInTimings(3600, 601))
        assertEquals(DebugExtras.BurnInTimings(5, 1), DebugExtras.parseBurnInTimings(5, 1))
        assertEquals(DebugExtras.BurnInTimings(3600, 600), DebugExtras.parseBurnInTimings(3600, 600))
    }

    @Test
    fun theBlankMustBeShorterThanTheInterval() {
        assertNull(DebugExtras.parseBurnInTimings(10, 10))
        assertNull(DebugExtras.parseBurnInTimings(10, 20))
        assertEquals(DebugExtras.BurnInTimings(10, 9), DebugExtras.parseBurnInTimings(10, 9))
    }

    @Test
    fun onlyTrueAsksForTheKill() {
        assertTrue(DebugExtras.parseKillRequest(true))
        assertTrue(DebugExtras.parseKillRequest("true"))
        assertTrue(DebugExtras.parseKillRequest(" TRUE "))
        assertFalse(DebugExtras.parseKillRequest(false))
        assertFalse(DebugExtras.parseKillRequest("false"))
        assertFalse(DebugExtras.parseKillRequest("1"))
        assertFalse(DebugExtras.parseKillRequest(1))
        assertFalse(DebugExtras.parseKillRequest(null))
    }
}
