package com.tpn.streamviewer.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Go2rtcClientTest {
    private val response = """
        {"front":{"producers":[{"url":"rtsp://user:pass@10.0.0.5/live"}]},
         "back door":{},
         "bad\u0001name":{}}
    """.trimIndent()

    @Test
    fun parseNamesKeepsValidNamesSorted() {
        assertEquals(listOf("back door", "front"), Go2rtcClient.parseNames(response))
    }

    @Test
    fun namesOnlyJsonKeepsTheShapeButDropsEverythingElse() {
        val out = Go2rtcClient.namesOnlyJson(Go2rtcClient.parseNames(response))
        assertTrue(out.has("front"))
        assertTrue(out.has("back door"))
        assertEquals(0, out.getJSONObject("front").length())
        val text = out.toString()
        assertFalse(text.contains("rtsp"))
        assertFalse(text.contains("pass"))
        assertFalse(text.contains("producers"))
    }

    @Test
    fun emptyResponseGivesNoNames() {
        assertEquals(emptyList<String>(), Go2rtcClient.parseNames("{}"))
    }
}
