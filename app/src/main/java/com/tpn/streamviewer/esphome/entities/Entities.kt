package com.tpn.streamviewer.esphome.entities

import com.tpn.streamviewer.esphome.protocol.BinarySensorStateResponse
import com.tpn.streamviewer.esphome.protocol.ButtonCommandRequest
import com.tpn.streamviewer.esphome.protocol.EntityCategory
import com.tpn.streamviewer.esphome.protocol.EntityCommand
import com.tpn.streamviewer.esphome.protocol.EntityHeader
import com.tpn.streamviewer.esphome.protocol.ListEntitiesBinarySensorResponse
import com.tpn.streamviewer.esphome.protocol.ListEntitiesButtonResponse
import com.tpn.streamviewer.esphome.protocol.ListEntitiesNumberResponse
import com.tpn.streamviewer.esphome.protocol.ListEntitiesSelectResponse
import com.tpn.streamviewer.esphome.protocol.ListEntitiesSwitchResponse
import com.tpn.streamviewer.esphome.protocol.ListEntitiesTextSensorResponse
import com.tpn.streamviewer.esphome.protocol.Message
import com.tpn.streamviewer.esphome.protocol.NumberCommandRequest
import com.tpn.streamviewer.esphome.protocol.NumberMode
import com.tpn.streamviewer.esphome.protocol.NumberStateResponse
import com.tpn.streamviewer.esphome.protocol.SelectCommandRequest
import com.tpn.streamviewer.esphome.protocol.SelectStateResponse
import com.tpn.streamviewer.esphome.protocol.SwitchCommandRequest
import com.tpn.streamviewer.esphome.protocol.SwitchStateResponse
import com.tpn.streamviewer.esphome.protocol.TextSensorStateResponse
import kotlin.math.roundToInt

/**
 * The entity keys. A key is a 32-bit hash of the entity's object id, so it is the same on every
 * run and for every client. The hash is FNV-1, the one ESPHome documents for its own ids; clients
 * treat a key as an opaque number, so the choice only has to be stable and free of collisions
 * (a test checks that for every entity).
 */
object EntityKeys {
    private const val FNV_OFFSET = -2128831035 // 2166136261
    private const val FNV_PRIME = 16777619

    fun forObjectId(objectId: String): Int {
        var hash = FNV_OFFSET
        for (byte in objectId.toByteArray(Charsets.UTF_8)) {
            hash *= FNV_PRIME
            hash = hash xor (byte.toInt() and 0xFF)
        }
        return hash
    }
}

/** Everything the entities show, read in one go. */
data class HomeState(
    val playing: Boolean = false,
    val playingNow: String = "",
    val tourActive: Boolean = false,
    val screenOpen: Boolean = false,
    val protocol: String = "",
    val burnIn: Boolean = true,
    val lowPower: Boolean = false,
    val player: String = "",
    val tourInterval: Int = HomeEntities.DEFAULT_TOUR_INTERVAL,
    val defaultStream: String? = null,
    /** The enabled flag of each saved camera, by camera id (CP5). */
    val cameraEnabled: Map<String, Boolean> = emptyMap()
)

/**
 * What the entities and services read and do. The Android implementation uses the same code as the
 * HTTP routes (the 202 rule applies: a command that needs the screen is kept until it opens).
 * Every function may be called from any thread, and [readState] is called about once a second per
 * client.
 */
interface HomeBackend {
    fun readState(): HomeState

    /** The ids of the players the Player select offers. */
    fun playerIds(): List<String>

    /** The names of the cameras the Default stream select offers. */
    fun streamNames(): List<String>

    fun stop()
    fun stopTour()
    fun startTour(intervalSeconds: Int)
    fun setBurnIn(enabled: Boolean)
    fun setLowPower(enabled: Boolean)
    fun setPlayer(id: String)
    fun setTourInterval(seconds: Int)

    /** Null clears the default stream. */
    fun setDefaultStream(name: String?)

    /**
     * Plays a saved camera, as POST /api/config does (CP4). A name that is not a saved camera, or a
     * protocol that is not valid, is refused. The default does nothing, for a backend with no screen.
     */
    fun playStream(name: String, protocol: String) {}

    /** The saved cameras, in their saved order (CP5). The default has none. */
    fun cameras(): List<CameraInfo> = emptyList()

    /** Enables or disables a saved camera for the tour, as POST /api/camera/{id}/toggle does (CP5). */
    fun setCameraEnabled(id: String, enabled: Boolean) {}

    /** Plays the saved camera with this stream name, with the protocol saved for it (CP5). */
    fun showCamera(streamName: String) {}
}

/** One entity: how it is listed, what state it reports, and which command it accepts. */
sealed class Entity(val objectId: String, val name: String, val category: EntityCategory) {
    val key: Int = EntityKeys.forObjectId(objectId)

    protected fun header(): EntityHeader = EntityHeader(objectId, key, name, category = category)

    abstract fun info(): Message

    /** The state message, or null for an entity that has none (a button). */
    abstract fun state(home: HomeState): Message?

    /** Applies [message] when it is a valid command for this entity. Returns whether it was applied. */
    open fun command(message: EntityCommand, home: HomeState): Boolean = false
}

class BinarySensorEntity(
    objectId: String,
    name: String,
    category: EntityCategory = EntityCategory.NONE,
    private val read: (HomeState) -> Boolean
) : Entity(objectId, name, category) {
    override fun info(): Message = ListEntitiesBinarySensorResponse(header())
    override fun state(home: HomeState): Message = BinarySensorStateResponse(key, read(home))
}

