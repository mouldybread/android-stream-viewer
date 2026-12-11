package com.tpn.streamviewer.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RtspUrlTest {
    @Test
    fun usesTheHostOfTheGo2rtcAddressAndTheDefaultPort() {
        assertEquals(
            "rtsp://192.168.1.10:8554/frontdoor",
            RtspUrl.build("http://192.168.1.10:1984", "frontdoor")
        )
    }

    @Test
    fun aMissingSchemeAndATrailingSlashAreAccepted() {
        assertEquals("rtsp://192.168.1.10:8554/cam", RtspUrl.build("192.168.1.10:1984", "cam"))
        assertEquals("rtsp://192.168.1.10:8554/cam", RtspUrl.build("http://192.168.1.10:1984/", "cam"))
    }

    @Test
    fun credentialsPortAndPathOfTheGo2rtcAddressAreDropped() {
        assertEquals(
            "rtsp://192.168.1.10:8554/cam",
            RtspUrl.build("http://user:secret@192.168.1.10:1984/some/path", "cam")
        )
    }

    @Test
    fun theRtspPortCanBeChanged() {
        assertEquals("rtsp://nvr.local:9554/cam", RtspUrl.build("http://nvr.local:1984", "cam", 9554))
    }

    @Test
    fun theStreamNameIsPercentEncoded() {
        assertEquals("rtsp://h.local:8554/front%20door", RtspUrl.build("http://h.local:1984", "front door"))
        assertEquals("rtsp://h.local:8554/a%2Fb%3Fc", RtspUrl.build("http://h.local:1984", "a/b?c"))
    }

    @Test
    fun anIpv6HostKeepsItsBrackets() {
        assertEquals("rtsp://[fe80::1]:8554/cam", RtspUrl.build("http://[fe80::1]:1984", "cam"))
    }

    @Test
    fun unusableInputGivesNull() {
        assertNull(RtspUrl.build("", "cam"))
        assertNull(RtspUrl.build("   ", "cam"))
        assertNull(RtspUrl.build("http://192.168.1.10:1984", "  "))
        assertNull(RtspUrl.build("http://192.168.1.10:1984", "cam", 0))
        assertNull(RtspUrl.build("http://192.168.1.10:1984", "cam", 70000))
        assertNull(RtspUrl.build("http://", "cam"))
    }
}
