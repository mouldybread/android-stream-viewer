package com.tpn.streamviewer.security

import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraInputTest {
    @Test
    fun generatedIdsAndSimpleIdsAreValid() {
        assertTrue(CameraInput.isValidId(UUID.randomUUID().toString()))
        assertTrue(CameraInput.isValidId("front_door-1"))
        assertTrue(CameraInput.isValidId("a".repeat(64)))
    }

    @Test
    fun idsWithQuotesMarkupOrSpacesAreRefused() {
        val bad = listOf("", "a'b", "a\"b", "<script>", "x');alert(1);('", "a b", "a/b", "a\nb", "a".repeat(65))
        for (id in bad) {
            assertFalse("id: $id", CameraInput.isValidId(id))
        }
    }

    @Test
    fun validateReturnsNullForAGoodCamera() {
        assertNull(CameraInput.validate("abc-123", "Front door", "front_door"))
    }

    @Test
    fun validateNamesTheFirstProblem() {
        assertEquals("Invalid camera id", CameraInput.validate("a'b", "Front", "front"))
        assertEquals("Invalid camera name", CameraInput.validate("abc", "  ", "front"))
        assertEquals("Invalid camera name", CameraInput.validate("abc", "x".repeat(129), "front"))
        assertEquals("Invalid stream name", CameraInput.validate("abc", "Front", ""))
        assertEquals("Invalid stream name", CameraInput.validate("abc", "Front", "fr\u0000ont"))
    }

    @Test
    fun streamNamesAndProtocols() {
        assertTrue(CameraInput.isValidStreamName("front door"))
        assertFalse(CameraInput.isValidStreamName(""))
        assertFalse(CameraInput.isValidStreamName("a\u0001b"))
        assertFalse(CameraInput.isValidStreamName("x".repeat(129)))
        assertTrue(CameraInput.isValidProtocol("mse"))
        assertTrue(CameraInput.isValidProtocol("webrtc"))
        assertFalse(CameraInput.isValidProtocol(""))
        assertFalse(CameraInput.isValidProtocol("ms e"))
        assertFalse(CameraInput.isValidProtocol("'; drop"))
        assertFalse(CameraInput.isValidProtocol("a".repeat(17)))
    }
}
