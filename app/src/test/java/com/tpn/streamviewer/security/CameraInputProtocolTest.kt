package com.tpn.streamviewer.security

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraInputProtocolTest {
    @Test
    fun mseWebrtcAndAutoAreAccepted() {
        assertTrue(CameraInput.isValidProtocol("mse"))
        assertTrue(CameraInput.isValidProtocol("webrtc"))
        assertTrue(CameraInput.isValidProtocol("auto"))
        assertTrue(CameraInput.isValidProtocol("MSE"))
        assertTrue(CameraInput.isValidProtocol("Auto"))
    }

    @Test
    fun anythingElseIsRefused() {
        assertFalse(CameraInput.isValidProtocol("h264"))
        assertFalse(CameraInput.isValidProtocol("hls"))
        assertFalse(CameraInput.isValidProtocol(""))
        assertFalse(CameraInput.isValidProtocol("mse "))
        assertFalse(CameraInput.isValidProtocol("ms e"))
    }
}
