package com.tpn.streamviewer.esphome.entities

import com.tpn.streamviewer.esphome.protocol.ExecuteServiceArgument
import com.tpn.streamviewer.esphome.protocol.ExecuteServiceRequest
import com.tpn.streamviewer.esphome.protocol.ServiceArgType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServicesTest {
    /** A fake that also records the cameras played. The fake does the rest. */
    private class Recording(val fake: FakeHomeBackend = FakeHomeBackend()) : HomeBackend by fake {
        val plays = mutableListOf<Pair<String, String>>()

        override fun playStream(name: String, protocol: String) {
            plays.add(name to protocol)
        }
    }

    private val backend = Recording()
    private val services = HomeServices.build(backend)
    private val play = services.first { it.name == "play_stream" }
    private val tour = services.first { it.name == "start_tour" }

    private fun call(service: UserService, vararg args: ExecuteServiceArgument, key: Int = service.key) =
        service.execute(ExecuteServiceRequest(key, args.toList()))

    private fun text(value: String) = ExecuteServiceArgument(stringValue = value)

    private fun number(value: Int) = ExecuteServiceArgument(intValue = value)

    @Test
    fun `the two services are listed with their arguments`() {
        assertEquals(listOf("play_stream", "start_tour"), services.map { it.name })
        assertEquals(listOf("stream_name", "protocol"), play.args.map { it.name })
        assertEquals(listOf(ServiceArgType.STRING, ServiceArgType.STRING), play.args.map { it.type })
        assertEquals(listOf(false, true), play.args.map { it.optional })
        assertEquals("mse", play.args[1].defaultValue)
        assertEquals(listOf("duration"), tour.args.map { it.name })
        assertEquals(ServiceArgType.INT, tour.args[0].type)
        assertTrue(tour.args[0].optional)
        assertEquals("0", tour.args[0].defaultValue)
    }

    @Test
    fun `the service keys differ from each other and the entity keys differ from each other`() {
        val serviceKeys = services.map { it.key }
        val entityKeys = HomeEntities.build(backend).map { it.key }
        assertEquals(2, serviceKeys.toSet().size)
        assertEquals(13, entityKeys.toSet().size)
        assertEquals(EntityKeys.forObjectId("play_stream"), play.key)
    }

    @Test
    fun `a service and an entity may share a key because the protocol lists them apart`() {
        val shared = services.map { it.key }.toSet().intersect(HomeEntities.build(backend).map { it.key }.toSet())
        // The start_tour button and the start_tour service have the same name.
        assertEquals(setOf(EntityKeys.forObjectId("start_tour")), shared)
    }

    @Test
    fun `play_stream plays the camera with the protocol it was given`() {
        assertTrue(call(play, text("HALL"), text("webrtc")))
        assertEquals(listOf("HALL" to "webrtc"), backend.plays)
    }

    @Test
    fun `play_stream uses mse when the protocol is empty or left out`() {
        assertTrue(call(play, text("HALL"), text("")))
        assertTrue(call(play, text("GARAGE")))
        assertEquals(listOf("HALL" to "mse", "GARAGE" to "mse"), backend.plays)
    }

    @Test
    fun `play_stream refuses an empty name`() {
        assertFalse(call(play, text(""), text("mse")))
        assertFalse(call(play))
        assertTrue(backend.plays.isEmpty())
    }

    @Test
    fun `a call with more values than arguments, or for another key, is refused`() {
        assertFalse(call(play, text("HALL"), text("mse"), text("extra")))
        assertFalse(call(play, text("HALL"), key = tour.key))
        assertFalse(call(tour, number(30), number(1)))
        assertTrue(backend.plays.isEmpty())
        assertTrue(backend.fake.calls.isEmpty())
    }

    @Test
    fun `start_tour uses the tour interval setting for zero or no value`() {
        backend.fake.home = HomeState(tourInterval = 45)
        assertTrue(call(tour, number(0)))
        assertTrue(call(tour))
        assertEquals(listOf("startTour:45", "startTour:45"), backend.fake.calls.toList())
    }

    @Test
    fun `start_tour takes seconds from 5 to 3600`() {
        assertTrue(call(tour, number(5)))
        assertTrue(call(tour, number(3600)))
        assertFalse(call(tour, number(4)))
        assertFalse(call(tour, number(3601)))
        assertFalse(call(tour, number(-30)))
        assertEquals(listOf("startTour:5", "startTour:3600"), backend.fake.calls.toList())
    }
}
