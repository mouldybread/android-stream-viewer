package com.tpn.streamviewer.server

import fi.iki.elonen.NanoHTTPD.Response
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResponsesTest {
    private fun body(response: Response): JSONObject =
        JSONObject(response.data.bufferedReader().readText())

    @Test
    fun errorsCarrySuccessFalseAndAMessage() {
        val response = Responses.error(Response.Status.BAD_REQUEST, "Nope")
        assertEquals(400, response.status.requestStatus)
        val json = body(response)
        assertFalse(json.getBoolean("success"))
        assertEquals("Nope", json.getString("message"))
        assertFalse(json.has("error"))
    }

    @Test
    fun successKeepsDataFieldsNextToTheMessage() {
        val response = Responses.success("Done", "count" to 3, "streamName" to null)
        assertEquals(200, response.status.requestStatus)
        val json = body(response)
        assertTrue(json.getBoolean("success"))
        assertEquals("Done", json.getString("message"))
        assertEquals(3, json.getInt("count"))
        assertTrue(json.isNull("streamName"))
    }

    @Test
    fun methodNotAllowedCarriesAnAllowHeader() {
        val response = Responses.methodNotAllowed("GET, HEAD")
        assertEquals(405, response.status.requestStatus)
        assertEquals("GET, HEAD", response.getHeader("Allow"))
        assertFalse(body(response).getBoolean("success"))
    }

    @Test
    fun apiErrorsMapToTheirOwnStatus() {
        assertEquals(400, BadRequest("x").status.requestStatus)
        assertEquals(404, NotFound("x").status.requestStatus)
        assertEquals(413, BodyTooLarge().status.requestStatus)
    }
}
