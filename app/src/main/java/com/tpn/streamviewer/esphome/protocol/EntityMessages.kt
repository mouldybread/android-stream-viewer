package com.tpn.streamviewer.esphome.protocol

/**
 * The entity messages of the ESPHome native API (CP3 of #42): the list, state and command
 * messages of the six entity kinds this app offers. Ids and field numbers are the ones in
 * api.proto at the 2026.11.3 tag. Fields for sub-devices (device_id) are never sent and are
 * ignored when read, because this server has no sub-devices.
 */
object EntityMessageIds {
    const val LIST_BINARY_SENSOR = 12
    const val LIST_SWITCH = 17
    const val LIST_TEXT_SENSOR = 18
    const val BINARY_SENSOR_STATE = 21
    const val SWITCH_STATE = 26
    const val TEXT_SENSOR_STATE = 27
    const val SWITCH_COMMAND = 33
    const val LIST_NUMBER = 49
    const val NUMBER_STATE = 50
    const val NUMBER_COMMAND = 51
    const val LIST_SELECT = 52
    const val SELECT_STATE = 53
    const val SELECT_COMMAND = 54
    const val LIST_BUTTON = 61
    const val BUTTON_COMMAND = 62
}

enum class EntityCategory(val id: Int) {
    NONE(0),
    CONFIG(1),
    DIAGNOSTIC(2)
}

enum class NumberMode(val id: Int) {
    AUTO(0),
    BOX(1),
    SLIDER(2)
}

private const val MAX_NAME_BYTES = 120
private const val MAX_ICON_BYTES = 63
private const val MAX_DEVICE_CLASS_BYTES = 47
private const val MAX_UNIT_BYTES = 63

/** Longest text or select value this server writes or accepts. The protocol sets no limit; this is ours. */
const val MAX_TEXT_VALUE_BYTES = 255

/** The fields every entity list message starts with (1 object_id, 2 key, 3 name) and the common ones. */
data class EntityHeader(
    val objectId: String,
    val key: Int,
    val name: String,
    val icon: String = "",
    val category: EntityCategory = EntityCategory.NONE,
    val disabledByDefault: Boolean = false
) {
    init {
        require(objectId.isNotEmpty()) { "The object id is empty" }
        require(name.isNotEmpty()) { "The name is empty" }
    }
}

private fun ProtoWriter.entityStart(header: EntityHeader): ProtoWriter =
    string(1, header.objectId, MAX_NAME_BYTES)
        .fixed32(2, header.key)
        .string(3, header.name, MAX_NAME_BYTES)

/** Fields: 1 object_id, 2 key, 3 name, 5 device_class, 6 is_status_binary_sensor, 7 disabled_by_default, 8 icon, 9 entity_category. */
data class ListEntitiesBinarySensorResponse(
    val header: EntityHeader,
    val deviceClass: String = "",
    val isStatusBinarySensor: Boolean = false
) : Message {
    override val type: Int = EntityMessageIds.LIST_BINARY_SENSOR

    override fun encode(): ByteArray = ProtoWriter()
        .entityStart(header)
        .string(5, deviceClass, MAX_DEVICE_CLASS_BYTES)
        .bool(6, isStatusBinarySensor)
        .bool(7, header.disabledByDefault)
        .string(8, header.icon, MAX_ICON_BYTES)
        .uint32(9, header.category.id)
        .toByteArray()
}

/** Fields: 1 object_id, 2 key, 3 name, 5 icon, 6 assumed_state, 7 disabled_by_default, 8 entity_category, 9 device_class. */
data class ListEntitiesSwitchResponse(
    val header: EntityHeader,
    val assumedState: Boolean = false,
    val deviceClass: String = ""
) : Message {
    override val type: Int = EntityMessageIds.LIST_SWITCH

    override fun encode(): ByteArray = ProtoWriter()
        .entityStart(header)
        .string(5, header.icon, MAX_ICON_BYTES)
        .bool(6, assumedState)
        .bool(7, header.disabledByDefault)
        .uint32(8, header.category.id)
        .string(9, deviceClass, MAX_DEVICE_CLASS_BYTES)
        .toByteArray()
}

/** Fields: 1 object_id, 2 key, 3 name, 5 icon, 6 disabled_by_default, 7 entity_category, 8 device_class. */
data class ListEntitiesTextSensorResponse(
    val header: EntityHeader,
    val deviceClass: String = ""
) : Message {
    override val type: Int = EntityMessageIds.LIST_TEXT_SENSOR

    override fun encode(): ByteArray = ProtoWriter()
        .entityStart(header)
        .string(5, header.icon, MAX_ICON_BYTES)
        .bool(6, header.disabledByDefault)
        .uint32(7, header.category.id)
        .string(8, deviceClass, MAX_DEVICE_CLASS_BYTES)
        .toByteArray()
}

