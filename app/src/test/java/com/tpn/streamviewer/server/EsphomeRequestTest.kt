package com.tpn.streamviewer.server

import com.tpn.streamviewer.esphome.EsphomeAdmin
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Test

class EsphomeRequestTest {
    private fun parse(json: String) = EsphomeRequest.parse(JSONObject(json))

    private fun assertBad(expected: String, block: () -> Unit) {
        try {
            block()
            fail("Expected BadRequest: $expected")
        } catch (e: BadRequest) {
            assertEquals(expected, e.message)
        }
    }

    @Test
    fun enabledTrueAndFalseAreAccepted() {
        assertEquals(true, parse("{\"enabled\":true}").enabled)
        assertEquals(false, parse("{\"enabled\":false}").enabled)
        assertEquals(true, parse("{\"enabled\":\"true\"}").enabled)
    }

    @Test
    fun aMissingOrNullFieldNamesIt() {
        assertBad("Missing required field 'enabled'") { parse("{}") }
        assertBad("Missing required field 'enabled'") { parse("{\"enabled\":null}") }
    }

    @Test
    fun aWrongTypeNamesTheField() {
        assertBad("Field 'enabled' must be true or false") { parse("{\"enabled\":1}") }
        assertBad("Field 'enabled' must be true or false") { parse("{\"enabled\":\"yes\"}") }
    }

    @Test
    fun theStatusAnswerHasFiveFieldsAndNoKey() {
        val json = EsphomeJson.status(EsphomeAdmin.Status(true, true, "stream-viewer-1a2b", 6053, 2))
        assertEquals(setOf("enabled", "running", "name", "port", "clients"), json.keys().asSequence().toSet())
        assertEquals("stream-viewer-1a2b", json.getString("name"))
        assertEquals(6053, json.getInt("port"))
        assertEquals(2, json.getInt("clients"))
        assertFalse(json.has("key"))
    }
}
