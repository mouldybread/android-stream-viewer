package com.tpn.streamviewer.esphome.entities

import com.tpn.streamviewer.esphome.protocol.ButtonCommandRequest
import com.tpn.streamviewer.esphome.protocol.SelectCommandRequest
import com.tpn.streamviewer.esphome.protocol.SelectStateResponse
import com.tpn.streamviewer.esphome.protocol.SwitchCommandRequest
import com.tpn.streamviewer.esphome.protocol.SwitchStateResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraEntitiesTest {
    private val backend = CameraFakeBackend()

    private fun build() = CameraEntities.build(backend)

    private fun entity(objectId: String): Entity = build().first { it.objectId == objectId }

    private fun send(objectId: String, command: com.tpn.streamviewer.esphome.protocol.EntityCommand): Boolean =
        entity(objectId).command(command, backend.readState())

    @Test
    fun `with no camera there are no camera entities`() {
        backend.cameraList = emptyList()
        assertTrue(build().isEmpty())
    }

    @Test
    fun `there is a Show camera select and a Tour switch for each camera`() {
        val entities = build()
        assertEquals(listOf("show_camera", "camera_id1", "camera_id2"), entities.map { it.objectId })
        assertEquals(listOf("Show camera", "Tour: Hall camera", "Tour: Door camera"), entities.map { it.name })
        assertEquals(1, entities.count { it is SelectEntity })
        assertEquals(2, entities.count { it is SwitchEntity })
    }

    @Test
    fun `the select offers the stream names, each once`() {
        backend.cameraList = backend.cameraList + CameraInfo("id3", "Hall again", "HALL", true)
        assertEquals(listOf("HALL", "DOOR"), (entity("show_camera") as SelectEntity).options)
        assertEquals(4, build().size)
    }

    @Test
    fun `a switch key follows the camera id, not its name`() {
        val before = entity("camera_id1").key
        backend.cameraList = backend.cameraList.map { if (it.id == "id1") it.copy(name = "Renamed") else it }
        assertEquals(before, entity("camera_id1").key)
        assertEquals("Tour: Renamed", entity("camera_id1").name)
        assertEquals(EntityKeys.forObjectId("camera_id1"), before)
    }

    @Test
    fun `a switch shows whether the camera is enabled`() {
        val home = backend.readState()
        assertEquals(SwitchStateResponse(entity("camera_id1").key, true), entity("camera_id1").state(home))
        assertEquals(SwitchStateResponse(entity("camera_id2").key, false), entity("camera_id2").state(home))
        assertEquals(
            SwitchStateResponse(entity("camera_id1").key, false),
            entity("camera_id1").state(HomeState())
        )
    }

    @Test
    fun `a switch command enables or disables the camera`() {
        assertTrue(send("camera_id2", SwitchCommandRequest(entity("camera_id2").key, true)))
        assertTrue(send("camera_id1", SwitchCommandRequest(entity("camera_id1").key, false)))
        assertEquals(listOf("camera:id2:true", "camera:id1:false"), backend.cameraCalls.toList())
        assertEquals(mapOf("id1" to false, "id2" to true), backend.readState().cameraEnabled)
    }

    @Test
    fun `the select shows the camera that is playing, and unknown when none of its cameras is`() {
        val key = entity("show_camera").key
        assertEquals(
            SelectStateResponse(key, "HALL"),
            entity("show_camera").state(HomeState(playing = true, playingNow = "HALL"))
        )
        assertEquals(SelectStateResponse(key, "", missingState = true), entity("show_camera").state(HomeState()))
        assertEquals(
            SelectStateResponse(key, "", missingState = true),
            entity("show_camera").state(HomeState(playing = true, playingNow = "OTHER"))
        )
    }

    @Test
    fun `the select plays a listed camera, and does nothing when it is already playing`() {
        val key = entity("show_camera").key
        assertTrue(send("show_camera", SelectCommandRequest(key, "DOOR")))
        assertTrue(send("show_camera", SelectCommandRequest(key, "DOOR")))
        assertTrue(send("show_camera", SelectCommandRequest(key, "HALL")))
        assertEquals(listOf("show:DOOR", "show:HALL"), backend.cameraCalls.toList())
    }

    @Test
    fun `the select refuses a camera that is not listed`() {
        assertFalse(send("show_camera", SelectCommandRequest(entity("show_camera").key, "GARAGE")))
        assertTrue(backend.cameraCalls.isEmpty())
    }

    @Test
    fun `a command of another kind is refused`() {
        assertFalse(send("camera_id1", ButtonCommandRequest(entity("camera_id1").key)))
        assertFalse(send("show_camera", SwitchCommandRequest(entity("show_camera").key, true)))
        assertFalse(send("camera_id1", SwitchCommandRequest(entity("camera_id2").key, true)))
        assertTrue(backend.cameraCalls.isEmpty())
    }

    @Test
    fun `a name over the limit is cut at a character, and every entity can be encoded`() {
        backend.cameraList = listOf(
            CameraInfo("a", "x".repeat(500), "A", true),
            CameraInfo("b", "\u00e9".repeat(200), "B", true),
            CameraInfo("c", "\uD83D\uDCF7".repeat(100), "C", true)
        )
        for (entity in build()) {
            assertTrue(entity.name.toByteArray(Charsets.UTF_8).size <= 120)
            entity.info().encode()
        }
        assertEquals(120, entity("camera_a").name.length)
        assertEquals("Tour: " + "\u00e9".repeat(57), entity("camera_b").name)
    }

    @Test
    fun `a blank name falls back to the stream name`() {
        backend.cameraList = listOf(CameraInfo("a", "  ", "HALL", true))
        assertEquals("Tour: HALL", entity("camera_a").name)
    }

    @Test
    fun `a camera with an id that is too long or empty is left out`() {
        backend.cameraList = listOf(
            CameraInfo("x".repeat(120), "Long", "LONG", true),
            CameraInfo("", "Empty", "EMPTY", true),
            CameraInfo("ok", "Fine", "FINE", true)
        )
        assertEquals(listOf("show_camera", "camera_ok"), build().map { it.objectId })
        assertEquals(listOf("FINE"), (entity("show_camera") as SelectEntity).options)
    }

    @Test
    fun `two cameras with the same id give one switch`() {
        backend.cameraList = listOf(CameraInfo("a", "One", "ONE", true), CameraInfo("a", "Two", "TWO", true))
        assertEquals(listOf("show_camera", "camera_a"), build().map { it.objectId })
    }

    @Test
    fun `the camera keys differ from the thirteen keys of the home`() {
        val keys = (HomeEntities.build(backend) + build()).map { it.key }
        assertEquals(16, keys.size)
        assertEquals(16, keys.toSet().size)
    }
}
