package com.tpn.streamviewer.esphome.noise

import com.tpn.streamviewer.esphome.protocol.Frame
import com.tpn.streamviewer.esphome.protocol.Message
import com.tpn.streamviewer.esphome.server.NoiseChannel
import java.io.Closeable
import java.io.IOException
import java.net.Socket

internal fun hex(text: String): ByteArray =
    ByteArray(text.length / 2) { text.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

/** The initiator side of the handshake, for tests: the client writes first, then reads. */
internal class NoiseInitiator(
    psk: ByteArray,
    prologue: ByteArray,
    private val ephemeralPrivate: ByteArray = NoiseResponder.randomKey()
) {
    private val pskBytes = psk.copyOf()
    private val sym = NoiseSymmetric(NoiseResponder.PROTOCOL_NAME)

    init {
        sym.mixHash(prologue)
    }

    fun writeMessage(): ByteArray {
        sym.mixKeyAndHash(pskBytes)
        val e = X25519.publicKey(ephemeralPrivate)
        sym.mixHash(e)
        sym.mixKey(e)
        return e + sym.encryptAndHash(ByteArray(0))
    }

    fun readMessage(message: ByteArray): NoiseTransport {
        val re = message.copyOfRange(0, X25519.KEY_SIZE)
        sym.mixHash(re)
        sym.mixKey(re)
        sym.mixKey(X25519.scalarMult(ephemeralPrivate, re))
        sym.decryptAndHash(message.copyOfRange(X25519.KEY_SIZE, message.size))
        val (initiatorToResponder, responderToInitiator) = sym.split()
        return NoiseTransport(sendKey = initiatorToResponder, receiveKey = responderToInitiator)
    }
}

/** A client of the encrypted API over a real socket, for server tests. */
internal class NoiseTestClient(
    port: Int,
    private val key: ByteArray,
    private val clientHello: ByteArray = ByteArray(0)
) : Closeable {
    val socket: Socket = Socket("127.0.0.1", port).apply { soTimeout = 5000 }
    val out = socket.getOutputStream()
    val reader = NoiseFrameReader(socket.getInputStream())
    var serverHello: ByteArray? = null
    var rejectReason: String? = null
    var channel: NoiseChannel? = null

    fun sendRaw(bytes: ByteArray) {
        out.write(bytes)
        out.flush()
    }

    /** Runs the handshake. Returns false when the server rejected it or closed the connection. */
    fun handshake(): Boolean {
        try {
            sendRaw(NoiseFrames.frame(clientHello))
            serverHello = reader.read(1024, null) ?: return false
            val initiator = NoiseInitiator(key, NoiseFrames.prologue(clientHello))
            sendRaw(NoiseFrames.frame(byteArrayOf(0) + initiator.writeMessage()))
            val reply = reader.read(1024, null) ?: return false
            if (reply[0].toInt() != 0) {
                rejectReason = String(reply, 1, reply.size - 1, Charsets.US_ASCII)
                return false
            }
            channel = NoiseChannel(reader, out, initiator.readMessage(reply.copyOfRange(1, reply.size)))
            return true
        } catch (e: IOException) {
            return false
        } catch (e: NoiseException) {
            return false
        }
    }

    fun send(message: Message) {
        channel!!.write(message.type, message.encode())
    }

    /** The next message, or null when the server closed the connection. */
    fun read(): Frame? = try {
        channel!!.read()
    } catch (e: IOException) {
        null
    } catch (e: NoiseException) {
        null
    }

    /** Whether the server has closed the connection (nothing more can be read). */
    fun isClosedByServer(): Boolean = try {
        reader.read(1024, null) == null
    } catch (e: IOException) {
        true
    } catch (e: NoiseException) {
        true
    }

    override fun close() {
        try {
            socket.close()
        } catch (e: IOException) {
            // Already closed.
        }
    }
}
