package com.tpn.streamviewer.service

import com.tpn.streamviewer.CameraConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DisplayBridgeTest {
    private class FakeDisplay : Display {
        override var tourActive = false
        val calls = mutableListOf<String>()
        override fun playStream(go2rtcUrl: String, streamName: String, protocol: String) {
            calls.add("play $streamName $protocol")
        }

        override fun startTour(cameras: List<CameraConfig>, duration: Int) {
            tourActive = true
            calls.add("tour ${cameras.size} $duration")
        }

        override fun stopTour() {
            tourActive = false
            calls.add("stopTour")
        }

        override fun stopPlayback() {
            calls.add("stop")
        }

        override fun setBurnIn(enabled: Boolean) {
            calls.add("burnIn $enabled")
        }

        override fun publishState() {
            calls.add("publish")
        }
    }

    private fun camera(name: String) =
        CameraConfig(id = name, name = name, streamName = name, enabled = true, protocol = "mse", order = 0)

    @Test
    fun commandsGoStraightToAnAttachedScreen() {
        val bridge = DisplayBridge()
        val display = FakeDisplay()
        bridge.attach(display)
        assertTrue(bridge.play("http://x", "front", "mse"))
        assertTrue(bridge.startTour(listOf(camera("a"), camera("b")), 10))
        assertEquals(listOf("play front mse", "tour 2 10"), display.calls)
        assertTrue(bridge.tourActive)
    }

    @Test
    fun aPlayWithoutAScreenIsKeptAndRunsWhenOneAttaches() {
        val bridge = DisplayBridge()
        var asked = 0
        bridge.onNeedDisplay = { asked++ }
        assertFalse(bridge.play("http://x", "front", "mse"))
        assertEquals(1, asked)

        val display = FakeDisplay()
        bridge.attach(display)
        assertEquals(listOf("play front mse"), display.calls)

        val second = FakeDisplay()
        bridge.attach(second)
        assertTrue(second.calls.isEmpty())
    }

    @Test
    fun theNewestKeptCommandWins() {
        val bridge = DisplayBridge()
        bridge.play("http://x", "front", "mse")
        bridge.play("http://x", "back", "webrtc")
        val display = FakeDisplay()
        bridge.attach(display)
        assertEquals(listOf("play back webrtc"), display.calls)
    }

    @Test
    fun aKeptTourCountsAsActiveUntilItIsStopped() {
        val bridge = DisplayBridge()
        assertFalse(bridge.startTour(listOf(camera("a")), 5))
        assertTrue(bridge.tourActive)
        bridge.stopTour()
        assertFalse(bridge.tourActive)
        val display = FakeDisplay()
        bridge.attach(display)
        assertTrue(display.calls.isEmpty())
    }

    @Test
    fun stopWithoutAScreenDropsAKeptCommand() {
        val bridge = DisplayBridge()
        bridge.play("http://x", "front", "mse")
        bridge.stopPlayback()
        val display = FakeDisplay()
        bridge.attach(display)
        assertTrue(display.calls.isEmpty())
    }

    @Test
    fun aLateDetachDoesNotRemoveANewerScreen() {
        val bridge = DisplayBridge()
        val old = FakeDisplay()
        val newer = FakeDisplay()
        bridge.attach(old)
        bridge.attach(newer)
        bridge.detach(old)
        assertTrue(bridge.attached)
        assertTrue(bridge.play("http://x", "front", "mse"))
        assertEquals(listOf("play front mse"), newer.calls)
        bridge.detach(newer)
        assertFalse(bridge.attached)
    }

    @Test
    fun burnInChangesReachOnlyAnAttachedScreen() {
        val bridge = DisplayBridge()
        bridge.setBurnIn(true)
        val display = FakeDisplay()
        bridge.attach(display)
        bridge.setBurnIn(false)
        assertEquals(listOf("burnIn false"), display.calls)
    }

    @Test
    fun aStartedServerAsksOnlyAnAttachedScreenToPublishWhatPlays() {
        val bridge = DisplayBridge()
        bridge.serverStarted()
        val display = FakeDisplay()
        bridge.attach(display)
        assertTrue(display.calls.isEmpty())
        bridge.serverStarted()
        assertEquals(listOf("publish"), display.calls)
        bridge.detach(display)
        bridge.serverStarted()
        assertEquals(listOf("publish"), display.calls)
    }
}
