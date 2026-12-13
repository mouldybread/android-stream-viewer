package com.tpn.streamviewer.esphome.noise

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The vector was made with an independent implementation of the same pattern in Python (the
 * `cryptography` package for X25519, ChaCha20-Poly1305, HMAC and SHA-256), with fixed ephemeral
 * keys. It shows that the two implementations agree; it does not show that ESPHome agrees with
 * either, which only the interop test with the real client does.
 */
class NoiseHandshakeTest {
    private val psk = hex("000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f")
    private val prologue = hex("4e6f697365415049496e69740000")
    private val initiatorKey = ByteArray(32) { 0x11 }
    private val responderKey = ByteArray(32) { 0x22 }
    private val m1 = hex(
        "7b4e909bbe7ffe44c465a220037d608ee35897d31ef972f07f74892cb0f73f13d1bc1a38b6793685dc7e2ffdf8ea0933"
    )
    private val m2 = hex(
        "0faa684ed28867b97f4a6a2dee5df8ce974e76b7018e3f22a1c4cf2678570f207336b95933b321b1ae86673f689f5c9f"
    )
    private val i0 = hex("6048e4b822f45aa9e70ddc431cc573e5575f6d0b46")
    private val i1 = hex("7bee947ca9b1650da49df13cb9958e2a")
    private val r0 = hex("ae254998e39c7de58e1497a3dfe006efd839b80408")

    @Test
    fun `the prologue of an empty client hello is the text and two zero bytes`() {
        assertArrayEquals(prologue, NoiseFrames.prologue(ByteArray(0)))
        assertArrayEquals(
            "NoiseAPIInit".toByteArray() + byteArrayOf(0, 3, 1, 2, 3),
            NoiseFrames.prologue(byteArrayOf(1, 2, 3))
        )
    }

    @Test
    fun `the responder gives the known answer`() {
        val responder = NoiseResponder(psk, prologue, responderKey.copyOf())
        responder.readMessage(m1)
        assertArrayEquals(m2, responder.writeMessage())
        val transport = responder.split()
        assertEquals("hello", String(transport.decrypt(i0)))
        assertEquals(0, transport.decrypt(i1).size)
        assertArrayEquals(r0, transport.encrypt("world".toByteArray()))
    }

    @Test
    fun `the test initiator gives the known answer`() {
        val initiator = NoiseInitiator(psk, prologue, initiatorKey.copyOf())
        assertArrayEquals(m1, initiator.writeMessage())
        val transport = initiator.readMessage(m2)
        assertArrayEquals(i0, transport.encrypt("hello".toByteArray()))
        assertArrayEquals(i1, transport.encrypt(ByteArray(0)))
        assertEquals("world", String(transport.decrypt(r0)))
    }

    @Test
    fun `two sides with random keys agree and talk both ways`() {
        val initiator = NoiseInitiator(psk, prologue)
        val responder = NoiseResponder(psk, prologue)
        responder.readMessage(initiator.writeMessage())
        val fromInitiator = initiator.readMessage(responder.writeMessage())
        val fromResponder = responder.split()
        for (i in 0 until 5) {
            val text = "message $i".toByteArray()
            assertArrayEquals(text, fromResponder.decrypt(fromInitiator.encrypt(text)))
            assertArrayEquals(text, fromInitiator.decrypt(fromResponder.encrypt(text)))
        }
    }

    @Test
    fun `a different key fails with the MAC failure text`() {
        val other = psk.copyOf().also { it[0] = 99 }
        val e = assertThrows(NoiseException::class.java) {
            NoiseResponder(other, prologue).readMessage(m1)
        }
        assertEquals(NoiseReject.MAC_FAILURE, e.rejectReason)
    }

    @Test
    fun `a different prologue fails`() {
        val e = assertThrows(NoiseException::class.java) {
            NoiseResponder(psk, NoiseFrames.prologue(byteArrayOf(1))).readMessage(m1)
        }
        assertEquals(NoiseReject.MAC_FAILURE, e.rejectReason)
    }

    @Test
    fun `a changed byte of the message fails`() {
        for (index in listOf(0, 31, 32, 47)) {
            val bad = m1.copyOf().also { it[index] = (it[index].toInt() xor 1).toByte() }
            assertThrows(NoiseException::class.java) { NoiseResponder(psk, prologue).readMessage(bad) }
        }
    }

    @Test
    fun `a message that is too short fails`() {
        val e = assertThrows(NoiseException::class.java) {
            NoiseResponder(psk, prologue).readMessage(m1.copyOf(47))
        }
        assertEquals(NoiseReject.BAD_LENGTH, e.rejectReason)
    }

    @Test
    fun `a point of low order is refused`() {
        val initiator = NoiseSymmetricForLowOrder.message(psk, prologue)
        val responder = NoiseResponder(psk, prologue, responderKey.copyOf())
        responder.readMessage(initiator)
        assertThrows(NoiseException::class.java) { responder.writeMessage() }
    }

