package com.tpn.streamviewer.esphome.server

import com.tpn.streamviewer.esphome.DeviceIdentity
import com.tpn.streamviewer.esphome.entities.FakeHomeBackend
import com.tpn.streamviewer.esphome.entities.HomeBackend
import com.tpn.streamviewer.esphome.noise.NoiseFrames
import com.tpn.streamviewer.esphome.noise.NoiseReject
import com.tpn.streamviewer.esphome.noise.NoiseTestClient
import com.tpn.streamviewer.esphome.protocol.HelloRequest
import com.tpn.streamviewer.esphome.protocol.ListEntitiesRequest
import com.tpn.streamviewer.esphome.protocol.MessageIds
import com.tpn.streamviewer.esphome.protocol.PingRequest
import com.tpn.streamviewer.esphome.protocol.PlainFrameReader
import com.tpn.streamviewer.esphome.protocol.PlainFrames
import java.io.Closeable
import java.net.Socket
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The encrypted API and the refusal of plaintext, over real sockets on the loopback interface. */
class EsphomeServerNoiseTest {
    private val identity = DeviceIdentity(name = "sv-test", macAddress = "02:00:00:00:00:01")
    private val key = ByteArray(32) { (it + 1).toByte() }
    private val servers = mutableListOf<EsphomeServer>()
    private val closeables = mutableListOf<Closeable>()

    @After
    fun cleanUp() {
        closeables.forEach { it.close() }
        servers.forEach { it.stop() }
    }

    private fun server(
        allowPlaintext: Boolean = false,
        backend: HomeBackend? = null,
        provider: (() -> ByteArray?)? = { key.copyOf() }
    ): EsphomeServer =
        EsphomeServer.start(
            identity,
            0,
            EsphomeServer.Limits(pushIntervalMs = 50L, allowPlaintext = allowPlaintext),
            backend,
            provider
        ) { }.also { servers.add(it) }

    private fun client(server: EsphomeServer, withKey: ByteArray = key, hello: ByteArray = ByteArray(0)) =
        NoiseTestClient(server.port, withKey, hello).also { closeables.add(it) }

    private fun rawSocket(server: EsphomeServer): Socket =
        Socket("127.0.0.1", server.port).apply { soTimeout = 5000 }.also { closeables.add(it) }

    @Test
    fun `an encrypted client says hello and pings`() {
        val client = client(server())
        assertTrue(client.handshake())
        client.send(HelloRequest("test", 1, 10))
        assertEquals(MessageIds.HELLO_RESPONSE, client.read()!!.type)
        client.send(PingRequest)
        assertEquals(MessageIds.PING_RESPONSE, client.read()!!.type)
    }

    @Test
    fun `the server hello carries the name and the lower-case MAC address`() {
        val client = client(server())
        assertTrue(client.handshake())
        assertArrayEquals(NoiseFrames.serverHello("sv-test", "02:00:00:00:00:01"), client.serverHello)
        assertArrayEquals(
            byteArrayOf(1) + "sv-test".toByteArray() + byteArrayOf(0) + "020000000001".toByteArray() + byteArrayOf(0),
            client.serverHello
        )
    }

    @Test
    fun `the handshake works with a client hello that is not empty`() {
        val client = client(server(), hello = byteArrayOf(1, 2, 3, 4))
        assertTrue(client.handshake())
        client.send(HelloRequest("test", 1, 10))
        assertEquals(MessageIds.HELLO_RESPONSE, client.read()!!.type)
    }

    @Test
    fun `a wrong key gets the MAC failure reject and is closed`() {
        val client = client(server(), withKey = key.copyOf().also { it[0] = 99 })
        assertFalse(client.handshake())
        assertEquals(NoiseReject.MAC_FAILURE, client.rejectReason)
        assertTrue(client.isClosedByServer())
    }

    @Test
    fun `plaintext is refused with the reject frame when it is not allowed`() {
        val socket = rawSocket(server(allowPlaintext = false))
        socket.getOutputStream().write(PlainFrames.encode(1, HelloRequest("test", 1, 10).encode()))
        socket.getOutputStream().flush()
        assertArrayEquals(NoiseFrames.rejectFrame(NoiseReject.BAD_INDICATOR), socket.getInputStream().readBytes())
    }

    @Test
    fun `an encrypted client still works on a server that refuses plaintext`() {
        val server = server(allowPlaintext = false)
        val refused = rawSocket(server)
        refused.getOutputStream().write(PlainFrames.encode(1, HelloRequest("test", 1, 10).encode()))
        refused.getOutputStream().flush()
        assertEquals(22, refused.getInputStream().readBytes().size)
        val client = client(server)
        assertTrue(client.handshake())
        client.send(PingRequest)
        assertEquals(MessageIds.PING_RESPONSE, client.read()!!.type)
    }

