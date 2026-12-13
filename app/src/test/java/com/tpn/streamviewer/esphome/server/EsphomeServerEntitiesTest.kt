package com.tpn.streamviewer.esphome.server

import com.tpn.streamviewer.esphome.DeviceIdentity
import com.tpn.streamviewer.esphome.entities.EntityKeys
import com.tpn.streamviewer.esphome.entities.FakeHomeBackend
import com.tpn.streamviewer.esphome.protocol.ButtonCommandRequest
import com.tpn.streamviewer.esphome.protocol.Frame
import com.tpn.streamviewer.esphome.protocol.HelloRequest
import com.tpn.streamviewer.esphome.protocol.ListEntitiesRequest
import com.tpn.streamviewer.esphome.protocol.Message
import com.tpn.streamviewer.esphome.protocol.MessageIds
import com.tpn.streamviewer.esphome.protocol.NumberCommandRequest
import com.tpn.streamviewer.esphome.protocol.PingRequest
import com.tpn.streamviewer.esphome.protocol.PlainFrameReader
import com.tpn.streamviewer.esphome.protocol.PlainFrames
import com.tpn.streamviewer.esphome.protocol.ProtoReader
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

/** The entity list, the states and the commands, over real sockets on the loopback interface. */
class EsphomeServerEntitiesTest {
    private val identity = DeviceIdentity(name = "sv-test", macAddress = "02:00:00:00:00:01")
    private val backend = FakeHomeBackend()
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

        fun send(message: Message) = sendRaw(PlainFrames.encode(message.type, message.encode()))

        fun sendRaw(bytes: ByteArray) {
            socket.getOutputStream().write(bytes)
            socket.getOutputStream().flush()
        }

        fun read(): Frame? = try {
            reader.read()
        } catch (e: java.net.SocketException) {
            null
        }

        fun readFrames(count: Int): List<Frame> = (1..count).map { read()!! }

        /** Reads frames until one of [type] arrives, and returns every frame read, that one last. */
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

    /** Lists the entities and subscribes, and returns the first states (ten entities have one). */
    private fun subscribed(server: EsphomeServer): Pair<Client, List<Frame>> {
        val client = hello(server)
        client.send(ListEntitiesRequest)
        client.readUntil(MessageIds.LIST_ENTITIES_DONE_RESPONSE)
        client.send(SubscribeStatesRequest)
        return client to client.readFrames(10)
    }

    private fun pingAnswered(client: Client): List<Frame> {
        client.send(PingRequest)
        return client.readUntil(MessageIds.PING_RESPONSE)
    }

    private fun key(id: String) = EntityKeys.forObjectId(id)

    @Test
    fun `the entity list has the thirteen entities, the two services and then done`() {
        val client = hello(server())
        client.send(ListEntitiesRequest)
        val frames = client.readUntil(MessageIds.LIST_ENTITIES_DONE_RESPONSE)
        assertEquals(16, frames.size)
        val counts = frames.dropLast(1).groupingBy { it.type }.eachCount()
        assertEquals(mapOf(61 to 3, 17 to 2, 52 to 2, 49 to 1, 18 to 2, 12 to 3, 41 to 2), counts)
        val keys = frames.dropLast(1).filter { it.type != 41 }.map { fieldsOf(it.payload)[2] }
        assertEquals(13, keys.toSet().size)
        assertTrue(keys.contains(key("stop")))
    }

    @Test
    fun `a subscription gets every state once, and then nothing while nothing changes`() {
        val (client, states) = subscribed(server())
        assertEquals(setOf(21, 26, 27, 50, 53), states.map { it.type }.toSet())
        val burnIn = states.first { it.type == 26 && fieldsOf(it.payload)[1] == key("burn_in") }
        assertEquals(1, fieldsOf(burnIn.payload)[2])
        val lowPower = states.first { it.type == 26 && fieldsOf(it.payload)[1] == key("low_power") }
        assertNull(fieldsOf(lowPower.payload)[2])
        Thread.sleep(300)
        val frames = pingAnswered(client)
        assertEquals(1, frames.size)
    }

    @Test
    fun `a change is pushed to a subscribed client`() {
        val (client, _) = subscribed(server())
        backend.setLowPower(true)
        val frame = client.read()!!
        assertEquals(26, frame.type)
        assertEquals(mapOf<Int, Any>(1 to key("low_power"), 2 to 1), fieldsOf(frame.payload))
    }

    @Test
    fun `a client that has not subscribed gets no states`() {
        val client = hello(server())
        client.send(ListEntitiesRequest)
        client.readUntil(MessageIds.LIST_ENTITIES_DONE_RESPONSE)
        backend.setLowPower(true)
        Thread.sleep(300)
        assertEquals(1, pingAnswered(client).size)
    }

    @Test
    fun `a switch command is run and the new state comes back`() {
        val (client, _) = subscribed(server())
        client.send(SwitchCommandRequest(key("low_power"), true))
        val frame = client.read()!!
        assertEquals(26, frame.type)
        assertEquals(mapOf<Int, Any>(1 to key("low_power"), 2 to 1), fieldsOf(frame.payload))
        assertEquals(listOf("lowPower:true"), backend.calls.toList())
    }

    @Test
    fun `a button command is run`() {
        val (client, _) = subscribed(server())
        client.send(ButtonCommandRequest(key("stop")))
        pingAnswered(client)
        assertEquals(listOf("stop"), backend.calls.toList())
    }

    @Test
    fun `a command for an unknown key or with a value out of range is ignored`() {
        val (client, _) = subscribed(server())
        client.send(SwitchCommandRequest(12345, true))
        client.send(NumberCommandRequest(key("tour_interval"), 4f))
        client.send(ButtonCommandRequest(key("burn_in")))
        pingAnswered(client)
        assertTrue(backend.calls.isEmpty())
    }

    @Test
    fun `a command before the entities were listed is ignored`() {
        val client = hello(server())
        client.send(ButtonCommandRequest(key("stop")))
        pingAnswered(client)
        assertTrue(backend.calls.isEmpty())
    }

    @Test
    fun `a command with a payload that is not valid closes the connection`() {
        val (client, _) = subscribed(server())
        client.sendRaw(PlainFrames.encode(33, byteArrayOf(0x08, 0x01)))
        assertNull(client.read())
    }

    @Test
    fun `a command before the hello closes the connection`() {
        val client = Client(server().port)
        client.send(ButtonCommandRequest(key("stop")))
        assertNull(client.read())
        assertTrue(backend.calls.isEmpty())
    }

    @Test
    fun `two clients each get the changes`() {
        val server = server()
        val (a, _) = subscribed(server)
        val (b, _) = subscribed(server)
        backend.setBurnIn(false)
        for (client in listOf(a, b)) {
            val frame = client.read()!!
            assertEquals(26, frame.type)
            assertEquals(mapOf<Int, Any>(1 to key("burn_in")), fieldsOf(frame.payload))
        }
    }
}
