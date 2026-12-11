package com.tpn.streamviewer.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackMetricsTest {
    @Test
    fun valuesThePlayerCannotReportAreNull() {
        val map = PlaybackMetrics.NONE.toMap()
        assertNull(map["droppedFrames"])
        assertNull(map["fps"])
        assertNull(map["liveEdgeLagMs"])
        assertNull(map["player"])
        assertEquals(0, map["reconnects"])
    }

    @Test
    fun reportedValuesAreCarriedOver() {
        val metrics = PlaybackMetrics(
            player = PlayerKind.MEDIA3,
            droppedFrames = 4L,
            totalFrames = 900L,
            fps = 14.9,
            width = 1920,
            height = 1080,
            codec = "h264",
            transport = "rtp-tcp",
            liveEdgeLagMs = 420L,
            reconnects = 2
        )
        val map = metrics.toMap()
        assertEquals("media3", map["player"])
        assertEquals(4L, map["droppedFrames"])
        assertEquals(1920, map["width"])
        assertEquals("rtp-tcp", map["transport"])
        assertEquals(2, map["reconnects"])
    }

    @Test
    fun theMapHasEveryDocumentedKey() {
        val keys = PlaybackMetrics.NONE.toMap().keys
        val expected = listOf(
            "player", "droppedFrames", "totalFrames", "fps", "width", "height",
            "codec", "transport", "liveEdgeLagMs", "reconnects"
        )
        assertTrue(keys.containsAll(expected))
        assertEquals(expected.size, keys.size)
    }
}
