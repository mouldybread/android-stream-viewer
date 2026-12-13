package com.tpn.streamviewer.esphome.server

import com.tpn.streamviewer.esphome.DeviceIdentity
import com.tpn.streamviewer.esphome.entities.EntityKeys
import com.tpn.streamviewer.esphome.entities.FakeHomeBackend
import com.tpn.streamviewer.esphome.entities.HomeBackend
import com.tpn.streamviewer.esphome.protocol.ExecuteServiceArgument
import com.tpn.streamviewer.esphome.protocol.ExecuteServiceRequest
import com.tpn.streamviewer.esphome.protocol.Frame
import com.tpn.streamviewer.esphome.protocol.HelloRequest
import com.tpn.streamviewer.esphome.protocol.ListEntitiesRequest
import com.tpn.streamviewer.esphome.protocol.Message
import com.tpn.streamviewer.esphome.protocol.MessageIds
import com.tpn.streamviewer.esphome.protocol.PingRequest
import com.tpn.streamviewer.esphome.protocol.PlainFrameReader
import com.tpn.streamviewer.esphome.protocol.PlainFrames
import com.tpn.streamviewer.esphome.protocol.ProtoReader
import java.io.IOException
import java.net.Socket
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The service list and the service calls, over real sockets on the loopback interface. */
class EsphomeServerServicesTest {
    private val identity = DeviceIdentity(name = "sv-test", macAddress = "02:00:00:00:00:01")

    private class Recording(val fake: FakeHomeBackend = FakeHomeBackend()) : HomeBackend by fake {
        val plays = mutableListOf<Pair<String, String>>()

        override fun playStream(name: String, protocol: String) {
            plays.add(name to protocol)
        }
    }

    private val backend = Recording()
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

    private fun pingAnswered(client: Client) {
        client.send(PingRequest)
        client.readUntil(MessageIds.PING_RESPONSE)
    }

    private fun nameOf(payload: ByteArray): String {
        val reader = ProtoReader(payload)
        while (reader.nextField()) {
            if (reader.fieldNumber == 1) return reader.string(120)
            reader.skip()
        }
        return ""
    }

    private fun key(name: String) = EntityKeys.forObjectId(name)

    private fun text(value: String) = ExecuteServiceArgument(stringValue = value)

    @Test
    fun `the services are listed after the entities and before done`() {
        val (_, frames) = listed(server())
        assertEquals(14, frames.size)
        assertEquals(listOf(41, 41), frames.subList(11, 13).map { it.type })
        assertEquals(MessageIds.LIST_ENTITIES_DONE_RESPONSE, frames.last().type)
        assertEquals(
            listOf("play_stream", "start_tour"),
            frames.subList(11, 13).map { nameOf(it.payload) }
        )
    }

    @Test
    fun `play_stream plays the camera`() {
        val (client, _) = listed(server())
        client.send(ExecuteServiceRequest(key("play_stream"), listOf(text("HALL"), ExecuteServiceArgument())))
        pingAnswered(client)
        assertEquals(listOf("HALL" to "mse"), backend.plays)
    }

    @Test
    fun `start_tour runs with the interval setting for zero and with the seconds it is given`() {
        val (client, _) = listed(server())
        val tour = key("start_tour")
        client.send(ExecuteServiceRequest(tour, listOf(ExecuteServiceArgument())))
        client.send(ExecuteServiceRequest(tour, listOf(ExecuteServiceArgument(intValue = 30))))
        client.send(ExecuteServiceRequest(tour, listOf(ExecuteServiceArgument(intValue = 4))))
        pingAnswered(client)
        assertEquals(listOf("startTour:10", "startTour:30"), backend.fake.calls.toList())
    }

    @Test
    fun `a call before the services were listed is ignored`() {
        val client = hello(server())
        client.send(ExecuteServiceRequest(key("play_stream"), listOf(text("HALL"))))
        pingAnswered(client)
        assertTrue(backend.plays.isEmpty())
    }

    @Test
    fun `a call for a key that is not a service is ignored, and so is a refused call`() {
        val (client, _) = listed(server())
        client.send(ExecuteServiceRequest(12345, listOf(text("HALL"))))
        client.send(ExecuteServiceRequest(key("play_stream"), listOf(text(""))))
        pingAnswered(client)
        assertTrue(backend.plays.isEmpty())
    }

    @Test
    fun `a call whose payload is not valid closes the connection`() {
        val (client, _) = listed(server())
        client.sendRaw(PlainFrames.encode(42, ByteArray(18) { if (it % 2 == 0) 0x12 else 0x00 }))
        assertNull(client.read())
    }

    @Test
    fun `a call before the hello closes the connection`() {
        val client = Client(server().port)
        client.send(ExecuteServiceRequest(key("play_stream"), listOf(text("HALL"))))
        assertNull(client.read())
        assertTrue(backend.plays.isEmpty())
    }
}