class TextSensorEntity(
    objectId: String,
    name: String,
    category: EntityCategory = EntityCategory.NONE,
    private val read: (HomeState) -> String
) : Entity(objectId, name, category) {
    override fun info(): Message = ListEntitiesTextSensorResponse(header())
    override fun state(home: HomeState): Message = TextSensorStateResponse(key, read(home))
}

class SwitchEntity(
    objectId: String,
    name: String,
    category: EntityCategory = EntityCategory.NONE,
    private val read: (HomeState) -> Boolean,
    private val write: (Boolean) -> Unit
) : Entity(objectId, name, category) {
    override fun info(): Message = ListEntitiesSwitchResponse(header())
    override fun state(home: HomeState): Message = SwitchStateResponse(key, read(home))

    override fun command(message: EntityCommand, home: HomeState): Boolean {
        if (message !is SwitchCommandRequest || message.key != key) return false
        write(message.state)
        return true
    }
}

/** A whole-number setting. A value that is not a number or is outside the range is ignored. */
class NumberEntity(
    objectId: String,
    name: String,
    category: EntityCategory = EntityCategory.NONE,
    private val min: Int,
    private val max: Int,
    private val unit: String,
    private val read: (HomeState) -> Int,
    private val write: (Int) -> Unit
) : Entity(objectId, name, category) {
    override fun info(): Message = ListEntitiesNumberResponse(
        header(),
        minValue = min.toFloat(),
        maxValue = max.toFloat(),
        step = 1f,
        unitOfMeasurement = unit,
        mode = NumberMode.BOX
    )

    override fun state(home: HomeState): Message = NumberStateResponse(key, read(home).toFloat())

    override fun command(message: EntityCommand, home: HomeState): Boolean {
        if (message !is NumberCommandRequest || message.key != key) return false
        val value = message.state
        if (!value.isFinite() || value < min || value > max) return false
        write(value.roundToInt())
        return true
    }
}

/**
 * A choice from a list. A value that is not in the list is ignored. When [missing] says so for the
 * current state, the state is sent with `missing_state` set (the client shows it as unknown), which
 * is how the Show camera select says that nothing it offers is playing.
 */
class SelectEntity(
    objectId: String,
    name: String,
    category: EntityCategory = EntityCategory.NONE,
    val options: List<String>,
    private val read: (HomeState) -> String,
    private val missing: (HomeState) -> Boolean = { false },
    private val write: (String) -> Unit
) : Entity(objectId, name, category) {
    override fun info(): Message = ListEntitiesSelectResponse(header(), options)

    override fun state(home: HomeState): Message {
        if (missing(home)) return SelectStateResponse(key, "", missingState = true)
        return SelectStateResponse(key, read(home))
    }

    override fun command(message: EntityCommand, home: HomeState): Boolean {
        if (message !is SelectCommandRequest || message.key != key) return false
        if (message.state !in options) return false
        write(message.state)
        return true
    }
}

class ButtonEntity(
    objectId: String,
    name: String,
    category: EntityCategory = EntityCategory.NONE,
    private val press: (HomeState) -> Unit
) : Entity(objectId, name, category) {
    override fun info(): Message = ListEntitiesButtonResponse(header())
    override fun state(home: HomeState): Message? = null

    override fun command(message: EntityCommand, home: HomeState): Boolean {
        if (message !is ButtonCommandRequest || message.key != key) return false
        press(home)
        return true
    }
}

/** The entities of the design note (docs/design/esphome.md), built for one backend. */
object HomeEntities {
    const val MIN_TOUR_INTERVAL = 5
    const val MAX_TOUR_INTERVAL = 3600
    const val DEFAULT_TOUR_INTERVAL = 10

    /** The Default stream option that clears the default stream. */
    const val NO_DEFAULT_STREAM = "None"

    /**
     * The Tour switch: on starts the tour with the saved interval unless one is already running (so a
     * second command does not restart it); off stops the tour and leaves the camera that is playing.
     */
    private fun setTour(backend: HomeBackend, on: Boolean) {
        if (on) {
            val home = backend.readState()
            if (!home.tourActive) backend.startTour(home.tourInterval)
        } else {
            backend.stopTour()
        }
    }

    fun build(backend: HomeBackend): List<Entity> {
        val config = EntityCategory.CONFIG
        val diagnostic = EntityCategory.DIAGNOSTIC
        val streamOptions = listOf(NO_DEFAULT_STREAM) + backend.streamNames().filter { it != NO_DEFAULT_STREAM }
        return listOf(
            ButtonEntity("stop", "Stop playback") { backend.stop() },
            SwitchEntity("tour", "Tour", read = { it.tourActive }) { setTour(backend, it) },
            SwitchEntity("burn_in", "Burn-in protection", config, { it.burnIn }) { backend.setBurnIn(it) },
            SwitchEntity("low_power", "Low-power mode", config, { it.lowPower }) { backend.setLowPower(it) },
            SelectEntity("player", "Player", config, backend.playerIds(), { it.player }) { backend.setPlayer(it) },
            NumberEntity(
                "tour_interval", "Tour interval", config,
                MIN_TOUR_INTERVAL, MAX_TOUR_INTERVAL, "s",
                { it.tourInterval }
            ) { backend.setTourInterval(it) },
            TextSensorEntity("playing_now", "Playing now") { it.playingNow },
            BinarySensorEntity("playing", "Playing") { it.playing },
            BinarySensorEntity("screen_open", "Screen open", diagnostic) { it.screenOpen },
            TextSensorEntity("protocol", "Protocol", diagnostic) { it.protocol },
            SelectEntity(
                "default_stream", "Default stream", config, streamOptions,
                { it.defaultStream ?: NO_DEFAULT_STREAM }
            ) { backend.setDefaultStream(if (it == NO_DEFAULT_STREAM) null else it) }
        )
    }
}