    @Test
    fun `the steps must come in order and only once`() {
        val responder = NoiseResponder(psk, prologue, responderKey.copyOf())
        assertThrows(NoiseException::class.java) { responder.writeMessage() }
        val second = NoiseResponder(psk, prologue, responderKey.copyOf())
        second.readMessage(m1)
        assertThrows(NoiseException::class.java) { second.readMessage(m1) }
        val third = NoiseResponder(psk, prologue, responderKey.copyOf())
        assertThrows(NoiseException::class.java) { third.split() }
    }

    @Test
    fun `the all-zero key and a key of the wrong size are refused`() {
        assertThrows(IllegalArgumentException::class.java) { NoiseResponder(ByteArray(32), prologue) }
        assertThrows(IllegalArgumentException::class.java) { NoiseResponder(ByteArray(31) { 1 }, prologue) }
    }

    @Test
    fun `a transport frame cannot be replayed, reordered or altered`() {
        val initiator = NoiseInitiator(psk, prologue)
        val responder = NoiseResponder(psk, prologue)
        responder.readMessage(initiator.writeMessage())
        val sender = initiator.readMessage(responder.writeMessage())
        val receiver = responder.split()
        val first = sender.encrypt("one".toByteArray())
        val second = sender.encrypt("two".toByteArray())
        assertThrows(NoiseException::class.java) { receiver.decrypt(second) }
        assertEquals("one", String(receiver.decrypt(first)))
        assertThrows(NoiseException::class.java) { receiver.decrypt(first) }
        val tampered = sender.encrypt("three".toByteArray()).also { it[0] = (it[0].toInt() xor 1).toByte() }
        assertThrows(NoiseException::class.java) { receiver.decrypt(tampered) }
    }

    @Test
    fun `a frame too short to hold a tag fails`() {
        val transport = NoiseTransport(ByteArray(32) { 1 }, ByteArray(32) { 2 })
        assertThrows(NoiseException::class.java) { transport.decrypt(ByteArray(15)) }
    }

    @Test
    fun `frames have the indicator and a big-endian size`() {
        assertArrayEquals(byteArrayOf(1, 0, 3, 7, 8, 9), NoiseFrames.frame(byteArrayOf(7, 8, 9)))
        val big = NoiseFrames.frame(ByteArray(300))
        assertEquals(1, big[0].toInt())
        assertEquals(1, big[1].toInt())
        assertEquals(44, big[2].toInt())
    }

    @Test
    fun `the reject frame is a status byte of 1 and the text`() {
        val frame = NoiseFrames.rejectFrame(NoiseReject.MAC_FAILURE)
        assertEquals(1, frame[0].toInt())
        assertEquals(22, frame[2].toInt())
        assertEquals(1, frame[3].toInt())
        assertEquals(NoiseReject.MAC_FAILURE, String(frame, 4, frame.size - 4, Charsets.US_ASCII))
    }

    @Test
    fun `the server hello is the protocol, the name and the lower-case MAC, each ended by a zero`() {
        val hello = NoiseFrames.serverHello("sv-test", "02:AB:00:00:00:0F")
        assertArrayEquals(byteArrayOf(1) + "sv-test".toByteArray() + byteArrayOf(0) +
            "02ab0000000f".toByteArray() + byteArrayOf(0), hello)
    }

    @Test
    fun `the frame reader refuses a bad indicator and a frame over the limit before reading it`() {
        val bad = NoiseFrameReader(java.io.ByteArrayInputStream(byteArrayOf(0, 0, 0)))
        assertEquals(NoiseReject.BAD_INDICATOR, assertThrows(NoiseException::class.java) { bad.read(10, null) }.rejectReason)
        val big = NoiseFrameReader(java.io.ByteArrayInputStream(byteArrayOf(1, 0, 11)))
        assertEquals("x", assertThrows(NoiseException::class.java) { big.read(10, "x") }.rejectReason)
        val ok = NoiseFrameReader(java.io.ByteArrayInputStream(byteArrayOf(1, 0, 2, 5, 6, 1, 0, 0)))
        assertArrayEquals(byteArrayOf(5, 6), ok.read(10, null))
        assertEquals(0, ok.read(10, null)!!.size)
        assertEquals(null, ok.read(10, null))
        assertNotNull(ok)
        assertTrue(true)
    }
}

/** Builds a first message whose ephemeral key is the point of order one (all zeros), for the low-order test. */
internal object NoiseSymmetricForLowOrder {
    fun message(psk: ByteArray, prologue: ByteArray): ByteArray {
        val sym = NoiseSymmetric(NoiseResponder.PROTOCOL_NAME)
        sym.mixHash(prologue)
        sym.mixKeyAndHash(psk)
        val zeroPoint = ByteArray(32)
        sym.mixHash(zeroPoint)
        sym.mixKey(zeroPoint)
        return zeroPoint + sym.encryptAndHash(ByteArray(0))
    }
}
