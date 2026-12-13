package com.tpn.streamviewer.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ApiRoutesTest {
    @Test
    fun knownPathsReturnTheirMethods() {
        assertEquals(setOf("GET"), ApiRoutes.allowedMethods("/api/status"))
        assertEquals(setOf("POST"), ApiRoutes.allowedMethods("/api/stop"))
        assertEquals(setOf("GET", "POST"), ApiRoutes.allowedMethods("/api/default"))
        assertEquals(setOf("GET", "POST"), ApiRoutes.allowedMethods("/api/cameras"))
    }

    @Test
    fun toggleMatchesAnyCameraId() {
        assertEquals(setOf("POST"), ApiRoutes.allowedMethods("/api/camera/abc-1/toggle"))
        assertEquals("abc-1", ApiRoutes.toggleCameraId("/api/camera/abc-1/toggle"))
        assertEquals("/api/camera/{id}/toggle", ApiRoutes.pattern("/api/camera/abc-1/toggle"))
    }

    @Test
    fun malformedToggleAndUnknownPathsAreNotRoutes() {
        assertNull(ApiRoutes.allowedMethods("/api/camera/toggle"))
        assertNull(ApiRoutes.allowedMethods("/api/camera//toggle"))
        assertNull(ApiRoutes.allowedMethods("/api/camera/a/b/toggle"))
        assertNull(ApiRoutes.allowedMethods("/api/nothing"))
        assertNull(ApiRoutes.allowedMethods("/api/status/"))
        assertNull(ApiRoutes.allowedMethods("/index.html"))
        assertNull(ApiRoutes.toggleCameraId("/api/camera/a/b/toggle"))
    }

    @Test
    fun allowHeaderListsHeadNextToGet() {
        assertEquals("GET, HEAD", ApiRoutes.allowHeader(setOf("GET")))
        assertEquals("POST", ApiRoutes.allowHeader(setOf("POST")))
        assertEquals("GET, HEAD, POST", ApiRoutes.allowHeader(setOf("POST", "GET")))
    }

    @Test
    fun everyRouteIsListedOnceAndStopExists() {
        assertEquals(ApiRoutes.ROUTES.size, ApiRoutes.ROUTES.toSet().size)
        assertTrue("POST /api/stop" in ApiRoutes.ROUTES)
        assertTrue("POST /api/tour/stop" in ApiRoutes.ROUTES)
    }

    @Test
    fun theEsphomeRoutesHaveTheirMethods() {
        assertEquals(setOf("GET"), ApiRoutes.allowedMethods("/api/esphome/status"))
        assertEquals(setOf("POST"), ApiRoutes.allowedMethods("/api/esphome/settings"))
        assertEquals(setOf("GET"), ApiRoutes.allowedMethods("/api/esphome/key"))
        assertEquals(setOf("POST"), ApiRoutes.allowedMethods("/api/esphome/regenerate-key"))
        assertNull(ApiRoutes.allowedMethods("/api/esphome"))
        assertNull(ApiRoutes.allowedMethods("/api/esphome/status/"))
    }
}
