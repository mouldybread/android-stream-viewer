package com.tpn.streamviewer.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessControlTest {
    private val store = MemorySecretStore()
    private val access = AccessControl(store)
    private val sixDigits = Regex("^[0-9]{6}$")

    @Test
    fun codeIsSixDigitsAndStaysTheSame() {
        val code = access.currentCode()
        assertTrue(sixDigits.matches(code))
        assertEquals(code, access.currentCode())
        assertEquals(code, AccessControl(store).currentCode())
    }

    @Test
    fun malformedStoredCodeIsReplaced() {
        store.putString("access_code", "abc")
        assertTrue(sixDigits.matches(access.currentCode()))
    }

    @Test
    fun checkCodeAcceptsOnlyTheCurrentCode() {
        val code = access.currentCode()
        assertTrue(access.checkCode(code))
        assertTrue(access.checkCode(" $code "))
        assertFalse(access.checkCode(null))
        assertFalse(access.checkCode(""))
        assertFalse(access.checkCode(code + "0"))
        assertFalse(access.checkCode(code.substring(1)))
    }

    @Test
    fun regenerateChangesTheCodeAndEndsEverySession() {
        val token = access.createSession()
        val old = access.currentCode()
        var fresh = access.regenerateCode()
        var tries = 0
        while (fresh == old && tries < 5) {
            fresh = access.regenerateCode()
            tries++
        }
        assertNotEquals(old, fresh)
        assertEquals(fresh, access.currentCode())
        assertFalse(access.isValidSession(token))
    }

    @Test
    fun sessionTokenIs256BitsAndOnlyItsHashIsStored() {
        val token = access.createSession()
        assertTrue(Regex("^[0-9a-f]{64}$").matches(token))
        assertTrue(access.isValidSession(token))
        val stored = store.getString("session_hashes") ?: ""
        assertFalse(stored.contains(token))
    }

    @Test
    fun unknownAndEmptyTokensAreRejected() {
        access.createSession()
        assertFalse(access.isValidSession(null))
        assertFalse(access.isValidSession(""))
        assertFalse(access.isValidSession("0".repeat(64)))
    }

    @Test
    fun revokedSessionStopsWorkingButOthersStay() {
        val first = access.createSession()
        val second = access.createSession()
        access.revokeSession(first)
        assertFalse(access.isValidSession(first))
        assertTrue(access.isValidSession(second))
    }

    @Test
    fun atMostTwentySessionsAreKeptAndTheOldestIsDropped() {
        val tokens = (1..21).map { access.createSession() }
        assertFalse(access.isValidSession(tokens[0]))
        assertTrue(access.isValidSession(tokens[1]))
        assertTrue(access.isValidSession(tokens[20]))
    }

    @Test
    fun sessionsSurviveANewInstanceOverTheSameStore() {
        val token = access.createSession()
        assertTrue(AccessControl(store).isValidSession(token))
    }
}
