package com.tpn.streamviewer.server

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsRoutesTest {
    @Test
    fun settingsAcceptsGetAndPost() {
        assertEquals(setOf("GET", "POST"), ApiRoutes.allowedMethods("/api/settings"))
        assertEquals("GET, HEAD, POST", ApiRoutes.allowHeader(ApiRoutes.allowedMethods("/api/settings")!!))
    }
}
