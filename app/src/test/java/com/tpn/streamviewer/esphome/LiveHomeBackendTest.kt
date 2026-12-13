package com.tpn.streamviewer.esphome

import com.tpn.streamviewer.esphome.entities.FakeHomeBackend
import com.tpn.streamviewer.esphome.entities.HomeBackend
import com.tpn.streamviewer.esphome.entities.HomeState
import org.junit.Assert.assertEquals
import org.junit.Test

class LiveHomeBackendTest {
    @Test
    fun `with no web server it reports the defaults and ignores commands`() {
        val live = LiveHomeBackend { null }
        assertEquals(HomeState(), live.readState())
        assertEquals(listOf("webview", "media3"), live.playerIds())
        assertEquals(emptyList<String>(), live.streamNames())
        live.stop()
        live.stopTour()
        live.startTour(10)
        live.setBurnIn(false)
        live.setLowPower(true)
        live.setPlayer("media3")
        live.setTourInterval(30)
        live.setDefaultStream("HALL")
    }

    @Test
    fun `with a web server it forwards everything`() {
        val fake = FakeHomeBackend()
        val live = LiveHomeBackend { fake }
        live.stop()
        live.stopTour()
        live.startTour(20)
        live.setBurnIn(false)
        live.setLowPower(true)
        live.setPlayer("media3")
        live.setTourInterval(30)
        live.setDefaultStream("HALL")
        live.setDefaultStream(null)
        assertEquals(
            listOf(
                "stop", "stopTour", "startTour:20", "burnIn:false", "lowPower:true",
                "player:media3", "tourInterval:30", "defaultStream:HALL", "defaultStream:null"
            ),
            fake.calls.toList()
        )
        assertEquals(fake.home, live.readState())
        assertEquals(fake.streams, live.streamNames())
    }

    @Test
    fun `it follows the web server when that is replaced`() {
        val first = FakeHomeBackend()
        val second = FakeHomeBackend()
        var current: HomeBackend? = first
        val live = LiveHomeBackend { current }
        live.stop()
        current = second
        live.stop()
        current = null
        live.stop()
        assertEquals(listOf("stop"), first.calls.toList())
        assertEquals(listOf("stop"), second.calls.toList())
    }
}
