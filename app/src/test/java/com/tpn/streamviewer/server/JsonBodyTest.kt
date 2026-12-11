package com.tpn.streamviewer.server

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class JsonBodyTest {
    private fun assertBad(expected: String, block: () -> Unit) {
        try {
            block()
            fail("Expected BadRequest: $expected")
        } catch (e: BadRequest) {
            assertEquals(expected, e.message)
        }
    }

    private fun obj(json: String) = JSONObject(json)

    @Test
    fun missingBlankAndBrokenBodiesAreBadRequests() {
        assertBad("Missing request body") { JsonBody.parseObject(null) }
        assertBad("Missing request body") { JsonBody.parseObject("   ") }
        assertBad("Invalid JSON") { JsonBody.parseObject("{") }
        assertBad("Invalid JSON") { JsonBody.parseObject("[1]") }
        assertBad("Invalid JSON array") { JsonBody.parseArray("{}") }
        assertBad("Missing request body") { JsonBody.parseArray(null) }
        assertEquals(2, JsonBody.parseArray("[1,2]").length())
    }

    @Test
    fun stringsMustBeStrings() {
        assertEquals("x", JsonBody.requireString(obj("{\"a\":\"x\"}"), "a"))
        assertBad("Field 'a' must be a string") { JsonBody.requireString(obj("{\"a\":5}"), "a") }
        assertBad("Field 'a' must be a string") { JsonBody.requireString(obj("{\"a\":true}"), "a") }
        assertBad("Missing required field 'a'") { JsonBody.requireString(obj("{}"), "a") }
        assertBad("Missing required field 'a'") { JsonBody.requireString(obj("{\"a\":null}"), "a") }
        assertEquals("d", JsonBody.optString(obj("{}"), "a", "d"))
        assertBad("Field 'a' must be a string") { JsonBody.optString(obj("{\"a\":[1]}"), "a", "d") }
    }

    @Test
    fun booleansAcceptTrueFalseAndTheirStrings() {
        assertTrue(JsonBody.requireBoolean(obj("{\"e\":true}"), "e"))
        assertFalse(JsonBody.requireBoolean(obj("{\"e\":\"false\"}"), "e"))
        assertTrue(JsonBody.optBoolean(obj("{}"), "e", true))
        assertBad("Field 'e' must be true or false") { JsonBody.requireBoolean(obj("{\"e\":1}"), "e") }
        assertBad("Field 'e' must be true or false") { JsonBody.requireBoolean(obj("{\"e\":\"yes\"}"), "e") }
        assertBad("Missing required field 'e'") { JsonBody.requireBoolean(obj("{}"), "e") }
    }

    @Test
    fun wholeNumbersAreRangeChecked() {
        assertEquals(10, JsonBody.optInt(obj("{\"d\":10}"), "d", 5, 1, 3600))
        assertEquals(10, JsonBody.optInt(obj("{\"d\":\"10\"}"), "d", 5, 1, 3600))
        assertEquals(10, JsonBody.optInt(obj("{\"d\":10.0}"), "d", 5, 1, 3600))
        assertEquals(5, JsonBody.optInt(obj("{}"), "d", 5, 1, 3600))
        assertBad("Field 'd' must be a whole number") { JsonBody.optInt(obj("{\"d\":10.5}"), "d", 5, 1, 3600) }
        assertBad("Field 'd' must be a whole number") { JsonBody.optInt(obj("{\"d\":\"x\"}"), "d", 5, 1, 3600) }
        assertBad("Field 'd' must be a whole number") { JsonBody.optInt(obj("{\"d\":true}"), "d", 5, 1, 3600) }
        assertBad("Field 'd' must be between 1 and 3600") { JsonBody.optInt(obj("{\"d\":0}"), "d", 5, 1, 3600) }
        assertBad("Field 'd' must be between 1 and 3600") { JsonBody.optInt(obj("{\"d\":3601}"), "d", 5, 1, 3600) }
    }
}
