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
        assertBad("Send at least one of 'player' or 'lowPower'") { parse("{}") }
        assertBad("Send at least one of 'player' or 'lowPower'") { parse("{\"player\":null,\"lowPower\":null}") }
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