/**
 * Fields: 1 object_id, 2 key, 3 name, 5 icon, 6 min_value (float), 7 max_value (float), 8 step
 * (float), 9 disabled_by_default, 10 entity_category, 11 unit_of_measurement, 12 mode, 13 device_class.
 */
data class ListEntitiesNumberResponse(
    val header: EntityHeader,
    val minValue: Float,
    val maxValue: Float,
    val step: Float,
    val unitOfMeasurement: String = "",
    val mode: NumberMode = NumberMode.AUTO,
    val deviceClass: String = ""
) : Message {
    override val type: Int = EntityMessageIds.LIST_NUMBER

    override fun encode(): ByteArray = ProtoWriter()
        .entityStart(header)
        .string(5, header.icon, MAX_ICON_BYTES)
        .fixed32(6, minValue.toRawBits())
        .fixed32(7, maxValue.toRawBits())
        .fixed32(8, step.toRawBits())
        .bool(9, header.disabledByDefault)
        .uint32(10, header.category.id)
        .string(11, unitOfMeasurement, MAX_UNIT_BYTES)
        .uint32(12, mode.id)
        .string(13, deviceClass, MAX_DEVICE_CLASS_BYTES)
        .toByteArray()
}

/** Fields: 1 object_id, 2 key, 3 name, 5 icon, 6 options (repeated string), 7 disabled_by_default, 8 entity_category. */
data class ListEntitiesSelectResponse(
    val header: EntityHeader,
    val options: List<String>
) : Message {
    init {
        require(options.all { it.isNotEmpty() }) { "A select option is empty" }
    }

    override val type: Int = EntityMessageIds.LIST_SELECT

    override fun encode(): ByteArray {
        val writer = ProtoWriter()
            .entityStart(header)
            .string(5, header.icon, MAX_ICON_BYTES)
        for (option in options) writer.string(6, option, MAX_TEXT_VALUE_BYTES)
        return writer
            .bool(7, header.disabledByDefault)
            .uint32(8, header.category.id)
            .toByteArray()
    }
}

/** Fields: 1 object_id, 2 key, 3 name, 5 icon, 6 disabled_by_default, 7 entity_category, 8 device_class. */
data class ListEntitiesButtonResponse(
    val header: EntityHeader,
    val deviceClass: String = ""
) : Message {
    override val type: Int = EntityMessageIds.LIST_BUTTON

    override fun encode(): ByteArray = ProtoWriter()
        .entityStart(header)
        .string(5, header.icon, MAX_ICON_BYTES)
        .bool(6, header.disabledByDefault)
        .uint32(7, header.category.id)
        .string(8, deviceClass, MAX_DEVICE_CLASS_BYTES)
        .toByteArray()
}

/** Fields: 1 key, 2 state, 3 missing_state. */
data class BinarySensorStateResponse(
    val key: Int,
    val state: Boolean,
    val missingState: Boolean = false
) : Message {
    override val type: Int = EntityMessageIds.BINARY_SENSOR_STATE

    override fun encode(): ByteArray = ProtoWriter()
        .fixed32(1, key)
        .bool(2, state)
        .bool(3, missingState)
        .toByteArray()
}

/** Fields: 1 key, 2 state, 3 device_id (not sent), 4 missing_state. */
data class SwitchStateResponse(
    val key: Int,
    val state: Boolean,
    val missingState: Boolean = false
) : Message {
    override val type: Int = EntityMessageIds.SWITCH_STATE

    override fun encode(): ByteArray = ProtoWriter()
        .fixed32(1, key)
        .bool(2, state)
        .bool(4, missingState)
        .toByteArray()
}

/** Fields: 1 key, 2 state (string), 3 missing_state, 4 device_id (not sent). */
data class TextSensorStateResponse(
    val key: Int,
    val state: String,
    val missingState: Boolean = false
) : Message {
    override val type: Int = EntityMessageIds.TEXT_SENSOR_STATE

    override fun encode(): ByteArray = ProtoWriter()
        .fixed32(1, key)
        .string(2, state, MAX_TEXT_VALUE_BYTES)
        .bool(3, missingState)
        .toByteArray()
}

/** Fields: 1 key, 2 state (float), 3 missing_state, 4 device_id (not sent). */
data class NumberStateResponse(
    val key: Int,
    val state: Float,
    val missingState: Boolean = false
) : Message {
    override val type: Int = EntityMessageIds.NUMBER_STATE

    override fun encode(): ByteArray = ProtoWriter()
        .fixed32(1, key)
        .fixed32(2, state.toRawBits())
        .bool(3, missingState)
        .toByteArray()
}

