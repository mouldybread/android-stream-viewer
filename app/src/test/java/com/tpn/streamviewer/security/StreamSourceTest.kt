package com.tpn.streamviewer.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamSourceTest {
    private fun accepted(raw: String?): Boolean = StreamSource.check(raw) is SourceCheck.Ok

    @Test
    fun networkSourcesAreAccepted() {
        assertTrue(accepted("rtsp://192.168.1.20/stream1"))
        assertTrue(accepted("rtsp://user:pass@192.168.1.20:554/stream1"))
        assertTrue(accepted("rtsps://camera.local/live"))
        assertTrue(accepted("rtmp://192.168.1.20/live/cam"))
        assertTrue(accepted("http://192.168.1.20/video.mjpg"))
        assertTrue(accepted("HTTPS://192.168.1.20/stream.m3u8"))
    }

    @Test
    fun commandStyleAndOtherSchemesAreRefused() {
        val bad = listOf(
            "exec:ffmpeg -i x -f rtsp {output}",
            "exec://touch/tmp/x",
            "ffmpeg:rtsp://192.168.1.20/s#video=h264",
            "echo:whoami",
            "expr:something",
            "file:///etc/passwd",
            "ftp://192.168.1.20/x",
            "192.168.1.20/stream1"
        )
        for (source in bad) {
            assertFalse("source: $source", accepted(source))
        }
    }

    @Test
    fun emptyLongOrOddlyShapedSourcesAreRefused() {
        assertFalse(accepted(null))
        assertFalse(accepted(""))
        assertFalse(accepted("   "))
        assertFalse(accepted("rtsp://"))
        assertFalse(accepted("rtsp://192.168.1.20/a b"))
        assertFalse(accepted("rtsp://192.168.1.20/a\nb"))
        assertFalse(accepted("rtsp://192.168.1.20/" + "a".repeat(2048)))
    }

    @Test
    fun theSourceIsReturnedTrimmedAndOtherwiseUnchanged() {
        val result = StreamSource.check("  rtsp://user:pass@192.168.1.20/stream1  ")
        assertEquals("rtsp://user:pass@192.168.1.20/stream1", (result as SourceCheck.Ok).source)
    }

    @Test
    fun newStreamNames() {
        assertTrue(StreamSource.isValidNewStreamName("front_door-1.main"))
        assertTrue(StreamSource.isValidNewStreamName("a".repeat(64)))
        assertFalse(StreamSource.isValidNewStreamName(""))
        assertFalse(StreamSource.isValidNewStreamName("a".repeat(65)))
        assertFalse(StreamSource.isValidNewStreamName("front door"))
        assertFalse(StreamSource.isValidNewStreamName("a&src=exec:x"))
        assertFalse(StreamSource.isValidNewStreamName("a/b"))
        assertFalse(StreamSource.isValidNewStreamName("a#b"))
    }
}
