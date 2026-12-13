package com.tpn.streamviewer.esphome.server

import com.tpn.streamviewer.esphome.noise.NoiseException
import com.tpn.streamviewer.esphome.noise.NoiseFrameReader
import com.tpn.streamviewer.esphome.noise.NoiseFrames
import com.tpn.streamviewer.esphome.noise.NoiseTransport
import com.tpn.streamviewer.esphome.protocol.Frame
import com.tpn.streamviewer.esphome.protocol.PlainFrameReader
import com.tpn.streamviewer.esphome.protocol.PlainFrames
import java.io.InputStream
import java.io.OutputStream

/** Reads and writes whole messages of one connection, in plaintext or encrypted. */
internal interface FrameChannel {
    /** The next message, or null when the client ended the connection between two messages. */
    fun read(): Frame?

    fun write(type: Int, payload: ByteArray)
}

internal class PlainChannel(input: InputStream, private val out: OutputStream) : FrameChannel {
    private val reader = PlainFrameReader(input)

    override fun read(): Frame? = reader.read()

    override fun write(type: Int, payload: ByteArray) {
        val frame = PlainFrames.encode(type, payload)
        synchronized(out) {
            out.write(frame)
            out.flush()
        }
    }
}

/**
 * An encrypted connection after the handshake. A message is a 16-bit type and a 16-bit size (both
 * big-endian, not varints) and the payload, encrypted as one frame. The message is encrypted and
 * written under one lock, so the counter and the order on the wire agree.
 */
internal class NoiseChannel(
    private val reader: NoiseFrameReader,
    private val out: OutputStream,
    private val transport: NoiseTransport
) : FrameChannel {

    override fun read(): Frame? {
        val encrypted = reader.read(NoiseFrames.MAX_DATA_PAYLOAD, null) ?: return null
        val plain = transport.decrypt(encrypted)
        if (plain.size < 4) throw NoiseException("A message is too short")
        val type = ((plain[0].toInt() and 0xFF) shl 8) or (plain[1].toInt() and 0xFF)
        val size = ((plain[2].toInt() and 0xFF) shl 8) or (plain[3].toInt() and 0xFF)
        if (size > plain.size - 4) throw NoiseException("A message is longer than its frame")
        return Frame(type, plain.copyOfRange(4, 4 + size))
    }

    override fun write(type: Int, payload: ByteArray) {
        require(type in 0..0xFFFF) { "Bad message type $type" }
        require(payload.size + 4 + MAC_SIZE <= NoiseFrames.MAX_DATA_PAYLOAD) {
            "Payload of ${payload.size} bytes is over the limit"
        }
        val plain = ByteArray(4 + payload.size)
        plain[0] = (type ushr 8).toByte()
        plain[1] = type.toByte()
        plain[2] = (payload.size ushr 8).toByte()
        plain[3] = payload.size.toByte()
        payload.copyInto(plain, 4)
        synchronized(out) {
            out.write(NoiseFrames.frame(transport.encrypt(plain)))
            out.flush()
        }
    }

    private companion object {
        const val MAC_SIZE = 16
    }
}