/** Fields: 1 key, 2 state (string), 3 missing_state, 4 device_id (not sent). */
data class SelectStateResponse(
    val key: Int,
    val state: String,
    val missingState: Boolean = false
) : Message {
    override val type: Int = EntityMessageIds.SELECT_STATE

    override fun encode(): ByteArray = ProtoWriter()
        .fixed32(1, key)
        .string(2, state, MAX_TEXT_VALUE_BYTES)
        .bool(3, missingState)
        .toByteArray()
}

/** A command from the client for one entity, found by its key. */
interface EntityCommand : Message {
    val key: Int
}

/** Fields: 1 key, 2 state, 3 device_id (ignored). */
data class SwitchCommandRequest(override val key: Int, val state: Boolean) : EntityCommand {
    override val type: Int = EntityMessageIds.SWITCH_COMMAND

    override fun encode(): ByteArray = ProtoWriter().fixed32(1, key).bool(2, state).toByteArray()

    companion object {
        fun decode(payload: ByteArray): SwitchCommandRequest {
            var key = 0
            var state = false
            val reader = ProtoReader(payload)
            while (reader.nextField()) {
                when (reader.fieldNumber) {
                    1 -> key = reader.fixed32()
                    2 -> state = reader.bool()
                    3 -> reader.uint32()
                    else -> reader.skip()
                }
            }
            return SwitchCommandRequest(key, state)
        }
    }
}

/** Fields: 1 key, 2 state (float), 3 device_id (ignored). */
data class NumberCommandRequest(override val key: Int, val state: Float) : EntityCommand {
    override val type: Int = EntityMessageIds.NUMBER_COMMAND

    override fun encode(): ByteArray = ProtoWriter().fixed32(1, key).fixed32(2, state.toRawBits()).toByteArray()

    companion object {
        fun decode(payload: ByteArray): NumberCommandRequest {
            var key = 0
            var state = 0f
            val reader = ProtoReader(payload)
            while (reader.nextField()) {
                when (reader.fieldNumber) {
                    1 -> key = reader.fixed32()
                    2 -> state = Float.fromBits(reader.fixed32())
                    3 -> reader.uint32()
                    else -> reader.skip()
                }
            }
            return NumberCommandRequest(key, state)
        }
    }
}

/** Fields: 1 key, 2 state (string, at most [MAX_TEXT_VALUE_BYTES] bytes), 3 device_id (ignored). */
data class SelectCommandRequest(override val key: Int, val state: String) : EntityCommand {
    override val type: Int = EntityMessageIds.SELECT_COMMAND

    override fun encode(): ByteArray = ProtoWriter().fixed32(1, key).string(2, state, MAX_TEXT_VALUE_BYTES).toByteArray()

    companion object {
        fun decode(payload: ByteArray): SelectCommandRequest {
            var key = 0
            var state = ""
            val reader = ProtoReader(payload)
            while (reader.nextField()) {
                when (reader.fieldNumber) {
                    1 -> key = reader.fixed32()
                    2 -> state = reader.string(MAX_TEXT_VALUE_BYTES)
                    3 -> reader.uint32()
                    else -> reader.skip()
                }
            }
            return SelectCommandRequest(key, state)
        }
    }
}

/** Fields: 1 key, 2 device_id (ignored). */
data class ButtonCommandRequest(override val key: Int) : EntityCommand {
    override val type: Int = EntityMessageIds.BUTTON_COMMAND

    override fun encode(): ByteArray = ProtoWriter().fixed32(1, key).toByteArray()

    companion object {
        fun decode(payload: ByteArray): ButtonCommandRequest {
            var key = 0
            val reader = ProtoReader(payload)
            while (reader.nextField()) {
                when (reader.fieldNumber) {
                    1 -> key = reader.fixed32()
                    2 -> reader.uint32()
                    else -> reader.skip()
                }
            }
            return ButtonCommandRequest(key)
        }
    }
}

/** Reads the commands a client may send for an entity. Any other id gives null. */
object EntityCommandDecoder {
    fun decode(type: Int, payload: ByteArray): EntityCommand? = when (type) {
        EntityMessageIds.SWITCH_COMMAND -> SwitchCommandRequest.decode(payload)
        EntityMessageIds.NUMBER_COMMAND -> NumberCommandRequest.decode(payload)
        EntityMessageIds.SELECT_COMMAND -> SelectCommandRequest.decode(payload)
        EntityMessageIds.BUTTON_COMMAND -> ButtonCommandRequest.decode(payload)
        else -> null
    }
}
