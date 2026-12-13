package com.tpn.streamviewer.esphome

import com.tpn.streamviewer.esphome.entities.FakeHomeBackend
import com.tpn.streamviewer.esphome.entities.HomeBackend
import org.junit.Assert.assertEquals
import org.junit.Test

class LiveHomeBackendPlayTest {
    private class Recording(val fake: FakeHomeBackend = FakeHomeBackend()) : HomeBackend by fake {
        val plays = mutableListOf<Pair<String, String>>()

        override fun playStream(name: String, protocol: String) {
            plays.add(name to protocol)
        }
    }

    @Test
    fun `playStream goes to the current web server and is ignored without one`() {
        val first = Recording()
        val second = Recording()
        var current: HomeBackend? = first
        val live = LiveHomeBackend { current }
        live.playStream("HALL", "mse")
        current = second
        live.playStream("GARAGE", "webrtc")
        current = null
        live.playStream("LOST", "mse")
        assertEquals(listOf("HALL" to "mse"), first.plays)
        assertEquals(listOf("GARAGE" to "webrtc"), second.plays)
    }
}
