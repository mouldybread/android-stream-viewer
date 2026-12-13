package com.tpn.streamviewer.server

import com.tpn.streamviewer.player.PlayerKind
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test

class SettingsRequestTest {
    private fun parse(json: String) = SettingsRequest.parse(JSONObject(json))

    private fun assertBad(expected: String, block: () -> Unit) {
        try {
            block()
            fail("Expected BadRequest: $expected")
        } catch (e: BadRequest) {
            assertEquals(expected, e.message)
        }
    }

    @Test
    fun playerAloneIsAccepted() {
        val change = parse("{\"player\":\"media3\"}")
        assertEquals(PlayerKind.MEDIA3, change.player)
        assertNull(change.lowPower)
    }

    @Test
    fun lowPowerAloneIsAccepted() {
        val change = parse("{\"lowPower\":true}")
        assertNull(change.player)
        assertEquals(true, change.lowPower)
    }

    @Test
    fun bothFieldsAreAccepted() {
        val change = parse("{\"player\":\"WebView\",\"lowPower\":\"false\"}")
        assertEquals(PlayerKind.WEBVIEW, change.player)
        assertEquals(false, change.lowPower)
    }

    @Test
    fun anEmptyBodyOrNullsChangeNothingAndAreRejected() {
        assertBad("Send at least one of 'player', 'lowPower' or 'tourInterval'") { parse("{}") }
        assertBad("Send at least one of 'player', 'lowPower' or 'tourInterval'") { parse("{\"player\":null,\"lowPower\":null}") }
    }

    @Test
    fun tourIntervalAloneIsAccepted() {
        val change = parse("{\"tourInterval\":30}")
        assertNull(change.player)
        assertNull(change.lowPower)
        assertEquals(30, change.tourInterval)
    }

    @Test
    fun tourIntervalOutsideTheRangeOrNotWholeNamesTheField() {
        assertBad("Field 'tourInterval' must be between 5 and 3600") { parse("{\"tourInterval\":4}") }
        assertBad("Field 'tourInterval' must be between 5 and 3600") { parse("{\"tourInterval\":3601}") }
        assertBad("Field 'tourInterval' must be a whole number") { parse("{\"tourInterval\":1.5}") }
        assertBad("Field 'tourInterval' must be a whole number") { parse("{\"tourInterval\":true}") }
    }

    @Test
    fun anUnknownPlayerNamesTheField() {
        assertBad("Field 'player' must be webview or media3") { parse("{\"player\":\"vlc\"}") }
        assertBad("Field 'player' must be webview or media3") { parse("{\"player\":\"\"}") }
    }

    @Test
    fun wrongTypesNameTheField() {
        assertBad("Field 'player' must be a string") { parse("{\"player\":3}") }
        assertBad("Field 'lowPower' must be true or false") { parse("{\"lowPower\":1}") }
    }
}
