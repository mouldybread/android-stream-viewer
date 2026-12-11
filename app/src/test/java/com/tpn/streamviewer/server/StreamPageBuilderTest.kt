package com.tpn.streamviewer.server

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamPageBuilderTest {
    private val shell = "<style>{{STREAM_CSS}}</style><script type=\"application/json\">{{CONFIG_JSON}}</script><script>{{STREAM_JS}}</script>"

    @Test
    fun everyPlaceholderIsFilledOnce() {
        val page = StreamPageBuilder.build(shell, "css", "js", "{}")
        assertEquals("<style>css</style><script type=\"application/json\">{}</script><script>js</script>", page)
    }

    @Test
    fun insertedTextIsNotSearchedForPlaceholdersAgain() {
        val page = StreamPageBuilder.build(shell, "{{STREAM_JS}}", "{{CONFIG_JSON}} \$1 \\n", "{}")
        assertTrue(page.contains("<style>{{STREAM_JS}}</style>"))
        assertTrue(page.contains("<script>{{CONFIG_JSON}} \$1 \\n</script>"))
    }

    @Test
    fun theConfigIsValidJsonWithTheRightFlags() {
        val json = JSONObject(StreamPageBuilder.configJson("ws://h:1984/api/ws?src=a", "a", "WebRTC", true))
        assertEquals("ws://h:1984/api/ws?src=a", json.getString("streamUrl"))
        assertEquals("a", json.getString("streamName"))
        assertTrue(json.getBoolean("forceWebRTC"))
        assertFalse(json.getBoolean("forceMSE"))
        assertFalse(json.getBoolean("audio"))
        assertTrue(json.getBoolean("lowPower"))

        val mse = JSONObject(StreamPageBuilder.configJson("ws://h/x", "a", "mse", false))
        assertTrue(mse.getBoolean("forceMSE"))
        assertFalse(mse.getBoolean("forceWebRTC"))

        val auto = JSONObject(StreamPageBuilder.configJson("ws://h/x", "a", "auto", false))
        assertFalse(auto.getBoolean("forceMSE"))
        assertFalse(auto.getBoolean("forceWebRTC"))
    }

    @Test
    fun aHostileStreamNameCannotEndTheScriptOrTheString() {
        val name = "x</script><script>alert(1)</script>'\"\\"
        val text = StreamPageBuilder.configJson("ws://h/x?src=$name", name, "mse", false)
        assertFalse(text.contains("<"))
        assertFalse(text.lowercase().contains("</script"))
        assertEquals(name, JSONObject(text).getString("streamName"))
    }

    @Test
    fun lineSeparatorsAreEscaped() {
        val name = "a\u2028b\u2029c"
        val text = StreamPageBuilder.configJson("ws://h/x", name, "mse", false)
        assertFalse(text.contains("\u2028"))
        assertFalse(text.contains("\u2029"))
        assertEquals(name, JSONObject(text).getString("streamName"))
    }
}
