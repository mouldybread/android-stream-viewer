package com.tpn.streamviewer.esphome.server

import com.tpn.streamviewer.esphome.DeviceIdentity
import com.tpn.streamviewer.esphome.entities.CameraFakeBackend
import com.tpn.streamviewer.esphome.entities.CameraInfo
import com.tpn.streamviewer.esphome.entities.EntityKeys
import com.tpn.streamviewer.esphome.protocol.Frame
import com.tpn.streamviewer.esphome.protocol.HelloRequest
import com.tpn.streamviewer.esphome.protocol.ListEntitiesRequest
import com.tpn.streamviewer.esphome.protocol.Message
import com.tpn.streamviewer.esphome.protocol.MessageIds
import com.tpn.streamviewer.esphome.protocol.PingRequest
import com.tpn.streamviewer.esphome.protocol.PlainFrameReader
import com.tpn.streamviewer.esphome.protocol.PlainFrames
import com.tpn.streamviewer.esphome.protocol.ProtoReader
import com.tpn.streamviewer.esphome.protocol.SelectCommandRequest
import com.tpn.streamviewer.esphome.protocol.SubscribeStatesRequest
import com.tpn.streamviewer.esphome.protocol.SwitchCommandRequest
import com.tpn.streamviewer.esphome.protocol.Wire
import java.io.IOException
import java.net.Socket
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The camera entities and the check of the entity list, over real sockets on the loopback interface. */
class EsphomeServerCamerasTest {
    private val identity = DeviceIdentity(name = "sv-test", macAddress = "02:00:00:00:00:01")
    private val backend = CameraFakeBackend()
    private val servers = mutableListOf<EsphomeServer>()
    private val clients = mutableListOf<Client>()

    @After
    fun cleanUp() {
        clients.forEach { it.close() }
        servers.forEach { it.stop() }
    }

    private fun server(): EsphomeServer =
        EsphomeServer.start(identity, 0, EsphomeServer.Limits(pushIntervalMs = 50L), backend) { }
            .also { servers.add(it) }

    private inner class Client(port: Int) {
        val socket: Socket = Socket("127.0.0.1", port).apply { soTimeout = 5000 }
        private val reader = PlainFrameReader(socket.getInputStream())

        init {
            clients.add(this)
        }

        fun send(message: Message) {
            socket.getOutputStream().write(PlainFrames.encode(message.type, message.encode()))
            socket.getOutputStream().flush()
        }

        fun read(): Frame? = try {
            reader.read()
        } catch (e: java.net.SocketException) {
            null
        }

        fun readFrames(count: Int): List<Frame> = (1..count).map { read()!! }

        fun readUntil(type: Int): List<Frame> {
            val frames = mutableListOf<Frame>()
            while (true) {
                val frame = read()!!
                frames.add(frame)
                if (frame.type == type) return frames
            }
        }

        fun close() {
            try {
                socket.close()
            } catch (e: IOException) {
                // Already closed.
            }
        }
    }

    private fun fieldsOf(payload: ByteArray): Map<Int, Any> {
        val reader = ProtoReader(payload)
        val found = mutableMapOf<Int, Any>()
        while (reader.nextField()) {
            found[reader.fieldNumber] = when (reader.wireType) {
                Wire.VARINT -> reader.uint32()
                Wire.LENGTH -> reader.string(1024)
                Wire.FIXED32 -> reader.fixed32()
                else -> {
                    reader.skip()
                    "skipped"
                }
            }
        }
        return found
    }

    private fun hello(server: EsphomeServer): Client {
        val client = Client(server.port)
        client.send(HelloRequest("test", 1, 10))
        assertEquals(MessageIds.HELLO_RESPONSE, client.read()!!.type)
        return client
    }

    private fun listed(server: EsphomeServer): Pair<Client, List<Frame>> {
        val client = hello(server)
        client.send(ListEntitiesRequest)
        return client to client.readUntil(MessageIds.LIST_ENTITIES_DONE_RESPONSE)
    }

    /** Lists and subscribes, and returns the first states: ten of the home, one select and two switches. */
    private fun subscribed(server: EsphomeServer): Pair<Client, List<Frame>> {
        val (client, _) = listed(server)
        client.send(SubscribeStatesRequest)
        return client to client.readFrames(13)
    }

    private fun pingAnswered(client: Client): List<Frame> {
        client.send(PingRequest)
        return client.readUntil(MessageIds.PING_RESPONSE)
    }