    @Test
    fun `plaintext and encrypted clients are both served when plaintext is allowed`() {
        val server = server(allowPlaintext = true)
        val plain = rawSocket(server)
        plain.getOutputStream().write(PlainFrames.encode(1, HelloRequest("test", 1, 10).encode()))
        plain.getOutputStream().flush()
        assertEquals(MessageIds.HELLO_RESPONSE, PlainFrameReader(plain.getInputStream()).read()!!.type)
        val encrypted = client(server)
        assertTrue(encrypted.handshake())
        encrypted.send(HelloRequest("test", 1, 10))
        assertEquals(MessageIds.HELLO_RESPONSE, encrypted.read()!!.type)
    }

    @Test
    fun `a byte that starts neither kind of frame is closed without an answer`() {
        val socket = rawSocket(server(allowPlaintext = true))
        socket.getOutputStream().write(byteArrayOf(0x47, 0x45, 0x54))
        socket.getOutputStream().flush()
        assertEquals(0, socket.getInputStream().readBytes().size)
    }

    @Test
    fun `a client hello over 128 bytes gets the packet length reject`() {
        val socket = rawSocket(server())
        socket.getOutputStream().write(NoiseFrames.frame(ByteArray(129)))
        socket.getOutputStream().flush()
        assertArrayEquals(NoiseFrames.rejectFrame(NoiseReject.BAD_LENGTH), socket.getInputStream().readBytes())
    }

    @Test
    fun `an empty handshake message gets its reject`() {
        val client = client(server())
        client.sendRaw(NoiseFrames.frame(ByteArray(0)))
        client.reader.read(1024, null)
        client.sendRaw(NoiseFrames.frame(ByteArray(0)))
        val reject = client.reader.read(1024, null)!!
        assertEquals(1, reject[0].toInt())
        assertEquals(NoiseReject.EMPTY, String(reject, 1, reject.size - 1, Charsets.US_ASCII))
    }

    @Test
    fun `a handshake message with a status byte other than zero gets its reject`() {
        val client = client(server())
        client.sendRaw(NoiseFrames.frame(ByteArray(0)))
        client.reader.read(1024, null)
        client.sendRaw(NoiseFrames.frame(byteArrayOf(1, 2, 3)))
        val reject = client.reader.read(1024, null)!!
        assertEquals(NoiseReject.BAD_STATUS, String(reject, 1, reject.size - 1, Charsets.US_ASCII))
    }

    @Test
    fun `a frame with the wrong indicator in the handshake gets the bad indicator reject`() {
        val client = client(server())
        client.sendRaw(NoiseFrames.frame(ByteArray(0)))
        client.reader.read(1024, null)
        client.sendRaw(byteArrayOf(2, 0, 1, 0))
        val reject = client.reader.read(1024, null)!!
        assertEquals(NoiseReject.BAD_INDICATOR, String(reject, 1, reject.size - 1, Charsets.US_ASCII))
    }

    @Test
    fun `a frame that fails to decrypt closes the connection`() {
        val client = client(server())
        assertTrue(client.handshake())
        client.sendRaw(NoiseFrames.frame(ByteArray(30) { 7 }))
        assertTrue(client.isClosedByServer())
    }

    @Test
    fun `a server with no key closes an encrypted client`() {
        val noKey = client(server(provider = null))
        assertFalse(noKey.handshake())
        val zeroKey = client(server(provider = { ByteArray(32) }))
        assertFalse(zeroKey.handshake())
        val shortKey = client(server(provider = { ByteArray(16) { 1 } }))
        assertFalse(shortKey.handshake())
    }

    @Test
    fun `disconnectClients closes every client and the server keeps listening`() {
        val server = server()
        val first = client(server)
        val second = client(server)
        assertTrue(first.handshake())
        assertTrue(second.handshake())
        server.disconnectClients()
        assertTrue(first.isClosedByServer())
        assertTrue(second.isClosedByServer())
        val third = client(server)
        assertTrue(third.handshake())
        third.send(PingRequest)
        assertEquals(MessageIds.PING_RESPONSE, third.read()!!.type)
    }

    @Test
    fun `the entity list is the same over encryption`() {
        val client = client(server(backend = FakeHomeBackend()))
        assertTrue(client.handshake())
        client.send(HelloRequest("test", 1, 10))
        assertEquals(MessageIds.HELLO_RESPONSE, client.read()!!.type)
        client.send(ListEntitiesRequest)
        var count = 0
        while (true) {
            val frame = client.read()!!
            count++
            if (frame.type == MessageIds.LIST_ENTITIES_DONE_RESPONSE) break
        }
        assertEquals(16, count)
    }

    @Test
    fun `a key changed by the provider takes effect for the next connection`() {
        var current = key.copyOf()
        val server = server(provider = { current.copyOf() })
        assertTrue(client(server).handshake())
        val old = current
        current = key.copyOf().also { it[5] = 77 }
        assertFalse(client(server, withKey = old).handshake())
        assertTrue(client(server, withKey = current).handshake())
        assertNull(null)
    }
}
