package com.tpn.streamviewer.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessCodeScreenTest {
    private var now = 1_000L
    private val store = MemorySecretStore()
    private val access = AccessControl(store)
    private val screen = AccessCodeScreen(access, store) { now }

    @Test
    fun opensByItselfUntilItHasBeenClosedOnce() {
        assertTrue(screen.needsFirstLaunchShow())
        screen.show()
        assertTrue("an interrupted first launch must show it again", screen.needsFirstLaunchShow())
        screen.hide()
        assertFalse(screen.needsFirstLaunchShow())
    }

    @Test
    fun showsTheCodeTheServerChecks() {
        val shown = screen.show()
        assertEquals(access.currentCode(), shown)
        assertTrue(access.checkCode(shown))
        assertTrue(screen.visible)
    }

    @Test
    fun firstPressOnlyArmsTheButton() {
        val before = screen.show()
        assertEquals(NewCodeResult.ARMED, screen.pressNewCode())
        assertTrue(screen.isArmed())
        assertEquals(before, screen.code)
        assertEquals(before, access.currentCode())
    }

    @Test
    fun secondPressReplacesTheCodeAndEndsEverySession() {
        val before = screen.show()
        val token = access.createSession()
        assertTrue(access.isValidSession(token))

        screen.pressNewCode()
        now += 2_000L
        assertEquals(NewCodeResult.REPLACED, screen.pressNewCode())

        assertNotEquals(before, screen.code)
        assertEquals(screen.code, access.currentCode())
        assertFalse(access.checkCode(before))
        assertFalse(access.isValidSession(token))
        assertFalse(screen.isArmed())
    }

    @Test
    fun aLatePressArmsAgainInsteadOfReplacing() {
        val before = screen.show()
        screen.pressNewCode()
        now += AccessCodeScreen.CONFIRM_WINDOW_MS + 1
        assertFalse(screen.isArmed())
        assertEquals(NewCodeResult.ARMED, screen.pressNewCode())
        assertEquals(before, access.currentCode())
    }

    @Test
    fun closingTheScreenDisarmsTheButton() {
        val before = screen.show()
        screen.pressNewCode()
        screen.hide()
        screen.show()
        assertFalse(screen.isArmed())
        assertEquals(NewCodeResult.ARMED, screen.pressNewCode())
        assertEquals(before, access.currentCode())
    }

    @Test
    fun aClosedScreenIgnoresThePress() {
        val before = access.currentCode()
        assertEquals(NewCodeResult.IGNORED, screen.pressNewCode())
        assertEquals(before, access.currentCode())
    }

    @Test
    fun closesItselfAfterTwoMinutesWithoutAKeyPress() {
        screen.show()
        now += AccessCodeScreen.IDLE_TIMEOUT_MS - 1
        assertFalse(screen.isIdleExpired())
        screen.noteActivity()
        now += AccessCodeScreen.IDLE_TIMEOUT_MS - 1
        assertFalse(screen.isIdleExpired())
        now += 1
        assertTrue(screen.isIdleExpired())
    }

    @Test
    fun keepsNoCodeOnceClosed() {
        screen.show()
        screen.hide()
        assertEquals("", screen.code)
        assertFalse(screen.visible)
        assertFalse(screen.isIdleExpired())
    }
}
