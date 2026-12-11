package com.tpn.streamviewer.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class RedactTest {
    @Test
    fun urlKeepsOnlySchemeHostPortAndPath() {
        assertEquals(
            "http://192.168.1.5:1984/base",
            Redact.url("http://user:pass@192.168.1.5:1984/base?token=abc#frag")
        )
        assertEquals("https://nvr.local", Redact.url("https://admin:secret@nvr.local"))
    }

    @Test
    fun urlWithoutASchemeGetsHttp() {
        assertEquals("http://192.168.1.5:1984", Redact.url("192.168.1.5:1984"))
    }

    @Test
    fun urlNeverContainsCredentials() {
        val out = Redact.url("rtsp://cam:hunter2@10.0.0.9:554/stream?pw=hunter2")
        assertFalse(out.contains("hunter2"))
        assertFalse(out.contains("cam:"))
    }

    @Test
    fun blankAndBrokenUrls() {
        assertEquals("", Redact.url(null))
        assertEquals("", Redact.url("   "))
        assertEquals("<invalid url>", Redact.url("http://bad host"))
    }

    @Test
    fun pathLosesControlCharactersAndIsCapped() {
        assertEquals("/a?b?c", Redact.path("/a\nb\u0000c"))
        assertEquals(120, Redact.path("/" + "a".repeat(500)).length)
    }
}
