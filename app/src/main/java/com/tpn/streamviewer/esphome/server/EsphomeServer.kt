package com.tpn.streamviewer.esphome.server

import com.tpn.streamviewer.esphome.DeviceIdentity
import com.tpn.streamviewer.esphome.protocol.DeviceCapabilitiesRequest
import com.tpn.streamviewer.esphome.protocol.DeviceCapabilitiesResponse
import com.tpn.streamviewer.esphome.protocol.DeviceInfoRequest
import com.tpn.streamviewer.esphome.protocol.DeviceInfoResponse
import com.tpn.streamviewer.esphome.protocol.DisconnectRequest
import com.tpn.streamviewer.esphome.protocol.DisconnectResponse
import com.tpn.streamviewer.esphome.protocol.HelloRequest
import com.tpn.streamviewer.esphome.protocol.HelloResponse
import com.tpn.streamviewer.esphome.protocol.ListEntitiesDoneResponse
import com.tpn.streamviewer.esphome.protocol.ListEntitiesRequest
import com.tpn.streamviewer.esphome.protocol.Message
import com.tpn.streamviewer.esphome.protocol.MessageDecoder
import com.tpn.streamviewer.esphome.protocol.PingRequest
import com.tpn.streamviewer.esphome.protocol.PingResponse
import com.tpn.streamviewer.esphome.protocol.PlainFrameReader
import com.tpn.streamviewer.esphome.protocol.PlainFrames
import com.tpn.streamviewer.esphome.protocol.ProtocolException
import com.tpn.streamviewer.supervisor.ManagedServer
import java.io.Closeable
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap

/**
 * The plaintext ESPHome native API server (CP2 of #42). It has no Android types.
 *
 * A client must open with a hello. After that it can ask for the device info and the capabilities,
 * ping, ask for the entity list (empty until CP3) and subscribe to states, and it can disconnect.
 * Anything else it sends, with an id this server does not know, is ignored, as ESPHome does.
 *
 * A client is closed, without telling it why, when it: sends anything but a hello first, sends a
 * second hello, sends a frame that is not valid or too large, goes silent for longer than the
 * limits allow, or arrives when [Limits.maxClients] are already connected. The timeouts are per
 * read, so a client that sends one byte at a time can hold a slot; with a few slots and a local
 * network that is accepted.
 *
 * It is a [ManagedServer], so the service restarts it with the supervisor that restarts the web
 * server: [isAlive] turns false if the listener dies, and [start] throws when the port is busy.
 */
class EsphomeServer private constructor(
    private val serverSocket: ServerSocket,
    private val identity: DeviceIdentity,
    private val limits: Limits,
    private val log: (String) -> Unit
) : ManagedServer {

    data class Limits(
        val maxClients: Int = 4,
        /** Time allowed for each read until the hello has arrived. */
        val handshakeTimeoutMs: Int = 30_000,
        /** Time a client may be silent after the hello. Home Assistant pings every 20 seconds. */
        val idleTimeoutMs: Int = 120_000
    )

    val port: Int get() = serverSocket.localPort

    private val clients: MutableSet<Socket> = ConcurrentHashMap.newKeySet()

    @Volatile
    private var stopped = false

    private val acceptThread = Thread({ acceptLoop() }, "esphome-accept").apply { isDaemon = true }

    override val isAlive: Boolean
        get() = !stopped && !serverSocket.isClosed && acceptThread.isAlive

    override fun stop() {
        stopped = true
        closeQuietly(serverSocket)
        for (socket in clients.toList()) closeQuietly(socket)
        try {
            acceptThread.join(1000)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun acceptLoop() {
        while (!stopped) {
            val socket = try {
                serverSocket.accept()
            } catch (e: IOException) {
                if (!stopped) log("The listener failed: ${e.javaClass.simpleName}")
                return
            }
            if (clients.size >= limits.maxClients) {
                closeQuietly(socket)
                log("A client was refused: too many are connected")
                continue
            }
            clients.add(socket)
            try {
                Thread({ serve(socket) }, "esphome-client").apply { isDaemon = true }.start()
            } catch (e: Throwable) {
                clients.remove(socket)
                closeQuietly(socket)
                log("A client was refused: no thread could be started")
            }
        }
    }

    private fun serve(socket: Socket) {
        try {
            socket.tcpNoDelay = true
            socket.soTimeout = limits.handshakeTimeoutMs
            val input = PlainFrameReader(socket.getInputStream())
            val out = socket.getOutputStream()
            val info = DeviceInfoResponse(
                name = identity.name,
                macAddress = identity.macAddress,
                esphomeVersion = identity.esphomeVersion,
                model = identity.model,
                manufacturer = identity.manufacturer,
                friendlyName = identity.friendlyName
            )
            var ready = false
            while (true) {
                val frame = input.read() ?: break
                val message = MessageDecoder.decode(frame.type, frame.payload)
                if (!ready) {
                    if (message !is HelloRequest) {
                        log("A client was closed: it did not start with a hello")
                        break
                    }
                    send(out, HelloResponse(identity.name, identity.esphomeVersion))
                    ready = true
                    socket.soTimeout = limits.idleTimeoutMs
                    continue
                }
                if (!handle(message, out, info)) break
            }
        } catch (e: ProtocolException) {
            log("A client was closed: it sent data that is not valid")
        } catch (e: SocketTimeoutException) {
            log("A client was closed: it was silent for too long")
        } catch (e: IOException) {
            // The client went away, or the server is stopping.
        } catch (e: RuntimeException) {
            log("A client was closed after an error: ${e.javaClass.simpleName}")
        } finally {
            clients.remove(socket)
            closeQuietly(socket)
        }
    }

    /** Answers one message. Returns false when the connection should end. */
    private fun handle(message: Message, out: OutputStream, info: DeviceInfoResponse): Boolean {
        when (message) {
            is HelloRequest -> return false
            is PingRequest -> send(out, PingResponse)
            is DeviceInfoRequest -> send(out, info)
            is DeviceCapabilitiesRequest -> send(out, DeviceCapabilitiesResponse)
            is ListEntitiesRequest -> send(out, ListEntitiesDoneResponse)
            is DisconnectRequest -> {
                send(out, DisconnectResponse)
                return false
            }
            is DisconnectResponse -> return false
            else -> {
                // A ping answer, a subscription to states, or an id this server does not know.
            }
        }
        return true
    }

    private fun send(out: OutputStream, message: Message) {
        val frame = PlainFrames.encode(message.type, message.encode())
        synchronized(out) {
            out.write(frame)
            out.flush()
        }
    }

    private fun closeQuietly(closeable: Closeable) {
        try {
            closeable.close()
        } catch (e: IOException) {
            // Nothing more can be done with it.
        }
    }

    companion object {
        /**
         * Binds the port and starts accepting. Port 0 picks a free port (see [port]). Throws an
         * IOException when the port is busy, which the supervisor treats as a failed start.
         */
        fun start(
            identity: DeviceIdentity,
            port: Int,
            limits: Limits = Limits(),
            log: (String) -> Unit = {}
        ): EsphomeServer {
            val socket = ServerSocket()
            try {
                socket.reuseAddress = true
                socket.bind(InetSocketAddress(port))
            } catch (e: IOException) {
                socket.close()
                throw e
            }
            val server = EsphomeServer(socket, identity, limits, log)
            server.acceptThread.start()
            return server
        }
    }
}
