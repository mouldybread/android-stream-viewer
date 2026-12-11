package com.tpn.streamviewer.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackMetricsParserTest {
    @Test
    fun aFullMessageIsReadWithTheWebViewAsThePlayer() {
        val m = PlaybackMetricsParser.parse(
            "{\"droppedFrames\":3,\"totalFrames\":900,\"fps\":14.9,\"width\":1920,\"height\":1080," +
                "\"codec\":\"h264\",\"transport\":\"mse\",\"liveEdgeLagMs\":400,\"reconnects\":2}"
        )
        assertEquals(PlayerKind.WEBVIEW, m.player)
        assertEquals(3L, m.droppedFrames)
        assertEquals(900L, m.totalFrames)
        assertEquals(14.9, m.fps!!, 0.0001)
        assertEquals(1920, m.width)
        assertEquals(1080, m.height)
        assertEquals("h264", m.codec)
        assertEquals("mse", m.transport)
        assertEquals(400L, m.liveEdgeLagMs)
        assertEquals(2, m.reconnects)
    }

    @Test
    fun nullAndMissingValuesStayNull() {
        val m = PlaybackMetricsParser.parse("{\"droppedFrames\":null,\"fps\":null,\"codec\":null}")
        assertNull(m.droppedFrames)
        assertNull(m.fps)
        assertNull(m.codec)
        assertNull(m.width)
        assertNull(m.liveEdgeLagMs)
        assertEquals(0, m.reconnects)
        assertEquals(PlayerKind.WEBVIEW, m.player)
    }

    @Test
    fun wrongTypesAndNegativeNumbersBecomeNull() {
        val m = PlaybackMetricsParser.parse(
            "{\"droppedFrames\":\"many\",\"fps\":-1,\"width\":0,\"height\":-5,\"codec\":7," +
                "\"transport\":\"" + "x".repeat(40) + "\",\"liveEdgeLagMs\":-3,\"reconnects\":-2}"
        )
        assertNull(m.droppedFrames)
        assertNull(m.fps)
        assertNull(m.width)
        assertNull(m.height)
        assertNull(m.codec)
        assertNull(m.transport)
        assertNull(m.liveEdgeLagMs)
        assertEquals(0, m.reconnects)
    }

    @Test
    fun brokenEmptyOrHugeInputGivesOnlyThePlayer() {
        for (bad in listOf(null, "", "   ", "{", "[1,2]", "not json", "{\"a\":\"" + "y".repeat(3000) + "\"}")) {
            val m = PlaybackMetricsParser.parse(bad)
            assertEquals(PlaybackMetrics(player = PlayerKind.WEBVIEW), m)
        }
    }

    @Test
    fun theCallerChoosesThePlayer() {
        assertEquals(PlayerKind.MEDIA3, PlaybackMetricsParser.parse("{}", PlayerKind.MEDIA3).player)
    }
}
