package com.tpn.streamviewer.esphome.entities

import com.tpn.streamviewer.esphome.protocol.BinarySensorStateResponse
import com.tpn.streamviewer.esphome.protocol.ButtonCommandRequest
import com.tpn.streamviewer.esphome.protocol.EntityCategory
import com.tpn.streamviewer.esphome.protocol.EntityHeader
import com.tpn.streamviewer.esphome.protocol.ListEntitiesNumberResponse
import com.tpn.streamviewer.esphome.protocol.NumberCommandRequest
import com.tpn.streamviewer.esphome.protocol.NumberMode
import com.tpn.streamviewer.esphome.protocol.NumberStateResponse
import com.tpn.streamviewer.esphome.protocol.SelectCommandRequest
import com.tpn.streamviewer.esphome.protocol.SelectStateResponse
import com.tpn.streamviewer.esphome.protocol.SwitchCommandRequest
import com.tpn.streamviewer.esphome.protocol.SwitchStateResponse
import com.tpn.streamviewer.esphome.protocol.TextSensorStateResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeEntitiesTest {
    private val backend = FakeHomeBackend()
    private val entities = HomeEntities.build(backend)

    private fun entity(objectId: String): Entity = entities.first { it.objectId == objectId }

    private fun send(objectId: String, command: com.tpn.streamviewer.esphome.protocol.EntityCommand): Boolean =
        entity(objectId).command(command, backend.readState())

    @Test
    fun `the entities are the thirteen of the design note, in order`() {
        assertEquals(
            listOf(
                "stop", "stop_tour", "start_tour", "burn_in", "low_power", "player", "tour_interval",
                "playing_now", "playing", "tour_active", "screen_open", "protocol", "default_stream"
            ),
            entities.map { it.objectId }
        )
        assertEquals(
            listOf(
                "Stop", "Stop tour", "Start tour", "Burn-in protection", "Low-power mode", "Player",
                "Tour interval", "Playing now", "Playing", "Tour active", "Screen open", "Protocol", "Default stream"
            ),
            entities.map { it.name }
        )
    }

    @Test
    fun `the kinds are three buttons, two switches, two selects, a number, two text sensors and three binary sensors`() {
        assertEquals(3, entities.count { it is ButtonEntity })
        assertEquals(2, entities.count { it is SwitchEntity })
        assertEquals(2, entities.count { it is SelectEntity })
        assertEquals(1, entities.count { it is NumberEntity })
        assertEquals(2, entities.count { it is TextSensorEntity })
        assertEquals(3, entities.count { it is BinarySensorEntity })
    }

    @Test
    fun `keys are FNV-1 of the object id and do not collide`() {
        assertEquals(-2128831035, EntityKeys.forObjectId(""))
        assertEquals(84696446, EntityKeys.forObjectId("a"))
        assertEquals(788884573, EntityKeys.forObjectId("stop"))
        assertEquals(-830566440, EntityKeys.forObjectId("burn_in"))
        assertEquals(419995159, EntityKeys.forObjectId("default_stream"))
        assertEquals(entities.size, entities.map { it.key }.toSet().size)
        assertEquals(788884573, entity("stop").key)
    }

    @Test
    fun `a list is the same every time it is built`() {
        assertEquals(entities.map { it.key }, HomeEntities.build(backend).map { it.key })
    }

    @Test
    fun `the tour interval is a box from 5 to 3600 seconds`() {
        assertEquals(
            ListEntitiesNumberResponse(
                EntityHeader("tour_interval", entity("tour_interval").key, "Tour interval", category = EntityCategory.CONFIG),
                minValue = 5f,
                maxValue = 3600f,
                step = 1f,
                unitOfMeasurement = "s",
                mode = NumberMode.BOX
            ),
            entity("tour_interval").info()
        )
    }

    @Test
    fun `the selects offer the players and the cameras, and the default stream can be cleared`() {
        assertEquals(listOf("media3", "exoplayer"), (entity("player") as SelectEntity).options)
        assertEquals(listOf("None", "HALL", "DOOR"), (entity("default_stream") as SelectEntity).options)
        backend.streams = listOf("None", "X")
        val rebuilt = HomeEntities.build(backend).first { it.objectId == "default_stream" } as SelectEntity
        assertEquals(listOf("None", "X"), rebuilt.options)
    }

    @Test
    fun `states follow the home state`() {
        val home = HomeState(
            playing = true,
            playingNow = "HALL",
            tourActive = true,
            screenOpen = true,
            protocol = "mse",
            burnIn = false,
            lowPower = true,
            player = "media3",
            tourInterval = 30,
            defaultStream = "DOOR"
        )
        fun key(id: String) = entity(id).key
        assertEquals(BinarySensorStateResponse(key("playing"), true), entity("playing").state(home))
        assertEquals(BinarySensorStateResponse(key("tour_active"), true), entity("tour_active").state(home))
        assertEquals(BinarySensorStateResponse(key("screen_open"), true), entity("screen_open").state(home))
        assertEquals(TextSensorStateResponse(key("playing_now"), "HALL"), entity("playing_now").state(home))
        assertEquals(TextSensorStateResponse(key("protocol"), "mse"), entity("protocol").state(home))
        assertEquals(SwitchStateResponse(key("burn_in"), false), entity("burn_in").state(home))
        assertEquals(SwitchStateResponse(key("low_power"), true), entity("low_power").state(home))
        assertEquals(SelectStateResponse(key("player"), "media3"), entity("player").state(home))
        assertEquals(SelectStateResponse(key("default_stream"), "DOOR"), entity("default_stream").state(home))
        assertEquals(NumberStateResponse(key("tour_interval"), 30f), entity("tour_interval").state(home))
        assertEquals(SelectStateResponse(key("default_stream"), "None"), entity("default_stream").state(home.copy(defaultStream = null)))
    }

    @Test
    fun `buttons have no state`() {
        for (id in listOf("stop", "stop_tour", "start_tour")) assertNull(entity(id).state(HomeState()))
    }

    @Test
    fun `the buttons call the backend, and start tour uses the saved interval`() {
        assertTrue(send("stop", ButtonCommandRequest(entity("stop").key)))
        assertTrue(send("stop_tour", ButtonCommandRequest(entity("stop_tour").key)))
        backend.home = backend.home.copy(tourInterval = 45)
        assertTrue(send("start_tour", ButtonCommandRequest(entity("start_tour").key)))
        assertEquals(listOf("stop", "stopTour", "startTour:45"), backend.calls.toList())
    }

    @Test
    fun `the switches call the backend`() {
        assertTrue(send("burn_in", SwitchCommandRequest(entity("burn_in").key, false)))
        assertTrue(send("low_power", SwitchCommandRequest(entity("low_power").key, true)))
        assertEquals(listOf("burnIn:false", "lowPower:true"), backend.calls.toList())
    }

    @Test
    fun `the player select accepts only a listed player`() {
        val key = entity("player").key
        assertFalse(send("player", SelectCommandRequest(key, "nope")))
        assertTrue(send("player", SelectCommandRequest(key, "exoplayer")))
        assertEquals(listOf("player:exoplayer"), backend.calls.toList())
    }

    @Test
    fun `the default stream select sets a camera or clears it`() {
        val key = entity("default_stream").key
        assertFalse(send("default_stream", SelectCommandRequest(key, "GARAGE")))
        assertTrue(send("default_stream", SelectCommandRequest(key, "HALL")))
        assertTrue(send("default_stream", SelectCommandRequest(key, "None")))
        assertEquals(listOf("defaultStream:HALL", "defaultStream:null"), backend.calls.toList())
    }

    @Test
    fun `the tour interval accepts a number from 5 to 3600 and rounds it`() {
        val key = entity("tour_interval").key
        assertFalse(send("tour_interval", NumberCommandRequest(key, 4f)))
        assertFalse(send("tour_interval", NumberCommandRequest(key, 3601f)))
        assertFalse(send("tour_interval", NumberCommandRequest(key, Float.NaN)))
        assertFalse(send("tour_interval", NumberCommandRequest(key, Float.POSITIVE_INFINITY)))
        assertTrue(send("tour_interval", NumberCommandRequest(key, 5f)))
        assertTrue(send("tour_interval", NumberCommandRequest(key, 3600f)))
        assertTrue(send("tour_interval", NumberCommandRequest(key, 12.4f)))
        assertEquals(listOf("tourInterval:5", "tourInterval:3600", "tourInterval:12"), backend.calls.toList())
    }

    @Test
    fun `a command for another entity or of another kind is refused`() {
        assertFalse(send("stop", ButtonCommandRequest(entity("stop_tour").key)))
        assertFalse(send("stop", SwitchCommandRequest(entity("stop").key, true)))
        assertFalse(send("burn_in", ButtonCommandRequest(entity("burn_in").key)))
        assertFalse(send("player", NumberCommandRequest(entity("player").key, 1f)))
        assertFalse(send("playing", SwitchCommandRequest(entity("playing").key, true)))
        assertFalse(send("playing_now", SelectCommandRequest(entity("playing_now").key, "x")))
        assertTrue(backend.calls.isEmpty())
    }
}
