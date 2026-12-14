package com.tpn.streamviewer.esphome.server

import com.tpn.streamviewer.esphome.DeviceIdentity
import com.tpn.streamviewer.esphome.EsphomeLink
import com.tpn.streamviewer.esphome.entities.CameraEntities
import com.tpn.streamviewer.esphome.entities.Entity
import com.tpn.streamviewer.esphome.entities.HomeBackend
import com.tpn.streamviewer.esphome.entities.HomeEntities
import com.tpn.streamviewer.esphome.entities.HomeServices
import com.tpn.streamviewer.esphome.entities.UserService
import com.tpn.streamviewer.esphome.noise.NoiseException
import com.tpn.streamviewer.esphome.noise.NoiseFrameReader
import com.tpn.streamviewer.esphome.noise.NoiseFrames
import com.tpn.streamviewer.esphome.noise.NoiseReject
import com.tpn.streamviewer.esphome.noise.NoiseResponder
import com.tpn.streamviewer.esphome.protocol.DeviceCapabilitiesRequest
import com.tpn.streamviewer.esphome.protocol.DeviceCapabilitiesResponse
import com.tpn.streamviewer.esphome.protocol.DeviceInfoRequest
import com.tpn.streamviewer.esphome.protocol.DeviceInfoResponse
import com.tpn.streamviewer.esphome.protocol.DisconnectRequest
import com.tpn.streamviewer.esphome.protocol.DisconnectResponse
import com.tpn.streamviewer.esphome.protocol.EntityCommand
import com.tpn.streamviewer.esphome.protocol.EntityCommandDecoder
import com.tpn.streamviewer.esphome.protocol.ExecuteServiceRequest
import com.tpn.streamviewer.esphome.protocol.HelloRequest
import com.tpn.streamviewer.esphome.protocol.HelloResponse
import com.tpn.streamviewer.esphome.protocol.ListEntitiesDoneResponse
import com.tpn.streamviewer.esphome.protocol.ListEntitiesRequest
import com.tpn.streamviewer.esphome.protocol.Message
import com.tpn.streamviewer.esphome.protocol.MessageDecoder
import com.tpn.streamviewer.esphome.protocol.PingRequest
import com.tpn.streamviewer.esphome.protocol.PingResponse
import com.tpn.streamviewer.esphome.protocol.PlainFrames
import com.tpn.streamviewer.esphome.protocol.ProtocolException
import com.tpn.streamviewer.esphome.protocol.ServiceMessageDecoder
import com.tpn.streamviewer.esphome.protocol.SubscribeStatesRequest
import com.tpn.streamviewer.esphome.protocol.UnknownMessage
import com.tpn.streamviewer.supervisor.ManagedServer
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PushbackInputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * The ESPHome native API server (CP2 to CP6 of #42). It has no Android types.
 *
 * The first byte of a connection says how it talks: 0x00 is a plaintext frame and 0x01 an encrypted
 * one (Noise, with the key from [noiseKey]). Plaintext is served only when [Limits.allowPlaintext]
 * is true (debug builds and tests). Otherwise a plaintext client gets the reject frame ESPHome
 * sends for a bad indicator byte, which a client reports as "this device needs encryption", and is
 * closed. A client with the wrong key gets the "Handshake MAC failure" reject frame and is closed.
 * When there is no key, no client can use encryption.
 *
 * A client must open with a hello. After that it can ask for the device info and the capabilities,
 * ping, list the entities and services, subscribe to states, command an entity, call a service,
 * and disconnect. Anything else it sends, with an id this server does not know, is ignored, as
 * ESPHome does.
 *
 * With a [HomeBackend] the server lists the entities of [HomeEntities] and [CameraEntities] and
 * the services of [HomeServices], the services after the entities and before the end of the list.
 * A client that has subscribed gets every state at once, then only the states that changed,
 * checked every [Limits.pushIntervalMs] and right after one of its own commands or service calls.
 * Without a backend the list is empty.
 *
 * The protocol has no message for a changed entity list, so the server compares the list with the
 * one each subscribed client was given, at the same pace, and closes a client whose list no longer
 * matches (a camera was added, renamed or removed). The client connects again and lists the new
 * one. [disconnectClients] closes every client, for a change of the key.
 *
 * A client is closed, without telling it why (except as above), when it: sends anything but a hello
 * first, sends a second hello, sends a frame that is not valid or too large, sends a command or
 * service call whose payload is not valid, fails to decrypt a frame, goes silent for longer than
 * the limits allow, has a list that is out of date, or arrives when [Limits.maxClients] are already
 * connected. The timeouts are per read, so a client that sends one byte at a time can hold a slot;
 * with a few slots and a local network that is accepted. A command for a key that is not in the
 * client's entity list, or that the entity refuses, is ignored, and so is a service call for a key
 * that is not in the client's service list or that the service refuses. No answer is sent for a
 * service call: the services do not support a response.
 *
 * When the server ends a connection it shuts down its own side first and reads what the client
 * still sends for up to 200 ms before it closes, so that a reject frame is not lost to a reset.
 *
 * It is a [ManagedServer], so the service restarts it with the supervisor that restarts the web
 * server: [isAlive] turns false if the listener dies, and [start] throws when the port is busy.
 * It is also an [EsphomeLink], which is how the page shows the client count and disconnects the
 * clients when the key changes.
 */
class EsphomeServer private constructor(
    private val serverSocket: ServerSocket,
    private val identity: DeviceIdentity,
    private val limits: Limits,
    private val backend: HomeBackend?,
    private val noiseKey: (() -> ByteArray?)?,
    private val log: (String) -> Unit
) : ManagedServer, EsphomeLink {

    data class Limits(
        val maxClients: Int = 4,
        /** Time allowed for each read until the hello has arrived. */
        val handshakeTimeoutMs: Int = 30_000,
        /** Time a client may be silent after the hello. Home Assistant pings every 20 seconds. */
        val idleTimeoutMs: Int = 120_000,
        /** How often the states of subscribed clients are checked for changes. */
        val pushIntervalMs: Long = 1_000L,
        /** Whether a client may talk in plaintext. Release builds set this to false. */
        val allowPlaintext: Boolean = true
    )

    /** What the server remembers about one connected client. */
    private class Session(val socket: Socket) {
        /** How this client talks. Set once, before the first message is read. */
        @Volatile
        var channel: FrameChannel? = null

        @Volatile
        var subscribed = false

        /** The entities as this client last listed them. Guarded by the session. */
        var entities: List<Entity> = emptyList()

        /** The services as this client last listed them. Guarded by the session. */
        var services: List<UserService> = emptyList()

        /** A digest of the entity and service list this client was given. Guarded by the session. */
        var layout: ByteArray? = null

        /** The last state message sent for each key. Guarded by the session. */
        val lastSent = HashMap<Int, ByteArray>()
    }

    override val port: Int get() = serverSocket.localPort

    private val clients: MutableSet<Socket> = ConcurrentHashMap.newKeySet()
    private val sessions = ConcurrentHashMap<Socket, Session>()

    @Volatile
    private var stopped = false

    private val acceptThread = Thread({ acceptLoop() }, "esphome-accept").apply { isDaemon = true }
    private val publishThread = Thread({ publishLoop() }, "esphome-publish").apply { isDaemon = true }

    override val isAlive: Boolean
        get() = !stopped && !serverSocket.isClosed && acceptThread.isAlive

    /** The clients that have chosen how to talk (the first byte has been read). */
    override val clientCount: Int
        get() = sessions.values.count { it.channel != null }

    override fun stop() {
        stopped = true
        publishThread.interrupt()
        closeQuietly(serverSocket)
        for (socket in clientsSnapshot()) closeQuietly(socket)
        try {
            acceptThread.join(1000)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    /** Closes every connected client and keeps listening. Used when the key changes. */
    override fun disconnectClients() {
        for (socket in clientsSnapshot()) closeQuietly(socket)
    }

    /**
     * A copy of the connected clients. Not `clients.toList()`: for a collection of one, Kotlin reads
     * the size and then the first element, and a client thread that removes its socket in between
     * makes that throw NoSuchElementException. `ArrayList(clients)` copies with toArray(), which is
     * safe while the set changes.
     */
    private fun clientsSnapshot(): List<Socket> = ArrayList(clients)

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

    /** Checks the states of every subscribed client and sends what changed. */
    private fun publishLoop() {
        while (!stopped) {
            try {
                Thread.sleep(limits.pushIntervalMs)
            } catch (e: InterruptedException) {
                return
            }
            if (backend == null) continue
            for (session in sessions.values) {
                if (!session.subscribed) continue
                try {
                    pushStates(session, force = false)
                } catch (e: IOException) {
                    closeQuietly(session.socket)
                } catch (e: NoiseException) {
                    closeQuietly(session.socket)
                } catch (e: RuntimeException) {
                    log("A state push failed: ${e.javaClass.simpleName}")
                }
            }
        }
    }

    private fun serve(socket: Socket) {
        try {
            socket.tcpNoDelay = true
            socket.soTimeout = limits.handshakeTimeoutMs
            val input = PushbackInputStream(socket.getInputStream(), 1)
            val out = socket.getOutputStream()
            val session = Session(socket)
            sessions[socket] = session
            val channel = open(input, out) ?: return
            session.channel = channel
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
                val frame = channel.read() ?: break
                val decoded = MessageDecoder.decode(frame.type, frame.payload)
                val message = if (decoded is UnknownMessage) {
                    EntityCommandDecoder.decode(frame.type, frame.payload)
                        ?: ServiceMessageDecoder.decode(frame.type, frame.payload)
                        ?: decoded
                } else {
                    decoded
                }
                if (!ready) {
                    if (message !is HelloRequest) {
                        log("A client was closed: it did not start with a hello")
                        break
                    }
                    send(session, HelloResponse(identity.name, identity.esphomeVersion))
                    ready = true
                    socket.soTimeout = limits.idleTimeoutMs
                    continue
                }
                if (!handle(message, session, info)) break
            }
        } catch (e: ProtocolException) {
            log("A client was closed: it sent data that is not valid")
        } catch (e: NoiseException) {
            log("A client was closed: an encrypted frame was not valid")
        } catch (e: SocketTimeoutException) {
            log("A client was closed: it was silent for too long")
        } catch (e: IOException) {
            // The client went away, or the server is stopping.
        } catch (e: RuntimeException) {
            log("A client was closed after an error: ${e.javaClass.simpleName}")
        } finally {
            sessions.remove(socket)
            clients.remove(socket)
            drainAndClose(socket)
        }
    }

    /**
     * Shuts down this side so that what was written (a reject frame) is delivered, reads what the
     * client still sends for a short time, then closes. Closing a socket with unread data would
     * send a reset that can discard the reject frame on the client.
     */
    private fun drainAndClose(socket: Socket) {
        try {
            socket.shutdownOutput()
            socket.soTimeout = DRAIN_TIMEOUT_MS
            val input = socket.getInputStream()
            val buffer = ByteArray(1024)
            var total = 0
            while (total < DRAIN_LIMIT_BYTES) {
                val n = input.read(buffer)
                if (n < 0) break
                total += n
            }
        } catch (e: IOException) {
            // Closed by the client, by stop(), or silent: all end the same way.
        } finally {
            closeQuietly(socket)
        }
    }

    /**
     * Reads the first byte, which says whether the client talks in plaintext or encrypted, and
     * returns the channel for it. Returns null when the client was refused or ended the connection.
     */
    private fun open(input: PushbackInputStream, out: OutputStream): FrameChannel? {
        val first = input.read()
        if (first == -1) return null
        input.unread(first)
        return when (first) {
            PlainFrames.INDICATOR -> {
                if (limits.allowPlaintext) {
                    PlainChannel(input, out)
                } else {
                    writeRaw(out, NoiseFrames.rejectFrame(NoiseReject.BAD_INDICATOR))
                    log("A client was closed: it did not use encryption")
                    null
                }
            }
            NoiseFrames.INDICATOR -> negotiateNoise(input, out)
            else -> {
                log("A client was closed: it did not start with a frame")
                null
            }
        }
    }

    /**
     * The ESPHome handshake: the client hello (its contents are only kept for the prologue), the
     * server hello, the client's handshake message, the reply, and the transport ciphers. A failure
     * that ESPHome answers is answered with the same reject frame, then the connection is closed.
     */
    private fun negotiateNoise(input: InputStream, out: OutputStream): FrameChannel? {
        val key = noiseKey?.invoke()
        if (key == null || key.size != NOISE_KEY_SIZE || key.all { it == 0.toByte() }) {
            log("A client was closed: encryption is not set up")
            key?.fill(0)
            return null
        }
        val reader = NoiseFrameReader(input)
        try {
            val hello = reader.read(NoiseFrames.MAX_HANDSHAKE_PAYLOAD, NoiseReject.BAD_LENGTH) ?: return null
            writeRaw(out, NoiseFrames.frame(NoiseFrames.serverHello(identity.name, identity.macAddress)))
            val handshake = NoiseResponder(key, NoiseFrames.prologue(hello))
            val message = reader.read(NoiseFrames.MAX_HANDSHAKE_PAYLOAD, NoiseReject.BAD_LENGTH) ?: return null
            if (message.isEmpty()) throw NoiseException("The handshake message is empty", NoiseReject.EMPTY)
            if (message[0].toInt() != NoiseFrames.HANDSHAKE_OK) {
                throw NoiseException("The handshake status byte is not 0", NoiseReject.BAD_STATUS)
            }
            handshake.readMessage(message.copyOfRange(1, message.size))
            val reply = handshake.writeMessage()
            writeRaw(out, NoiseFrames.frame(byteArrayOf(NoiseFrames.HANDSHAKE_OK.toByte()) + reply))
            return NoiseChannel(reader, out, handshake.split())
        } catch (e: NoiseException) {
            e.rejectReason?.let { writeRaw(out, NoiseFrames.rejectFrame(it)) }
            log("A client was closed: the encryption handshake failed")
            return null
        } finally {
            key.fill(0)
        }
    }

    private fun writeRaw(out: OutputStream, bytes: ByteArray) {
        try {
            synchronized(out) {
                out.write(bytes)
                out.flush()
            }
        } catch (e: IOException) {
            // A reject is a help for the client; if it cannot be sent, the connection ends anyway.
        }
    }

    /** Answers one message. Returns false when the connection should end. */
    private fun handle(message: Message, session: Session, info: DeviceInfoResponse): Boolean {
        when (message) {
            is HelloRequest -> return false
            is PingRequest -> send(session, PingResponse)
            is DeviceInfoRequest -> send(session, info)
            is DeviceCapabilitiesRequest -> send(session, DeviceCapabilitiesResponse)
            is ListEntitiesRequest -> listEntities(session)
            is SubscribeStatesRequest -> subscribe(session)
            is EntityCommand -> runCommand(session, message)
            is ExecuteServiceRequest -> runService(session, message)
            is DisconnectRequest -> {
                send(session, DisconnectResponse)
                return false
            }
            is DisconnectResponse -> return false
            else -> {
                // A ping answer, or an id this server does not know.
            }
        }
        return true
    }

    /**
     * The entities of the home and of the saved cameras. If two have the same key, the first is
     * kept: a client could not tell them apart.
     */
    private fun buildEntities(): List<Entity> =
        backend?.let { (HomeEntities.build(it) + CameraEntities.build(it)).distinctBy { entity -> entity.key } }
            ?: emptyList()

    private fun buildServices(): List<UserService> = backend?.let { HomeServices.build(it) } ?: emptyList()

    /** A digest of how the entities and services are listed, so two lists can be compared. */
    private fun layoutOf(entities: List<Entity>, services: List<UserService>): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        fun add(bytes: ByteArray) {
            digest.update(ByteBuffer.allocate(4).putInt(bytes.size).array())
            digest.update(bytes)
        }
        for (entity in entities) add(entity.info().encode())
        for (service in services) add(service.info().encode())
        return digest.digest()
    }

    private fun listEntities(session: Session) {
        val entities = buildEntities()
        val services = buildServices()
        val layout = layoutOf(entities, services)
        synchronized(session) {
            session.entities = entities
            session.services = services
            session.layout = layout
            session.lastSent.clear()
        }
        for (entity in entities) send(session, entity.info())
        for (service in services) send(session, service.info())
        send(session, ListEntitiesDoneResponse)
    }

    private fun subscribe(session: Session) {
        synchronized(session) {
            if (session.entities.isEmpty()) session.entities = buildEntities()
            if (session.layout == null) session.layout = layoutOf(session.entities, buildServices())
            session.lastSent.clear()
            session.subscribed = true
        }
        pushStates(session, force = true)
    }

    /** Whether the list this subscribed client was given is no longer the list the app would give now. */
    private fun listChanged(session: Session): Boolean {
        if (!session.subscribed) return false
        val current = layoutOf(buildEntities(), buildServices())
        return synchronized(session) {
            val listed = session.layout
            listed != null && !listed.contentEquals(current)
        }
    }

    /** Sends the state of every entity that has one: all of them when [force], else those that changed. */
    private fun pushStates(session: Session, force: Boolean) {
        val home = backend ?: return
        if (!force && listChanged(session)) {
            log("A client was closed: the entity list changed")
            closeQuietly(session.socket)
            return
        }
        synchronized(session) {
            if (!session.subscribed) return
            val state = home.readState()
            for (entity in session.entities) {
                val message = entity.state(state) ?: continue
                val payload = message.encode()
                val previous = session.lastSent[entity.key]
                if (!force && previous != null && previous.contentEquals(payload)) continue
                session.lastSent[entity.key] = payload
                send(session, message)
            }
        }
    }

    private fun runCommand(session: Session, command: EntityCommand) {
        val home = backend ?: return
        val entity = synchronized(session) { session.entities.firstOrNull { it.key == command.key } } ?: return
        try {
            entity.command(command, home.readState())
        } catch (e: RuntimeException) {
            log("A command failed: ${e.javaClass.simpleName}")
        }
        pushStates(session, force = false)
    }

    /** Runs a service the client has listed. The log names the service, never what the client sent. */
    private fun runService(session: Session, request: ExecuteServiceRequest) {
        if (backend == null) return
        val service = synchronized(session) { session.services.firstOrNull { it.key == request.key } } ?: return
        try {
            if (!service.execute(request)) log("A service call was refused: ${service.name}")
        } catch (e: RuntimeException) {
            log("A service call failed: ${service.name} (${e.javaClass.simpleName})")
        }
        pushStates(session, force = false)
    }

    private fun send(session: Session, message: Message) {
        val channel = session.channel ?: return
        channel.write(message.type, message.encode())
    }

    private fun closeQuietly(closeable: Closeable) {
        try {
            closeable.close()
        } catch (e: IOException) {
            // Nothing more can be done with it.
        }
    }

    companion object {
        private const val NOISE_KEY_SIZE = 32
        private const val DRAIN_TIMEOUT_MS = 200
        private const val DRAIN_LIMIT_BYTES = 64 * 1024

        /**
         * Binds the port and starts accepting, with no entities. Port 0 picks a free port (see
         * [port]). Throws an IOException when the port is busy, which the supervisor treats as a
         * failed start.
         */
        fun start(
            identity: DeviceIdentity,
            port: Int,
            limits: Limits = Limits(),
            log: (String) -> Unit = {}
        ): EsphomeServer = start(identity, port, limits, null, null, log)

        /**
         * The same, listing the entities and services of [backend] when it is not null, and
         * accepting encrypted clients when [noiseKey] is not null. [noiseKey] must return a new
         * array of 32 bytes each time it is called (the server wipes it), or null when there is none.
         */
        fun start(
            identity: DeviceIdentity,
            port: Int,
            limits: Limits,
            backend: HomeBackend?,
            noiseKey: (() -> ByteArray?)? = null,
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
            val server = EsphomeServer(socket, identity, limits, backend, noiseKey, log)
            server.acceptThread.start()
            server.publishThread.start()
            return server
        }
    }
}