    private fun key(id: String) = EntityKeys.forObjectId(id)

    @Test
    fun `the list has the camera entities after the thirteen, and the services after them`() {
        val (_, frames) = listed(server())
        assertEquals(19, frames.size)
        val counts = frames.dropLast(1).groupingBy { it.type }.eachCount()
        assertEquals(mapOf(61 to 3, 17 to 4, 52 to 3, 49 to 1, 18 to 2, 12 to 3, 41 to 2), counts)
        assertEquals(key("show_camera"), fieldsOf(frames[13].payload)[2])
        assertEquals(key("camera_id1"), fieldsOf(frames[14].payload)[2])
        assertEquals(key("camera_id2"), fieldsOf(frames[15].payload)[2])
        assertEquals(listOf(41, 41), frames.subList(16, 18).map { it.type })
    }

    @Test
    fun `a subscription gets the camera states`() {
        val (_, states) = subscribed(server())
        val select = states.first { it.type == 53 && fieldsOf(it.payload)[1] == key("show_camera") }
        assertEquals(mapOf<Int, Any>(1 to key("show_camera"), 3 to 1), fieldsOf(select.payload))
        val hall = states.first { it.type == 26 && fieldsOf(it.payload)[1] == key("camera_id1") }
        assertEquals(1, fieldsOf(hall.payload)[2])
        val door = states.first { it.type == 26 && fieldsOf(it.payload)[1] == key("camera_id2") }
        assertNull(fieldsOf(door.payload)[2])
    }

    @Test
    fun `a switch command changes the camera and the new state comes back`() {
        val (client, _) = subscribed(server())
        client.send(SwitchCommandRequest(key("camera_id2"), true))
        val frame = client.read()!!
        assertEquals(26, frame.type)
        assertEquals(mapOf<Int, Any>(1 to key("camera_id2"), 2 to 1), fieldsOf(frame.payload))
        assertEquals(listOf("camera:id2:true"), backend.cameraCalls.toList())
    }

    @Test
    fun `the select plays a camera and the states that follow come back`() {
        val (client, _) = subscribed(server())
        client.send(SelectCommandRequest(key("show_camera"), "DOOR"))
        val frames = pingAnswered(client)
        assertEquals(listOf("show:DOOR"), backend.cameraCalls.toList())
        val select = frames.first { it.type == 53 }
        assertEquals(mapOf<Int, Any>(1 to key("show_camera"), 2 to "DOOR"), fieldsOf(select.payload))
        assertTrue(frames.any { it.type == 27 && fieldsOf(it.payload)[2] == "DOOR" })
    }

    @Test
    fun `a subscribed client is closed when a camera is added`() {
        val (client, _) = subscribed(server())
        backend.cameraList = backend.cameraList + CameraInfo("id3", "Garage", "GARAGE", true)
        assertNull(client.read())
    }

    @Test
    fun `a subscribed client is closed when a camera is renamed or removed`() {
        val (renamed, _) = subscribed(server())
        backend.cameraList = backend.cameraList.map { if (it.id == "id1") it.copy(name = "Lobby") else it }
        assertNull(renamed.read())
        val (removed, _) = subscribed(server())
        backend.cameraList = backend.cameraList.drop(1)
        assertNull(removed.read())
    }

    @Test
    fun `a subscribed client stays connected while the list is the same, even when a camera is switched`() {
        val (client, _) = subscribed(server())
        backend.setCameraEnabled("id2", true)
        val frame = client.read()!!
        assertEquals(26, frame.type)
        Thread.sleep(300)
        assertEquals(1, pingAnswered(client).size)
    }

    @Test
    fun `a client that listed but did not subscribe is not closed when the list changes`() {
        val (client, _) = listed(server())
        backend.cameraList = backend.cameraList + CameraInfo("id3", "Garage", "GARAGE", true)
        Thread.sleep(300)
        assertEquals(1, pingAnswered(client).size)
    }

    @Test
    fun `a client that connects again gets the new list`() {
        val server = server()
        val (client, _) = subscribed(server)
        backend.cameraList = backend.cameraList + CameraInfo("id3", "Garage", "GARAGE", true)
        assertNull(client.read())
        val (_, frames) = listed(server)
        // 13 entities, the select and 3 switches, 2 services, and done.
        assertEquals(20, frames.size)
    }
}
