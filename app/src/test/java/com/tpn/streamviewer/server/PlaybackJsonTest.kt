package com.tpn.streamviewer.server

import com.tpn.streamviewer.player.PlaybackMetrics
import com.tpn.streamviewer.player.PlayerKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackJsonTest {
    @Test
    fun unknownValuesAreJsonNullAndTheKeysStay() {
        val json = PlaybackJson.toJson(PlaybackMetrics.NONE)
        for (key in listOf("player", "droppedFrames", "totalFrames", "fps", "width", "height", "codec", "transport", "liveEdgeLagMs")) {
            assertTrue("$key is missing", json.has(key))
            assertTrue("$key should be null", json.isNull(key))
        }
        assertEquals(0, json.getInt("reconnects"))
    }

    @Test
    fun reportedValuesAreWritten() {
        val json = PlaybackJson.toJson(
            PlaybackMetrics(player = PlayerKind.WEBVIEW, droppedFrames = 3L, fps = 15.0, codec = "h264")
        )
        assertEquals("webview", json.getString("player"))
        assertEquals(3L, json.getLong("droppedFrames"))
        assertEquals(15.0, json.getDouble("fps"), 0.0001)
        assertEquals("h264", json.getString("codec"))
        assertFalse(json.isNull("droppedFrames"))
        assertTrue(json.isNull("width"))
    }
}
